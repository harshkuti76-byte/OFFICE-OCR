"""Comprehensive Phase 3 automated tests for extraction, normalization, entity resolution, and 114-field mapping."""

from __future__ import annotations

import io
from decimal import Decimal
from urllib.parse import quote

from fastapi.testclient import TestClient

from backend.app.normalization.amount_normalizer import normalize_amount
from backend.app.normalization.date_normalizer import normalize_date
from backend.app.validation.identity_validator import validate_aadhaar, validate_gstin, validate_pan


def _make_docx_with_table() -> bytes:
    from docx import Document

    doc = Document()
    doc.add_paragraph("Office Verification Note")
    table = doc.add_table(rows=2, cols=2)
    table.cell(0, 0).text = "FIRM MOBILE NUMBER"
    table.cell(0, 1).text = "9876543210"
    table.cell(1, 0).text = "FIRM EMAIL ID"
    table.cell(1, 1).text = "info@abccotton.in"
    buf = io.BytesIO()
    doc.save(buf)
    return buf.getvalue()


def _make_xlsx_with_cells() -> bytes:
    from openpyxl import Workbook

    wb = Workbook()
    ws = wb.active
    ws.title = "Limits"
    ws.cell(1, 1, "INSPECTING OFFICER")
    ws.cell(1, 2, "S. K. Verma")
    ws.cell(2, 1, "INSPDATE'")
    ws.cell(2, 2, "18/08/2025")
    buf = io.BytesIO()
    wb.save(buf)
    return buf.getvalue()


def _new_session(client: TestClient) -> tuple[str, dict[str, str]]:
    res = client.post("/api/sessions")
    assert res.status_code == 201
    body = res.json()
    return body["session_id"], {"X-Session-Token": body["access_token"]}


def test_normalizers_and_validators() -> None:
    # Decimal financial normalization
    assert normalize_amount("11,800.50") == ("11800.5", "INR", None)
    assert normalize_amount("1,25,000") == ("125000", "INR", None)
    assert normalize_amount("25 lakh") == ("2500000", "LAKH", None)
    assert normalize_amount("1 crore") == ("10000000", "CRORE", None)
    assert normalize_amount("10.50%") == ("10.50%", "PERCENT", None)
    assert Decimal(normalize_amount("25 lakh")[0]) == Decimal("2500000")

    # Ambiguous vs unambiguous dates
    assert normalize_date("18/08/2025") == ("2025-08-18", False, None)
    norm_amb, is_amb, warn = normalize_date("05/06/2025")
    assert is_amb is True and warn is not None and norm_amb == "05/06/2025"

    # Valid GSTIN (24AAACC1206D1ZM -> let's compute or test format + checksum)
    assert validate_pan("ABCDE1234F")[0] is True
    assert validate_pan("BADPAN")[0] is False
    assert validate_aadhaar("XXXX12345678")[0] is False
    assert validate_gstin("24ABCDE1234F1Z0")[0] is False  # invalid checksum


