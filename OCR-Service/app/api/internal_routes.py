"""Internal FastAPI routes for Java Spring Boot -> Python OCR-Service (with hash caching & HTML support)."""

from __future__ import annotations

import io
import hashlib
import logging
import os
import threading
import time
import uuid
from collections import Counter
from pathlib import Path
from typing import Annotated

from fastapi import APIRouter, File, Form, HTTPException, Response, UploadFile

from app.classification import document_types as dt
from app.classification.document_classifier import classify_page
from app.classification.filename_normalizer import normalize_filename
from app.classification.model_classifier import FilenameContentNaiveBayes
from app.extraction.candidate_builder import make_candidate
from app.extraction.dob_verifier import verify_pan_dob_region
from app.extraction.layout_matcher import OcrTokenBox
from app.extraction.regex_patterns import PAN_RE
from app.extraction.table_extractor import extract_kv_from_html_tables
from app.extractors.credit_facts_helper import merge_document_credit_facts
from app.extractors.extractor import extract_page_bundle
from app.inference.document_field_model import DocumentFieldModel
from app.inference.pan_aadhaar_field_model import PanAadhaarTokenFieldModel
from app.ocr.engine import InternalOCREngine
from app.preprocessing.image_ops import (
    crop_normalized_band,
    detect_and_fix_orientation,
    detect_card_regions,
    enhance_for_ocr,
)
from app.templates.template_registry import get_template_registry
from app.schemas.internal import (
    BackgroundFacts,
    CreditReportFacts,
    InternalDocumentResult,
    InternalJobResult,
    InternalJobStatus,
    PageClassification,
    SemanticCandidate,
)

router = APIRouter(prefix="/internal")
logger = logging.getLogger("office_ocr.internal")
_OCR_ENGINE = InternalOCREngine()
_JOBS: dict[str, dict] = {}
_OCR_CACHE: dict[object, InternalDocumentResult] = {}
_PAGE_RENDER_CACHE: dict[str, tuple[bytes, int, int]] = {}
_LOCK = threading.Lock()
_TMP_DIR = Path(__file__).resolve().parents[2] / "tmp_jobs"
_TMP_DIR.mkdir(parents=True, exist_ok=True)


@router.get("/health")
async def internal_health() -> dict:
    return {
        "status": "ok",
        "service": "office-ocr-python-service",
        "paddleocr_installed": _OCR_ENGINE.is_paddle_available(),
        "tesseract_available": _OCR_ENGINE.is_tesseract_available(),
        "tesseract_path": _OCR_ENGINE.tesseract_cmd,
    }


@router.get("/models/status")
async def models_status() -> dict:
    cls_loaded = FilenameContentNaiveBayes.load() is not None
    fld_model = PanAadhaarTokenFieldModel.load()
    doc_fld_model = DocumentFieldModel.load()
    templates = get_template_registry().all_templates()
    return {
        "status": "ok",
        "active_classifier_version": "filename_doc_classifier.json" if cls_loaded else None,
        "active_field_model_version": fld_model.version if fld_model is not None else None,
        "active_document_field_model_version": doc_fld_model.version if doc_fld_model is not None else None,
        "loaded_templates": len(templates),
        "template_ids": [t.template_id for t in templates],
        "rule_based_fallback": True,
        "paddleocr_installed": _OCR_ENGINE.is_paddle_available(),
        "tesseract_available": _OCR_ENGINE.is_tesseract_available(),
    }


def _parse_html_safe(raw_html: str) -> tuple[str, dict[str, tuple[str, str]]]:
    tables = extract_kv_from_html_tables(raw_html)
    try:
        from bs4 import BeautifulSoup  # type: ignore

        soup = BeautifulSoup(raw_html, "html.parser")
        for tag in soup(["script", "style", "noscript", "link", "meta"]):
            tag.decompose()
        visible = "\n".join(line.strip() for line in soup.get_text("\n").splitlines() if line.strip())
        return visible, tables
    except Exception:
        import html as _html
        import re

        cleaned = re.sub(r"(?is)<(script|style|noscript).*?>.*?</\1>", "", raw_html)
        cleaned = re.sub(r"<[^>]+>", "\n", cleaned)
        cleaned = _html.unescape(cleaned)
        return "\n".join(line.strip() for line in cleaned.splitlines() if line.strip()), tables


