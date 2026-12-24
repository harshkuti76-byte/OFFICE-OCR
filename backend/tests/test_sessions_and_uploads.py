"""Automated tests for session lifecycle, multi-file upload, security, and cleanup."""

from __future__ import annotations

from pathlib import Path

from fastapi.testclient import TestClient

from backend.app.config import Settings
from backend.tests.conftest import (
    make_synthetic_docx,
    make_synthetic_pdf,
    make_synthetic_png,
    make_synthetic_xlsx,
)


def _create_session(client: TestClient) -> tuple[str, str]:
    res = client.post("/api/sessions")
    assert res.status_code == 201
    body = res.json()
    assert len(body["extracted_fields"]) == 114
    assert body["extracted_fields"]["BRNAME'"] == "MAHUVA"
    assert body["status"] == "CREATED"
    return body["session_id"], body["access_token"]


def test_session_creation_and_multiple_file_upload(client: TestClient) -> None:
    sid, token = _create_session(client)
    headers = {"X-Session-Token": token}

    files = [
        ("files", ("pan_card.pdf", make_synthetic_pdf("PAN"), "application/pdf")),
        ("files", ("photo.jpg", b"\xff\xd8\xff\xe0\x00\x10JFIF", "image/jpeg")),
        ("files", ("scan.jpeg", b"\xff\xd8\xff\xe1\x00\x10Exif", "image/jpeg")),
        ("files", ("photo.png", make_synthetic_png(), "image/png")),
        ("files", ("scan.tiff", b"II*\x00\x08\x00\x00\x00", "image/tiff")),
        ("files", ("bitmap.bmp", b"BM\x36\x00\x00\x00", "image/bmp")),
        ("files", ("notes.txt", b"Firm Name: Demo Traders\n", "text/plain")),
        ("files", ("summary.docx", make_synthetic_docx(), "application/vnd.openxmlformats-officedocument.wordprocessingml.document")),
        ("files", ("legacy.xls", b"\xd0\xcf\x11\xe0\xa1\xb1\x1a\xe1legacy-xls", "application/vnd.ms-excel")),
        ("files", ("limits.xlsx", make_synthetic_xlsx(), "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")),
    ]
    res = client.post(f"/api/sessions/{sid}/documents", files=files, headers=headers)
    assert res.status_code == 200
    body = res.json()
    assert len(body["uploaded"]) == 10
    assert body["duplicates"] == []
    assert body["rejected"] == []
    assert body["total_documents"] == 10

    for doc in body["uploaded"]:
        assert doc["session_id"] == sid
        assert doc["status"] == "UPLOADED"
        assert doc["document_type"] is None
        assert doc["page_count"] is None
        assert doc["error"] is None

    listed = client.get(f"/api/sessions/{sid}/documents", headers=headers)
    assert listed.status_code == 200
    assert listed.json()["total_documents"] == 10


def test_unsupported_extension_and_signature_spoofing_rejected(client: TestClient) -> None:
    sid, token = _create_session(client)
    headers = {"X-Session-Token": token}

    bad_ext = client.post(
        f"/api/sessions/{sid}/documents",
        files=[("files", ("malware.exe", b"MZ\x90\x00", "application/octet-stream"))],
        headers=headers,
    )
    assert bad_ext.status_code == 400
    assert bad_ext.json()["error"]["code"] == "UNSUPPORTED_FILE_TYPE"

    spoofed_pdf = client.post(
        f"/api/sessions/{sid}/documents",
        files=[("files", ("fake.pdf", b"NOT_A_PDF_HEADER", "application/pdf"))],
        headers=headers,
    )
    assert spoofed_pdf.status_code == 400
    assert spoofed_pdf.json()["error"]["code"] == "INVALID_FILE_SIGNATURE"


def test_file_size_validation(client: TestClient, test_settings: Settings) -> None:
    sid, token = _create_session(client)
    headers = {"X-Session-Token": token}

    # Test fixture sets MAX_FILE_SIZE_MB=1; send > 1 MB PDF.
    oversized = b"%PDF-1.4\n" + (b"A" * (test_settings.max_file_size_bytes + 128))
    res = client.post(
        f"/api/sessions/{sid}/documents",
        files=[("files", ("huge.pdf", oversized, "application/pdf"))],
        headers=headers,
    )
    assert res.status_code == 413
    assert res.json()["error"]["code"] == "FILE_TOO_LARGE"


