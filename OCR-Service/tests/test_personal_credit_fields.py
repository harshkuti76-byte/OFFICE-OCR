"""Synthetic unit tests for personal CIBIL & personal CRIF fixes, filename routing, and updated field model."""

from __future__ import annotations

from app.classification import document_types as dt
from app.classification.document_classifier import classify_page
from app.classification.filename_normalizer import normalize_filename
from app.extraction.layout_matcher import OcrTokenBox
from app.extractors.base_extractor import ExtractionContext
from app.extractors.personal_cibil_extractor import PersonalCibilExtractor
from app.extractors.personal_crif_extractor import PersonalCrifExtractor
from app.inference.document_field_model import DocumentFieldModel


def test_combined_person_firm_filename_does_not_force_commercial():
    hint = normalize_filename("CIBIL RAMESH CHANDUBHAI PATEL APEX COLD STORAGE.pdf")
    assert hint.report_scope_hint is None
    assert dt.PERSONAL_CIBIL in hint.doc_type_hints


def test_personal_crif_glued_dob_age_and_perform_consumer_score():
    text = "\n".join([
        "CRIF HIGH MARK",
        "Date of Request: 24-02-2026",
        "Date of Issue: 26-02-2026",
        "Name: PATEL RAMESH CHANDUBHAIDOB/Age:15-06-1978 Gender:MALE",
        "CRIF HM Score(S):",
        "SCORE NAME RANGE SCORE SCORING FACTORS(Upto 4 only)",
        "PERFORM CONSUMER 2.2300-900 721",
        "Requested ServiceDescription Score RemarksCB SCORE Enquired Entity exists in bureau721",
        "Last Reported Date: 15-02-2026",
    ])
    cls = classify_page(text, 1, filename="CRIF PATEL RAMESH CHANDUBHAI.pdf")
    assert cls.documentType == dt.PERSONAL_CRIF
    assert dt.COMMERCIAL_CRIF not in cls.detectedTypes

    out = PersonalCrifExtractor().extract(ExtractionContext(doc_type=dt.PERSONAL_CRIF, filename="CRIF PATEL RAMESH CHANDUBHAI.pdf", text=text, page_number=1))
    m = {c.semanticField: c.rawValue for c in out.candidates}
    assert m["PROP_NAME"] == "PATEL RAMESH CHANDUBHAI"
    assert m["PROP_DOB"] == "15-06-1978"
    assert m["PERS_CRIF_SCORE"] == "721"
    assert m["PERS_CRIF_DATE"] == "24-02-2026"
    assert any("Date of Issue (meta): 26-02-2026" in ev for f in out.credit_facts for ev in f.rawEvidence)


def test_personal_crif_multiple_dates_picks_upper_right_date_of_request_dd_mm_yyyy():
    text = "\n".join([
        "CRIF HIGH MARK",
        "Report ID: CRIF-998122",
        "Date of Request: 10/12/2026",
        "Date of Issue: 12/12/2026",
        "Name: MEHTA KAVITA SURESH DOB/Age: 04-08-1985",
        "Account Opened Date: 05/03/2021",
        "Last Reported Date: 30/11/2026",
        "PERFORM CONSUMER 2.2300-900 762",
    ])
    tokens = [
        OcrTokenBox(text="CRIF HIGH MARK", bbox=[40.0, 20.0, 240.0, 42.0], confidence=0.99),
        OcrTokenBox(text="Date of Request: 10/12/2026", bbox=[460.0, 22.0, 720.0, 42.0], confidence=0.99),
        OcrTokenBox(text="Account Opened Date: 05/03/2021", bbox=[40.0, 500.0, 320.0, 520.0], confidence=0.99),
    ]
    out = PersonalCrifExtractor().extract(
        ExtractionContext(doc_type=dt.PERSONAL_CRIF, filename="crif kavita mehta.pdf", text=text, page_number=1, tokens=tokens, page_dims=(750, 900))
    )
    dt_cand = next(c for c in out.candidates if c.semanticField == "PERS_CRIF_DATE")
    assert dt_cand.rawValue == "10-12-2026"
    assert dt_cand.sourceLabel == "Date of Request:"