def _process_single_document(idx: int, orig_name: str, file_path: Path, lang: str, job_id: str = "") -> InternalDocumentResult:
    started = time.perf_counter()
    raw_bytes = file_path.read_bytes()
    doc_hash = hashlib.sha256(raw_bytes).hexdigest()
    cache_key = (doc_hash, lang, orig_name)
    with _LOCK:
        cached = _OCR_CACHE.get(cache_key)
        # Keep compatibility with cache entries created by the earlier
        # hash+language key format while the process is upgraded in place.
        if cached is None:
            cached = _OCR_CACHE.get(f"{doc_hash}:{lang}")
    if cached is not None:
        logger.info("job=%s cache_hit=true", job_id)
        return cached.model_copy(update={"documentId": f"doc-{idx}", "filename": orig_name})

    ext = file_path.suffix.lower()
    page_texts: list[tuple[int, str, float | None, list[OcrTokenBox], tuple[int, int] | None, object | None]] = []
    failed_pages = 0
    doc_errs: list[str] = []
    engines_used: set[str] = set()
    actual_total_pages = 1

    html_tables: dict[str, tuple[str, str]] = {}
    if ext == ".txt":
        engines_used.add("direct_text")
        page_texts.append((1, raw_bytes.decode("utf-8", errors="replace"), None, [], None, None))
    elif ext in {".html", ".htm"}:
        engines_used.add("html_parser")
        html_text, html_tables = _parse_html_safe(raw_bytes.decode("utf-8", errors="replace"))
        page_texts.append((1, html_text, None, [], None, None))
    elif ext == ".docx":
        lines: list[str] = []
        try:
            from docx import Document

            engines_used.add("python-docx")
            d = Document(str(file_path))
            lines = [p.text for p in d.paragraphs if p.text.strip()]
            for tbl in d.tables:
                for row in tbl.rows:
                    vals = [c.text.strip() for c in row.cells if c.text.strip()]
                    if vals:
                        lines.append(": ".join(vals[:2]) if len(vals) >= 2 else vals[0])
        except Exception:
            import xml.etree.ElementTree as ET
            import zipfile

            engines_used.add("docx-xml-fallback")
            ns = {"w": "http://schemas.openxmlformats.org/wordprocessingml/2006/main"}
            with zipfile.ZipFile(file_path, "r") as zf:
                xml_bytes = zf.read("word/document.xml")
            root = ET.fromstring(xml_bytes)
            for tbl in root.findall(".//w:tbl", ns):
                for tr in tbl.findall(".//w:tr", ns):
                    cells = []
                    for tc in tr.findall("./w:tc", ns):
                        txt = " ".join(t.text for t in tc.findall(".//w:t", ns) if t.text).strip()
                        if txt:
                            cells.append(txt)
                    if cells:
                        lines.append(": ".join(cells[:2]) if len(cells) >= 2 else cells[0])
            for p_el in root.findall(".//w:body/w:p", ns):
                txt = " ".join(t.text for t in p_el.findall(".//w:t", ns) if t.text).strip()
                if txt:
                    lines.append(txt)
        page_texts.append((1, "\n".join(lines), None, [], None, None))
    elif ext == ".pdf":
        import re as _re
        from pypdf import PdfReader

        fn_hint = normalize_filename(orig_name)
        allow_paddle_retry = (
            _OCR_ENGINE.is_paddle_available()
            and os.getenv("OCR_DISABLE_PADDLE_RETRY", "false").lower() != "true"
        )
        reader = PdfReader(str(file_path))
        actual_total_pages = len(reader.pages)
        pdfium_doc = None
        for p_i, page in enumerate(reader.pages):
            txt = (page.extract_text() or "").strip()
            conf = None
            page_tokens: list[OcrTokenBox] = []
            page_dims: tuple[int, int] | None = None
            pil_img = None
            kyc_filename_hint = any(
                h in fn_hint.doc_type_hints
                for h in (dt.PAN_CARD, dt.AADHAAR_CARD, dt.COMBINED_PAN_AADHAAR)
            )
            kyc_text_cue = bool(
                PAN_RE.search(txt.upper())
                or _re.search(r"(?i)(?:aadhaar|aadhar|uidai|permanent\s+account|income\s+tax|father.?s\s+name)", txt)
                or _re.search(r"\b[2-9]\d{3}[\s-]?\d{4}[\s-]?\d{4}\b", txt)
            )
            # Some mixed/card PDFs have a non-empty but useless text layer. Do not
            # treat that as readable KYC text: route the page through the existing
            # 300-DPI local OCR path when filename hints identify PAN/Aadhaar and
            # the text layer contains no KYC cue.
            text_layer_usable = bool(txt) and not (kyc_filename_hint and not kyc_text_cue)
            if text_layer_usable:
                engines_used.add("pypdf")
                # pypdf reads the text stream but has no word boxes for the gauge.
                if "cibil" in txt.lower() and "score" in txt.lower() and "commercial credit" not in txt.lower():
                    try:
                        import pdfplumber
                        with pdfplumber.open(file_path,pages=[p_i+1]) as source:
                            sheet=source.pages[0]
                            page_dims=(round(sheet.width),round(sheet.height))
                            page_tokens=[OcrTokenBox(word["text"],[word["x0"],word["top"],word["x1"],word["bottom"]])
                                         for word in sheet.extract_words()]
                    except Exception as exc:
                        doc_errs.append(f"PDF word coordinates unavailable ({type(exc).__name__})")
                page_texts.append((p_i + 1, txt, conf, page_tokens, page_dims, None))
            else:
                import pypdfium2 as pdfium

                if txt:
                    engines_used.add("pypdf_text_rejected_for_targeted_ocr")

                if pdfium_doc is None:
                    pdfium_doc = pdfium.PdfDocument(str(file_path))
                is_bureau_hint = any(
                    h in fn_hint.doc_type_hints
                    for h in (dt.COMMERCIAL_CIBIL, dt.PERSONAL_CIBIL, dt.COMMERCIAL_CRIF, dt.PERSONAL_CRIF)
                )
                render_scale = 1.6 if (len(reader.pages) >= 5 and p_i >= 2 and is_bureau_hint) else 2.2
                pil_img = pdfium_doc[p_i].render(scale=render_scale).to_pil()
                use_fast_tess = (
                    os.getenv("OCR_PDF_ENGINE", "auto").lower() == "tesseract"
                    or (len(reader.pages) >= 1 and _OCR_ENGINE.is_tesseract_available() and os.getenv("OCR_PDF_ENGINE", "auto").lower() != "paddleocr")
                )
                txt, conf, method, err, page_tokens, page_dims = _OCR_ENGINE.recognize_image_with_boxes(
                    pil_img, lang=lang, prefer_tesseract=use_fast_tess
                )
                engines_used.add(method)

                low_txt = txt.lower()
                is_bureau_or_reg = any(
                    h in fn_hint.doc_type_hints
                    for h in (
                        dt.UDYAM_CERTIFICATE,
                        dt.GST_CERTIFICATE,
                        dt.COMMERCIAL_CIBIL,
                        dt.PERSONAL_CIBIL,
                        dt.COMMERCIAL_CRIF,
                        dt.PERSONAL_CRIF,
                    )
                ) or any(
                    k in low_txt
                    for k in ("udyam", "gst reg", "goods and services tax", "cibil", "crif", "high mark", "credit information")
                )
                kyc_hint = (not is_bureau_or_reg) and (
                    any(h in fn_hint.doc_type_hints for h in (dt.PAN_CARD, dt.AADHAAR_CARD, dt.COMBINED_PAN_AADHAAR))
                    or any(k in low_txt for k in ("income tax", "incometax", "permanent account", "uidai", "aadhaar", "aadhar"))
                )

                # Orientation auto-fix on severely rotated / low-confidence KYC pages
                if not err and kyc_hint and (conf is None or conf < 0.42):
                    rot_img, angle = detect_and_fix_orientation(pil_img, _OCR_ENGINE.tesseract_cmd)
                    if angle != 0:
                        pil_img = rot_img
                        txt, conf, method, err, page_tokens, page_dims = _OCR_ENGINE.recognize_image_with_boxes(
                            pil_img, lang=lang, prefer_tesseract=use_fast_tess
                        )
                        engines_used.add(f"osd_rotate_{angle}")
                        low_txt = txt.lower()

                # A combined PAN/Aadhaar PDF may contain a sideways PAN card
                # whose OCR confidence is deceptively high because the page is
                # noisy. Recover it with the existing offline Tesseract path
                # even when Paddle retry is disabled or unavailable.
                pan_like_filename = any(
                    h in fn_hint.doc_type_hints for h in (dt.PAN_CARD, dt.COMBINED_PAN_AADHAAR)
                )
                if (
                    not err
                    and pan_like_filename
                    and not PAN_RE.search(txt.upper())
                    and len(txt.strip()) < 5000
                ):
                    for rot_deg in (90, 270, 180):
                        rot_cand = pil_img.rotate(rot_deg, expand=True)
                        r_txt, r_conf, r_method, r_err, r_tokens, r_dims = _OCR_ENGINE.recognize_image_with_boxes(
                            rot_cand, lang=lang, prefer_tesseract=True
                        )
                        r_upper = (r_txt or "").upper()
                        if not r_err and r_txt.strip() and (
                            PAN_RE.search(r_upper)
                            or _re.search(r"(?i)(?:PERMANENT\s+ACCOUNT|INCOME\s+TAX).{0,120}(?:PAN|NUMBER)", r_txt)
                        ):
                            pil_img = rot_cand
                            txt, conf, page_tokens, page_dims = r_txt, r_conf, r_tokens, r_dims
                            engines_used.add(f"kyc_rotate_{rot_deg}")
                            engines_used.add(r_method)
                            low_txt = r_txt.lower()
                            break

                # Multi-card segmentation ONLY when >= 2 sub-regions carry distinct readable card text
                segmented_cards = detect_card_regions(pil_img) if (not err and kyc_hint) else []
                multi_card_ocr: list[tuple[object, str, float | None, str, str | None, list[OcrTokenBox], tuple[int, int] | None]] = []
                if len(segmented_cards) >= 2:
                    for card_reg in segmented_cards:
                        r_res = _OCR_ENGINE.recognize_image_with_boxes(card_reg.image, lang=lang, prefer_tesseract=use_fast_tess)
                        multi_card_ocr.append((card_reg.image, *r_res))
                if len(multi_card_ocr) >= 2 and sum(1 for item in multi_card_ocr if len(item[1].strip()) >= 35) >= 2:
                    engines_used.add("opencv_card_segmentation")
                    for c_img, c_txt, c_conf, c_method, c_err, c_tokens, c_dims in multi_card_ocr:
                        engines_used.add(c_method)
                        if allow_paddle_retry and not c_err and (
                            (c_conf is not None and c_conf < 0.68) or not PAN_RE.search(c_txt)
                        ):
                            p_txt, p_conf, p_method, p_err, p_tokens, p_dims = _OCR_ENGINE.recognize_crop_paddle(c_img, max_width=700)
                            if not p_err and p_txt.strip() and ((p_conf or 0.0) >= (c_conf or 0.0) or PAN_RE.search(p_txt)):
                                c_txt, c_conf, c_tokens, c_dims = p_txt, p_conf, p_tokens, p_dims
                                engines_used.add(p_method)
                        page_texts.append((p_i + 1, c_txt, c_conf, c_tokens, c_dims, c_img))
                else:
                    # Targeted PaddleOCR retry ONLY where Tesseract struggles (including halftone/sideways PAN cards)
                    if allow_paddle_retry and not err:
                        is_pan_page = bool(PAN_RE.search(txt.upper())) or any(
                            k in low_txt for k in ("income tax", "incometax", "permanent account", "father's name", "fathers name")
                        )
                        needs_kyc_retry = kyc_hint and (
                            (conf is not None and conf < 0.68)
                            or is_pan_page
                            or (not PAN_RE.search(txt) and (dt.PAN_CARD in fn_hint.doc_type_hints or dt.COMBINED_PAN_AADHAAR in fn_hint.doc_type_hints))
                        )
                        if needs_kyc_retry:
                            import numpy as _np
                            from app.extractors.pan_extractor import PanExtractor as _PanExt
                            from app.extractors.base_extractor import ExtractionContext as _ExtCtx
                            _page_mean = float(_np.array(pil_img).mean())
                            if _page_mean < 248.0:
                                paddle_w = 1150 if is_pan_page else 750
                                p_txt, p_conf, p_method, p_err, p_tokens, p_dims = _OCR_ENGINE.recognize_crop_paddle(pil_img, max_width=paddle_w)
                                if not p_err and p_txt.strip() and (
                                    (p_conf or 0.0) >= (conf or 0.0) or PAN_RE.search(p_txt.upper())
                                ):
                                    txt, conf, page_tokens, page_dims = p_txt, p_conf, p_tokens, p_dims
                                    engines_used.add(p_method)
                                    low_txt = txt.lower()
                                # Rotated KYC card recovery when upright OCR yielded almost no text OR a sideways PAN card missed Name/Father's Name
                                _pan_missing_names = False
                                if PAN_RE.search(txt.upper()):
                                    _probe = _PanExt().extract(_ExtCtx(
                                        filename=orig_name, doc_type=dt.PAN_CARD, page_number=p_i + 1,
                                        text=txt, ocr_confidence=conf, tokens=page_tokens, page_dims=page_dims,
                                    ))
                                    _sem_found = {c.semanticField for c in _probe.candidates}
                                    _pan_missing_names = not ({"PROP_NAME", "PROP_FATHER_NAME"} <= _sem_found)
                                if (len(txt.strip()) < 25 and not PAN_RE.search(txt.upper())) or _pan_missing_names:
                                    for rot_deg in (90, 270, 180):
                                        rot_cand = pil_img.rotate(rot_deg, expand=True)
                                        r_txt, r_conf, r_method, r_err, r_tokens, r_dims = _OCR_ENGINE.recognize_crop_paddle(rot_cand, max_width=1150)
                                        r_low = (r_txt or "").lower()
                                        if not r_err and r_txt.strip():
                                            if _pan_missing_names:
                                                _r_probe = _PanExt().extract(_ExtCtx(
                                                    filename=orig_name, doc_type=dt.PAN_CARD, page_number=p_i + 1,
                                                    text=r_txt, ocr_confidence=r_conf, tokens=r_tokens, page_dims=r_dims,
                                                ))
                                                _r_sems = {c.semanticField for c in _r_probe.candidates}
                                                if {"PROP_PAN", "PROP_NAME", "PROP_FATHER_NAME"} <= _r_sems or (
                                                    "PROP_NAME" in _r_sems and "PROP_FATHER_NAME" in _r_sems
                                                ):
                                                    pil_img = rot_cand
                                                    txt, conf, page_tokens, page_dims = r_txt, r_conf, r_tokens, r_dims
                                                    engines_used.add(f"kyc_rotate_{rot_deg}")
                                                    engines_used.add(r_method)
                                                    low_txt = r_low
                                                    break
                                            elif (
                                                PAN_RE.search(r_txt.upper())
                                                or _re.search(r"\b\d{4}[\s:-]?\d{4}[\s:-]?\d{4}\b", r_txt)
                                                or any(k in r_low for k in ("income tax", "permanent account", "father's name", "government of india", "uidai"))
                                            ):
                                                pil_img = rot_cand
                                                txt, conf, page_tokens, page_dims = r_txt, r_conf, r_tokens, r_dims
                                                engines_used.add(f"kyc_rotate_{rot_deg}")
                                                engines_used.add(r_method)
                                                low_txt = r_low
                                                break
                            # Targeted left-column Aadhaar Back enhancement (English first; multi-script only if < 25 chars)
                            if (
                                ("address" not in low_txt and "સરનામું" not in txt and "पता" not in txt and not _re.search(r"\b[1-9]\d{5}\b", txt))
                                and (p_i >= 1 or "uidai" in low_txt or "unique identif" in low_txt or "xxxx" in low_txt or dt.AADHAAR_CARD in fn_hint.doc_type_hints or dt.COMBINED_PAN_AADHAAR in fn_hint.doc_type_hints)
                                and _OCR_ENGINE.is_tesseract_available()
                            ):
                                back_crop = enhance_for_ocr(crop_normalized_band(pil_img, 0.12, 0.90, 0.0, 0.75))
                                b_txt, _, b_method, b_err, _, _ = _OCR_ENGINE.recognize_image_with_boxes(
                                    back_crop, lang="eng", prefer_tesseract=True
                                )
                                if b_err or len(b_txt.strip()) < 25:
                                    b_txt2, _, b_method2, b_err2, _, _ = _OCR_ENGINE.recognize_image_with_boxes(
                                        back_crop, lang="eng+guj+hin", prefer_tesseract=True
                                    )
                                    if not b_err2 and len(b_txt2.strip()) > len((b_txt or "").strip()):
                                        b_txt, b_method, b_err = b_txt2, b_method2, b_err2
                                if not b_err and b_txt.strip():
                                    txt = f"{txt}\n--- AADHAAR_BACK_CROP ---\n{b_txt}"
                                    engines_used.add(b_method)
                        elif p_i == 0 and (
                            (
                                dt.PERSONAL_CIBIL in fn_hint.doc_type_hints
                                or "cibil" in low_txt
                                or "transunion" in low_txt
                                or "creditvision" in low_txt
                            )
                            and "commercial" not in low_txt
                            and not _re.search(r"\bcmr[-\s]?\d+\b", low_txt)
                            and "crif" not in low_txt
                        ):
                            has_cibil_score_line = any(
                                _re.search(r"(?<![-/])\b([3-8]\d{2}|900)\b(?![-/])", ln)
                                and not _re.search(r"(?:range|high\s*[rv]?[i1l]sk|low\s*[rv]?[i1l]sk|300.*900|\+00\s*900)", ln, _re.I)
                                for ln in txt.splitlines()
                                if ln.strip()
                            )
                            if (conf is None or conf < 0.72) or not has_cibil_score_line or not PAN_RE.search(txt.upper()):
                                y0_r, y1_r = 0.04, 0.62
                                cibil_band = crop_normalized_band(pil_img, y0_r, y1_r)
                                p_txt, p_conf, p_method, p_err, p_tokens, p_dims = _OCR_ENGINE.recognize_crop_paddle(
                                    cibil_band, max_width=750
                                )
                                if not p_err and p_txt.strip():
                                    y_off = int(pil_img.height * y0_r)
                                    sx = (cibil_band.width / p_dims[0]) if (p_dims and p_dims[0] > 0) else 1.0
                                    sy = (cibil_band.height / p_dims[1]) if (p_dims and p_dims[1] > 0) else 1.0
                                    mapped_tokens = [
                                        OcrTokenBox(
                                            text=tok.text,
                                            bbox=[
                                                round(tok.bbox[0] * sx, 2),
                                                round(tok.bbox[1] * sy + y_off, 2),
                                                round(tok.bbox[2] * sx, 2),
                                                round(tok.bbox[3] * sy + y_off, 2),
                                            ],
                                            confidence=tok.confidence,
                                        )
                                        for tok in p_tokens
                                        if len(tok.bbox) == 4
                                    ]
                                    tail_tokens = [t for t in page_tokens if len(t.bbox) == 4 and t.bbox[1] > pil_img.height * y1_r]
                                    page_tokens = mapped_tokens + tail_tokens
                                    page_dims = pil_img.size
                                    txt = f"{p_txt}\n--- FULL_PAGE_TESSERACT ---\n{txt}"
                                    conf = p_conf if p_conf is not None else conf
                                    engines_used.add(p_method)
                                    low_txt = txt.lower()
                        elif p_i == 0 and (
                            dt.COMMERCIAL_CRIF in fn_hint.doc_type_hints
                            or dt.PERSONAL_CRIF in fn_hint.doc_type_hints
                            or "crif" in low_txt
                            or "high mark" in low_txt
                        ):
                            skip_crif_retry = any(
                                k in low_txt for k in ("doesn't exist", "does not exist", "not exist in bur", "no hit")
                            ) or bool(_re.search(r"(?:doesn.?t|does\s+not|not)\s+exist.{0,12}(?:bur|bir)", low_txt))
                            cleaned_crif_txt = _re.sub(r"\b300\s*[-–to]+\s*900\b", " ", txt, flags=_re.I)
                            has_crif_score = bool(
                                _re.search(
                                    r"(?is)(?:crif\s+hm\s+score|perform\s+(?:commercial|consumer)|cb\s+score).{0,140}?(?<![-/.])\b(?:[3-8]\d{2}|900|na|nh)\b(?![-/.])",
                                    cleaned_crif_txt,
                                )
                            )
                            if not skip_crif_retry and not has_crif_score:
                                crop_img = crop_normalized_band(pil_img, 0.22, 0.58)
                                c_txt, _, c_method, c_err, _, _ = _OCR_ENGINE.recognize_crop_paddle(crop_img, max_width=700)
                                if not c_err and c_txt.strip():
                                    txt = f"{txt}\n--- CROP_OCR ---\n{c_txt}"
                                    engines_used.add(c_method)
                            if not skip_crif_retry and not _re.search(r"(?i)(?:issue\s*date|date\s*of\s*issue)\s*[:\-]?\s*\d{1,2}[/\-.]", txt):
                                raw_corner = crop_normalized_band(pil_img, 0.00, 0.22, 0.50, 1.00)
                                hdr_crop = enhance_for_ocr(raw_corner)
                                h_txt, _, h_method, h_err, _, _ = _OCR_ENGINE.recognize_image_with_boxes(hdr_crop, lang="eng", prefer_tesseract=True)
                                if (h_err or not _re.search(r"\b\d{1,2}[/\-.]\d{1,2}[/\-.]\d{4}\b", h_txt)) and allow_paddle_retry:
                                    p_htxt, _, p_hmethod, p_herr, _, _ = _OCR_ENGINE.recognize_crop_paddle(raw_corner, max_width=500)
                                    if not p_herr and p_htxt.strip():
                                        h_txt, h_method = p_htxt, p_hmethod
                                if h_txt and h_txt.strip():
                                    txt = f"{txt}\n--- CRIF_HEADER_CROP ---\n{h_txt}"
                                    engines_used.add(h_method)
                        elif p_i == 0 and (
                            dt.GST_CERTIFICATE in fn_hint.doc_type_hints
                            or "gst reg" in low_txt
                            or "goods and services tax" in low_txt
                        ) and not _re.search(r"(?is)period\s+of\s+va[il]+dity.*?\d{1,2}[/\-.](?:\d{1,2}|[A-Za-z]{3})[/\-.]\d{4}", txt):
                            # Fast Tesseract on enhanced validity band (~0.5s); PaddleOCR ONLY if still missing a date
                            g_band = crop_normalized_band(pil_img, 0.50, 0.94)
                            g_txt, _, g_method, g_err, _, _ = _OCR_ENGINE.recognize_image_with_boxes(enhance_for_ocr(g_band), lang="eng", prefer_tesseract=True)
                            if (g_err or not _re.search(r"\b\d{1,2}[/\-.](?:\d{1,2}|[A-Za-z]{3})[/\-.]\d{4}\b", g_txt)) and allow_paddle_retry:
                                p_gtxt, _, p_gmethod, p_gerr, _, _ = _OCR_ENGINE.recognize_crop_paddle(
                                    crop_normalized_band(pil_img, 0.55, 0.92), max_width=650
                                )
                                if not p_gerr and p_gtxt.strip():
                                    g_txt, g_method, g_err = p_gtxt, p_gmethod, p_gerr
                            if not g_err and g_txt.strip():
                                txt = f"{txt}\n--- CROP_OCR ---\n{g_txt}"
                                engines_used.add(g_method)
                        elif p_i <= 1 and (
                            dt.UDYAM_CERTIFICATE in fn_hint.doc_type_hints or "udyam" in low_txt
                        ) and _re.search(r"(?i)(?:national\s*industry\s*classification|\bnic\s*[245]\s*digit\b)", txt) and not _re.search(r"\b\d{5}\b", txt):
                            crop_img = crop_normalized_band(pil_img, 0.45, 0.92)
                            c_txt, _, c_method, c_err, _, _ = _OCR_ENGINE.recognize_crop_paddle(crop_img, max_width=700)
                            if not c_err and c_txt.strip():
                                txt = f"{txt}\n--- CROP_OCR ---\n{c_txt}"
                                engines_used.add(c_method)

                    logger.info("job=%s doc=%s page=%d engine=%s chars=%d boxes=%d", job_id, orig_name, p_i + 1, ",".join(sorted(engines_used)), len(txt), len(page_tokens))
                    if err:
                        failed_pages += 1
                        doc_errs.append(err)
                    page_texts.append((p_i + 1, txt, conf, page_tokens, page_dims, pil_img))
    elif ext in {".png", ".jpg", ".jpeg", ".tiff", ".bmp"}:
        from PIL import Image, ImageOps

        fn_hint = normalize_filename(orig_name)
        txt, conf, method, err, page_tokens, page_dims = _OCR_ENGINE.recognize_image_with_boxes(file_path, lang=lang)
        engines_used.add(method)
        with Image.open(file_path) as im:
            im_rgb = ImageOps.exif_transpose(im).convert("RGB").copy()
        kyc_hint = any(h in fn_hint.doc_type_hints for h in (dt.PAN_CARD, dt.AADHAAR_CARD, dt.COMBINED_PAN_AADHAAR)) or any(
            k in txt.lower() for k in ("income tax", "incometax", "permanent account", "uidai", "aadhaar", "aadhar")
        )
        if not err and kyc_hint and (conf is None or conf < 0.42):
            rot_img, angle = detect_and_fix_orientation(im_rgb, _OCR_ENGINE.tesseract_cmd)
            if angle != 0:
                im_rgb = rot_img
                txt, conf, method, err, page_tokens, page_dims = _OCR_ENGINE.recognize_image_with_boxes(im_rgb, lang=lang)
                engines_used.add(f"osd_rotate_{angle}")

        segmented_cards = detect_card_regions(im_rgb) if (not err and kyc_hint) else []
        if len(segmented_cards) >= 2:
            engines_used.add("opencv_card_segmentation")
            for card_reg in segmented_cards:
                c_img = card_reg.image
                c_txt, c_conf, c_method, c_err, c_tokens, c_dims = _OCR_ENGINE.recognize_image_with_boxes(c_img, lang=lang)
                engines_used.add(c_method)
                if (
                    not c_err
                    and _OCR_ENGINE.is_paddle_available()
                    and os.getenv("OCR_DISABLE_PADDLE_RETRY", "false").lower() != "true"
                    and ((c_conf is not None and c_conf < 0.68) or not PAN_RE.search(c_txt))
                ):
                    p_txt, p_conf, p_method, p_err, p_tokens, p_dims = _OCR_ENGINE.recognize_crop_paddle(c_img, max_width=700)
                    if not p_err and p_txt.strip() and ((p_conf or 0.0) >= (c_conf or 0.0) or PAN_RE.search(p_txt)):
                        c_txt, c_conf, c_tokens, c_dims = p_txt, p_conf, p_tokens, p_dims
                        engines_used.add(p_method)
                page_texts.append((1, c_txt, c_conf, c_tokens, c_dims, c_img))
        else:
            if (
                not err
                and _OCR_ENGINE.is_paddle_available()
                and os.getenv("OCR_DISABLE_PADDLE_RETRY", "false").lower() != "true"
                and (conf is not None and conf < 0.68)
                and kyc_hint
            ):
                p_txt, p_conf, p_method, p_err, p_tokens, p_dims = _OCR_ENGINE.recognize_crop_paddle(im_rgb, max_width=700)
                if not p_err and p_txt.strip() and ((p_conf or 0.0) >= (conf or 0.0) or PAN_RE.search(p_txt)):
                    txt, conf, page_tokens, page_dims = p_txt, p_conf, p_tokens, p_dims
                    engines_used.add(p_method)
            if err:
                failed_pages = 1
                doc_errs.append(err)
            page_texts.append((1, txt, conf, page_tokens, page_dims, im_rgb))

    page_types: list[str] = []
    page_classifications: list[PageClassification] = []
    all_candidates: list[SemanticCandidate] = []
    all_credit_facts: list[CreditReportFacts] = []
    all_background_facts: list[BackgroundFacts] = []
    all_warnings: list[str] = []
    total_chars = 0
    for p_num, p_txt, p_conf, p_tokens, p_dims, reg_img in page_texts:
        total_chars += len(p_txt)
        p_cls = classify_page(p_txt, p_num, filename=orig_name)
        page_classifications.append(p_cls)
        for sig in p_cls.matchedSignals:
            if sig.startswith("filename_mismatch:"):
                all_warnings.append(f"page {p_num}: {sig}")
        if p_cls.documentType != "UNKNOWN":
            page_types.append(p_cls.documentType)
            for d_t in p_cls.detectedTypes:
                if d_t not in page_types:
                    page_types.append(d_t)
        bundle = extract_page_bundle(
            p_cls.documentType,
            p_txt,
            p_num,
            p_conf,
            filename=orig_name,
            detected_types=p_cls.detectedTypes,
            html_tables=html_tables if p_num == 1 else None,
            tokens=p_tokens,
            page_dims=p_dims,
        )

        if p_cls.documentType == dt.PERSONAL_CIBIL:
            from app.ocr.cibil_retry import recover
            try:
                recover(bundle, file_path, p_num, p_txt, reg_img, _OCR_ENGINE)
            except Exception as exc:
                all_warnings.append(f"Page {p_num}: CIBIL regional OCR failed ({type(exc).__name__})")

        # PAN DOB targeted multi-variant consensus check ONLY when DOB is still missing
        is_pan_region = dt.PAN_CARD in ([p_cls.documentType] + list(p_cls.detectedTypes))
        has_pan_dob = any(c.semanticField == "PROP_DOB" and c.documentType == dt.PAN_CARD for c in bundle.candidates)
        if is_pan_region and reg_img is not None and not has_pan_dob:
            tpl_reg = get_template_registry().detect_pan_template(p_txt)
            dob_res = verify_pan_dob_region(
                reg_img,
                template_region=tpl_reg.relative_field_regions.get("PAN_DOB"),
                ocr_engine=_OCR_ENGINE,
                use_paddle_on_disagreement=(os.getenv("OCR_DISABLE_PADDLE_RETRY", "false").lower() != "true"),
            )
            if dob_res.status == "VERIFIED" and dob_res.verified_dob and not has_pan_dob:
                bundle.candidates.append(
                    make_candidate(
                        "PROP_DOB", "PROPRIETOR", dob_res.verified_dob, p_num,
                        f"DOB verified across multi-variant crop ({','.join(dob_res.engines_used)})",
                        "MULTI_VARIANT_VERIFIED", dt.PAN_CARD, dob_res.confidence,
                        bounding_box=dob_res.crop_bbox, source_label="Date of Birth",
                        template_id=tpl_reg.template_id, card_type=tpl_reg.card_type,
                        ocr_engine=",".join(dob_res.engines_used), semantic_label="PAN_DOB",
                    )
                )
            elif dob_res.status == "REVIEW_REQUIRED" and dob_res.candidates and not has_pan_dob:
                all_warnings.append(dob_res.warning or "PAN DOB OCR variants disagreed")
                for d_opt in dob_res.candidates:
                    bundle.candidates.append(
                        make_candidate(
                            "PROP_DOB", "PROPRIETOR", d_opt, p_num,
                            f"Ambiguous multi-variant DOB candidate: {d_opt}",
                            "MULTI_VARIANT_DISAGREEMENT", dt.PAN_CARD, dob_res.confidence,
                            bounding_box=dob_res.crop_bbox, validation_status="REVIEW_REQUIRED",
                            source_label="Date of Birth", template_id=tpl_reg.template_id,
                            card_type=tpl_reg.card_type, ocr_engine=",".join(dob_res.engines_used),
                            semantic_label="PAN_DOB",
                        )
                    )

        engine_str = ",".join(sorted(engines_used)) if engines_used else "direct"
        for c in bundle.candidates:
            if not c.ocrEngine:
                c.ocrEngine = engine_str
        all_candidates.extend(bundle.candidates)
        all_credit_facts.extend(bundle.credit_facts)
        all_background_facts.extend(bundle.background_facts)
        all_warnings.extend(bundle.warnings)

    if dt.PAN_CARD in page_types and dt.AADHAAR_CARD in page_types:
        doc_type = dt.COMBINED_PAN_AADHAAR
    else:
        doc_type = Counter(page_types).most_common(1)[0][0] if page_types else "UNKNOWN"
    # Bureau reports (CIBIL/CRIF) must never emit PAN_CARD/AADHAAR_CARD candidates from appendix/legend pages
    if doc_type in {dt.PERSONAL_CIBIL, dt.COMMERCIAL_CIBIL, dt.PERSONAL_CRIF, dt.COMMERCIAL_CRIF}:
        all_candidates = [
            c for c in all_candidates
            if c.documentType not in {dt.PAN_CARD, dt.AADHAAR_CARD, dt.AADHAAR_FRONT, dt.AADHAAR_BACK}
        ]
    duration_ms = round((time.perf_counter() - started) * 1000.0, 2)
    result = InternalDocumentResult(
        documentId=f"doc-{idx}",
        filename=orig_name,
        documentType=doc_type,
        totalPages=actual_total_pages,
        processedPages=max(0, actual_total_pages - failed_pages),
        failedPages=failed_pages,
        textChars=total_chars,
        ocrEngine=",".join(sorted(engines_used)) if engines_used else "direct",
        processingDurationMs=duration_ms,
        candidates=all_candidates,
        pageClassifications=page_classifications,
        creditReportFacts=merge_document_credit_facts(all_credit_facts),
        backgroundFacts=all_background_facts,
        warnings=list(dict.fromkeys(all_warnings)),
        errors=doc_errs,
    )
    with _LOCK:
        _OCR_CACHE[cache_key] = result
    return result


