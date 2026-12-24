"""Template-driven Aadhaar extractor (Front, Back, PVC, Letter, e-Aadhaar) with reading-order address."""

from __future__ import annotations

import re

from app.classification import document_types as dt
from app.extraction.candidate_builder import make_candidate
from app.extraction.dob_verifier import parse_valid_past_calendar_date
from app.extraction.label_matcher import is_meaningful_value, match_label_or_next_line, match_multiline_value
from app.extraction.regex_patterns import AADHAAR_RE, DATE_RE, MASKED_AADHAAR_RE, PAN_RE, YEAR_ONLY_RE
from app.extractors.base_extractor import BaseExtractor, ExtractionContext, ExtractionOutput
from app.inference.pan_aadhaar_field_model import PanAadhaarTokenFieldModel
from app.templates.template_registry import get_template_registry

_VID_OR_EID_LINE_RE = re.compile(r"(?i)\b(?:vid|virtual id|enrol(?:l)?ment|eid|ref)\b|\b\d{4}/\d{5}/\d{5}\b")
_REL_PREFIX_RE = re.compile(r"(?i)^(?:s/o|d/o|w/o|c/o|so|do|wo|co)\s*[:.\-]?\s*[A-Za-z\s.]{2,60}?(?:,|\n|$)\s*")
_ADDR_CUE_RE = re.compile(r"(?i)\b(?:society|soc|road|rd|street|st|nagar|park|plot|house|flat|shop|survey|taluka|dist|bhavnagar|mahuva|gujarat|maharashtra|[1-9]\d{5})\b")
_UIDAI_NOISE_RE = re.compile(r"(?i)(?:unique identification|authority of india|government of india|help@|www\.|uidai|gov\.in|download|issue date|print date|1947|enrolment|virtual id|your aadhaar)")
_EXCLUDED_AADHAAR_DATE_RE = re.compile(r"(?i)(?:download|issue|print|generation|valid)")
_FIELD_MODEL = PanAadhaarTokenFieldModel.load()

_VERHOEFF_D = (
    (0, 1, 2, 3, 4, 5, 6, 7, 8, 9), (1, 2, 3, 4, 0, 6, 7, 8, 9, 5),
    (2, 3, 4, 0, 1, 7, 8, 9, 5, 6), (3, 4, 0, 1, 2, 8, 9, 5, 6, 7),
    (4, 0, 1, 2, 3, 9, 5, 6, 7, 8), (5, 9, 8, 7, 6, 0, 4, 3, 2, 1),
    (6, 5, 9, 8, 7, 1, 0, 4, 3, 2), (7, 6, 5, 9, 8, 2, 1, 0, 4, 3),
    (8, 7, 6, 5, 9, 3, 2, 1, 0, 4), (9, 8, 7, 6, 5, 4, 3, 2, 1, 0),
)
_VERHOEFF_P = (
    (0, 1, 2, 3, 4, 5, 6, 7, 8, 9), (1, 5, 7, 6, 2, 8, 3, 0, 9, 4),
    (5, 8, 0, 3, 7, 9, 6, 1, 4, 2), (8, 9, 1, 6, 0, 4, 3, 5, 2, 7),
    (9, 4, 5, 3, 1, 2, 6, 8, 7, 0), (4, 2, 8, 6, 5, 7, 3, 9, 0, 1),
    (2, 7, 9, 3, 8, 0, 6, 4, 1, 5), (7, 0, 4, 6, 9, 1, 3, 2, 5, 8),
)


def _verhoeff_valid(digits: str) -> bool:
    if len(digits) != 12 or not digits.isdigit() or digits[0] in ("0", "1"):
        return False
    c = 0
    for i, ch in enumerate(reversed(digits)):
        c = _VERHOEFF_D[c][_VERHOEFF_P[i % 8][int(ch)]]
    return c == 0