def test_personal_cibil_datetime_am_pm_tz_and_multiple_3digit_numbers():
    text = "\n".join([
        "Report Date & Time : 10/12/2026 04:15:22 PM IST",
        "CONTROL NUMBER : 105260931",
        "CONSUMER NAME : Vikram Nitin Joshi",
        "CIBIL TRANSUNION SCORE(S)",
        "Score",
        "785",
        "300 (high risk) to 900 (low risk)",
        "Reference: 520",
        "Total Enquiries: 412",
        "High Outlier: 950",
    ])
    tokens = [
        OcrTokenBox(text="Report Date & Time : 10/12/2026 04:15:22 PM IST", bbox=[40.0, 15.0, 320.0, 30.0], confidence=0.98),
        OcrTokenBox(text="CIBIL TRANSUNION SCORE(S)", bbox=[40.0, 250.0, 230.0, 265.0], confidence=0.99),
        OcrTokenBox(text="785", bbox=[260.0, 290.0, 325.0, 328.0], confidence=0.99),
        OcrTokenBox(text="300", bbox=[220.0, 335.0, 240.0, 347.0], confidence=0.98),
        OcrTokenBox(text="900", bbox=[330.0, 335.0, 350.0, 347.0], confidence=0.98),
        OcrTokenBox(text="300 (high risk) to 900 (low risk)", bbox=[45.0, 334.0, 200.0, 347.0], confidence=0.95),
        OcrTokenBox(text="520", bbox=[45.0, 370.0, 75.0, 382.0], confidence=0.99),
        OcrTokenBox(text="412", bbox=[45.0, 390.0, 75.0, 402.0], confidence=0.99),
    ]
    out = PersonalCibilExtractor().extract(
        ExtractionContext(doc_type=dt.PERSONAL_CIBIL, filename="cibil vikram joshi.pdf", text=text, page_number=1, tokens=tokens, page_dims=(750, 900))
    )
    m = {c.semanticField: c for c in out.candidates}
    assert m["PERS_CIBIL_SCORE"].rawValue == "785"
    assert m["PERS_CIBIL_DATE"].rawValue == "10-12-2026"


def test_personal_cibil_special_score_status_preserved_for_review():
    text = "\n".join([
        "Report Date & Time: 11/12/2026 (09:10:05)",
        "Consumer Name: Anita Suresh Desai",
        "CIBIL TRANSUNION SCORE(S): NH",
    ])
    out = PersonalCibilExtractor().extract(
        ExtractionContext(doc_type=dt.PERSONAL_CIBIL, filename="CIBIL_ANITA_DESAI.pdf", text=text, page_number=1)
    )
    sc = next(c for c in out.candidates if c.semanticField == "PERS_CIBIL_SCORE")
    assert sc.rawValue == "NH"
    assert sc.validationStatus == "REVIEW_REQUIRED"
    assert any("preserved for review" in w.lower() for w in out.warnings)


def test_personal_cibil_excludes_range_legend_and_selects_large_score():
    text = "\n".join([
        "REPORT DATE & T1ME : 10/02/2026 (11:33:41)",
        "CONSUMER CIR",
        "CONSUMER NAME",
        ": Ramesh Chandubhai Patel",
        "PAN",
        ":ABCDE1234F",
        "CIBIL TRANSUNION SCORE(S)",
        "Score",
        "751",
        "Ranges from:",
        "300 (high risk) to 900 (low risk)",
        "300",
        "900",
    ])
    tokens = [
        OcrTokenBox(text="REPORT DATE & T1ME : 10/02/2026 (11:33:41)", bbox=[72.0, 3.0, 222.0, 13.0], confidence=0.98),
        OcrTokenBox(text="CIBIL TRANSUNION SCORE(S)", bbox=[73.0, 289.0, 223.0, 302.0], confidence=0.99),
        OcrTokenBox(text="Score", bbox=[89.0, 364.0, 121.0, 378.0], confidence=0.99),
        OcrTokenBox(text="751", bbox=[282.0, 362.0, 339.0, 397.0], confidence=0.99),
        OcrTokenBox(text="300 (high risk) to 900 (low risk)", bbox=[90.0, 388.0, 180.0, 401.0], confidence=0.92),
        OcrTokenBox(text="300", bbox=[254.0, 391.0, 271.0, 404.0], confidence=0.99),
        OcrTokenBox(text="900", bbox=[359.0, 391.0, 377.0, 403.0], confidence=0.99),
    ]
    out = PersonalCibilExtractor().extract(
        ExtractionContext(
            doc_type=dt.PERSONAL_CIBIL,
            filename="CIBIL RAMESH CHANDUBHAI PATEL APEX TRADERS.pdf",
            text=text,
            page_number=1,
            ocr_confidence=0.93,
            tokens=tokens,
            page_dims=(750, 604),
        )
    )
    m = {c.semanticField: c.rawValue for c in out.candidates}
    assert m["PERS_CIBIL_SCORE"] == "751"
    assert m["PERS_CIBIL_DATE"] == "10-02-2026"
    assert m["PROP_NAME"] == "Ramesh Chandubhai Patel"
    assert m["PROP_PAN"] == "ABCDE1234F"


