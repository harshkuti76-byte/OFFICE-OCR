import hashlib
import io

from fastapi.testclient import TestClient
from PIL import Image, ImageDraw

from app.api import internal_routes
from app.main import app


def _make_sample_pdf_bytes() -> bytes:
    img = Image.new("RGB", (800, 500), "white")
    draw = ImageDraw.Draw(img)
    draw.rectangle([40, 40, 760, 460], outline="black", width=2)
    buf = io.BytesIO()
    img.save(buf, format="PDF")
    return buf.getvalue()


def test_render_page_returns_png_dimensions_and_uses_cache():
    client = TestClient(app)
    pdf_bytes = _make_sample_pdf_bytes()

    resp1 = client.post(
        "/internal/render-page",
        files={"file": ("SYNTH_CERT.pdf", pdf_bytes, "application/pdf")},
        data={"page_number": "1", "scale": "1.5"},
    )
    assert resp1.status_code == 200
    assert resp1.headers["content-type"] == "image/png"
    assert resp1.content.startswith(b"\x89PNG")
    assert int(resp1.headers["x-page-width"]) > 0
    assert int(resp1.headers["x-page-height"]) > 0

    # Cache hit on identical request
    cache_key = f"{hashlib.sha256(pdf_bytes).hexdigest()}:1:1.50"
    assert cache_key in internal_routes._PAGE_RENDER_CACHE
    resp2 = client.post(
        "/internal/render-page",
        files={"file": ("SYNTH_CERT.pdf", pdf_bytes, "application/pdf")},
        data={"page_number": "1", "scale": "1.5"},
    )
    assert resp2.status_code == 200
    assert resp2.content == resp1.content

    # Out-of-range page request fails cleanly
    bad_page = client.post(
        "/internal/render-page",
        files={"file": ("SYNTH_CERT.pdf", pdf_bytes, "application/pdf")},
        data={"page_number": "99", "scale": "1.5"},
    )
    assert bad_page.status_code == 400


def test_reextract_field_extracts_text_and_reuses_cache():
    client = TestClient(app)
    txt_content = (
        b"Firm Name: SYNTHETIC PRECISION WORKS\n"
        b"GSTIN: 24ABCDE1234F1Z5\n"
        b"Mobile: 9876543210\n"
    )
    resp = client.post(
        "/internal/reextract-field",
        files={"file": ("FIRM_NOTES.txt", txt_content, "text/plain")},
        data={"field_code": "FNAME'", "page_number": "1"},
    )
    assert resp.status_code == 200
    body = resp.json()
    assert body["fieldCode"] == "FNAME'"
    assert body["pageNumber"] == 1
    assert isinstance(body["candidates"], list)
    assert any("SYNTHETIC PRECISION WORKS" in c["value"].upper() for c in body["candidates"])

    # Verify cache reuse path when _OCR_CACHE holds the document hash
    doc_hash = hashlib.sha256(txt_content).hexdigest()
    from app.schemas.internal import InternalDocumentResult, SemanticCandidate

    cached_cand = SemanticCandidate(
        semanticField="FIRM_NAME",
        entityType="FIRM",
        value="SYNTHETIC PRECISION WORKS",
        rawValue="SYNTHETIC PRECISION WORKS",
        pageNumber=1,
        evidence="Cached Firm Name",
        extractionMethod="EXACT_LABEL",
        ocrConfidence=0.95,
    )
    internal_routes._OCR_CACHE[f"{doc_hash}:eng"] = InternalDocumentResult(
        documentId="cached-doc",
        filename="FIRM_NOTES.txt",
        documentType="SUPPORTING_DOCUMENT",
        totalPages=1,
        processedPages=1,
        failedPages=0,
        textChars=len(txt_content),
        ocrEngine="direct_text",
        processingDurationMs=1.0,
        candidates=[cached_cand],
    )
    try:
        cached_resp = client.post(
            "/internal/reextract-field",
            files={"file": ("FIRM_NOTES.txt", txt_content, "text/plain")},
            data={"field_code": "FNAME'", "page_number": "1"},
        )
        assert cached_resp.status_code == 200
        cached_body = cached_resp.json()
        assert cached_body["reusedCache"] is True
        assert cached_body["candidates"][0]["value"] == "SYNTHETIC PRECISION WORKS"
    finally:
        internal_routes._OCR_CACHE.pop(f"{doc_hash}:eng", None)


def test_reextract_field_with_bbox_on_pdf():
    client = TestClient(app)
    pdf_bytes = _make_sample_pdf_bytes()
    resp = client.post(
        "/internal/reextract-field",
        files={"file": ("PAN_SAMPLE.pdf", pdf_bytes, "application/pdf")},
        data={"field_code": "PROPDOB'", "page_number": "1", "bbox": "50,50,400,250"},
    )
    assert resp.status_code == 200
    body = resp.json()
    assert body["fieldCode"] == "PROPDOB'"
    assert body["reusedCache"] is False
    assert isinstance(body["durationMs"], (int, float))

