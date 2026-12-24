"""Comprehensive Section 18 tests for PAN/Aadhaar templates, preprocessing, DOB verifier, and semantic model."""

from __future__ import annotations

from types import SimpleNamespace
from fastapi.testclient import TestClient
from PIL import Image, ImageDraw, ImageFont

from app.classification import document_types as dt
from app.extraction.dob_verifier import verify_pan_dob_region
from app.extraction.layout_matcher import OcrTokenBox
from app.extractors.extractor import extract_page_bundle
from app.inference.pan_aadhaar_field_model import PanAadhaarTokenFieldModel
from app.main import app
from app.preprocessing.image_ops import (
    deskew_image,
    detect_and_fix_orientation,
    detect_card_regions,
    generate_ocr_variants,
    perspective_correct_card,
)
from app.templates.template_registry import get_template_registry

client = TestClient(app)


def test_eight_permanent_templates_loaded_and_models_status_reported():
    reg = get_template_registry()
    ids = {t.template_id for t in reg.all_templates()}
    assert {
        "pan_old_v1", "pan_new_v1", "epan_v1",
        "aadhaar_front_v1", "aadhaar_back_v1", "aadhaar_letter_v1", "aadhaar_pvc_v1", "eaadhaar_v1",
    }.issubset(ids)

    res = client.get("/internal/models/status")
    assert res.status_code == 200
    body = res.json()
    assert body["loaded_templates"] >= 8
    assert body["active_classifier_version"] == "filename_doc_classifier.json"
    assert body["active_field_model_version"] == "pan_aadhaar_nb_v1"


def test_pan_old_new_and_epan_templates_separate_father_name_and_track_metadata():
    # 1. Old PAN
    old_txt = "INCOME TAX DEPARTMENT\nGOVT. OF INDIA\nVIKRAMBHAI PATEL\nRAMBHAI PATEL\n21/07/1974\nPermanent Account Number\nABCDE7788K\n"
    b_old = extract_page_bundle(dt.PAN_CARD, old_txt, 1, filename="PAN_OLD.pdf")
    m_old = {c.semanticField: c for c in b_old.candidates}
    assert m_old["PROP_NAME"].value == "VIKRAMBHAI PATEL"
    assert m_old["PROP_FATHER_NAME"].value == "RAMBHAI PATEL"
    assert m_old["PROP_DOB"].value == "21/07/1974"
    assert m_old["PROP_PAN"].templateId == "pan_old_v1"
    assert m_old["PROP_PAN"].cardType == "PAN_OLD"

    # 2. New PAN
    new_txt = "INCOME TAX DEPARTMENT\nPermanent Account Number Card\nABCDE7788K\nName\nNEHA JOSHI\nFather's Name\nHARISH JOSHI\nDate of Birth\n14/02/1992\n"
    b_new = extract_page_bundle(dt.PAN_CARD, new_txt, 1, filename="PAN_NEW.pdf")
    m_new = {c.semanticField: c for c in b_new.candidates}
    assert m_new["PROP_NAME"].templateId == "pan_new_v1"
    assert m_new["PROP_NAME"].value == "NEHA JOSHI"
    assert m_new["PROP_FATHER_NAME"].value == "HARISH JOSHI"

    # 3. Digital e-PAN (Allotment Date / Print Date excluded)
    epan_txt = "e-Permanent Account Number\nProtean e-Gov\nPrint Date: 01/03/2025\nABCDE7788K\nName: ARJUN SHARMA\nFather's Name: PRAKASH SHARMA\nDate of Birth: 09/10/1986\n"
    b_ep = extract_page_bundle(dt.PAN_CARD, epan_txt, 1, filename="epan.pdf")
    m_ep = {c.semanticField: c for c in b_ep.candidates}
    assert m_ep["PROP_PAN"].templateId == "epan_v1"
    assert m_ep["PROP_DOB"].value == "09/10/1986"


