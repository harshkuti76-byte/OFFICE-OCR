"""Regression tests for document-specific accuracy rules, position-aware OCR, and Unicode support."""

from __future__ import annotations

from app.classification import document_types as dt
from app.classification.document_classifier import classify_page
from app.extraction.layout_matcher import OcrTokenBox
from app.extractors.extractor import extract_page_bundle


def test_gst_period_of_validity_and_annexure_factory_addresses():
    text = (
        "FORM GST REG-06\nGoods and Services Tax\n"
        "GSTIN: 24ABCDE1234F1Z6\n"
        "Trade Name, if any: TEST ENTERPRISES\n"
        "Address of Principal Place of Business: Plot 5, Main Road, Mahuva, Gujarat, 364290\n"
        "Period of Validity\nFrom  01/07/2017\nTo  Not Applicable\n"
        "Date of Issue of Certificate: 18/09/2018\n"
        "Details of Additional Places of Business\n"
        "1. Factory: Plot 18, GIDC Industrial Estate, Mahuva, 364290\n"
        "2. Survey 42, Talaja Road, Mahuva, 364290\n"
    )
    b = extract_page_bundle(dt.GST_CERTIFICATE, text, 3, filename="gst.pdf")
    dates = [c.value for c in b.candidates if c.semanticField == "FIRM_GST_DATE"]
    assert dates == ["01/07/2017"]  # NOT 18/09/2018
    factories = [c.value for c in b.candidates if c.semanticField == "FIRM_FACTORY_ADDRESS"]
    assert len(factories) == 1
    assert any("Plot 18" in f for f in factories)
    assert not any("Survey 42" in f for f in factories)


def test_udyam_nic_table_address_table_and_udyam_registration_date():
    text = (
        "Udyam Registration Certificate\n"
        "Udyam Registration Number: UDYAM-GJ-05-0011223\n"
        "Name of Enterprise: TEST AGRO COLD\n"
        "Official Address of Enterprise\n"
        "Flat/Door/Block No.: Plot 2\n"
        "Name of Premises/ Building: Krishi Park\n"
        "Road/Street/Lane: Station Road\n"
        "City: Mahuva\n"
        "State: Gujarat\n"
        "Pin: 364290\n"
        "District: Bhavnagar\n"
        "Date of Incorporation / Registration: 11/04/2016\n"
        "Date of Commencement of Production/Business: 01/06/2016\n"
        "Date of Udyam Registration: 20/08/2020\n"
        "Major Activity: Services\n"
        "NATIONAL INDUSTRY CLASSIFICATION CODE(S)\n"
        "NIC 2 Digit: 52 - Warehousing and support activities for transportation\n"
        "NIC 5 Digit: 52101 - Operation of warehousing and storage facilities for agricultural products\n"
    )
    b = extract_page_bundle(dt.UDYAM_CERTIFICATE, text, 1, filename="udyam.pdf")
    m = {c.semanticField: c for c in b.candidates}
    assert m["FIRM_UDYAM_DATE"].value == "20/08/2020"
    assert "Operation of warehousing" in m["FIRM_ACTIVITY"].value
    assert "52101" in m["FIRM_ACTIVITY"].evidence
    assert "Mahuva" in m["FIRM_REG_ADDRESS"].value and "364290" in m["FIRM_REG_ADDRESS"].value


def test_pan_cardholder_vs_father_and_aadhaar_vid_exclusion():
    pan_txt = (
        "INCOME TAX DEPARTMENT\n"
        "Permanent Account Number\n"
        "ABCDE1234F\n"
        "USHABEN PATEL\n"
        "Father's Name: MOHANBHAI PATEL\n"
        "DOB: 31/08/1961\n"
    )
    pb = extract_page_bundle(dt.PAN_CARD, pan_txt, 1)
    pm = {c.semanticField: c.value for c in pb.candidates}
    assert pm["PROP_NAME"] == "USHABEN PATEL"
    assert pm["PROP_FATHER_NAME"] == "MOHANBHAI PATEL"  # Father's name extracted separately

    aadhaar_txt = (
        "Unique Identification Authority of India\n"
        "Name: USHABEN PATEL\n"
        "VID: 9123 4567 8901 2345\n"
        "Enrolment No: 1234/56789/01234\n"
        "Mobile: 9876543210\n"
        "Address: W/O ASHOKBHAI, Near Bus Stand, Mahuva, Gujarat - 364290\n"
    )
    ab = extract_page_bundle(dt.AADHAAR_CARD, aadhaar_txt, 2)
    am = {c.semanticField: c.value for c in ab.candidates}
    assert "PROP_AADHAAR" not in am  # Must NOT capture 16-digit VID, 14-digit EID, or mobile
    assert "Near Bus Stand" in am["PROP_ADDRESS"]
    assert not am["PROP_ADDRESS"].upper().startswith("W/O")


