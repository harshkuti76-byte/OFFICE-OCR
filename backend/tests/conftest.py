"""Shared pytest fixtures creating isolated test apps and synthetic documents."""

from __future__ import annotations

import io
import shutil
import zipfile
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from backend.app.config import PROJECT_ROOT, Settings
from backend.app.main import create_app


@pytest.fixture()
def real_template_dir(tmp_path: Path) -> Path:
    """Copy the unmodified master template into an isolated test template dir."""
    src = PROJECT_ROOT / "templates" / "DATA- BLANK SHEET WITH FULL FORM.xlsx"
    assert src.exists(), f"Expected real master workbook at {src}"
    tpl_dir = tmp_path / "templates"
    tpl_dir.mkdir(parents=True, exist_ok=True)
    shutil.copy2(src, tpl_dir / src.name)
    return tpl_dir


@pytest.fixture()
def test_settings(tmp_path: Path, real_template_dir: Path) -> Settings:
    return Settings(
        APP_NAME="Office-OCR-Test",
        MAX_FILE_SIZE_MB=1,
        MAX_FILES_PER_SESSION=10,
        STORAGE_DIR=str(tmp_path / "temporary_storage"),
        TEMPLATE_DIR=str(real_template_dir),
        EXPORT_DIR=str(tmp_path / "exports"),
        OCR_ENABLED=False,
        LOCAL_AI_ENABLED=False,
    )


@pytest.fixture()
def client(test_settings: Settings) -> TestClient:
    app = create_app(test_settings)
    with TestClient(app) as tc:
        yield tc


def make_synthetic_pdf(text: str = "Synthetic Test PDF") -> bytes:
    return f"%PDF-1.4\n1 0 obj << /Type /Catalog >> endobj\n% {text}\n%%EOF\n".encode("ascii")


def make_synthetic_png() -> bytes:
    # Minimal valid PNG header + IHDR + IEND bytes for signature validation.
    return b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR\x00\x00\x00\x01\x00\x00\x00\x01\x08\x02\x00\x00\x00\x90wS\xde"


def make_synthetic_docx() -> bytes:
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as zf:
        zf.writestr("[Content_Types].xml", "<Types></Types>")
        zf.writestr("word/document.xml", "<w:document>Synthetic</w:document>")
    return buf.getvalue()


def make_synthetic_xlsx() -> bytes:
    from openpyxl import Workbook

    wb = Workbook()
    ws = wb.active
    ws.cell(1, 1, "Sample")
    buf = io.BytesIO()
    wb.save(buf)
    return buf.getvalue()

