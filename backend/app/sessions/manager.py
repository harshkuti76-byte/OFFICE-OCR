"""Isolated processing-session lifecycle and token verification."""

from __future__ import annotations

import json
import shutil
from datetime import datetime, timezone
from pathlib import Path

from backend.app.core.database import Database
from backend.app.core.exceptions import ForbiddenError, NotFoundError, UnauthorizedError
from backend.app.core.security import (
    generate_access_token,
    generate_session_id,
    hash_token,
    safe_join,
    validate_session_id_format,
    verify_token,
)
from backend.app.field_mapping.registry import TemplateRegistry
from backend.app.schemas.document import DocumentMetadata
from backend.app.schemas.session import (
    SessionCreateResponse,
    SessionDeleteResponse,
    SessionState,
)


def _utc_now_iso() -> str:
    return datetime.now(timezone.utc).isoformat()


class SessionManager:
    """Manages isolated processing sessions backed by SQLite and per-session directories."""

    def __init__(
        self,
        db: Database,
        storage_dir: Path,
        template_registry: TemplateRegistry,
    ) -> None:
        self.db = db
        self.storage_dir = storage_dir.resolve()
        self.storage_dir.mkdir(parents=True, exist_ok=True)
        self.template_registry = template_registry

    def create_session(self) -> SessionCreateResponse:
        """Create a new isolated processing session with an unguessable ID and token."""
        template_data = self.template_registry.load_fields()
        session_id = generate_session_id()
        access_token = generate_access_token()
        token_hash = hash_token(access_token)
        created_at = _utc_now_iso()

        extracted_placeholders: dict[str, str | None] = {
            field.field_code: field.default_value for field in template_data.fields
        }

        session_dir = safe_join(self.storage_dir, session_id)
        (session_dir / "documents").mkdir(parents=True, exist_ok=True)

        with self.db.connection() as conn:
            conn.execute(
                """
                INSERT INTO sessions (
                    session_id, token_hash, created_at, status,
                    extracted_fields_json, errors_json, conflict_questions_json, approved_values_json
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    session_id,
                    token_hash,
                    created_at,
                    "CREATED",
                    json.dumps(extracted_placeholders),
                    json.dumps([]),
                    json.dumps([]),
                    json.dumps({}),
                ),
            )

        return SessionCreateResponse(
            session_id=session_id,
            access_token=access_token,
            created_at=created_at,
            status="CREATED",
            uploaded_documents=[],
            extracted_fields=extracted_placeholders,
            errors=[],
            conflict_questions=[],
            approved_values={},
        )

    def _authorize(self, session_id: str, provided_token: str | None) -> dict:
        validate_session_id_format(session_id)
        if not provided_token:
            raise UnauthorizedError("Missing X-Session-Token header")

        with self.db.connection() as conn:
            row = conn.execute(
                "SELECT * FROM sessions WHERE session_id = ?",
                (session_id,),
            ).fetchone()

        if row is None:
            raise NotFoundError(f"Processing session '{session_id}' not found", code="SESSION_NOT_FOUND")

        if not verify_token(provided_token, row["token_hash"]):
            raise ForbiddenError("Invalid session access token")

        return dict(row)

    def get_session(self, session_id: str, provided_token: str | None) -> SessionState:
        """Return full isolated state for an authorized session."""
        row = self._authorize(session_id, provided_token)
        docs = self.list_documents(session_id, provided_token)
        return SessionState(
            session_id=row["session_id"],
            created_at=row["created_at"],
            status=row["status"],
            uploaded_documents=docs,
            extracted_fields=json.loads(row["extracted_fields_json"]),
            errors=json.loads(row["errors_json"]),
            conflict_questions=json.loads(row["conflict_questions_json"]),
            approved_values=json.loads(row["approved_values_json"]),
        )

    def list_documents(self, session_id: str, provided_token: str | None) -> list[DocumentMetadata]:
        """List documents belonging strictly to the authorized session."""
        self._authorize(session_id, provided_token)
        with self.db.connection() as conn:
            rows = conn.execute(
                """
                SELECT document_id, session_id, original_filename, file_type, file_size,
                       sha256, uploaded_at, status, document_type, page_count, error
                FROM documents
                WHERE session_id = ?
                ORDER BY uploaded_at ASC, rowid ASC
                """,
                (session_id,),
            ).fetchall()

        return [DocumentMetadata(**dict(r)) for r in rows]

    def get_documents_dir(self, session_id: str, provided_token: str | None) -> Path:
        """Return isolated directory for storing uploaded files of this session."""
        self._authorize(session_id, provided_token)
        docs_dir = safe_join(self.storage_dir, session_id, "documents")
        docs_dir.mkdir(parents=True, exist_ok=True)
        return docs_dir

    def update_status(self, session_id: str, status: str) -> None:
        with self.db.connection() as conn:
            conn.execute(
                "UPDATE sessions SET status = ? WHERE session_id = ?",
                (status, session_id),
            )

    def delete_session(self, session_id: str, provided_token: str | None) -> SessionDeleteResponse:
        """Cancel and delete a session along with all temporary files on disk."""
        self._authorize(session_id, provided_token)
        session_dir = safe_join(self.storage_dir, session_id)
        cleaned = False
        if session_dir.exists():
            shutil.rmtree(session_dir, ignore_errors=False)
            cleaned = True

        with self.db.connection() as conn:
            conn.execute("DELETE FROM sessions WHERE session_id = ?", (session_id,))

        return SessionDeleteResponse(
            session_id=session_id,
            deleted=True,
            cleaned_storage=cleaned,
        )

    def get_document_records_with_paths(self, session_id: str, provided_token: str | None) -> list[tuple[dict, Path]]:
        """Return (document_row_dict, absolute_file_path) for an authorized session."""
        docs_dir = self.get_documents_dir(session_id, provided_token)
        with self.db.connection() as conn:
            rows = conn.execute(
                "SELECT * FROM documents WHERE session_id = ? ORDER BY uploaded_at ASC, rowid ASC",
                (session_id,),
            ).fetchall()
        return [(dict(r), safe_join(docs_dir, r["stored_filename"])) for r in rows]

    def save_ocr_result(self, session_id: str, document_id: str, doc_type: str, page_count: int, result_json: str) -> None:
        now = _utc_now_iso()
        with self.db.connection() as conn:
            conn.execute(
                """
                INSERT INTO ocr_results (document_id, session_id, result_json, created_at)
                VALUES (?, ?, ?, ?)
                ON CONFLICT(document_id) DO UPDATE SET result_json = excluded.result_json, created_at = excluded.created_at
                """,
                (document_id, session_id, result_json, now),
            )
            conn.execute(
                "UPDATE documents SET document_type = ?, page_count = ? WHERE session_id = ? AND document_id = ?",
                (doc_type, page_count, session_id, document_id),
            )

    def get_ocr_results(self, session_id: str, provided_token: str | None) -> list[str]:
        self._authorize(session_id, provided_token)
        with self.db.connection() as conn:
            rows = conn.execute(
                "SELECT result_json FROM ocr_results WHERE session_id = ? ORDER BY created_at ASC, rowid ASC",
                (session_id,),
            ).fetchall()
        return [r["result_json"] for r in rows]

    def save_extraction_result(self, session_id: str, result_json: str) -> None:
        now = _utc_now_iso()
        with self.db.connection() as conn:
            conn.execute(
                """
                INSERT INTO extraction_results (session_id, result_json, created_at)
                VALUES (?, ?, ?)
                ON CONFLICT(session_id) DO UPDATE SET result_json = excluded.result_json, created_at = excluded.created_at
                """,
                (session_id, result_json, now),
            )

    def get_extraction_result(self, session_id: str, provided_token: str | None) -> str | None:
        self._authorize(session_id, provided_token)
        with self.db.connection() as conn:
            row = conn.execute(
                "SELECT result_json FROM extraction_results WHERE session_id = ?",
                (session_id,),
            ).fetchone()
        return row["result_json"] if row else None

    def invalidate_extraction_cache(self, session_id: str) -> None:
        with self.db.connection() as conn:
            conn.execute("DELETE FROM extraction_results WHERE session_id = ?", (session_id,))