def test_personal_cibil_noisy_range_never_emits_300_when_score_missing():
    text = "\n".join([
        "REPORT DATE & TIME - 10/02/2026 (11:33:41)",
        "\u2018CONSUMER NAME Ramesh Chandubhai Patel",
        "CIBIL TRANSUNION SCORE(S)",
        "Score",
        "Ranges fro;",
        "300 (high visk) t0 900 (ow sk)",
        "+00 900",
    ])
    out = PersonalCibilExtractor().extract(
        ExtractionContext(doc_type=dt.PERSONAL_CIBIL, filename="CIBIL RAMESH.pdf", text=text, page_number=1)
    )
    m = {c.semanticField: c.rawValue for c in out.candidates}
    assert "PERS_CIBIL_SCORE" not in m
    assert m["PERS_CIBIL_DATE"] == "10-02-2026"
    assert m["PROP_NAME"] == "Ramesh Chandubhai Patel"


def test_updated_document_field_model_covers_all_7_credit_labels():
    model = DocumentFieldModel.load()
    assert model is not None
    cibil_lines = [
        "Report Date/Time: 18/02/2026 10:15:00",
        "CONSUMER NAME",
        ": SURESH KANTIBHAI MEHTA",
        "CIBIL TRANSUNION SCORE(S)",
        "Score",
        "742",
        "300 (high risk) to 900 (low risk)",
    ]
    cibil_preds = model.predict_lines(
        cibil_lines,
        doc_type="PERSONAL_CIBIL",
        report_scope="PERSONAL",
        filename_hint="cibil_prop",
        line_boxes=[
            [0.05, 0.04, 0.5, 0.12],
            [0.08, 0.14, 0.35, 0.18],
            [0.08, 0.19, 0.5, 0.23],
            [0.08, 0.28, 0.6, 0.33],
            [0.1, 0.34, 0.22, 0.37],
            [0.25, 0.34, 0.42, 0.45],
            [0.1, 0.46, 0.55, 0.50],
        ],
    )
    assert cibil_preds[0][0] == "PERSONAL_CIBIL_REPORT_DATE"
    assert cibil_preds[2][0] == "PROPRIETOR_NAME"
    assert cibil_preds[5][0] == "PERSONAL_CIBIL_SCORE"
    assert cibil_preds[6][0] == "O"


def test_personal_cibil_ignores_logo_header_falls_back_to_fulltext_pan_and_no_aadhaar_cotag():
    text = "\n".join([
        "REPORT DATE & T1ME : 10/02/2026 (11:33:41)",
        "TransUnion. CIBIL",
        "CONSUMER CIR",
        "CONSUMER NAME",
        ": Ramesh Chandubhai Patel",
        "PAN",
        "DRIVING LICENCE",
        "AADHAAR NUMBER (UID) : XXXX XXXX 1234",
        "CIBIL TRANSUNION SCORE(S)",
        "Score",
        "751",
        "300 (high risk) to 900 (low risk)",
        "ID REF: ABCDE1234F",
    ])
    cls = classify_page(text, 1, filename="CIBIL RAMESH PATEL ZENITH TRADERS.pdf")
    assert cls.documentType == dt.PERSONAL_CIBIL
    assert dt.AADHAAR_CARD not in cls.detectedTypes
    assert dt.AADHAAR_FRONT not in cls.detectedTypes

    tokens = [
        OcrTokenBox(text="TransUnion. CIBIL", bbox=[513.0, 1.0, 689.0, 24.0], confidence=0.99),
        OcrTokenBox(text="CIBIL TRANSUNION SCORE(S)", bbox=[73.0, 289.0, 223.0, 302.0], confidence=0.99),
        OcrTokenBox(text="751", bbox=[282.0, 362.0, 339.0, 397.0], confidence=0.99),
    ]
    out = PersonalCibilExtractor().extract(
        ExtractionContext(
            doc_type=dt.PERSONAL_CIBIL,
            filename="CIBIL RAMESH PATEL ZENITH TRADERS.pdf",
            text=text,
            page_number=1,
            ocr_confidence=0.93,
            tokens=tokens,
            page_dims=(750, 604),
        )
    )
    sc = next(c for c in out.candidates if c.semanticField == "PERS_CIBIL_SCORE")
    assert sc.rawValue == "751"
    assert sc.extractionMethod == "POSITION_BASED"
    assert sc.boundingBox == [282.0, 362.0, 339.0, 397.0]
    pan_c = next(c for c in out.candidates if c.semanticField == "PROP_PAN")
    assert pan_c.rawValue == "ABCDE1234F"