def _run_job(job_id: str, saved_files: list[tuple[str, Path]], lang: str) -> None:
    docs: list[InternalDocumentResult] = []
    errors: list[str] = []
    try:
        with _LOCK:
            _JOBS[job_id]["status"] = "PROCESSING"
        for idx, (orig_name, file_path) in enumerate(saved_files, start=1):
            with _LOCK:
                if _JOBS[job_id]["cancelled"]:
                    _JOBS[job_id]["status"] = "CANCELLED"
                    return
            res = _process_single_document(idx, orig_name, file_path, lang, job_id)
            docs.append(res)
            errors.extend(res.errors)
            with _LOCK:
                _JOBS[job_id]["processedDocuments"] = idx

        with _LOCK:
            if _JOBS[job_id]["cancelled"]:
                _JOBS[job_id]["status"] = "CANCELLED"
            else:
                _JOBS[job_id]["status"] = "COMPLETED"
                _JOBS[job_id]["result"] = InternalJobResult(
                    jobId=job_id,
                    status="COMPLETED",
                    documents=docs,
                    errors=errors,
                )
    except Exception as exc:
        with _LOCK:
            _JOBS[job_id]["status"] = "FAILED"
            _JOBS[job_id]["error"] = str(exc)


@router.post("/jobs", response_model=InternalJobStatus, status_code=202)
async def create_job(
    files: Annotated[list[UploadFile], File()],
    idempotency_key: Annotated[str | None, Form()] = None,
    ocr_lang: Annotated[str, Form()] = "eng",
) -> InternalJobStatus:
    with _LOCK:
        if idempotency_key:
            for existing in _JOBS.values():
                if existing.get("idempotencyKey") == idempotency_key:
                    return InternalJobStatus(
                        jobId=existing["jobId"],
                        status=existing["status"],
                        idempotencyKey=existing["idempotencyKey"],
                        totalDocuments=existing["totalDocuments"],
                        processedDocuments=existing["processedDocuments"],
                        error=existing["error"],
                    )

    job_id = f"job-{uuid.uuid4().hex[:12]}"
    job_dir = _TMP_DIR / job_id
    job_dir.mkdir(parents=True, exist_ok=True)
    saved_files: list[tuple[str, Path]] = []
    for idx, up in enumerate(files):
        safe_name = Path(up.filename or f"doc_{idx}").name
        target = job_dir / f"{idx}_{safe_name}"
        target.write_bytes(await up.read())
        await up.close()
        saved_files.append((safe_name, target))

    with _LOCK:
        _JOBS[job_id] = {
            "jobId": job_id,
            "status": "QUEUED",
            "idempotencyKey": idempotency_key,
            "totalDocuments": len(saved_files),
            "processedDocuments": 0,
            "cancelled": False,
            "result": None,
            "error": None,
        }

    threading.Thread(target=_run_job, args=(job_id, saved_files, ocr_lang), daemon=True).start()
    return InternalJobStatus(
        jobId=job_id,
        status="QUEUED",
        idempotencyKey=idempotency_key,
        totalDocuments=len(saved_files),
        processedDocuments=0,
        error=None,
    )


