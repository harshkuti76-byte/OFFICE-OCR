"""Multi-signal content + filename + trained NB classifier with mismatch detection."""

from __future__ import annotations

import re

from app.classification import document_types as dt
from app.classification.classification_rules import COMPILED_RULES
from app.classification.filename_normalizer import FilenameHint, normalize_filename
from app.classification.model_classifier import FilenameContentNaiveBayes
from app.schemas.extraction_result import PageClassification

_MIN_PRIMARY_SCORE = 2.0
_MIN_MULTI_TYPE_SCORE = 3.0
_SUPPORTING_LABELS = re.compile(
    r"(?im)^\s*(?:firm name|fname'|proprietor name|propname'|propfaname'|borrower name)\s*[:\-]"
)

_TRAINED_CLASSIFIER = FilenameContentNaiveBayes.load()


def score_page_text(text: str, filename: str = "", hint: FilenameHint | None = None) -> tuple[dict[str, float], dict[str, list[str]]]:
    scores: dict[str, float] = {}
    signals: dict[str, list[str]] = {}
    if not text or not text.strip():
        return scores, signals

    low = text.lower()
    if hint is None and filename:
        hint = normalize_filename(filename)
    norm_tokens = set(hint.tokens) if hint else set()

    for doc_type, strong_pats, mod_pats, neg_pats in COMPILED_RULES:
        score = 0.0
        matched: list[str] = []
        for pat in strong_pats:
            m = pat.search(text)
            if m:
                score += 3.0
                matched.append(m.group(0).strip()[:40])
        for pat in mod_pats:
            m = pat.search(text)
            if m:
                score += 1.0
                matched.append(m.group(0).strip()[:40])
        for pat in neg_pats:
            if pat.search(text):
                score -= 3.5

        if doc_type == dt.PERSONAL_CIBIL and "cibil" in low and score == 0.0:
            if "commercial" not in low and "cmr" not in low:
                score = 2.0
                matched.append("cibil")
        elif doc_type == dt.COMMERCIAL_CIBIL and "cibil" in low and ("commercial" in low or "cmr" in low) and score < 2.0:
            score = max(score, 2.5)
            matched.append("cibil+commercial")
        elif doc_type == dt.COMMERCIAL_CRIF and ("crif" in low or "high mark" in low):
            has_consumer_cues = any(
                k in low for k in ("perform consumer", "consumer credit report", "gender:", "dob/age", "group account summary")
            )
            if not has_consumer_cues and any(
                k in low for k in ("commercial", "perform commercial", "borrower", "enterprise", "industries", "pvt ltd", "llp", "proprietorship", "gstin", "crif hm")
            ):
                score = max(score, 2.5)
                matched.append("crif+commercial_context")
            elif (
                not has_consumer_cues
                and "crif" in norm_tokens
                and hint
                and hint.report_scope_hint == "COMMERCIAL"
            ):
                score += 1.5
                matched.append("filename_commercial_hint")
        elif doc_type == dt.PERSONAL_CRIF and ("crif" in low or "high mark" in low) and "commercial" not in low:
            if any(k in low for k in ("consumer", "perform consumer", "individual", "date of birth", "dob/age", "dob", "father", "gender", "group account summary")):
                score = max(score, 2.5)
                matched.append("crif+personal_context")
        elif doc_type == dt.AADHAAR_CARD and score < _MIN_PRIMARY_SCORE:
            # Scanned Aadhaar photocopies often garble the top "Aadhaar" header but retain the 16-digit UIDAI VID
            if re.search(r"(?i)\bvid\s*[:\-]\s*(?:[x*\d]{4}[\s-]?){4}", text):
                score = max(score, 3.0)
                matched.append("aadhaar_vid_16digit")

        # Normalized filename tokens act as supporting signal (<= 1.5), NEVER overriding content
        if score >= _MIN_PRIMARY_SCORE and hint:
            if doc_type in hint.doc_type_hints:
                score += 1.0
                matched.append(f"filename_hint:{doc_type}")
            elif doc_type == dt.AADHAAR_CARD and dt.COMBINED_PAN_AADHAAR in hint.doc_type_hints:
                score += 1.0
            elif doc_type == dt.PAN_CARD and dt.COMBINED_PAN_AADHAAR in hint.doc_type_hints:
                score += 1.0

        if score >= _MIN_PRIMARY_SCORE:
            scores[doc_type] = score
            signals[doc_type] = matched

    return scores, signals


