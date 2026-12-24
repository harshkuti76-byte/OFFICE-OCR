"""Unit tests for filename normalization, NB classifier, targeted crop/resize, and precision extractors."""

from __future__ import annotations

from PIL import Image

from app.classification import document_types as dt
from app.classification.document_classifier import classify_page
from app.classification.filename_normalizer import normalize_filename
from app.classification.model_classifier import FilenameContentNaiveBayes
from app.extractors.extractor import extract_page_bundle
from app.preprocessing.image_ops import crop_normalized_band, normalize_orientation_and_resize


def test_filename_normalization_handles_typos_suffixes_and_entities():
    h1 = normalize_filename("CIRF_UDHYAM_ADHAR_ZENITH_TRADING_(1).pdf")
    assert "crif" in h1.tokens and "udyam" in h1.tokens and "aadhaar" in h1.tokens
    assert h1.candidate_entity_name == "ZENITH TRADING"
    assert dt.COMMERCIAL_CRIF in h1.doc_type_hints
    assert dt.UDYAM_CERTIFICATE in h1.doc_type_hints
    assert dt.AADHAAR_CARD in h1.doc_type_hints

    h2 = normalize_filename("PAN_ADHAR_શ્રી_ગણેશ_એન્ટરપ્રાઇઝ - Copy.pdf")
    assert dt.COMBINED_PAN_AADHAAR in h2.doc_type_hints
    assert "શ્રી ગણેશ એન્ટરપ્રાઇઝ" == h2.candidate_entity_name


def test_classifier_content_overrides_misleading_filename_and_emits_mismatch():
    text = (
        "CRIF High Mark\nPERFORM Consumer Credit Report\n"
        "Applicant Name: SEEMA SHARMA\nFather: MAHESH SHARMA\nDOB: 14/05/1988\nCRIF HM Score(S): 742\n"
    )
    cls = classify_page(text, 1, filename="GST_CERTIFICATE_OMEGA_TEXTILES.pdf")
    assert cls.documentType == dt.PERSONAL_CRIF
    assert any(s.startswith("filename_mismatch:") for s in cls.matchedSignals)


def test_trained_nb_classifier_predicts_unseen_clients_accurately():
    model = FilenameContentNaiveBayes.load()
    assert model is not None
    samples = [
        ("GST_DECCAN_AGRO_TECH.pdf", "FORM GST REG-06\nGoods and Services Tax\nGSTIN: 27ABCDE9988F1Z2\nPeriod of Validity From 01/07/2017"),
        ("UDHYAM_KAVERI_PLASTICS.pdf", "Udyam Registration Certificate\nUDYAM-MH-01-0098765\nNATIONAL INDUSTRY CLASSIFICATION CODE(S)\n52101"),
        ("CIRF_SOLARIS_EXPORTS.pdf", "CRIF High Mark PERFORM Commercial\nCRIF HM Score: 705\nIssue Date: 02/02/2026"),
        ("PAN_RAMESH_KUMAR.pdf", "INCOMETAXDEPARTMENT\nGOVT. OF INDIA\nPermanent Account Number\nABCDE5566K\n12/03/1979"),
    ]
    for fn, txt in samples:
        label, prob = model.predict(fn, txt)
        assert label != dt.UNKNOWN and prob >= 0.70


def test_pan_old_and_new_format_separates_proprietor_and_father():
    # Old PAN card format (first name line = cardholder, second name line = father's name)
    old_pan = (
        "INCOMETAXDEPARTMENT\nGOVT. OF INDIA\n"
        "RAJESH KUMAR PATEL\n"
        "MANIBHAI PATEL\n"
        "31/08/1961\n"
        "Permanent Account Number\n"
        "AABCP1234D\n"
    )
    b1 = extract_page_bundle(dt.PAN_CARD, old_pan, 1, filename="PAN_RAJESH.pdf")
    m1 = {c.semanticField: c.value for c in b1.candidates}
    assert m1["PROP_NAME"] == "RAJESH KUMAR PATEL"
    assert m1["PROP_FATHER_NAME"] == "MANIBHAI PATEL"
    assert m1["PROP_NAME"] != m1["PROP_FATHER_NAME"]
    assert m1["PROP_DOB"] == "31/08/1961"
    assert m1["PROP_PAN"] == "AABCP1234D"

    # New PAN card format
    new_pan = (
        "INCOME TAX DEPARTMENT\n"
        "Permanent Account Number Card\n"
        "AABCP1234D\n"
        "Name\nPRIYA DESAI\n"
        "Father's Name\nKANTILAL DESAI\n"
        "Date of Birth\n05/11/1990\n"
    )
    b2 = extract_page_bundle(dt.PAN_CARD, new_pan, 1, filename="pan_new.pdf")
    m2 = {c.semanticField: c.value for c in b2.candidates}
    assert m2["PROP_NAME"] == "PRIYA DESAI"
    assert m2["PROP_FATHER_NAME"] == "KANTILAL DESAI"
    assert m2["PROP_DOB"] == "05/11/1990"


