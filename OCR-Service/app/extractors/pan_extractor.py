"""Template-driven PAN Card extractor (pan_old, pan_new, epan) with semantic model fallback."""

from __future__ import annotations

import re

from app.classification import document_types as dt
from app.extraction.candidate_builder import make_candidate
from app.extraction.dob_verifier import parse_valid_past_calendar_date
from app.extraction.label_matcher import is_meaningful_value, match_label_or_next_line
from app.extraction.layout_matcher import find_value_by_position
from app.extraction.regex_patterns import DATE_RE, PAN_RE
from app.extractors.base_extractor import BaseExtractor, ExtractionContext, ExtractionOutput
from app.inference.pan_aadhaar_field_model import PanAadhaarTokenFieldModel
from app.templates.template_registry import get_template_registry

_PAN_NOISE = (
    "income tax", "incometax", "ncome tax", "tax department", "department", "govt", "govtofindia", "ovt of", "ofindi", "government",
    "permanent", "parmanent", "account", "acount", "number card", "signature", "father", "eather", "date of birth", "dob",
    "proprietor", "cold storage", "industries", "enterprises", "traders",
    "private limited", "pvt ltd", "llp", "india", "e-pan", "protean", "nsdl", "utiitsl",
    "passport", "driver's license", "drivers license", "driving licence", "license", "licence",
    "voter id", "voter", "ration card", "ration", "universal id", "universal", "uid",
    "aadhaar", "aadhar", "aadher", "occupation", "identification", "number", "card",
    "report reference", "control number", "section", "legend", "glossary", "description", "code", "status",
    "camscanner", "scanned with", "satyameva", "jayate",
)
_EXCLUDED_PAN_DATES = ("issue", "print", "valid", "incorporation", "download", "generation", "allotment")
_FIELD_MODEL = PanAadhaarTokenFieldModel.load()


def _is_label_noise(val: str) -> bool:
    norm = re.sub(r"[\u2018\u2019`]", "'", val).strip().lower()
    norm_clean = re.sub(r"[^a-z'\s]", "", norm).strip()
    return norm_clean in {
        "name", "father's name", "fathers name", "father name", "cardholder name",
        "date of birth", "dob", "signature", "permanent account number",
    } or any(k in norm for k in _PAN_NOISE)


def _is_person_name_line(line: str) -> bool:
    if any(ch in line for ch in ("(", ")", "[", "]", ":", "/", "@", "#")):
        return False
    s = re.sub(r"[^A-Za-z\s.]", "", line).strip()
    if not s or len(s) < 5 or len(s) > 65:
        return False
    low = s.lower()
    if any(k in low for k in _PAN_NOISE) or _is_label_noise(line):
        return False
    if PAN_RE.search(s.upper()):
        return False
    if re.search(r"\d", line):
        return False
    words = s.split()
    # Reject all-lowercase OCR garble (e.g. English OCR misreading Hindi "सत्यमेव जयते" / "भारत सरकार" as "muira orad")
    if s == s.lower():
        return False
    # Reject garbled mixed-case Hindi-as-English OCR tokens (e.g. "SHrec", "STecofa", "daNb", "ceiName")
    if any(re.search(r"[A-Z]{2,}[a-z]|[a-z][A-Z]", w) for w in words):
        return False
    return len(words) >= 2 or (len(words) == 1 and len(s) >= 10)