def _reconstruct_left_column_address(ctx: ExtractionContext) -> tuple[str, list[float]] | None:
    """Use bounding-box reading order on left column (x < 0.74 * pw) to avoid QR/footer noise."""
    if not ctx.tokens or not ctx.page_dims:
        return None
    pw, ph = ctx.page_dims
    if pw <= 0 or ph <= 0:
        return None

    addr_toks = []
    for tok in ctx.tokens:
        if len(tok.bbox) != 4:
            continue
        x1, y1, x2, y2 = tok.bbox
        # Left address panel below UIDAI banner and above bottom card number band
        if x2 <= 0.74 * pw and 0.14 * ph <= y1 <= 0.84 * ph:
            addr_toks.append(tok)

    if len(addr_toks) < 3:
        return None

    # Sort top-to-bottom by line bucket, then left-to-right
    line_tol = max(12.0, 0.022 * ph)
    addr_toks.sort(key=lambda t: (int(t.bbox[1] / line_tol), t.bbox[0]))
    lines: list[str] = []
    cur: list[str] = []
    cur_y: float | None = None
    kept_boxes: list[list[float]] = []

    for tok in addr_toks:
        if cur_y is None or abs(tok.bbox[1] - cur_y) <= line_tol:
            cur.append(tok.text)
            if cur_y is None:
                cur_y = tok.bbox[1]
        else:
            line_s = " ".join(cur).strip()
            if line_s and not _UIDAI_NOISE_RE.search(line_s) and not MASKED_AADHAAR_RE.search(line_s) and not AADHAAR_RE.search(line_s):
                lines.append(line_s)
            cur = [tok.text]
            cur_y = tok.bbox[1]
        kept_boxes.append(tok.bbox)
    if cur:
        line_s = " ".join(cur).strip()
        if line_s and not _UIDAI_NOISE_RE.search(line_s) and not MASKED_AADHAAR_RE.search(line_s) and not AADHAAR_RE.search(line_s):
            lines.append(line_s)

    joined = ", ".join(lines)
    joined = re.sub(r"(?i)^(?:address|સરનામું|पता)\s*[:.\-]?\s*", "", joined).strip(" ,")
    if len(joined) >= 12 and (_ADDR_CUE_RE.search(joined) or re.search(r"\b[1-9]\d{5}\b", joined)):
        union_box = [
            round(min(b[0] for b in kept_boxes), 1),
            round(min(b[1] for b in kept_boxes), 1),
            round(max(b[2] for b in kept_boxes), 1),
            round(max(b[3] for b in kept_boxes), 1),
        ]
        return joined, union_box
    return None