def test_gst_udyam_lightbill_cibil_crif_sanction_and_114_mapping(client: TestClient) -> None:
    sid, headers = _new_session(client)

    gst_txt = (
        "Form GST REG-06\n"
        "Goods and Services Tax Registration Certificate\n"
        "GSTIN: 27AAPFU0939F1ZV\n"
        "Legal Name: ABC COTTON PRIVATE LIMITED\n"
        "Trade Name: ABC INDUSTRIES\n"
        "Date of Registration: 15/07/2021\n"
        "Principal Place of Business: Plot 12, GIDC Estate, Mahuva\n"
        "Nature of Business Activity: Cotton Ginning and Pressing\n"
    ).encode("utf-8")

    udyam_txt = (
        "UDYAM REGISTRATION CERTIFICATE\n"
        "Udyam Registration Number: UDYAM-GJ-04-0012345\n"
        "Name of Enterprise: ABC INDUSTRIES\n"
        "Date of Commencement: 01/04/2020\n"
        "Date of Udyam Registration: 20/09/2021\n"
        "Official Address: Survey 45, Station Road, Mahuva\n"
        "Location of Plant / Unit: Plot 88, Industrial Area, Mahuva\n"
    ).encode("utf-8")

    lightbill_txt = (
        "PGVCL Electricity Bill\n"
        "Bill Number: BL-998877\n"
        "Consumer Number: 80012345678\n"
        "Consumer Name: ABC INDUSTRIES\n"
        "Factory Address: Plot 88, Industrial Area, Mahuva\n"
    ).encode("utf-8")

    sanction_txt = (
        "SANCTION LETTER\n"
        "Borrower Name: ABC INDUSTRIES\n"
        "Sanction Date: 25/10/2025\n"
        "Existing Cash Credit Limit: 25 lakh\n"
        "Proposed Cash Credit Limit: 50 lakh\n"
        "Existing Term Loan Limit: 10 lakh\n"
        "Proposed Term Loan Limit: 1 crore\n"
        "Rate of Interest: 10.50%\n"
    ).encode("utf-8")

    cibil_txt = (
        "TransUnion CIBIL Commercial Report\n"
        "Report Subject: ABC INDUSTRIES\n"
        "Report Date: 19/10/2025\n"
        "CIBIL Rank: CMR-4\n"
    ).encode("utf-8")

    crif_txt = (
        "CRIF High Mark Commercial Report\n"
        "Report Subject: ABC INDUSTRIES\n"
        "Report Date: 21/10/2025\n"
        "CRIF Score: 745\n"
    ).encode("utf-8")

    files = [
        ("files", ("gst_cert.txt", gst_txt, "text/plain")),
        ("files", ("udyam_cert.txt", udyam_txt, "text/plain")),
        ("files", ("lightbill.txt", lightbill_txt, "text/plain")),
        ("files", ("sanction.txt", sanction_txt, "text/plain")),
        ("files", ("cibil_comm.txt", cibil_txt, "text/plain")),
        ("files", ("crif_comm.txt", crif_txt, "text/plain")),
        ("files", ("office_table.docx", _make_docx_with_table(), "application/vnd.openxmlformats-officedocument.wordprocessingml.document")),
        ("files", ("inspection.xlsx", _make_xlsx_with_cells(), "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")),
    ]
    up = client.post(f"/api/sessions/{sid}/documents", files=files, headers=headers)
    assert up.status_code == 200
    assert up.json()["total_documents"] == 8

    # Phase 2 OCR/parse + classify
    proc = client.post(f"/api/sessions/{sid}/process", headers=headers)
    assert proc.status_code == 200
    assert proc.json()["processed_documents"] == 8

    # Phase 3 extraction (reuses cached OCR)
    ext = client.post(f"/api/sessions/{sid}/extract-fields", headers=headers)
    assert ext.status_code == 200
    data = ext.json()
    assert data["total_fields"] == 114
    assert data["reused_cached_ocr"] is True
    assert [f["row_number"] for f in data["fields"]] == list(range(1, 115))

    by_code = {f["field_code"]: f for f in data["fields"]}

    # Defaults preserved separately
    assert by_code["BRNAME'"]["status"] == "DEFAULT"
    assert by_code["BRNAME'"]["selected_value"] == "MAHUVA"

    # GST + embedded PAN
    assert by_code["FGST'"]["selected_value"] == "27AAPFU0939F1ZV"
    assert by_code["FPAN'"]["selected_value"] == "AAPFU0939F"
    assert by_code["FGSTDATE'"]["normalized_value"] == "2021-07-15"

    # Udyam (Registration Date, NOT Commencement Date)
    assert by_code["FUDYAM'"]["selected_value"] == "UDYAM-GJ-04-0012345"
    assert by_code["FUDYAMDATE'"]["normalized_value"] == "2021-09-20"

    # Electricity bill Consumer Number (NOT Bill Number BL-998877)
    assert by_code["LIGHTBILL'"]["selected_value"] == "80012345678"

    # Financial limits & Decimal normalization
    assert by_code["C.C.EXIS'"]["normalized_value"] == "2500000"
    assert by_code["C.C.PROP'"]["normalized_value"] == "5000000"
    assert by_code["T.L.EXIS'"]["normalized_value"] == "1000000"
    assert by_code["T.L.PROP'"]["normalized_value"] == "10000000"
    assert by_code["ROI'"]["normalized_value"] == "10.50%"
    assert by_code["SANCDATE'"]["normalized_value"] == "2025-10-25"

    # CIBIL vs CRIF separation
    assert by_code["FCCIBIL'"]["normalized_value"] == "CMR-4"
    assert by_code["FCRIF'"]["normalized_value"] == "745"

    # Word table + Excel cell extraction with cell reference
    assert by_code["FMOBNO'"]["selected_value"] == "9876543210"
    assert by_code["FEMAILID'"]["selected_value"] == "info@abccotton.in"
    assert by_code["INSPOFFICER'"]["selected_value"] == "S. K. Verma"
    assert by_code["INSPOFFICER'"]["cell_reference"] == "B1"
    assert by_code["INSPDATE'"]["normalized_value"] == "2025-08-18"

    # Multiple candidates preserved for FRADD' (GST Principal Place vs Udyam Official Address)
    assert by_code["FRADD'"]["status"] == "MULTIPLE_CANDIDATES"
    assert by_code["FRADD'"]["selected_value"] is None
    assert by_code["FRADD'"]["candidate_count"] == 2

    # Summary pending & manual required & missing remain empty
    assert by_code["FBACKGROUND'"]["status"] == "SUMMARY_PENDING"
    assert by_code["BOBRAT'"]["status"] == "MANUAL_REQUIRED"
    assert by_code["G3CRIF'"]["status"] == "MISSING"
    assert by_code["G3CRIF'"]["selected_value"] is None

    # Test GET endpoints including URL-encoded fieldCode
    encoded_code = quote("FRADD'", safe="")
    cands_res = client.get(
        f"/api/sessions/{sid}/fields/{encoded_code}/candidates",
        headers=headers,
    )
    assert cands_res.status_code == 200
    assert cands_res.json()["candidate_count"] == 2

    summary_res = client.get(f"/api/sessions/{sid}/extraction-summary", headers=headers)
    assert summary_res.status_code == 200
    assert summary_res.json()["total_fields"] == 114
    assert summary_res.json()["document_count"] == 8