def test_commercial_cibil_two_column_month_abbr_order_date():
    cibil_txt = (
        "TransUnion CIBIL\n"
        "COMMERCIAL CREDIT INFORMATION REPORT\n"
        "MEMBER: ABC BANK   REPORT ORDER DATE:\n"
        "APPLICATION REF: 99123\n"
        "10-FEB-2026\n"
        "CIBIL Rank: CMR-4\n"
        "Account Opening Date: 15-AUG-2017\n"
    )
    b = extract_page_bundle(dt.COMMERCIAL_CIBIL, cibil_txt, 1, filename="CIBIL_SYNTHETIC.pdf")
    m = {c.semanticField: c.value for c in b.candidates}
    assert m["COMM_CIBIL_DATE"] == "10-FEB-2026"
    assert m["COMM_CIBIL_RANK"] == "CMR-4"


def test_commercial_crif_crop_score_and_personal_crif_na():
    comm_crif = (
        "CRIF HIGH MARK\n"
        "PERFORM COMMERCIAL 2.0\n"
        "--- CROP_OCR ---\n"
        "PERFORM COMMERCIAL 2.0\n"
        "CRIF HM Score\n"
        "716\n"
        "Issue Date: 08-02-2026\n"
    )
    cb = extract_page_bundle(dt.COMMERCIAL_CRIF, comm_crif, 1, filename="CRIF_FIRM.pdf")
    cm = {c.semanticField: c.value for c in cb.candidates}
    assert cm["COMM_CRIF_SCORE"] == "716"

    pers_crif_na = (
        "CRIF HIGH MARK\n"
        "Consumer Credit Report\n"
        "Name: SPOUSE SAMPLE\n"
        "Father: FATHER SAMPLE\n"
        "CRIF HM Score(S): NA\n"
        "Enquired entity doesn't exist in bureau\n"
    )
    pb = extract_page_bundle(dt.PERSONAL_CRIF, pers_crif_na, 1, filename="CRIF_SPOUSE.pdf")
    pm = {c.semanticField: c.value for c in pb.candidates}
    assert "PERS_CRIF_SCORE" not in pm


def test_udyam_nic_5digit_preferred_over_major_activity():
    udyam = (
        "Udyam Registration Certificate\n"
        "Udyam Registration Number: UDYAM-GJ-05-0099881\n"
        "Name of Enterprise: POLARIS COLD HUB\n"
        "Date of Incorporation: 11/04/2019\n"
        "Date of Commencement: 01/06/2019\n"
        "Major Activity: Services\n"
        "NATIONAL INDUSTRY CLASSIFICATION CODE(S)\n"
        "SNo. | NIC 2 Digit | NIC 4 Digit | NIC 5 Digit | Activity\n"
        "1 | 52 | 5210 | 52101 | Warehousing of refrigerated (cold storage) | Services\n"
    )
    ub = extract_page_bundle(dt.UDYAM_CERTIFICATE, udyam, 1, filename="UDYAM_POLARIS.pdf")
    um = {c.semanticField: c for c in ub.candidates}
    assert um["FIRM_ACTIVITY"].value == "Warehousing of refrigerated (cold storage)"
    assert "52101" in um["FIRM_ACTIVITY"].evidence


def test_aadhaar_front_back_subtag_and_image_crop_ops():
    front = "Unique Identification Authority of India\nName: ANIL MEHTA\nDOB: 19/04/1982\nXXXX XXXX 7711\n"
    back = "Unique Identification Authority of India\nAddress: S/O R MEHTA, 14 Ring Road, Surat, Gujarat - 395002\n"
    c_f = classify_page(front, 2, filename="PAN_ADHAR.pdf")
    c_b = classify_page(back, 3, filename="PAN_ADHAR.pdf")
    assert dt.AADHAAR_FRONT in c_f.detectedTypes
    assert dt.AADHAAR_BACK in c_b.detectedTypes

    img = Image.new("RGB", (2000, 2800), "white")
    resized = normalize_orientation_and_resize(img, max_width=850, max_height=1200)
    assert resized.size[0] <= 850 and resized.size[1] <= 1200
    band = crop_normalized_band(img, 0.22, 0.58)
    assert band.size == (2000, int(2800 * 0.58) - int(2800 * 0.22))


def test_review_proposal_docx_and_combined_pan_aadhaar_no_false_mismatch():
    docx_txt = "Credit Review Proposal\nCRIF High Mark Commercial Score discussion\nBorrower: SAMPLE FIRM\n"
    cls_doc = classify_page(docx_txt, 1, filename="REVIEW_-Proposal_Sample_Firm-15.01.2025.docx")
    assert cls_doc.documentType == dt.SUPPORTING_DOCUMENT

    pan_txt = "INCOME TAX DEPARTMENT\nPermanent Account Number\nABCDE1234F\nDOB: 31/08/1961\n"
    cls_pan = classify_page(pan_txt, 1, filename="PAN_ADHAR_SAMPLE_FIRM.pdf")
    assert cls_pan.documentType == dt.PAN_CARD
    assert not any(s.startswith("filename_mismatch:") for s in cls_pan.matchedSignals)
