"""Security helpers: session tokens, safe paths, filename sanitization, and hashing."""

from __future__ import annotations

import hashlib
import hmac
import re
import secrets
import uuid
from pathlib import Path, PurePosixPath, PureWindowsPath

from backend.app.core.exceptions import BadRequestError

_UNSAFE_FILENAME_CHARS = re.compile(r"[^A-Za-z0-9._ -]+")
_SESSION_ID_RE = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")


def generate_session_id() -> str:
    """Generate an unguessable UUIDv4 processing-session ID."""
    return str(uuid.uuid4())


def validate_session_id_format(session_id: str) -> str:
    """Ensure a session ID is a valid UUIDv4 string without path segments."""
    if not _SESSION_ID_RE.fullmatch(session_id):
        raise BadRequestError("Invalid session identifier format", code="INVALID_SESSION_ID")
    return session_id


def generate_access_token() -> str:
    """Generate a high-entropy per-session access token."""
    return secrets.token_urlsafe(32)


def hash_token(token: str) -> str:
    """Hash a session access token before storing it in SQLite."""
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def verify_token(provided_token: str | None, stored_hash: str) -> bool:
    """Verify a presented session token against its stored SHA-256 hash in constant time."""
    if not provided_token:
        return False
    provided_hash = hash_token(provided_token)
    return hmac.compare_digest(provided_hash, stored_hash)


def sha256_bytes(data: bytes) -> str:
    """Compute SHA-256 hex digest of raw bytes."""
    return hashlib.sha256(data).hexdigest()


def sanitize_filename(raw_name: str | None) -> str:
    """Strip directory traversal components and unsafe characters from an uploaded filename."""
    candidate = (raw_name or "").strip()
    # Strip both Windows and POSIX path separators regardless of host OS.
    candidate = PureWindowsPath(candidate).name
    candidate = PurePosixPath(candidate).name
    candidate = candidate.replace("\x00", "")
    candidate = _UNSAFE_FILENAME_CHARS.sub("_", candidate).strip(" .")
    if not candidate or candidate in {".", ".."}:
        return "document"
    if len(candidate) > 150:
        stem = Path(candidate).stem[:120]
        suffix = Path(candidate).suffix[:20]
        candidate = f"{stem}{suffix}"
    return candidate


def safe_join(base_dir: Path, *parts: str) -> Path:
    """Safely join path segments under base_dir, rejecting path traversal attempts."""
    resolved_base = base_dir.resolve()
    target = resolved_base.joinpath(*parts).resolve()
    if not target.is_relative_to(resolved_base):
        raise BadRequestError("Path traversal attempt detected", code="PATH_TRAVERSAL")
    return target

