"""Secure multiple-document upload service for isolated processing sessions."""

from __future__ import annotations

import uuid
from datetime import datetime, timezone
from pathlib import Path

from fastapi import UploadFile

from backend.app.core.database import Database
from backend.app.core.exceptions import AppError, BadRequestError, NotFoundError
from backend.app.core.security import safe_join, sanitize_filename, sha256_bytes
from backend.app.ingestion.validators import (
    ALLOWED_EXTENSIONS,
    validate_extension,
    validate_signature,
    validate_size,
)
from backend.app.schemas.document import (
    DocumentDeleteResponse,
    DocumentMetadata,
    DocumentUploadResponse,
    RejectedFileItem,
)
from backend.app.sessions.manager import SessionManager


class UploadService:
    """Validates, deduplicates, stores, and deletes uploaded documents inside session folders."""

    def __init__(
        self,
        db: Database,
        session_manager: SessionManager,
        max_file_size_bytes: int,
        max_files_per_session: int,
    ) -> None:
        self.db = db
        self.session_manager = session_manager
        self.max_file_size_bytes = max_file_size_bytes
        self.max_files_per_session = max_files_per_session

    async def upload_documents(
        self,
        session_id: str,
        token: str | None,
        files: list[UploadFile],
    ) -> DocumentUploadResponse:
        if not files:
            raise BadRequestError("No files were provided for upload.", code="NO_FILES")

        docs_dir = self.session_manager.get_documents_dir(session_id, token)
        existing_docs = self.session_manager.list_documents(session_id, token)
        existing_by_hash: dict[str, DocumentMetadata] = {d.sha256: d for d in existing_docs}

        uploaded: list[DocumentMetadata] = []
        duplicates: list[DocumentMetadata] = []
        rejected: list[RejectedFileItem] = []
        first_error: AppError | None = None

        current_count = len(existing_docs)

        for upload in files:
            safe_name = sanitize_filename(upload.filename)
            try:
                ext = validate_extension(safe_name)
                data = await upload.read()
                validate_size(data, self.max_file_size_bytes, safe_name)
                validate_signature(ext, data, safe_name)
            except AppError as exc:
                if first_error is None:
                    first_error = exc
                rejected.append(
                    RejectedFileItem(filename=safe_name, reason=exc.message, code=exc.code)
                )
                continue
            finally:
                await upload.close()

            digest = sha256_bytes(data)
            if digest in existing_by_hash:
                duplicates.append(existing_by_hash[digest])
                continue

            if current_count >= self.max_files_per_session:
                err = BadRequestError(
                    f"Session limit of {self.max_files_per_session} files reached.",
                    code="MAX_FILES_EXCEEDED",
                )
                if first_error is None:
                    first_error = err
                rejected.append(
                    RejectedFileItem(filename=safe_name, reason=err.message, code=err.code)
                )
                continue

            document_id = str(uuid.uuid4())
            stored_filename = f"{document_id}{ext}"
            target_path: Path = safe_join(docs_dir, stored_filename)
            target_path.write_bytes(data)

            uploaded_at = datetime.now(timezone.utc).isoformat()
            file_type = ALLOWED_EXTENSIONS[ext]
            file_size = len(data)

            with self.db.connection() as conn:
                conn.execute(
                    """
                    INSERT INTO documents (
                        document_id, session_id, original_filename, stored_filename,
                        file_type, file_size, sha256, uploaded_at, status,
                        document_type, page_count, error
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (
                        document_id,
                        session_id,
                        safe_name,
                        stored_filename,
                        file_type,
                        file_size,
                        digest,
                        uploaded_at,
                        "UPLOADED",
                        None,
                        None,
                        None,
                    ),
                )

            meta = DocumentMetadata(
                document_id=document_id,
                session_id=session_id,
                original_filename=safe_name,
                file_type=file_type,
                file_size=file_size,
                sha256=digest,
                uploaded_at=uploaded_at,
                status="UPLOADED",
                document_type=None,
                page_count=None,
                error=None,
            )
            existing_by_hash[digest] = meta
            uploaded.append(meta)
            current_count += 1

        if uploaded:
            self.session_manager.update_status(session_id, "READY")
            self.session_manager.invalidate_extraction_cache(session_id)

        # If every file in the request failed validation (and none were duplicates), raise the error cleanly.
        if not uploaded and not duplicates and first_error is not None:
            raise first_error

        return DocumentUploadResponse(
            session_id=session_id,
            uploaded=uploaded,
            duplicates=duplicates,
            rejected=rejected,
            total_documents=current_count,
        )

    def delete_document(
        self,
        session_id: str,
        token: str | None,
        document_id: str,
    ) -> DocumentDeleteResponse:
        docs_dir = self.session_manager.get_documents_dir(session_id, token)
        with self.db.connection() as conn:
            row = conn.execute(
                """
                SELECT document_id, stored_filename
                FROM documents
                WHERE session_id = ? AND document_id = ?
                """,
                (session_id, document_id),
            ).fetchone()

            if row is None:
                raise NotFoundError(
                    f"Document '{document_id}' not found in this session",
                    code="DOCUMENT_NOT_FOUND",
                )

            stored_path = safe_join(docs_dir, row["stored_filename"])
            if stored_path.exists():
                stored_path.unlink()

            conn.execute(
                "DELETE FROM documents WHERE session_id = ? AND document_id = ?",
                (session_id, document_id),
            )
            remaining = conn.execute(
                "SELECT COUNT(*) FROM documents WHERE session_id = ?",
                (session_id,),
            ).fetchone()[0]

        self.session_manager.invalidate_extraction_cache(session_id)
        if remaining == 0:
            self.session_manager.update_status(session_id, "CREATED")

        return DocumentDeleteResponse(
            session_id=session_id,
            document_id=document_id,
            deleted=True,
            total_documents=remaining,
        )