class PanExtractor(BaseExtractor):
    document_type = dt.PAN_CARD

    def extract(self, ctx: ExtractionContext) -> ExtractionOutput:
        out = ExtractionOutput()
        text = ctx.text
        p = ctx.page_number
        conf = ctx.ocr_confidence
        doc_t = dt.PAN_CARD
        pw, ph = ctx.page_dims if ctx.page_dims else (None, None)

        tpl = get_template_registry().detect_pan_template(text)
        tid, ctype = tpl.template_id, tpl.card_type

        for m in PAN_RE.finditer(text.upper()):
            pan_val = m.group(1)
            start = max(0, m.start() - 40)
            ctx_slice = text[start:m.end() + 20].lower()
            if "auditor" in ctx_slice or "chartered accountant" in ctx_slice:
                out.warnings.append(f"Ignored auditor PAN on page {p}")
                continue
            out.candidates.append(
                make_candidate(
                    "PROP_PAN", "PROPRIETOR", pan_val, p, f"PAN: {pan_val[:2]}******{pan_val[-2:]}",
                    "REGEX_VALIDATED", doc_t, conf, source_label="Permanent Account Number",
                    page_width=pw, page_height=ph, template_id=tid, card_type=ctype, semantic_label="PAN_NUMBER",
                )
            )
            break

        # 1. Explicit template labels (pan_new / epan / bilingual Hindi+English noisy prefixes)
        name_hit = match_label_or_next_line(text, ("Name", "Cardholder Name", "Proprietor Name", "नाम"))
        father_hit = match_label_or_next_line(text, ("Father's Name", "Fathers Name", "Father Name", "Name of Father", "Father’s Name", "पिता का नाम"))
        dob_hit = match_label_or_next_line(text, ("DOB", "Date of Birth", "Birth Date", "जन्म तिथि"))

        prop_name: tuple[str, str, str, list[float] | None, float | None, str | None] | None = None
        father_name: tuple[str, str, str, float | None, str | None] | None = None
        prop_dob: tuple[str, str, str, float | None, str | None] | None = None

        lines = [ln.strip() for ln in text.splitlines() if ln.strip()]

        def _scan_after_bilingual_label(pattern: re.Pattern[str], exclude_pat: re.Pattern[str] | None = None) -> tuple[str, str] | None:
            for idx, ln in enumerate(lines):
                if exclude_pat and exclude_pat.search(ln):
                    continue
                if pattern.search(ln):
                    for off in range(1, 4):
                        if idx + off >= len(lines):
                            break
                        cand = lines[idx + off].strip()
                        # Skip pure-digit vertical print-date lines (e.g. "31122018") between label and name
                        if re.fullmatch(r"[\d\s/\-.]+", cand):
                            continue
                        if _is_person_name_line(cand):
                            return cand, f"{ln} -> {cand}"
                        if any(k in cand.lower() for k in ("father", "date of birth", "dob", "signature")):
                            break
            return None

        if name_hit and is_meaningful_value(name_hit[0]) and _is_person_name_line(name_hit[0]):
            prop_name = (name_hit[0], name_hit[1], "EXACT_LABEL", None, None, None)
        else:
            b_name = _scan_after_bilingual_label(
                re.compile(r"(?i)(?:^|[\s/|(\\]|[a-z]{2,4})name\s*[:.\-]*$"),
                exclude_pat=re.compile(r"(?i)[fe]ath[eo]r|husband|spouse|surname|company|firm"),
            )
            if b_name:
                prop_name = (b_name[0], b_name[1], "EXACT_LABEL", None, None, None)

        if father_hit and is_meaningful_value(father_hit[0]) and _is_person_name_line(father_hit[0]):
            father_name = (father_hit[0], father_hit[1], "EXACT_LABEL", None, None)
        else:
            b_father = _scan_after_bilingual_label(
                re.compile(r"(?i)(?:[fe]ath[eo]r['’`]?s?\s*name|name\s+of\s+[fe]ath[eo]r)"),
            )
            if b_father:
                father_name = (b_father[0], b_father[1], "EXACT_LABEL", None, None)

        if dob_hit:
            md = DATE_RE.search(dob_hit[0])
            parsed = parse_valid_past_calendar_date(md.group(1)) if md else None
            if parsed:
                prop_dob = (parsed, dob_hit[1], "EXACT_LABEL", None, None)

        # 2. Positional template layout (pan_old or hybrid PAN without explicit Name labels)
        if not prop_dob:
            for ln in lines:
                if any(ex in ln.lower() for ex in _EXCLUDED_PAN_DATES):
                    continue
                md = DATE_RE.search(ln)
                if md:
                    parsed = parse_valid_past_calendar_date(md.group(1))
                    if parsed:
                        prop_dob = (parsed, f"PAN DOB line: {ln}", "POSITION_BASED", None, None)
                        break

        if not prop_name or not father_name:
            start_idx = 0
            pan_idx = -1
            end_idx = len(lines)
            for idx, ln in enumerate(lines):
                low = ln.lower()
                if pan_idx == -1 and PAN_RE.search(ln.upper()):
                    pan_idx = idx
                # Only advance start_idx on top-of-card headers before the PAN number / name block
                # (on two-column old PAN scans, "GOVT. OF INDIA" from the right column can appear after the PAN number)
                if pan_idx == -1 and (start_idx == 0 or idx <= start_idx + 1) and any(
                    h in low for h in ("income tax", "incometax", "ncome tax", "govt", "govtofindia")
                ):
                    start_idx = idx + 1
            # 2a. Modern PAN layout (pan_new / epan): cardholder name sits AFTER the PAN number and BEFORE Father's Name / DOB
            if not prop_name and pan_idx != -1:
                for ln in lines[pan_idx + 1:]:
                    low = ln.lower()
                    if any(k in low for k in ("father", "eather", "date of birth", "dob", "signature")) or DATE_RE.search(ln):
                        break
                    if _is_person_name_line(ln) and len(ln.split()) >= 2:
                        if father_name is None or ln.strip().upper() != father_name[0].strip().upper():
                            prop_name = (ln, f"PAN cardholder line (post-PAN): {ln}", "POSITION_BASED", None, None, None)
                            break
            # 2b. Classic PAN layout (pan_old): cardholder & father name sit AFTER header and BEFORE PAN number
            for idx in range(start_idx, len(lines)):
                low = lines[idx].lower()
                if idx > start_idx and (
                    any(a in low for a in ("permanent account", "parmanent accoun")) or PAN_RE.search(lines[idx].upper())
                ):
                    end_idx = idx
                    break
            name_lines: list[str] = []
            for ln in lines[start_idx:end_idx]:
                if DATE_RE.search(ln):
                    break
                if _is_person_name_line(ln):
                    name_lines.append(ln)
            # On Indian PAN cards, cardholder & father names are printed in ALL CAPS; filter out stray lowercase/mixed OCR noise when >= 2 ALL-CAPS lines exist
            upper_name_lines = [ln for ln in name_lines if ln == ln.upper()]
            if len(upper_name_lines) >= 2:
                name_lines = upper_name_lines
            if not name_lines:
                for ln in lines[start_idx:]:
                    if DATE_RE.search(ln):
                        break
                    if _is_person_name_line(ln) and len(ln.split()) >= 2:
                        name_lines.append(ln)
            if not prop_name and len(name_lines) >= 1:
                prop_name = (name_lines[0], f"PAN cardholder line: {name_lines[0]}", "POSITION_BASED", None, None, None)
            if not father_name and len(name_lines) >= 2:
                if prop_name is None or name_lines[1].strip().upper() != prop_name[0].strip().upper():
                    father_name = (name_lines[1], f"PAN father name line: {name_lines[1]}", "POSITION_BASED", None, None)

        # 3. Trained semantic token model fallback (never leaks PII; runs ONLY if deterministic extraction missed a field)
        if _FIELD_MODEL is not None and lines and (not prop_name or not father_name or not prop_dob):
            fn_hint = "pan" if "pan" in (ctx.filename or "").lower() else ""
            preds = _FIELD_MODEL.predict_lines(lines, template_id=tid, filename_hint=fn_hint)
            for ln, (pred_lbl, pred_prob) in zip(lines, preds):
                if pred_prob < 0.65:
                    continue
                if pred_lbl == "PAN_CARDHOLDER_NAME" and not prop_name and _is_person_name_line(ln):
                    prop_name = (ln, f"Model predicted PAN_CARDHOLDER_NAME: {ln}", "MODEL_ASSISTED", None, pred_prob, _FIELD_MODEL.version)
                elif pred_lbl == "PAN_FATHER_NAME" and not father_name and _is_person_name_line(ln):
                    if prop_name is None or ln.strip().upper() != prop_name[0].strip().upper():
                        father_name = (ln, f"Model predicted PAN_FATHER_NAME: {ln}", "MODEL_ASSISTED", pred_prob, _FIELD_MODEL.version)
                elif pred_lbl == "PAN_DOB" and not prop_dob and not any(ex in ln.lower() for ex in _EXCLUDED_PAN_DATES):
                    md = DATE_RE.search(ln)
                    parsed = parse_valid_past_calendar_date(md.group(1)) if md else None
                    if parsed:
                        prop_dob = (parsed, f"Model predicted PAN_DOB: {ln}", "MODEL_ASSISTED", pred_prob, _FIELD_MODEL.version)

        if prop_name:
            out.candidates.append(
                make_candidate(
                    "PROP_NAME", "PROPRIETOR", prop_name[0], p, prop_name[1], prop_name[2], doc_t, conf,
                    bounding_box=prop_name[3], source_label="Cardholder Name", page_width=pw, page_height=ph,
                    template_id=tid, card_type=ctype, semantic_label="PAN_CARDHOLDER_NAME",
                    model_confidence=prop_name[4], model_version=prop_name[5],
                )
            )
        if father_name:
            # Final invariant guard: never allow father_name == prop_name
            if prop_name is None or father_name[0].strip().upper() != prop_name[0].strip().upper():
                out.candidates.append(
                    make_candidate(
                        "PROP_FATHER_NAME", "PROPRIETOR", father_name[0], p, father_name[1], father_name[2], doc_t, conf,
                        source_label="Father's Name", page_width=pw, page_height=ph,
                        template_id=tid, card_type=ctype, semantic_label="PAN_FATHER_NAME",
                        model_confidence=father_name[3], model_version=father_name[4],
                    )
                )
        if prop_dob:
            out.candidates.append(
                make_candidate(
                    "PROP_DOB", "PROPRIETOR", prop_dob[0], p, prop_dob[1], prop_dob[2], doc_t, conf,
                    source_label="Date of Birth", page_width=pw, page_height=ph,
                    template_id=tid, card_type=ctype, semantic_label="PAN_DOB",
                    model_confidence=prop_dob[3], model_version=prop_dob[4],
                )
            )

        return out