class AadhaarExtractor(BaseExtractor):
    document_type = dt.AADHAAR_CARD

    def extract(self, ctx: ExtractionContext) -> ExtractionOutput:
        out = ExtractionOutput()
        text = ctx.text
        p = ctx.page_number
        conf = ctx.ocr_confidence
        doc_t = dt.AADHAAR_CARD
        pw, ph = ctx.page_dims if ctx.page_dims else (None, None)

        tpl = get_template_registry().detect_aadhaar_template(text)
        tid, ctype = tpl.template_id, tpl.card_type

        # Exclude VID (16 digits), Enrollment ID (14 digits / x/x/x), Mobile, PIN, PAN
        filtered_lines = [ln for ln in text.splitlines() if not _VID_OR_EID_LINE_RE.search(ln)]
        safe_text = "\n".join(filtered_lines)
        safe_text_no_vid = re.sub(r"\b\d{4}[\s-]?\d{4}[\s-]?\d{4}[\s-]?\d{4}\b", "", safe_text)
        safe_text_no_vid = re.sub(r"\b\d{14}\b", "", safe_text_no_vid)
        safe_text_no_vid = PAN_RE.sub("", safe_text_no_vid)

        # Prefer Verhoeff-valid 12-digit Aadhaar over broken VID fragments (allow punctuation noise like "4073 8208 : 3441")
        aadhaar_matches = list(re.finditer(r"(?<!\d)([2-9]\d{3}[\s:.\-]{1,4}\d{4}[\s:.\-]{1,4}\d{4}|[2-9]\d{11})(?!\d)", safe_text_no_vid))
        ma = None
        for cand_m in aadhaar_matches:
            d = re.sub(r"\D", "", cand_m.group(1))
            if _verhoeff_valid(d):
                ma = cand_m
                break
        if ma is None:
            ma = AADHAAR_RE.search(safe_text_no_vid)
        mm = MASKED_AADHAAR_RE.search(safe_text_no_vid) if not ma else None
        if ma:
            digits = re.sub(r"\D", "", ma.group(1))
            if len(digits) == 12:
                out.candidates.append(
                    make_candidate(
                        "PROP_AADHAAR", "PROPRIETOR", digits, p, f"Aadhaar: XXXX XXXX {digits[-4:]}",
                        "REGEX_VALIDATED", doc_t, conf, raw_value=f"{digits[:4]} {digits[4:8]} {digits[8:]}",
                        source_label="Aadhaar Number", page_width=pw, page_height=ph,
                        template_id=tid, card_type=ctype, semantic_label="AADHAAR_NUMBER",
                    )
                )
        elif mm:
            out.candidates.append(
                make_candidate(
                    "PROP_AADHAAR", "PROPRIETOR", mm.group(1), p, f"Masked Aadhaar: {mm.group(1)}",
                    "REGEX_VALIDATED", doc_t, conf, validation_status="INVALID",
                    source_label="Masked Aadhaar", page_width=pw, page_height=ph,
                    template_id=tid, card_type=ctype, semantic_label="AADHAAR_NUMBER",
                )
            )
            out.warnings.append("Masked Aadhaar cannot be reconstructed")

        name_hit = match_label_or_next_line(text, ("Name", "નામ", "नाम"))
        if name_hit and not _REL_PREFIX_RE.match(name_hit[0]) and not _UIDAI_NOISE_RE.search(name_hit[0]):
            out.candidates.append(
                make_candidate(
                    "PROP_NAME", "PROPRIETOR", name_hit[0], p, name_hit[1], "EXACT_LABEL", doc_t, conf,
                    source_label="Name", page_width=pw, page_height=ph,
                    template_id=tid, card_type=ctype, semantic_label="AADHAAR_CARDHOLDER_NAME",
                )
            )

        # Address extraction: 1) Explicit label -> 2) Token left-column layout -> 3) Cue / model fallback
        addr_hit: tuple[str, str] | None = match_multiline_value(
            text,
            ("Address", "Residential Address", "સરનામું", "पता"),
            stop_labels=("DOB", "Year of Birth", "VID", "Aadhaar", "Mobile", "Download", "Enrolment", "1947", "help@"),
            max_lines=6,
        )
        addr_method = "EXACT_LABEL"
        addr_box: list[float] | None = None
        model_conf: float | None = None
        model_ver: str | None = None

        if not addr_hit and ctx.tokens:
            left_col = _reconstruct_left_column_address(ctx)
            if left_col:
                addr_hit = (left_col[0], f"Aadhaar left-column address: {left_col[0]}")
                addr_method = "POSITION_BASED"
                addr_box = left_col[1]

        if not addr_hit:
            addr_lines: list[str] = []
            for ln in text.splitlines():
                s = ln.strip()
                if _UIDAI_NOISE_RE.search(s) or MASKED_AADHAAR_RE.search(s) or AADHAAR_RE.search(s):
                    continue
                if _ADDR_CUE_RE.search(s) and len(s) >= 8:
                    addr_lines.append(s)
            if len(addr_lines) >= 2:
                joined = ", ".join(addr_lines)
                addr_hit = (joined, "Aadhaar back address lines: " + joined)
                addr_method = "POSITION_BASED"

        if not addr_hit and _FIELD_MODEL is not None:
            lines = [ln.strip() for ln in text.splitlines() if ln.strip()]
            preds = _FIELD_MODEL.predict_lines(lines, template_id=tid, filename_hint="aadhaar")
            model_addr_parts: list[str] = []
            probs: list[float] = []
            for ln, (lbl, prob) in zip(lines, preds):
                if prob >= 0.55 and lbl in {"AADHAAR_ADDRESS", "ADDRESS_CITY", "ADDRESS_DISTRICT", "ADDRESS_STATE", "ADDRESS_PINCODE"}:
                    if not _UIDAI_NOISE_RE.search(ln) and not MASKED_AADHAAR_RE.search(ln):
                        model_addr_parts.append(ln)
                        probs.append(prob)
            if model_addr_parts:
                joined = ", ".join(model_addr_parts)
                addr_hit = (joined, f"Model reconstructed address: {joined}")
                addr_method = "MODEL_ASSISTED"
                model_conf = round(sum(probs) / len(probs), 4)
                model_ver = _FIELD_MODEL.version

        if addr_hit and is_meaningful_value(addr_hit[0]):
            raw_addr = addr_hit[0]
            cleaned_addr = _REL_PREFIX_RE.sub("", raw_addr).strip(" ,")
            if not cleaned_addr:
                cleaned_addr = raw_addr
            out.candidates.append(
                make_candidate(
                    "PROP_ADDRESS", "PROPRIETOR", cleaned_addr, p, addr_hit[1], addr_method, doc_t, conf,
                    bounding_box=addr_box, raw_value=raw_addr, source_label="Address",
                    page_width=pw, page_height=ph, template_id=tid, card_type=ctype,
                    semantic_label="AADHAAR_ADDRESS", model_confidence=model_conf, model_version=model_ver,
                )
            )

        # Aadhaar DOB is supporting evidence ONLY; exclude Download/Issue/Print dates; never invent from YOB
        dob_hit = match_label_or_next_line(text, ("DOB", "Date of Birth", "જન્મ તારીખ", "जन्म तिथि"))
        if dob_hit and not _EXCLUDED_AADHAAR_DATE_RE.search(dob_hit[1]):
            md = DATE_RE.search(dob_hit[0])
            if md:
                parsed = parse_valid_past_calendar_date(md.group(1))
                if parsed:
                    out.candidates.append(
                        make_candidate(
                            "PROP_DOB", "PROPRIETOR", parsed, p, dob_hit[1], "EXACT_LABEL", doc_t, conf,
                            source_label="Date of Birth (Aadhaar)", page_width=pw, page_height=ph,
                            template_id=tid, card_type=ctype, semantic_label="AADHAAR_DOB",
                        )
                    )
            elif YEAR_ONLY_RE.search(dob_hit[0]):
                out.warnings.append("Aadhaar contains birth year only; full DOB not fabricated")
        elif match_label_or_next_line(text, ("Year of Birth", "YOB", "જન્મ વર્ષ", "जन्म वर्ष")):
            out.warnings.append("Aadhaar contains Year of Birth only; full DOB not fabricated")

        return out
