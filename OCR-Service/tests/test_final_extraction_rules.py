"""Tests for final filename-aware rules: GST From, CRIF Issue Date, CIBIL score/date, templates & 9-field model."""

from __future__ import annotations

from app.classification import document_types as dt
from app.classification.filename_normalizer import normalize_filename
from app.extraction.layout_matcher import OcrTokenBox
from app.extractors.extractor import extract_page_bundle
from app.inference.document_field_model import DocumentFieldModel
from app.templates.template_registry import get_template_registry


def test_reordered_filename_normalization_and_14_templates_loaded():
    reg = get_template_registry()
    ids = {t.template_id for t in reg.all_templates()}
    assert {
        "pan_old_v1", "pan_new_v1", "epan_v1",
        "aadhaar_front_v1", "aadhaar_back_v1", "aadhaar_letter_v1", "aadhaar_pvc_v1", "eaadhaar_v1",
        "gst_reg06_v1", "udyam_msme_v1", "commercial_cibil_v1", "commercial_crif_v1",
        "personal_cibil_v1", "personal_crif_v1",
    }.issubset(ids)

    h_comm = normalize_filename("CIBIL_ZENITH_AGRO_COLD_STORAGE.pdf")
    assert h_comm.report_scope_hint == "COMMERCIAL"

    h_pers = normalize_filename("CRIF_SANKHAT_RAMESH_KUMAR.pdf")
    assert h_pers.report_scope_hint == "PERSONAL"


def test_gst_period_of_validity_multiline_table_excludes_issue_and_liability_dates():
    gst_txt = (
        "FORM GST REG-06\nGoods and Services Tax\n"
        "GSTIN: 24ABCDE1234F1Z5\n"
        "Trade Name: ZENITH AGRO TRADERS\n"
        "Address of Principal Place of Business: Plot 45, Bandar Road, Mahuva, Bhavnagar, Gujarat, 364290\n"
        "Date of Liability: 01/07/2017\n"
        "Period of Validity\n"
        "From   To\n"
        "02/08/2019   Not Applicable\n"
        "Date of Issue of Certificate: 18/09/2019\n"
    )
    b = extract_page_bundle(dt.GST_CERTIFICATE, gst_txt, 1, filename="GST_ZENITH.pdf")
    dates = [c.value for c in b.candidates if c.semanticField == "FIRM_GST_DATE"]
    assert dates == ["02/08/2019"]


def test_commercial_crif_header_crop_issue_date_ignores_account_opening_dates():
    crif_txt = (
        "CRIF High Mark PERFORM COMMERCIAL 2.0\n"
        "For ZENITH AGRO TRADERS\n"
        "CRIF HM Score\n716\n"
        "Account Opening Date: 05/03/2018\n"
        "--- CRIF_HEADER_CROP ---\n"
        "Issue Date\n10-02-2026\n"
    )
    b = extract_page_bundle(dt.COMMERCIAL_CRIF, crif_txt, 1, filename="CRIF_ZENITH.pdf")
    m = {c.semanticField: c.value for c in b.candidates}
    assert m["COMM_CRIF_SCORE"] == "716"
    assert m["COMM_CRIF_DATE"] == "10-02-2026"


def test_personal_cibil_prominent_font_height_score_and_report_datetime_date_only():
    tokens = [
        OcrTokenBox("Report", [40, 40, 100, 58], 0.99),
        OcrTokenBox("Date/Time", [105, 40, 195, 58], 0.99),
        OcrTokenBox("12/01/2026", [210, 40, 310, 58], 0.99),
        OcrTokenBox("14:32:10", [315, 40, 390, 58], 0.99),
        OcrTokenBox("CIBIL", [60, 260, 120, 280], 0.99),
        OcrTokenBox("TRANSUNION", [125, 260, 230, 280], 0.99),
        OcrTokenBox("SCORE(S)", [235, 260, 310, 280], 0.99),
        # Prominent large font height (60px tall vs 20px table text)
        OcrTokenBox("784", [120, 310, 210, 370], 0.99),
        OcrTokenBox("Account", [60, 420, 130, 440], 0.99),
        OcrTokenBox("500", [400, 420, 440, 440], 0.99),
    ]
    txt = "Consumer Credit Information Report\nName: TEST PROPRIETOR\nCIBIL TRANSUNION SCORE(S)\n784\n"
    b = extract_page_bundle(dt.PERSONAL_CIBIL, txt, 1, tokens=tokens, page_dims=(800, 1000))
    m = {c.semanticField: c.value for c in b.candidates}
    assert m["PERS_CIBIL_SCORE"] == "784"
    assert m["PERS_CIBIL_DATE"] == "12/01/2026"


def test_document_field_model_9_labels_no_pii_and_predicts_unseen():
    model = DocumentFieldModel.load()
    assert model is not None
    vocab_str = " ".join(model.vocab)
    assert "NANDIKA" not in vocab_str and "364000" not in vocab_str

    lines = [
        "Issue Date: 10-02-2026",
        "PERFORM COMMERCIAL 2.0",
        "CRIF HM Score: 716",
    ]
    preds = model.predict_lines(
        lines,
        doc_type="COMMERCIAL_CRIF",
        report_scope="COMMERCIAL",
        filename_hint="crif_firm",
        line_boxes=[[0.55, 0.06, 0.96, 0.14], [0.1, 0.28, 0.7, 0.34], [0.1, 0.36, 0.6, 0.44]],
    )
    assert preds[0][0] == "COMMERCIAL_CRIF_ISSUE_DATE"
    assert preds[2][0] == "COMMERCIAL_CRIF_SCORE"