@router.get("/jobs/{jobId}", response_model=InternalJobStatus)
async def get_job_status(jobId: str) -> InternalJobStatus:
    with _LOCK:
        job = _JOBS.get(jobId)
        if not job:
            raise HTTPException(404, "Job not found")
        return InternalJobStatus(
            jobId=jobId,
            status=job["status"],
            idempotencyKey=job["idempotencyKey"],
            totalDocuments=job["totalDocuments"],
            processedDocuments=job["processedDocuments"],
            error=job["error"],
        )


@router.get("/jobs/{jobId}/result", response_model=InternalJobResult)
async def get_job_result(jobId: str) -> InternalJobResult:
    with _LOCK:
        job = _JOBS.get(jobId)
        if not job:
            raise HTTPException(404, "Job not found")
        if job["status"] != "COMPLETED" or job["result"] is None:
            raise HTTPException(409, f"Job is in state {job['status']}")
        return job["result"]


@router.post("/jobs/{jobId}/cancel", response_model=InternalJobStatus)
async def cancel_job(jobId: str) -> InternalJobStatus:
    with _LOCK:
        job = _JOBS.get(jobId)
        if not job:
            raise HTTPException(404, "Job not found")
        job["cancelled"] = True
        if job["status"] in {"QUEUED", "PROCESSING"}:
            job["status"] = "CANCELLED"
        return InternalJobStatus(
            jobId=jobId,
            status=job["status"],
            idempotencyKey=job["idempotencyKey"],
            totalDocuments=job["totalDocuments"],
            processedDocuments=job["processedDocuments"],
            error=job["error"],
        )