def test_aadhaar_pvc_letter_eaadhaar_and_token_reading_order_address():
    # PVC: Issue Date & Print Date ignored; VID ignored; YOB never fabricated as full DOB
    pvc_txt = "Unique Identification Authority of India\nIssue Date: 05/01/2023\nPrint Date: 06/01/2023\nName: MEERA DESAI\nYear of Birth: 1988\nVID: 9123 4567 8901 2345\n"
    b_pvc = extract_page_bundle(dt.AADHAAR_CARD, pvc_txt, 1)
    assert all(c.semanticField != "PROP_DOB" for c in b_pvc.candidates)
    assert all(c.semanticField != "PROP_AADHAAR" for c in b_pvc.candidates)
    assert any(c.templateId == "aadhaar_pvc_v1" for c in b_pvc.candidates)

    # e-Aadhaar: Download Date ignored; Masked Aadhaar preserved without reconstruction
    eaad_txt = "Download Date: 11/02/2026\nName: MEERA DESAI\nDOB: 04/05/1988\nXXXX XXXX 7711\n"
    b_ea = extract_page_bundle(dt.AADHAAR_CARD, eaad_txt, 1)
    m_ea = {c.semanticField: c for c in b_ea.candidates}
    assert m_ea["PROP_DOB"].value == "04/05/1988"
    assert m_ea["PROP_AADHAAR"].validationStatus == "INVALID"
    assert m_ea["PROP_AADHAAR"].templateId == "eaadhaar_v1"

    # Aadhaar Back token left-column reconstruction (ignoring right QR column & footer 1947)
    toks = [
        OcrTokenBox("Unique", [40, 20, 120, 45], 0.99),
        OcrTokenBox("Identification", [125, 20, 260, 45], 0.99),
        OcrTokenBox("Plot", [45, 220, 95, 245], 0.98),
        OcrTokenBox("No.", [100, 220, 135, 245], 0.98),
        OcrTokenBox("44,", [140, 220, 175, 245], 0.98),
        OcrTokenBox("Shivaji", [180, 220, 255, 245], 0.98),
        OcrTokenBox("Nagar", [260, 220, 325, 245], 0.98),
        OcrTokenBox("QRDATA", [650, 240, 780, 500], 0.99),  # Right-side QR noise!
        OcrTokenBox("Mahuva,", [45, 270, 130, 295], 0.98),
        OcrTokenBox("Bhavnagar,", [135, 270, 250, 295], 0.98),
        OcrTokenBox("Gujarat", [255, 270, 340, 295], 0.98),
        OcrTokenBox("364290", [345, 270, 430, 295], 0.98),
        OcrTokenBox("1947", [45, 720, 100, 745], 0.99),
    ]
    b_back = extract_page_bundle(dt.AADHAAR_CARD, "Unique Identification Authority of India", 2, tokens=toks, page_dims=(800, 800))
    m_back = {c.semanticField: c for c in b_back.candidates}
    assert "PROP_ADDRESS" in m_back
    assert "Shivaji Nagar" in m_back["PROP_ADDRESS"].value
    assert "QRDATA" not in m_back["PROP_ADDRESS"].value
    assert "1947" not in m_back["PROP_ADDRESS"].value


