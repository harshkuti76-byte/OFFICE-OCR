"""Phase 4 unit & integration tests for document classification, extraction utilities, and 13 extractors."""

from __future__ import annotations

from decimal import Decimal
from fastapi.testclient import TestClient

from app.classification import document_types as dt
from app.classification.document_classifier import classify_page
from app.extraction.layout_matcher import OcrTokenBox, find_value_near_label
from app.extraction.regex_patterns import mask_pii, parse_indian_decimal
from app.extractors.extractor import extract_page_bundle
from app.main import app

client = TestClient(app)


def test_classification_all_supported_types():
    assert classify_page("FORM GST REG-06\nGoods and Services Tax\n24ABCDE1234F1Z5").documentType == dt.GST_CERTIFICATE
    assert classify_page("Udyam Registration Certificate\nUDYAM-GJ-05-0012345\nMinistry of Micro, Small and Medium Enterprises").documentType == dt.UDYAM_CERTIFICATE
    assert classify_page("INCOME TAX DEPARTMENT\nPermanent Account Number\nABCDE1234F").documentType == dt.PAN_CARD
    assert classify_page("Unique Identification Authority of India\nAadhaar\n1234 5678 9012").documentType == dt.AADHAAR_CARD
    assert classify_page("TransUnion CIBIL\nCommercial Credit Information Report\nCMR-4").documentType == dt.COMMERCIAL_CIBIL
    assert classify_page("Consumer Credit Information Report\nCIBIL Score: 762").documentType == dt.PERSONAL_CIBIL
    assert classify_page("CRIF High Mark\nPERFORM Commercial\nCRIF Score: 710").documentType == dt.COMMERCIAL_CRIF
    assert classify_page("CRIF High Mark\nPERFORM Consumer Credit Report\nCRIF Score: 745").documentType == dt.PERSONAL_CRIF
    assert classify_page("Independent Auditor's Report\nForm No. 3CB\nBalance Sheet").documentType == dt.AUDIT_REPORT
    assert classify_page("Indian Income Tax Return\nITR-3\nAssessment Year: 2025-26").documentType == dt.INCOME_TAX_RETURN
    assert classify_page("Sales Register\nFY: 2024-25\nTotal Sales: 1,25,000").documentType == dt.SALES_REGISTER
    assert classify_page("Purchase Register\nFY: 2024-25\nTotal Purchases: 90,000").documentType == dt.PURCHASE_REGISTER
    assert classify_page("Random unformatted memo without headings").documentType == dt.UNKNOWN


def test_combined_pan_and_aadhaar_page():
    text = (
        "INCOME TAX DEPARTMENT\nPermanent Account Number\nName: TEST PATEL\nABCDE1234F\nDOB: 15/08/1980\n"
        "Unique Identification Authority of India\nAadhaar\nXXXX XXXX 4321\nAddress: Mahuva, Gujarat\n"
    )
    cls = classify_page(text, 1)
    assert dt.PAN_CARD in cls.detectedTypes
    assert dt.AADHAAR_CARD in cls.detectedTypes
    bundle = extract_page_bundle(cls.documentType, text, 1, detected_types=cls.detectedTypes)
    sems = {c.semanticField: c for c in bundle.candidates}
    assert sems["PROP_PAN"].value == "ABCDE1234F"
    assert sems["PROP_AADHAAR"].value == "XXXX XXXX 4321"
    assert sems["PROP_AADHAAR"].validationStatus == "INVALID"