_FIELD_CODE_SEMANTICS: dict[str, set[str]] = {
    "FNAME'": {"FIRM_NAME"},
    "FMOBNO'": {"FIRM_MOBILE"},
    "FEMAILID'": {"FIRM_EMAIL"},
    "FRADD'": {"FIRM_REG_ADDRESS"},
    "FFADD'": {"FIRM_FACTORY_ADDRESS", "FIRM_REG_ADDRESS"},
    "FACTIVITY'": {"FIRM_ACTIVITY"},
    "FGST'": {"FIRM_GSTIN"},
    "FGSTDATE'": {"FIRM_GST_DATE"},
    "FPAN'": {"FIRM_PAN"},
    "FUDYAM'": {"FIRM_UDYAM"},
    "FUDYAMDATE'": {"FIRM_UDYAM_DATE"},
    "FCCIBIL'": {"COMM_CIBIL_RANK"},
    "FCDATE'": {"COMM_CIBIL_DATE"},
    "FCRIF'": {"COMM_CRIF_SCORE"},
    "FCRIFDATE'": {"COMM_CRIF_DATE"},
    "PROPNAME'": {"PROP_NAME"},
    "PROPFANAME'": {"PROP_FATHER_NAME"},
    "PROPADD'": {"PROP_ADDRESS"},
    "PROPPAN'": {"PROP_PAN"},
    "PROPDOB'": {"PROP_DOB"},
    "PROPADHAR'": {"PROP_AADHAAR"},
    "PCIBIL'": {"PERS_CIBIL_SCORE"},
    "PCIBILDATE'": {"PERS_CIBIL_DATE"},
    "PCRIF'": {"PERS_CRIF_SCORE"},
    "PCRIFDATE'": {"PERS_CRIF_DATE"},
}