def test_opencv_multi_card_segmentation_variants_and_dob_consensus():
    # Render a single sheet containing 2 clearly separated high-contrast cards (top PAN, bottom Aadhaar)
    sheet = Image.new("RGB", (1000, 1300), "white")
    draw = ImageDraw.Draw(sheet)
    try:
        font = ImageFont.truetype(r"C:\Windows\Fonts\arial.ttf", 26)
    except Exception:
        font = ImageFont.load_default()
    draw.rectangle([80, 80, 920, 560], outline="black", width=6, fill=(245, 248, 252))
    draw.text((120, 120), "INCOME TAX DEPARTMENT", fill="black", font=font)
    draw.text((120, 190), "HARESH PATEL", fill="black", font=font)
    draw.text((120, 250), "MAGANBHAI PATEL", fill="black", font=font)
    draw.text((120, 310), "18/09/1981", fill="black", font=font)
    draw.text((120, 370), "ABCDP9988M", fill="black", font=font)

    draw.rectangle([80, 680, 920, 1180], outline="black", width=6, fill=(252, 248, 242))
    draw.text((120, 720), "Unique Identification Authority of India", fill="black", font=font)
    draw.text((120, 790), "Address: Plot 8, Anand, Gujarat, 388001", fill="black", font=font)
    draw.text((120, 860), "XXXX XXXX 5544", fill="black", font=font)

    cards = detect_card_regions(sheet)
    assert len(cards) == 2

    variants = generate_ocr_variants(cards[0].image)
    assert set(variants.keys()) == {
        "original", "grayscale", "contrast_enhanced", "adaptive_threshold", "noise_reduced", "enlarged_2x"
    }
    assert variants["enlarged_2x"].width == cards[0].image.width * 2

    # Safe fallbacks on deskew / perspective / orientation helpers
    assert deskew_image(cards[0].image).size[0] > 0
    assert perspective_correct_card(cards[0].image).size[0] > 0
    rot_img, ang = detect_and_fix_orientation(cards[0].image)
    assert ang in {0, 90, 180, 270} and rot_img.size[0] > 0

    # Mock DOB agreement vs disagreement verifier
    class _FakeAgreeEngine:
        def is_tesseract_available(self) -> bool:
            return True
        def is_paddle_available(self) -> bool:
            return False
        def recognize_image_with_boxes(self, img, lang="eng", prefer_tesseract=True):
            return ("DOB: 18/09/1981", 0.9, "tesseract:eng", None, [], img.size)

    ok_dob = verify_pan_dob_region(cards[0].image, ocr_engine=_FakeAgreeEngine(), use_paddle_on_disagreement=False)
    assert ok_dob.status == "VERIFIED" and ok_dob.verified_dob == "18/09/1981"

    class _FakeDisagreeEngine:
        def __init__(self) -> None:
            self.n = 0
        def is_tesseract_available(self) -> bool:
            return True
        def is_paddle_available(self) -> bool:
            return False
        def recognize_image_with_boxes(self, img, lang="eng", prefer_tesseract=True):
            self.n += 1
            txt = "DOB: 18/09/1981" if self.n % 2 == 0 else "DOB: 18/08/1981"
            return (txt, 0.7, "tesseract:eng", None, [], img.size)

    bad_dob = verify_pan_dob_region(cards[0].image, ocr_engine=_FakeDisagreeEngine(), use_paddle_on_disagreement=False)
    assert bad_dob.status == "REVIEW_REQUIRED" and bad_dob.verified_dob is None
    assert set(bad_dob.candidates) == {"18/09/1981", "18/08/1981"}


def test_semantic_field_model_contains_no_pii_and_predicts_unseen_client():
    model = PanAadhaarTokenFieldModel.load()
    assert model is not None
    # Verify zero synthetic customer tokens or raw identifiers memorized in model vocabulary
    vocab_str = " ".join(model.vocab)
    assert "ABCDX" not in vocab_str and "SYNTHETIC OWNER" not in vocab_str

    unseen_lines = [
        "INCOME TAX DEPARTMENT",
        "GOVT. OF INDIA",
        "KARANBHAI SOLANKI",
        "DEVJIBHAI SOLANKI",
        "12/11/1978",
        "Permanent Account Number",
        "ZZZZZ1234Z",
    ]
    preds = model.predict_lines(unseen_lines, template_id="pan_old_v1", filename_hint="pan")
    lbls = [lbl for lbl, _ in preds]
    assert lbls[2] == "PAN_CARDHOLDER_NAME"
    assert lbls[3] == "PAN_FATHER_NAME"
    assert lbls[4] == "PAN_DOB"
    assert lbls[6] == "PAN_NUMBER"