def test_udyam_and_gst_multiline_and_date_rules():
    udyam = (
        "Udyam Registration Certificate\n"
        "Udyam Registration Number: UDYAM-GJ-05-0024729\n"
        "Name of Enterprise: SYNTHETIC MILLS\n"
        "Official Address of Enterprise: Plot 12, Phase II\n"
        "GIDC Mahuva, Bhavnagar\n"
        "Location of Plant / Unit: Survey 88, Industrial Area, Mahuva\n"
        "Date of Commencement of Production/Business: 01/04/2018\n"
        "Date of Incorporation / Registration: 15/03/2018\n"
        "Date of Udyam Registration: 12/09/2020\n"
        "Major Activity: Manufacturing\n"
        "Mobile: 9876543210\nEmail: info@example.com\n"
    )
    ub = extract_page_bundle(dt.UDYAM_CERTIFICATE, udyam, 1, filename="udyam.pdf")
    umap = {c.semanticField: c.value for c in ub.candidates}
    assert umap["FIRM_UDYAM"] == "UDYAM-GJ-05-0024729"
    assert umap["FIRM_UDYAM_DATE"] == "12/09/2020"
    assert "Plot 12, Phase II, GIDC Mahuva" in umap["FIRM_REG_ADDRESS"]
    assert "Survey 88" in umap["FIRM_FACTORY_ADDRESS"]
    assert ub.background_facts[0].commencementDate == "01/04/2018"

    gst = (
        "FORM GST REG-06\nGSTIN: 24ABCDE1234F1Z5\n"
        "Legal Name of Business: TEST LEGAL NAME\n"
        "Trade Name, if any: TEST TRADE MILLS\n"
        "Date of Validity | From | 01/07/2017 | To | NA\n"
        "Date of issue of Certificate: 05/07/2017\n"
        "Principal Place of Business: Plot 12, GIDC Mahuva\n"
        "Nature of Business Activity: Wholesale Business\n"
    )
    gb = extract_page_bundle(dt.GST_CERTIFICATE, gst, 1, filename="gst.pdf")
    gmap = {c.semanticField: c.value for c in gb.candidates}
    assert gmap["FIRM_GSTIN"] == "24ABCDE1234F1Z5"
    assert gmap["FIRM_PAN"] == "ABCDE1234F"
    assert gmap["FIRM_NAME"] == "TEST TRADE MILLS"
    assert gmap["FIRM_GST_DATE"] == "01/07/2017"
    assert gb.background_facts[0].legalName == "TEST LEGAL NAME"


def test_aadhaar_yob_not_fabricated_and_unicode_preserved():
    text = (
        "Unique Identification Authority of India\n"
        "નામ: કલ્પેશ પટેલ\n"
        "Year of Birth: 1984\n"
        "સરનામું: મહુવા, ભાવનગર\n"
        "Aadhaar: XXXX XXXX 9988\n"
    )
    bundle = extract_page_bundle(dt.AADHAAR_CARD, text, 1)
    sems = {c.semanticField: c for c in bundle.candidates}
    assert "PROP_DOB" not in sems
    assert sems["PROP_NAME"].value == "કલ્પેશ પટેલ"
    assert "મહુવા" in sems["PROP_ADDRESS"].value
    assert any("Year of Birth" in w for w in bundle.warnings)


def test_credit_reports_cibil_crif_and_html():
    comm_cibil = "TransUnion CIBIL Commercial Credit Information Report\nBorrower Name: TEST FIRM\nCIBIL Rank: CMR-3\nReport Date: 10-01-2025\nActive Accounts: 4\nTotal Outstanding: 45,00,000\n"
    cb = extract_page_bundle(dt.COMMERCIAL_CIBIL, comm_cibil, 1)
    cmap = {c.semanticField: c.value for c in cb.candidates}
    assert cmap["COMM_CIBIL_RANK"] == "CMR-3"
    assert "PERS_CIBIL_SCORE" not in cmap
    assert cb.credit_facts[0].bureau == "CIBIL" and cb.credit_facts[0].reportScope == "COMMERCIAL"

    comm_crif = "CRIF High Mark PERFORM Commercial\nCRIF Score: 712\nDate of Issue: 11/01/2025\nCurrent Overdue: 0\n"
    crb = extract_page_bundle(dt.COMMERCIAL_CRIF, comm_crif, 1)
    assert {c.semanticField: c.value for c in crb.candidates}["COMM_CRIF_SCORE"] == "712"

    html_cibil = (
        "<html><head><script>alert(1)</script><style>body{}</style></head><body>"
        "<h2>Consumer Credit Information Report</h2>"
        "<table><tr><th>Consumer Name</th><td>TEST PROPRIETOR</td></tr>"
        "<tr><th>CIBIL Score</th><td>768</td></tr>"
        "<tr><th>Report Date</th><td>12/01/2025</td></tr>"
        "<tr><th>Active Accounts</th><td>3</td></tr></table></body></html>"
    )
    res = client.post("/internal/jobs", files=[("files", ("cibil.html", html_cibil.encode("utf-8"), "text/html"))])
    assert res.status_code == 202
    jid = res.json()["jobId"]
    import time
    for _ in range(30):
        st = client.get(f"/internal/jobs/{jid}").json()
        if st["status"] == "COMPLETED":
            break
        time.sleep(0.1)
    doc = client.get(f"/internal/jobs/{jid}/result").json()["documents"][0]
    assert doc["documentType"] == dt.PERSONAL_CIBIL
    assert any(c["semanticField"] == "PERS_CIBIL_SCORE" and c["value"] == "768" for c in doc["candidates"])
    assert len(doc["creditReportFacts"]) == 1 and doc["creditReportFacts"][0]["reportScope"] == "PERSONAL"


