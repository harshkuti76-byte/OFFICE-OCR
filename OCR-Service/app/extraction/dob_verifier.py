"""Targeted multi-variant PAN DOB crop OCR consensus verifier (Tesseract variants + PaddleOCR)."""

from __future__ import annotations

from collections import Counter
from dataclasses import dataclass, field
from datetime import date, datetime
import re
from typing import Any

from app.extraction.regex_patterns import DATE_RE
from app.preprocessing.image_ops import crop_normalized_band, generate_ocr_variants

_DATE_FORMATS = ("%d/%m/%Y", "%d-%m-%Y", "%d.%m.%Y", "%Y-%m-%d", "%d-%b-%Y", "%d %b %Y", "%d %B %Y")
_EXCLUDED_DATE_LINES = ("issue", "print", "valid", "download", "generation", "incorporation", "allotment")


@dataclass(frozen=True)
class DobVerificationResult:
    verified_dob: str | None
    candidates: list[str] = field(default_factory=list)
    status: str = "MISSING"  # VERIFIED | REVIEW_REQUIRED | MISSING
    confidence: float = 0.0
    engines_used: list[str] = field(default_factory=list)
    crop_bbox: list[float] | None = None
    warning: str | None = None


def parse_valid_past_calendar_date(raw: str) -> str | None:
    s = re.sub(r"\s+", " ", (raw or "").strip())
    for fmt in _DATE_FORMATS:
        try:
            d = datetime.strptime(s, fmt).date()
            if 1900 <= d.year <= date.today().year and d <= date.today():
                return d.strftime("%d/%m/%Y")
        except ValueError:
            continue
    return None


def _extract_dates_from_text(txt: str) -> list[str]:
    found: list[str] = []
    for ln in (txt or "").splitlines():
        low = ln.lower()
        if any(ex in low for ex in _EXCLUDED_DATE_LINES):
            continue
        for m in DATE_RE.finditer(ln):
            parsed = parse_valid_past_calendar_date(m.group(1))
            if parsed and parsed not in found:
                found.append(parsed)
    return found


def verify_pan_dob_region(
    pil_img: Any,
    dob_bbox: list[float] | None = None,
    template_region: list[float] | None = None,
    ocr_engine: Any = None,
    use_paddle_on_disagreement: bool = True,
) -> DobVerificationResult:
    """Run multi-variant OCR on cropped PAN DOB region; never guess on ambiguous disagreements."""
    w, h = pil_img.size
    if dob_bbox and len(dob_bbox) == 4:
        x1 = max(0.0, dob_bbox[0] / w - 0.05)
        y1 = max(0.0, dob_bbox[1] / h - 0.04)
        x2 = min(1.0, dob_bbox[2] / w + 0.08)
        y2 = min(1.0, dob_bbox[3] / h + 0.04)
    elif template_region and len(template_region) == 4:
        x1, y1, x2, y2 = template_region
    else:
        x1, y1, x2, y2 = 0.02, 0.40, 0.65, 0.80

    crop_norm = [round(x1, 4), round(y1, 4), round(x2, 4), round(y2, 4)]
    crop_img = crop_normalized_band(pil_img, y1, y2, x1, x2)
    variants = generate_ocr_variants(crop_img)

    votes: Counter[str] = Counter()
    engines_used: list[str] = []

    if ocr_engine is not None and ocr_engine.is_tesseract_available():
        for name, v_img in variants.items():
            t_txt, _, method, err, _, _ = ocr_engine.recognize_image_with_boxes(v_img, lang="eng", prefer_tesseract=True)
            if not err and t_txt:
                if method not in engines_used:
                    engines_used.append(method)
                for d in _extract_dates_from_text(t_txt):
                    votes[d] += 1

        # Cross-check enlarged crop with PaddleOCR when Tesseract yields 0 dates or disagrees
        if use_paddle_on_disagreement and ocr_engine.is_paddle_available() and (len(votes) == 0 or len(votes) > 1):
            p_txt, _, p_method, p_err, _, _ = ocr_engine.recognize_crop_paddle(variants["enlarged_2x"], max_width=700)
            if not p_err and p_txt:
                if p_method not in engines_used:
                    engines_used.append(p_method)
                for d in _extract_dates_from_text(p_txt):
                    votes[d] += 2  # Higher weight for enlarged PaddleOCR tie-breaker

    if not votes:
        return DobVerificationResult(
            verified_dob=None,
            candidates=[],
            status="MISSING",
            confidence=0.0,
            engines_used=engines_used,
            crop_bbox=crop_norm,
            warning="No valid calendar DOB recognized in cropped PAN DOB region",
        )

    ranked = [d for d, _ in votes.most_common()]
    if len(ranked) == 1:
        total_v = votes[ranked[0]]
        conf = round(min(0.99, 0.65 + 0.05 * total_v), 2)
        return DobVerificationResult(
            verified_dob=ranked[0],
            candidates=ranked,
            status="VERIFIED",
            confidence=conf,
            engines_used=engines_used,
            crop_bbox=crop_norm,
            warning=None,
        )

    # Disagreement: preserve all valid distinct candidates for employee verification
    return DobVerificationResult(
        verified_dob=None,
        candidates=ranked,
        status="REVIEW_REQUIRED",
        confidence=0.45,
        engines_used=engines_used,
        crop_bbox=crop_norm,
        warning=f"DOB OCR variants disagreed across {', '.join(ranked)}; inspect DOB crop before approval",
    )