@router.post("/render-page")
async def render_page_png(
    file: Annotated[UploadFile, File()],
    page_number: Annotated[int, Form()] = 1,
    scale: Annotated[float, Form()] = 1.6,
) -> Response:
    """Render a single page of an uploaded PDF or image as PNG (cached, never re-OCRs)."""
    raw_bytes = await file.read()
    await file.close()
    safe_name = Path(file.filename or "doc.pdf").name
    ext = Path(safe_name).suffix.lower()
    if page_number < 1:
        raise HTTPException(400, "page_number must be >= 1")
    bounded_scale = max(0.8, min(2.5, scale))
    cache_key = f"{hashlib.sha256(raw_bytes).hexdigest()}:{page_number}:{bounded_scale:.2f}"
    with _LOCK:
        hit = _PAGE_RENDER_CACHE.get(cache_key)
    if hit is not None:
        png_bytes, pw, ph = hit
        return Response(
            content=png_bytes,
            media_type="image/png",
            headers={"X-Page-Width": str(pw), "X-Page-Height": str(ph)},
        )

    tmp_file = _TMP_DIR / f"render-{uuid.uuid4().hex[:10]}{ext}"
    try:
        tmp_file.write_bytes(raw_bytes)
        if ext == ".pdf":
            import pypdfium2 as pdfium

            pdf = pdfium.PdfDocument(str(tmp_file))
            try:
                if page_number > len(pdf):
                    raise HTTPException(400, f"Requested page {page_number} exceeds {len(pdf)} pages")
                pil_img = pdf[page_number - 1].render(scale=bounded_scale).to_pil()
            finally:
                pdf.close()
        elif ext in {".png", ".jpg", ".jpeg", ".tiff", ".bmp"}:
            from PIL import Image, ImageOps

            with Image.open(tmp_file) as im:
                pil_img = ImageOps.exif_transpose(im).convert("RGB").copy()
        else:
            raise HTTPException(400, f"Page image preview unsupported for extension {ext}")

        buf = io.BytesIO()
        pil_img.save(buf, format="PNG")
        png_bytes = buf.getvalue()
        pw, ph = pil_img.size
        with _LOCK:
            if len(_PAGE_RENDER_CACHE) >= 64:
                oldest = next(iter(_PAGE_RENDER_CACHE))
                _PAGE_RENDER_CACHE.pop(oldest, None)
            _PAGE_RENDER_CACHE[cache_key] = (png_bytes, pw, ph)
        return Response(
            content=png_bytes,
            media_type="image/png",
            headers={"X-Page-Width": str(pw), "X-Page-Height": str(ph)},
        )
    finally:
        tmp_file.unlink(missing_ok=True)