def test_audit_itr_sales_purchase_and_decimal_helpers():
    assert parse_indian_decimal("11,800.50") == Decimal("11800.5")
    assert parse_indian_decimal("1,25,000") == Decimal("125000")
    assert parse_indian_decimal("25 lakh") == Decimal("2500000")

    audit_txt = (
        "Independent Auditor's Report\n"
        "Auditor PAN: ZZZZZ9999Z\n"
        "Name of Assessee: TEST COLD STORAGE\n"
        "Assessee PAN: ABCDE1234F\n"
        "Financial Year: 2024-25\n"
        "Total Turnover: 1,25,00,000.50\n"
    )
    ab = extract_page_bundle(dt.AUDIT_REPORT, audit_txt, 1, filename="audit.pdf")
    amap = {c.semanticField: c.value for c in ab.candidates}
    assert amap["FIRM_PAN"] == "ABCDE1234F"  # Auditor PAN ignored
    assert ab.background_facts[0].financialYear == "2024-25"
    assert ab.background_facts[0].turnoverAmount == "12500000.5"

    itr_txt = "Indian Income Tax Return\nITR-3\nName of Assessee: TEST OWNER\nAssessment Year: 2025-26\nFinancial Year: 2024-25\n"
    ib = extract_page_bundle(dt.INCOME_TAX_RETURN, itr_txt, 1, filename="itr.pdf")
    assert ib.background_facts[0].assessmentYear == "2025-26"
    assert ib.background_facts[0].financialYear == "2024-25"

    sales_txt = "Sales Register\nFirm Name: TEST COLD STORAGE\nFY: 2024-25\nTotal Sales: 11,800.50\n"
    sb = extract_page_bundle(dt.SALES_REGISTER, sales_txt, 1, filename="sales.pdf")
    assert sb.background_facts[0].salesTotal == "11800.5"

    # Qualification must NOT be inferred without explicit qualification label
    generic_no_qual = "Proprietor Name: TEST OWNER\nBusiness Activity: Cold Storage\n"
    gb = extract_page_bundle(dt.SUPPORTING_DOCUMENT, generic_no_qual, 1)
    assert all(c.semanticField != "PROP_QUALIFICATION" for c in gb.candidates)

    # Bounding-box proximity & PII masking
    tokens = [
        OcrTokenBox("UDYAM No", [10, 10, 90, 30], 0.99),
        OcrTokenBox("UDYAM-GJ-05-0024729", [110, 10, 310, 30], 0.98),
    ]
    near = find_value_near_label(tokens, ("udyam",))
    assert near is not None and near[0] == "UDYAM-GJ-05-0024729"
    assert "******" in mask_pii("PAN ABCDE1234F")


def test_docx_xml_fallback_on_broken_relationship(tmp_path):
    import io
    import zipfile

    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as zf:
        zf.writestr("[Content_Types].xml", '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/></Types>')
        zf.writestr("_rels/.rels", '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>')
        zf.writestr("word/_rels/document.xml.rels", '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="NULL"/></Relationships>')
        zf.writestr("word/document.xml", '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>Firm Name: FALLBACK DOCX TEST</w:t></w:r></w:p></w:body></w:document>')
    res = client.post("/internal/jobs", files=[("files", ("broken.docx", buf.getvalue(), "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))])
    assert res.status_code == 202
    jid = res.json()["jobId"]
    import time
    for _ in range(30):
        st = client.get(f"/internal/jobs/{jid}").json()
        if st["status"] == "COMPLETED":
            break
        time.sleep(0.1)
    doc = client.get(f"/internal/jobs/{jid}/result").json()["documents"][0]
    assert "docx-xml-fallback" in doc["ocrEngine"]
    assert any(c["semanticField"] == "FIRM_NAME" and c["value"] == "FALLBACK DOCX TEST" for c in doc["candidates"])