def test_entity_separation_similar_names_and_unresolved_role(client: TestClient) -> None:
    sid, headers = _new_session(client)

    # Proprietor PAN card with explicit Proprietor role
    prop_pan = (
        "INCOME TAX DEPARTMENT\n"
        "Permanent Account Number\n"
        "Role: Proprietor\n"
        "Name: Ramesh Patel\n"
        "Father's Name: Mohanbhai Patel\n"
        "DOB: 14/08/1980\n"
        "ABCDE1234F\n"
    ).encode("utf-8")

    # Guarantor 1 PAN card with similar name but different PAN & explicit Guarantor 1 role
    g1_pan = (
        "INCOME TAX DEPARTMENT\n"
        "Permanent Account Number\n"
        "Guarantor 1\n"
        "Name: Ramesh Patel\n"
        "DOB: 22/09/1975\n"
        "PQRST5678L\n"
    ).encode("utf-8")

    # Unlabeled Aadhaar with masked digits and birth-year-only (must stay ENTITY_UNRESOLVED, not inferred!)
    ambiguous_aadhaar = (
        "Unique Identification Authority of India\n"
        "Name: Sureshbhai Shah\n"
        "Year of Birth: 1982\n"
        "XXXX XXXX 4321\n"
    ).encode("utf-8")

    files = [
        ("files", ("pan_prop.txt", prop_pan, "text/plain")),
        ("files", ("pan_g1.txt", g1_pan, "text/plain")),
        ("files", ("aadhaar_unknown.txt", ambiguous_aadhaar, "text/plain")),
    ]
    up = client.post(f"/api/sessions/{sid}/documents", files=files, headers=headers)
    assert up.status_code == 200

    ext = client.post(f"/api/sessions/{sid}/extract-fields", headers=headers)
    assert ext.status_code == 200
    data = ext.json()

    entities = data["entities"]
    roles = [e["role"] for e in entities]
    assert "PROPRIETOR" in roles
    assert "GUARANTOR_1" in roles
    assert "ENTITY_UNRESOLVED" in roles
    # Similar-named Proprietor and Guarantor 1 must remain separate entities
    assert len([e for e in entities if e["display_name"] == "Ramesh Patel"]) == 2

    by_code = {f["field_code"]: f for f in data["fields"]}
    assert by_code["PROPPAN'"]["selected_value"] == "ABCDE1234F"
    assert by_code["G1PAN'"]["selected_value"] == "PQRST5678L"
    # Masked Aadhaar must NOT be reconstructed or marked VALID
    assert by_code["PROPADHAR'"]["status"] in {"ENTITY_UNRESOLVED", "INVALID"}
    # Birth-year-only must NOT invent a DOB
    assert by_code["PROPDOB'"]["normalized_value"] == "1980-08-14"