@router.post("/reextract-field")
async def reextract_field(
    file: Annotated[UploadFile, File()],
    field_code: Annotated[str, Form()],
    page_number: Annotated[int | None, Form()] = None,
    bbox: Annotated[str | None, Form()] = None,
    ocr_lang: Annotated[str, Form()] = "eng",
) -> dict:
    """Targeted single-field / single-page re-extraction reusing cached OCR when sufficient."""
    started = time.perf_counter()
    raw_bytes = await file.read()
    await file.close()
    safe_name = Path(file.filename or "doc.pdf").name
    ext = Path(safe_name).suffix.lower()
    target_semantics = _FIELD_CODE_SEMANTICS.get(field_code.strip().upper(), set())
    target_page = page_number or 1
    doc_hash = hashlib.sha256(raw_bytes).hexdigest()
    cache_key = (doc_hash, ocr_lang, safe_name)

    if not bbox:
        with _LOCK:
            cached_doc = _OCR_CACHE.get(cache_key)
            if cached_doc is None:
                cached_doc = _OCR_CACHE.get(f"{doc_hash}:{ocr_lang}")
        if cached_doc is not None and cached_doc.candidates:
            hits = [
                c for c in cached_doc.candidates
                if (not target_semantics or c.semanticField in target_semantics)
                and (page_number is None or c.pageNumber == page_number)
            ]
            if hits:
                return {
                    "fieldCode": field_code,
                    "filename": safe_name,
                    "pageNumber": page_number or hits[0].pageNumber,
                    "candidates": [h.model_dump() for h in hits],
                    "warnings": list(cached_doc.warnings),
                    "durationMs": round((time.perf_counter() - started) * 1000.0, 2),
                    "reusedCache": True,
                }

    tmp_file = _TMP_DIR / f"reext-{uuid.uuid4().hex[:10]}{ext}"
    try:
        tmp_file.write_bytes(raw_bytes)
        p_txt = ""
        p_conf = None
        p_tokens: list[OcrTokenBox] = []
        p_dims: tuple[int, int] | None = None
        html_tables: dict[str, tuple[str, str]] = {}

        if ext == ".txt":
            p_txt = raw_bytes.decode("utf-8", errors="replace")
        elif ext in {".html", ".htm"}:
            p_txt, html_tables = _parse_html_safe(raw_bytes.decode("utf-8", errors="replace"))
        elif ext == ".docx":
            from docx import Document

            d = Document(str(tmp_file))
            p_txt = "\n".join(p.text for p in d.paragraphs if p.text.strip())
        elif ext == ".pdf":
            from pypdf import PdfReader

            reader = PdfReader(str(tmp_file))
            if target_page < 1 or target_page > len(reader.pages):
                target_page = 1
            txt_layer = (reader.pages[target_page - 1].extract_text() or "").strip() if not bbox else ""
            if txt_layer:
                p_txt = txt_layer
            else:
                import pypdfium2 as pdfium

                pdf = pdfium.PdfDocument(str(tmp_file))
                try:
                    pil_img = pdf[target_page - 1].render(scale=2.2).to_pil()
                finally:
                    pdf.close()
                if bbox:
                    coords = [float(x) for x in bbox.split(",") if x.strip()]
                    if len(coords) == 4:
                        x0 = max(0, int(coords[0]) - 15)
                        y0 = max(0, int(coords[1]) - 15)
                        x1 = min(pil_img.width, int(coords[2]) + 15)
                        y1 = min(pil_img.height, int(coords[3]) + 15)
                        if x1 > x0 + 10 and y1 > y0 + 10:
                            pil_img = pil_img.crop((x0, y0, x1, y1))
                enhanced = enhance_for_ocr(pil_img)
                p_txt, p_conf, _, _, p_tokens, p_dims = _OCR_ENGINE.recognize_image_with_boxes(
                    enhanced, lang=ocr_lang, prefer_tesseract=True
                )
                if _OCR_ENGINE.is_paddle_available() and (len(p_txt.strip()) < 20 or (p_conf is not None and p_conf < 0.65)):
                    pt, pc, _, pe, ptok, pdim = _OCR_ENGINE.recognize_crop_paddle(pil_img, max_width=800)
                    if not pe and pt.strip():
                        p_txt, p_conf, p_tokens, p_dims = pt, pc, ptok, pdim
        elif ext in {".png", ".jpg", ".jpeg", ".tiff", ".bmp"}:
            from PIL import Image, ImageOps

            with Image.open(tmp_file) as im:
                pil_img = ImageOps.exif_transpose(im).convert("RGB").copy()
            enhanced = enhance_for_ocr(pil_img)
            p_txt, p_conf, _, _, p_tokens, p_dims = _OCR_ENGINE.recognize_image_with_boxes(
                enhanced, lang=ocr_lang, prefer_tesseract=True
            )
            if _OCR_ENGINE.is_paddle_available() and (len(p_txt.strip()) < 20 or (p_conf is not None and p_conf < 0.65)):
                pt, pc, _, pe, ptok, pdim = _OCR_ENGINE.recognize_crop_paddle(pil_img, max_width=800)
                if not pe and pt.strip():
                    p_txt, p_conf, p_tokens, p_dims = pt, pc, ptok, pdim

        p_cls = classify_page(p_txt, target_page, filename=safe_name)
        bundle = extract_page_bundle(
            p_cls.documentType,
            p_txt,
            target_page,
            p_conf,
            filename=safe_name,
            detected_types=p_cls.detectedTypes,
            html_tables=html_tables if target_page == 1 else None,
            tokens=p_tokens,
            page_dims=p_dims,
        )
        matched = [c for c in bundle.candidates if not target_semantics or c.semanticField in target_semantics]
        chosen = matched if matched else bundle.candidates
        return {
            "fieldCode": field_code,
            "filename": safe_name,
            "pageNumber": target_page,
            "candidates": [c.model_dump() for c in chosen],
            "warnings": list(bundle.warnings),
            "durationMs": round((time.perf_counter() - started) * 1000.0, 2),
            "reusedCache": False,
        }
    finally:
        tmp_file.unlink(missing_ok=True)