def test_commercial_cibil_order_date_and_crif_upper_right_issue_date():
    tokens_cibil = [
        OcrTokenBox("Report", [60, 80, 120, 100], 0.99),
        OcrTokenBox("Order", [125, 80, 175, 100], 0.99),
        OcrTokenBox("Date", [180, 80, 220, 100], 0.99),
        OcrTokenBox("10/01/2025", [240, 80, 340, 100], 0.98),
        OcrTokenBox("Account", [60, 900, 130, 920], 0.99),
        OcrTokenBox("Opening", [135, 900, 200, 920], 0.99),
        OcrTokenBox("Date", [205, 900, 240, 920], 0.99),
        OcrTokenBox("01/02/2018", [260, 900, 360, 920], 0.98),
    ]
    cibil_txt = "TransUnion CIBIL Commercial Credit Information Report\nCMR-5\nAccount Opening Date: 01/02/2018\n"
    cb = extract_page_bundle(dt.COMMERCIAL_CIBIL, cibil_txt, 1, tokens=tokens_cibil, page_dims=(1000, 1400))
    cm = {c.semanticField: c for c in cb.candidates}
    assert cm["COMM_CIBIL_RANK"].value == "CMR-5"
    assert cm["COMM_CIBIL_DATE"].value == "10/01/2025"
    assert cm["COMM_CIBIL_DATE"].extractionMethod == "POSITION_BASED"

    tokens_crif = [
        OcrTokenBox("Issue", [650, 100, 700, 120], 0.99),
        OcrTokenBox("Date", [705, 100, 745, 120], 0.99),
        OcrTokenBox("14/01/2025", [765, 100, 870, 120], 0.98),
        OcrTokenBox("CRIF", [80, 300, 120, 320], 0.99),
        OcrTokenBox("HM", [125, 300, 155, 320], 0.99),
        OcrTokenBox("Score", [160, 300, 210, 320], 0.99),
        OcrTokenBox("718", [230, 300, 270, 320], 0.99),
    ]
    crif_txt = "CRIF High Mark Commercial Credit Report\nBorrower Name: TEST FIRM\nHistory Date: 05/05/2019\n"
    crb = extract_page_bundle(dt.COMMERCIAL_CRIF, crif_txt, 1, tokens=tokens_crif, page_dims=(1000, 1400))
    crm = {c.semanticField: c for c in crb.candidates}
    assert crm["COMM_CRIF_SCORE"].value == "718"
    assert crm["COMM_CRIF_DATE"].value == "14/01/2025"
    assert crm["COMM_CRIF_DATE"].extractionMethod == "POSITION_BASED"


def test_crif_commercial_vs_personal_classification_with_context():
    text_comm = "CRIF High Mark\nCRIF HM Score: 690\nIssue Date: 12/01/2025\nBorrower: ABC COLD STORAGE\n"
    cls = classify_page(text_comm, 1, filename="CRIF_ABC_COLD_STORAGE.pdf")
    assert cls.documentType == dt.COMMERCIAL_CRIF

    text_pers = "CRIF High Mark\nConsumer Credit Report\nName: USHA PATEL\nDOB: 31/08/1961\nCRIF Score: 745\n"
    cls2 = classify_page(text_pers, 1, filename="WRONG_FILENAME_COMPANY.pdf")
    assert cls2.documentType == dt.PERSONAL_CRIF  # Content overrides misleading filename


def test_gst_valid_to_cannot_fill_blank_valid_from():
    text = "Period of Validity | From | To | 31/12/2025"
    result = extract_page_bundle(dt.GST_CERTIFICATE, text, 1, filename="gst.pdf")
    assert all(c.semanticField != "FIRM_GST_DATE" for c in result.candidates)