def classify_page(text: str, page_number: int = 1, filename: str = "") -> PageClassification:
    hint = normalize_filename(filename) if filename else None
    if hint and hint.extension == ".docx" and any(k in hint.tokens for k in ("review", "proposal")):
        return PageClassification(
            pageNumber=page_number,
            documentType=dt.SUPPORTING_DOCUMENT,
            detectedTypes=[dt.SUPPORTING_DOCUMENT],
            confidence=0.85,
            matchedSignals=["review_proposal_docx"],
        )
    scores, signals = score_page_text(text, filename=filename, hint=hint)

    # Check trained generalizable model prediction as fallback when rules yield nothing
    if not scores:
        if text and _SUPPORTING_LABELS.search(text):
            return PageClassification(
                pageNumber=page_number,
                documentType=dt.SUPPORTING_DOCUMENT,
                detectedTypes=[dt.SUPPORTING_DOCUMENT],
                confidence=0.6,
                matchedSignals=["structured_key_value_labels"],
            )
        if _TRAINED_CLASSIFIER is not None and text and text.strip():
            pred, prob = _TRAINED_CLASSIFIER.predict(filename, text)
            if pred != dt.UNKNOWN and prob >= 0.72:
                mapped = dt.AADHAAR_CARD if pred in {dt.AADHAAR_FRONT, dt.AADHAAR_BACK} else (dt.INCOME_TAX_RETURN if pred == "ITR" else pred)
                return PageClassification(
                    pageNumber=page_number,
                    documentType=mapped,
                    detectedTypes=[pred] if pred in {dt.AADHAAR_FRONT, dt.AADHAAR_BACK} else [mapped],
                    confidence=prob,
                    matchedSignals=[f"trained_nb:{pred}:{prob}"],
                )
        return PageClassification(
            pageNumber=page_number,
            documentType=dt.UNKNOWN,
            detectedTypes=[],
            confidence=0.0,
            matchedSignals=[],
        )

    ranked = sorted(scores.items(), key=lambda kv: kv[1], reverse=True)
    primary_type, top_score = ranked[0]

    detected = [primary_type]
    is_credit_report = primary_type in {
        dt.PERSONAL_CIBIL, dt.COMMERCIAL_CIBIL, dt.PERSONAL_CRIF, dt.COMMERCIAL_CRIF
    }
    for other_type, sc in ranked[1:]:
        if {primary_type, other_type} in (
            {dt.PERSONAL_CRIF, dt.COMMERCIAL_CRIF},
            {dt.PERSONAL_CIBIL, dt.COMMERCIAL_CIBIL},
        ):
            continue
        if is_credit_report and other_type in {dt.AADHAAR_CARD, dt.AADHAAR_FRONT, dt.AADHAAR_BACK, dt.PAN_CARD}:
            continue
        if sc >= _MIN_MULTI_TYPE_SCORE or {primary_type, other_type} == {dt.PAN_CARD, dt.AADHAAR_CARD}:
            if sc >= _MIN_PRIMARY_SCORE:
                detected.append(other_type)

    # Sub-tag Aadhaar front vs back for page-level annotation accuracy
    low = (text or "").lower()
    if primary_type == dt.AADHAAR_CARD or dt.AADHAAR_CARD in detected:
        if any(k in low for k in ("address", "s/o", "w/o", "d/o", "સરનામું", "पता")) and ("dob" not in low and "year of birth" not in low):
            if dt.AADHAAR_BACK not in detected:
                detected.append(dt.AADHAAR_BACK)
        else:
            if dt.AADHAAR_FRONT not in detected:
                detected.append(dt.AADHAAR_FRONT)

    # Detect genuine filename vs content mismatch
    matched: list[str] = []
    for d in detected:
        matched.extend(signals.get(d, []))
    if hint and hint.doc_type_hints and primary_type != dt.UNKNOWN:
        expanded_hints = set(hint.doc_type_hints)
        if dt.COMBINED_PAN_AADHAAR in expanded_hints:
            expanded_hints.update({dt.PAN_CARD, dt.AADHAAR_CARD, dt.AADHAAR_FRONT, dt.AADHAAR_BACK})
        if dt.AADHAAR_CARD in expanded_hints:
            expanded_hints.update({dt.AADHAAR_FRONT, dt.AADHAAR_BACK})
        if not any(d in expanded_hints for d in detected):
            matched.append(f"filename_mismatch:hints={hint.doc_type_hints}->content={primary_type}")

    confidence = round(min(0.99, top_score / 9.0), 2)
    return PageClassification(
        pageNumber=page_number,
        documentType=primary_type,
        detectedTypes=detected,
        confidence=confidence,
        matchedSignals=list(dict.fromkeys(matched))[:12],
    )


def classify_page_text(text: str, filename: str = "") -> str:
    return classify_page(text, 1, filename=filename).documentType