def test_duplicate_file_detection_and_file_removal(client: TestClient, test_settings: Settings) -> None:
    sid, token = _create_session(client)
    headers = {"X-Session-Token": token}
    pdf_bytes = make_synthetic_pdf("Duplicate Check")

    first = client.post(
        f"/api/sessions/{sid}/documents",
        files=[("files", ("doc1.pdf", pdf_bytes, "application/pdf"))],
        headers=headers,
    )
    assert first.status_code == 200
    assert len(first.json()["uploaded"]) == 1
    doc_id = first.json()["uploaded"][0]["document_id"]

    second = client.post(
        f"/api/sessions/{sid}/documents",
        files=[("files", ("doc1_copy.pdf", pdf_bytes, "application/pdf"))],
        headers=headers,
    )
    assert second.status_code == 200
    assert second.json()["uploaded"] == []
    assert len(second.json()["duplicates"]) == 1
    assert second.json()["total_documents"] == 1

    # Verify stored file exists on disk before removal, then disappears on DELETE.
    docs_dir = Path(test_settings.storage_dir) / sid / "documents"
    assert len(list(docs_dir.iterdir())) == 1

    deleted = client.delete(f"/api/sessions/{sid}/documents/{doc_id}", headers=headers)
    assert deleted.status_code == 200
    assert deleted.json()["deleted"] is True
    assert deleted.json()["total_documents"] == 0
    assert list(docs_dir.iterdir()) == []


def test_session_isolation_and_unauthorized_access(client: TestClient) -> None:
    sid_a, token_a = _create_session(client)
    sid_b, token_b = _create_session(client)

    pdf_bytes = make_synthetic_pdf("Shared Bytes Across Sessions")

    up_a = client.post(
        f"/api/sessions/{sid_a}/documents",
        files=[("files", ("../../evil_path.pdf", pdf_bytes, "application/pdf"))],
        headers={"X-Session-Token": token_a},
    )
    assert up_a.status_code == 200
    # Path traversal prefix stripped cleanly
    assert up_a.json()["uploaded"][0]["original_filename"] == "evil_path.pdf"

    # Session B must see zero documents from Session A and still be able to upload same bytes independently.
    docs_b = client.get(f"/api/sessions/{sid_b}/documents", headers={"X-Session-Token": token_b})
    assert docs_b.status_code == 200
    assert docs_b.json()["total_documents"] == 0

    up_b = client.post(
        f"/api/sessions/{sid_b}/documents",
        files=[("files", ("same.pdf", pdf_bytes, "application/pdf"))],
        headers={"X-Session-Token": token_b},
    )
    assert up_b.status_code == 200
    assert len(up_b.json()["uploaded"]) == 1

    # Missing token -> 401; cross-session token -> 403
    assert client.get(f"/api/sessions/{sid_a}").status_code == 401
    assert client.get(f"/api/sessions/{sid_a}", headers={"X-Session-Token": token_b}).status_code == 403
    assert (
        client.delete(
            f"/api/sessions/{sid_a}",
            headers={"X-Session-Token": token_b},
        ).status_code
        == 403
    )


def test_session_deletion_and_temporary_file_cleanup(client: TestClient, test_settings: Settings) -> None:
    sid, token = _create_session(client)
    headers = {"X-Session-Token": token}

    client.post(
        f"/api/sessions/{sid}/documents",
        files=[("files", ("cleanup.pdf", make_synthetic_pdf("Cleanup"), "application/pdf"))],
        headers=headers,
    )
    session_dir = Path(test_settings.storage_dir) / sid
    assert session_dir.exists()

    del_res = client.delete(f"/api/sessions/{sid}", headers=headers)
    assert del_res.status_code == 200
    assert del_res.json()["deleted"] is True
    assert del_res.json()["cleaned_storage"] is True
    assert not session_dir.exists()

    # Subsequent access must fail with 404 SESSION_NOT_FOUND
    after = client.get(f"/api/sessions/{sid}", headers=headers)
    assert after.status_code == 404
    assert after.json()["error"]["code"] == "SESSION_NOT_FOUND"