@router.post("/ocr-image")
async def ocr_embedded_image(
    file: Annotated[UploadFile, File()],
    ocr_lang: Annotated[str, Form()] = "eng",
) -> dict:
    """Lightweight targeted OCR endpoint for validated embedded images inside HTML reports."""
    raw_bytes = await file.read()
    await file.close()
    if not raw_bytes or len(raw_bytes) > 5 * 1024 * 1024:
        raise HTTPException(status_code=400, detail="Embedded image must be non-empty and <= 5 MB")
    safe_name = Path(file.filename or "embedded.png").name
    ext = Path(safe_name).suffix.lower()
    if ext not in {".png", ".jpg", ".jpeg", ".bmp", ".tiff"}:
        raise HTTPException(status_code=400, detail=f"Unsupported embedded image extension: {ext}")

    tmp_file = _TMP_DIR / f"emb-{uuid.uuid4().hex[:10]}{ext}"
    try:
        tmp_file.write_bytes(raw_bytes)
        from PIL import Image, ImageOps

        with Image.open(tmp_file) as im:
            pil_img = ImageOps.exif_transpose(im).convert("RGB").copy()
        enhanced = enhance_for_ocr(pil_img)
        txt, conf, engine_used, err, _, _ = _OCR_ENGINE.recognize_image_with_boxes(
            enhanced, lang=ocr_lang, prefer_tesseract=True
        )
        if _OCR_ENGINE.is_paddle_available() and (len((txt or "").strip()) < 10 or (conf is not None and conf < 0.65)):
            pt, pc, peng, pe, _, _ = _OCR_ENGINE.recognize_crop_paddle(pil_img, max_width=800)
            if not pe and (pt or "").strip():
                txt, conf, engine_used, err = pt, pc, peng, pe
        return {
            "filename": safe_name,
            "text": (txt or "").strip(),
            "confidence": conf,
            "ocrEngine": engine_used,
            "error": err,
        }
    finally:
        tmp_file.unlink(missing_ok=True)