def test_cross_session_extraction_isolation(client: TestClient) -> None:
    sid_a, headers_a = _new_session(client)
    sid_b, headers_b = _new_session(client)

    client.post(
        f"/api/sessions/{sid_a}/documents",
        files=[("files", ("note.txt", b"FNAME': Alpha Traders\n", "text/plain"))],
        headers=headers_a,
    )
    client.post(f"/api/sessions/{sid_a}/extract-fields", headers=headers_a)

    # Session B cannot read Session A's fields with Session B's token
    assert client.get(f"/api/sessions/{sid_a}/fields", headers=headers_b).status_code == 403
    assert client.get(f"/api/sessions/{sid_a}/entities", headers=headers_b).status_code == 403
    # Session B has not extracted anything yet
    assert client.get(f"/api/sessions/{sid_b}/fields", headers=headers_b).status_code == 400


def test_mandatory_end_to_end_txt_extraction_and_diagnostics(client: TestClient) -> None:
    sid, headers = _new_session(client)

    txt = (
        "Firm Name: ABC Industries\n"
        "Firm Mobile Number: 9876543210\n"
        "Firm Email ID: test@example.com\n"
        "Firm Registered Address: Plot 25, GIDC, Mahuva, Gujarat\n"
        "Firm Factory Address: Plot 30, Industrial Area, Mahuva\n"
        "Firm Activity: Cotton Processing\n"
        "Proprietor Name: Test Kumar\n"
        "Proprietor Qualification: Bachelor of Commerce\n"
        "Proprietor Experience: 10 Years\n"
    ).encode("utf-8")

    up = client.post(
        f"/api/sessions/{sid}/documents",
        files=[("files", ("company_info.txt", txt, "text/plain"))],
        headers=headers,
    )
    assert up.status_code == 200

    proc = client.post(f"/api/sessions/{sid}/process", headers=headers)
    assert proc.status_code == 200
    assert proc.json()["documents"][0]["document_type"] == "NOTEPAD"

    res_get = client.get(f"/api/sessions/{sid}/results", headers=headers)
    assert res_get.status_code == 200
    assert res_get.json()["processed_documents"] == 1

    ext = client.post(f"/api/sessions/{sid}/extract-fields", headers=headers)
    assert ext.status_code == 200
    body = ext.json()

    by_code = {f["field_code"]: f for f in body["fields"]}
    expected = {
        "FNAME'": "ABC Industries",
        "FMOBNO'": "9876543210",
        "FEMAILID'": "test@example.com",
        "FRADD'": "Plot 25, GIDC, Mahuva, Gujarat",
        "FFADD'": "Plot 30, Industrial Area, Mahuva",
        "FACTIVITY'": "Cotton Processing",
        "PROPNAME'": "Test Kumar",
        "PROPQUALIFICATION'": "Bachelor of Commerce",
        "PROPEXPERIENCE'": "10 Years",
    }
    for code, expected_val in expected.items():
        assert by_code[code]["selected_value"] == expected_val
        assert by_code[code]["candidate_count"] >= 1
        assert by_code[code]["source_document_name"] == "company_info.txt"
        assert by_code[code]["candidates"][0]["supporting_text"] != ""

    diag = body["diagnostics"]
    assert diag["uploaded_documents"] == 1
    assert diag["processed_documents"] == 1
    assert diag["failed_documents"] == 0
    assert diag["extracted_text_chars"] > 300
    assert diag["extractors_executed"] == ["notepad_extractor"]
    assert diag["fields_populated_from_documents"] == 9
    assert diag["default_fields"] == 5
    assert diag["raw_candidates_generated"] >= 9

