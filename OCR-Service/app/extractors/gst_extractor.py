"""GST Registration Certificate (FORM GST REG-06 + Annexure A) extractor."""

from __future__ import annotations

import re

from app.classification import document_types as dt
from app.extraction.candidate_builder import make_candidate
from app.extraction.label_matcher import (
    extract_section,
    is_meaningful_value,
    match_label_or_next_line,
    match_multiline_value,
)
from app.extraction.layout_matcher import find_value_by_position
from app.extraction.regex_patterns import DATE_RE, GSTIN_RE
from app.extractors.base_extractor import BaseExtractor, ExtractionContext, ExtractionOutput
from app.schemas.background_facts import BackgroundFacts


class GstExtractor(BaseExtractor):
    document_type = dt.GST_CERTIFICATE

    def extract(self, ctx: ExtractionContext) -> ExtractionOutput:
        out = ExtractionOutput()
        text = ctx.text
        p = ctx.page_number
        conf = ctx.ocr_confidence
        doc_t = dt.GST_CERTIFICATE
        pw, ph = ctx.page_dims if ctx.page_dims else (None, None)

        m_gst = GSTIN_RE.search(text.upper())
        gstin = None
        embedded_pan = None
        if m_gst:
            gstin = m_gst.group(1)
            embedded_pan = gstin[2:12]
            out.candidates.append(
                make_candidate(
                    "FIRM_GSTIN", "FIRM", gstin, p, gstin, "REGEX_VALIDATED", doc_t, conf,
                    source_label="GSTIN", page_width=pw, page_height=ph,
                )
            )
            out.candidates.append(
                make_candidate(
                    "FIRM_PAN", "FIRM", embedded_pan, p, f"Embedded in GSTIN {gstin}", "REGEX_VALIDATED", doc_t, conf,
                    source_label="GSTIN (embedded PAN)", page_width=pw, page_height=ph,
                )
            )

        trade = match_label_or_next_line(text, ("Trade Name, if any", "Trade Name"))
        legal = match_label_or_next_line(text, ("Legal Name of Business", "Legal Name"))
        _gst_name_noise = re.compile(
            r"(?i)^(?:additional\s+trade\s+names?|trade\s+name|legal\s+name|constitution\s+of\s+business|address\s+of\s+principal|null|nil|n/?a|not\s+applicable|if\s+any)\b"
        )
        trade_val = re.sub(r"^[\s,|.:;-]+", "", trade[0]).strip() if trade else ""
        legal_val = re.sub(r"^[\s,|.:;-]+", "", legal[0]).strip() if legal else ""
        if trade_val and not _gst_name_noise.match(trade_val):
            out.candidates.append(
                make_candidate(
                    "FIRM_NAME", "FIRM", trade_val, p, trade[1], "EXACT_LABEL", doc_t, conf,
                    source_label="Trade Name", page_width=pw, page_height=ph,
                )
            )
        elif legal_val and not _gst_name_noise.match(legal_val):
            out.candidates.append(
                make_candidate(
                    "FIRM_NAME", "FIRM", legal_val, p, legal[1], "EXACT_LABEL", doc_t, conf,
                    source_label="Legal Name", page_width=pw, page_height=ph,
                )
            )

        # Principal Place of Business (FRADD' primary) - handles multi-page / last page / annexures & wrapped "Business" line
        principal = match_multiline_value(
            text,
            ("Address of Principal Place of Business", "Address of Principal Place of", "Principal Place of Business", "Registered Business Address"),
            stop_labels=("Additional Place", "Details of Additional", "Period of Validity", "Date of", "Constitution", "Legal Name", "Trade Name", "Type of Registration", "6."),
            max_lines=6,
        )
        if principal:
            cleaned_p = re.sub(r"(?i)(?:^|,\s*)business\s+", lambda m: ", " if m.group(0).startswith(",") else "", principal[0]).strip(" ,|")
            principal = (cleaned_p, principal[1])
        # In scanned FORM GST REG-06 2-column OCR, Tesseract sometimes reads the address lines right BEFORE the centered label
        if not principal:
            lines_list = text.splitlines()
            for idx, ln in enumerate(lines_list):
                if "address of principal place" in ln.lower() and idx >= 2:
                    pre_lines: list[str] = []
                    for back in range(max(0, idx - 5), idx):
                        cand_l = lines_list[back].strip(" |?").strip()
                        low_c = cand_l.lower()
                        if any(k in low_c for k in ("constitution of business", "trade name", "legal name", "additional trade")):
                            pre_lines.clear()
                            continue
                        if cand_l and len(cand_l) >= 4:
                            pre_lines.append(cand_l)
                    if pre_lines:
                        joined_pre = ", ".join(pre_lines)
                        principal = (joined_pre, "Pre-label table row: " + joined_pre)
                    break

        if not principal and ctx.tokens:
            pos_hit = find_value_by_position(ctx.tokens, ("Principal Place of Business", "Address of Principal Place of Business"), ctx.page_dims)
            if pos_hit and is_meaningful_value(pos_hit[0]) and _is_plausible_gst_address(pos_hit[0]):
                out.candidates.append(
                    make_candidate(
                        "FIRM_REG_ADDRESS", "FIRM", pos_hit[0], p, pos_hit[3], "POSITION_BASED", doc_t, pos_hit[2] or conf,
                        bounding_box=pos_hit[1], source_label="Principal Place of Business", page_width=pw, page_height=ph,
                    )
                )
        elif principal and _is_plausible_gst_address(principal[0]):
            out.candidates.append(
                make_candidate(
                    "FIRM_REG_ADDRESS", "FIRM", principal[0], p, principal[1], "EXACT_LABEL", doc_t, conf,
                    source_label="Principal Place of Business", page_width=pw, page_height=ph,
                )
            )

        # Details of Additional Places of Business / Annexure A -> FFADD' (never copy FRADD' here)
        annex_sec = extract_section(
            text,
            "Details of Additional Places of Business",
            ("Details of Managing", "Details of Proprietor", "Note:", "Verification", "Annexure B"),
        )
        if not annex_sec and "annexure a" in text.lower():
            annex_sec = extract_section(text, "Annexure A", ("Annexure B", "Details of Proprietor", "Note:"))

        additional_addrs: list[str] = []
        if annex_sec:
            zero_additional = bool(
                re.search(r"(?i)total\s+number\s+of\s+additional\s+places\s+of\s+business(?:\s+in\s+the\s+state)?\s*[:\-]?\s*0\b", annex_sec)
            )
            if not zero_additional:
                for line in annex_sec.splitlines()[1:]:
                    s = re.sub(r"^\s*\d+[.)]?\s*", "", line).strip()
                    if not s or not is_meaningful_value(s):
                        continue
                    low = s.lower()
                    if any(h in low for h in ("sr. no", "sr no", "gstin", "legal name", "trade name", "total number of additional", "details of additional")):
                        continue
                    if len(s) >= 12 and ("," in s or re.search(r"\b\d{6}\b", s) or any(w in low for w in ("plot", "survey", "road", "gidc", "gujarat", "building", "shop"))):
                        additional_addrs.append(s)
                        if not re.search(r"\b(?:factory|plant|manufacturing unit)\b", s, re.I):
                            continue
                        out.candidates.append(
                            make_candidate(
                                "FIRM_FACTORY_ADDRESS", "FIRM", s, p, line.strip(), "TABLE_CELL", doc_t, conf,
                                source_label="Details of Additional Places of Business", source_table="Annexure A / Additional Places",
                                page_width=pw, page_height=ph,
                            )
                        )
        else:
            additional = match_multiline_value(
                text,
                ("Factory Address", "Plant Address", "Unit Address", "Manufacturing Address"),
                stop_labels=("Date of", "Constitution", "Nature of", "Period of Validity"),
                max_lines=5,
            )
            if additional and is_meaningful_value(additional[0]):
                additional_addrs.append(additional[0])
                out.candidates.append(
                    make_candidate(
                        "FIRM_FACTORY_ADDRESS", "FIRM", additional[0], p, additional[1], "EXACT_LABEL", doc_t, conf,
                        source_label=additional[1], page_width=pw, page_height=ph,
                    )
                )

        act = match_label_or_next_line(text, ("Nature of Business Activity", "Nature of Business", "Business Activity"))
        if act:
            out.candidates.append(
                make_candidate(
                    "FIRM_ACTIVITY", "FIRM", act[0], p, act[1], "EXACT_LABEL", doc_t, conf,
                    source_label="Nature of Business Activity", page_width=pw, page_height=ph,
                )
            )

        # FGSTDATE': Strictly locate Period of Validity -> From; never Date of Issue / Liability / Application / To / Printing
        # Anchor both the header and the From column. A later To/issue date
        # must never supply a missing From value.
        validity = re.search(r"(?i)\b(?:date|period)\s+of\s+va[li]idity\b", text)
        gst_from_dt = None
        if validity:
            row = text[validity.end():]
            hit = re.match(r"(?is)^[\s:|.\-]*(?:valid\s+)?fro[mn]\b[\s:|.\-]*(?:to\b[^\S\n]*\n[\s|]*)?", row)
            if hit:
                md = DATE_RE.match(row, hit.end())
                if md:
                    gst_from_dt = (md.group(1), row[:md.end()].strip(), "TABLE_CELL")
        if gst_from_dt:
            out.candidates.append(
                make_candidate(
                    "FIRM_GST_DATE", "FIRM", gst_from_dt[0], p, gst_from_dt[1], gst_from_dt[2], doc_t, conf,
                    source_label="From", source_table="Period of Validity", page_width=pw, page_height=ph,
                )
            )
        const_hit = match_label_or_next_line(text, ("Constitution of Business",))
        out.background_facts.append(
            BackgroundFacts(
                sourceDocumentType=doc_t,
                firmName=trade_val if (trade_val and not _gst_name_noise.match(trade_val)) else (legal_val if (legal_val and not _gst_name_noise.match(legal_val)) else None),
                legalName=legal_val if (legal_val and not _gst_name_noise.match(legal_val)) else None,
                pan=embedded_pan,
                gstin=gstin,
                businessAddress=principal[0] if principal else None,
                additionalAddresses=additional_addrs,
                businessActivity=act[0] if act else None,
                constitution=const_hit[0] if const_hit else None,
                sourceDocument=ctx.filename,
                pageNumbers=[p],
            )
        )
        return out


def _is_plausible_gst_address(addr: str) -> bool:
    s = (addr or "").strip()
    if len(s) < 10:
        return False
    low = s.lower()
    if low in {"proprietorship, business", "proprietorship", "partnership", "business"} or (
        ("proprietorship" in low or "constitution" in low) and not re.search(r"\d", s)
    ):
        return False
    return bool(re.search(r"\d", s) or "," in s or any(k in low for k in ("plot", "road", "survey", "gidc", "mahuva", "gujarat", "maharashtra", "street", "nagar")))
