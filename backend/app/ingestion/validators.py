"""File extension, size, and magic-byte signature validation (without macro/script execution)."""

from __future__ import annotations

import io
import zipfile
from pathlib import Path

from backend.app.core.exceptions import BadRequestError, PayloadTooLargeError

ALLOWED_EXTENSIONS: dict[str, str] = {
    ".pdf": "PDF",
    ".jpg": "JPG",
    ".jpeg": "JPEG",
    ".png": "PNG",
    ".tiff": "TIFF",
    ".bmp": "BMP",
    ".txt": "TXT",
    ".docx": "DOCX",
    ".xls": "XLS",
    ".xlsx": "XLSX",
}

_OLE2_HEADER = b"\xd0\xcf\x11\xe0\xa1\xb1\x1a\xe1"
_ZIP_LOCAL_HEADER = b"PK\x03\x04"


def validate_extension(filename: str) -> str:
    """Validate and return normalized lowercase file extension."""
    ext = Path(filename).suffix.lower()
    if ext not in ALLOWED_EXTENSIONS:
        allowed_list = ", ".join(sorted(ALLOWED_EXTENSIONS.keys()))
        raise BadRequestError(
            f"Unsupported file extension '{ext or '(none)'}'. Supported: {allowed_list}",
            code="UNSUPPORTED_FILE_TYPE",
        )
    return ext


def validate_size(data: bytes, max_bytes: int, filename: str) -> None:
    """Ensure uploaded file is non-empty and within configured size limit."""
    size = len(data)
    if size == 0:
        raise BadRequestError(f"Uploaded file '{filename}' is empty.", code="EMPTY_FILE")
    if size > max_bytes:
        max_mb = max_bytes // (1024 * 1024)
        raise PayloadTooLargeError(
            f"File '{filename}' ({size} bytes) exceeds maximum allowed size of {max_mb} MB."
        )


def validate_signature(ext: str, data: bytes, filename: str) -> None:
    """Verify file magic bytes match the declared extension without executing contents."""
    if ext == ".pdf":
        if not data.startswith(b"%PDF-"):
            raise BadRequestError(
                f"File '{filename}' does not have a valid PDF signature.",
                code="INVALID_FILE_SIGNATURE",
            )
        return

    if ext in {".jpg", ".jpeg"}:
        if not data.startswith(b"\xff\xd8\xff"):
            raise BadRequestError(
                f"File '{filename}' does not have a valid JPEG signature.",
                code="INVALID_FILE_SIGNATURE",
            )
        return

    if ext == ".png":
        if not data.startswith(b"\x89PNG\r\n\x1a\n"):
            raise BadRequestError(
                f"File '{filename}' does not have a valid PNG signature.",
                code="INVALID_FILE_SIGNATURE",
            )
        return

    if ext == ".tiff":
        if not (data.startswith(b"II*\x00") or data.startswith(b"MM\x00*")):
            raise BadRequestError(
                f"File '{filename}' does not have a valid TIFF signature.",
                code="INVALID_FILE_SIGNATURE",
            )
        return

    if ext == ".bmp":
        if not data.startswith(b"BM"):
            raise BadRequestError(
                f"File '{filename}' does not have a valid BMP signature.",
                code="INVALID_FILE_SIGNATURE",
            )
        return

    if ext == ".xls":
        if not data.startswith(_OLE2_HEADER):
            raise BadRequestError(
                f"File '{filename}' does not have a valid XLS (OLE2) signature.",
                code="INVALID_FILE_SIGNATURE",
            )
        return

    if ext in {".docx", ".xlsx"}:
        if not data.startswith(_ZIP_LOCAL_HEADER):
            raise BadRequestError(
                f"File '{filename}' does not have a valid OOXML archive signature.",
                code="INVALID_FILE_SIGNATURE",
            )
        try:
            with zipfile.ZipFile(io.BytesIO(data), "r") as zf:
                names = set(zf.namelist())
        except zipfile.BadZipFile as exc:
            raise BadRequestError(
                f"File '{filename}' is a corrupted {ext.upper()} archive.",
                code="CORRUPTED_FILE",
            ) from exc

        expected_prefix = "word/" if ext == ".docx" else "xl/"
        if "[Content_Types].xml" not in names and not any(n.startswith(expected_prefix) for n in names):
            raise BadRequestError(
                f"File '{filename}' is not a valid {ext.upper()} document structure.",
                code="INVALID_FILE_SIGNATURE",
            )
        return

    if ext == ".txt":
        if data.startswith((b"\xff\xfe", b"\xfe\xff")):
            try:
                data[:8192].decode("utf-16")
                return
            except UnicodeDecodeError as exc:
                raise BadRequestError(
                    f"File '{filename}' is not valid UTF-16 text.",
                    code="INVALID_FILE_SIGNATURE",
                ) from exc
        if b"\x00" in data[:8192]:
            raise BadRequestError(
                f"File '{filename}' appears to be binary rather than plain text.",
                code="INVALID_FILE_SIGNATURE",
            )
        try:
            data[:8192].decode("utf-8")
        except UnicodeDecodeError:
            try:
                data[:8192].decode("cp1252")
            except UnicodeDecodeError as exc:
                raise BadRequestError(
                    f"File '{filename}' is not valid readable text.",
                    code="INVALID_FILE_SIGNATURE",
                ) from exc

