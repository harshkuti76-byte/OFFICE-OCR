"""Udyam Registration Certificate extractor with NIC 5-digit table column reconstruction & Incorporation Date."""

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
from app.extraction.regex_patterns import DATE_RE, EMAIL_RE, MOBILE_RE, UDYAM_RE
from app.extractors.base_extractor import BaseExtractor, ExtractionContext, ExtractionOutput
from app.schemas.background_facts import BackgroundFacts

_GENERIC_MAJOR_ACT = {"manufacturing", "services", "trading"}
_TRAILING_ACTIVITY_WORDS = re.compile(r"\s*\|?\s*\b(?:Services|Manufacturing|Trading)\b\s*$", re.IGNORECASE)


class UdyamExtractor(BaseExtractor):
    document_type = dt.UDYAM_CERTIFICATE

    def extract(self, ctx: ExtractionContext) -> ExtractionOutput:
        out = ExtractionOutput()
        text = ctx.text
        p = ctx.page_number
        conf = ctx.ocr_confidence
        doc_t = dt.UDYAM_CERTIFICATE
        pw, ph = ctx.page_dims if ctx.page_dims else (None, None)

        mu = UDYAM_RE.search(text)
        if mu:
            out.candidates.append(
                make_candidate(
                    "FIRM_UDYAM", "FIRM", mu.group(1).upper(), p, mu.group(0), "REGEX_VALIDATED", doc_t, conf,
                    source_label="Udyam Registration Number", page_width=pw, page_height=ph,
                )
            )

        name_hit = match_label_or_next_line(text, ("Name of Enterprise", "Enterprise Name"))
        clean_ent_name = None
        if name_hit:
            # Strip stray trailing single-digit/punctuation OCR artifact (e.g. "HASTI FOOD PROCESSING UNIT 7")
            clean_ent_name = re.sub(r"\s+[0-9|!\\/]{1}\s*$", "", name_hit[0]).strip(" |-")
            if clean_ent_name:
                out.candidates.append(
                    make_candidate(
                        "FIRM_NAME", "FIRM", clean_ent_name, p, name_hit[1], "EXACT_LABEL", doc_t, conf,
                        source_label="Name of Enterprise", page_width=pw, page_height=ph,
                    )
                )

        # Official Address of Enterprise table reconstruction (tolerates OCR typo "OFFICAL")
        addr_sec = extract_section(
            text,
            "Official Address of Enterprise",
            ("Date of Incorporation", "Date of Udyam", "National Industry", "Major Activity", "Bank Details", "Plant"),
        )
        if not addr_sec:
            addr_sec = extract_section(
                text,
                "OFFICAL ADDRESS OF ENTERPRISE",
                ("Date of Incorporation", "Date of Udyam", "National Industry", "Major Activity", "Bank Details", "Plant"),
            )
        reg_addr_val: str | None = None
        reg_addr_ev = ""
        if addr_sec:
            comp_labels = [
                ("Flat/Door/Block No.", "Flat / Door / Block No", "Flat/Door/Block No"),
                ("Name of Premises/ Building", "Name of Premises/Building", "Name of Premises"),
                ("Village/Town", "Village / Town"),
                ("Block",),
                ("Road/Street/Lane", "Road / Street / Lane"),
                ("City",),
                ("State",),
                ("Pin", "Pincode"),
                ("District",),
            ]
            parts: list[str] = []
            for lbls in comp_labels:
                h = match_label_or_next_line(addr_sec, lbls)
                if h and is_meaningful_value(h[0]):
                    parts.append(h[0])
            if len(parts) >= 2:
                reg_addr_val = ", ".join(parts)
                reg_addr_ev = "Official Address table: " + reg_addr_val

        if not reg_addr_val:
            off_addr = match_multiline_value(
                text,
                ("Official Address of Enterprise", "Official Address"),
                stop_labels=("Location of Plant", "Plant / Unit", "Unit Address", "Mobile", "Email", "Date of", "National Industry"),
                max_lines=6,
            )
            if off_addr:
                reg_addr_val, reg_addr_ev = off_addr
        if reg_addr_val:
            out.candidates.append(
                make_candidate(
                    "FIRM_REG_ADDRESS", "FIRM", reg_addr_val, p, reg_addr_ev, "TABLE_CELL", doc_t, conf,
                    source_label="Official Address of Enterprise", source_table="Official Address of Enterprise",
                    page_width=pw, page_height=ph,
                )
            )

        # Plant / Unit(s) Details -> FFADD'
        unit_sec = extract_section(
            text,
            "Plant / Unit(s) Details",
            ("Official Address", "National Industry", "Date of Incorporation", "Date of Udyam", "Date of Commencement", "Disclaimer"),
        )
        if unit_sec:
            unit_lines: list[str] = []
            for line in unit_sec.splitlines()[1:]:
                s = re.sub(r"^\s*\d+[.)]?\s*", "", line).strip()
                if not s or not is_meaningful_value(s):
                    continue
                low = s.lower()
                if any(h in low for h in ("sn", "unit name", "flat", "premises", "city", "state", "district")) and len(s) < 60:
                    continue
                if re.match(r"^[A-Za-z\s/().'-]{2,45}\s*[:\-]\s*.+$", s) and not any(k in low for k in ("unit", "plant", "factory", "location")):
                    continue
                if len(s) >= 8:
                    unit_lines.append(s)
            if not unit_lines:
                loc = match_multiline_value(
                    unit_sec,
                    ("Unit Address", "Plant Location", "Location of Plant / Unit", "Location of Plant", "Factory Address"),
                    stop_labels=("Official Address", "National Industry", "Major Activity", "Date of"),
                )
                if loc:
                    unit_lines.append(loc[0])
            for ul in unit_lines:
                out.candidates.append(
                    make_candidate(
                        "FIRM_FACTORY_ADDRESS", "FIRM", ul, p, f"Plant / Unit Details: {ul}", "TABLE_CELL", doc_t, conf,
                        source_label="Plant / Unit(s) Details", source_table="Plant / Unit(s) Details",
                        page_width=pw, page_height=ph,
                    )
                )
        else:
            unit_addr = match_multiline_value(
                text,
                ("Location of Plant / Unit", "Location of Plant", "Unit Address", "Plant Address", "Factory Address"),
                stop_labels=("Official Address", "Mobile", "Email", "Major Activity", "National Industry", "Date of"),
            )
            if unit_addr:
                out.candidates.append(
                    make_candidate(
                        "FIRM_FACTORY_ADDRESS", "FIRM", unit_addr[0], p, unit_addr[1], "EXACT_LABEL", doc_t, conf,
                        source_label="Location of Plant / Unit", page_width=pw, page_height=ph,
                    )
                )

        # FACTIVITY': Reconstruct NATIONAL INDUSTRY CLASSIFICATION CODE(S) table -> strictly prefer NIC 5 Digit description
        nic_sec = ""
        for hdr in (
            "NATIONAL INDUSTRY CLASSIFICATION CODE(S)",
            "National Industry Classification Codes",
            "National Industry Classification Code",
            "NATIONALINDUSTRY",
            "NIC Code",
        ):
            nic_sec = extract_section(text, hdr, ("Date of Udyam", "Disclaimer", "Plant / Unit", "Official Address", "MSME-DFO"))
            if nic_sec:
                break

        nic5_descriptions: list[str] = []
        nic5_codes: list[str] = []
        nic_fallback_descriptions: list[str] = []
        nic_fallback_codes: list[str] = []

        # 0. Check structured HTML tables first if present
        if ctx.html_tables:
            for k, v in ctx.html_tables.items():
                kl = k.lower()
                if "nic 5" in kl or "nic_5" in kl:
                    cm = re.match(r"^\s*(\d{5})\s*[-–:]?\s*(.+)$", v)
                    if cm:
                        nic5_codes.append(cm.group(1))
                        desc = _TRAILING_ACTIVITY_WORDS.sub("", cm.group(2)).strip(" |-:")
                        if desc and desc.lower() not in _GENERIC_MAJOR_ACT and desc not in nic5_descriptions:
                            nic5_descriptions.append(desc)

        if not nic_sec and ("nic 5" in text.lower() or "nic 4" in text.lower() or "nic 2" in text.lower() or "national industry" in text.lower() or "nationalindustry" in text.lower()):
            nic_sec = text

        if nic_sec and not nic5_descriptions:
            # 1. Explicit "NIC 5 Digit:" label first
            h5 = match_label_or_next_line(nic_sec, ("NIC 5 Digit", "NICS Digit"))
            if h5 and is_meaningful_value(h5[0]):
                code_m = re.match(r"^(\d{5})\s*[-–:|]?\s*(.+)$", h5[0])
                if code_m:
                    nic5_codes.append(code_m.group(1))
                    desc = _TRAILING_ACTIVITY_WORDS.sub("", code_m.group(2)).strip(" |-")
                    if desc and desc.lower() not in _GENERIC_MAJOR_ACT and desc not in nic5_descriptions:
                        nic5_descriptions.append(desc)

            # 2. Scan multi-line/table cells for 5-digit NIC rows e.g. "52101 - Warehousing of refrigerated (cold storage)"
            if not nic5_descriptions:
                nic_lines = [l.strip() for l in nic_sec.splitlines() if l.strip()]
                for i, line in enumerate(nic_lines):
                    is_multi_col = bool(re.search(r"\b\d{2}\s*[-–]\s*[A-Za-z]", line) and re.search(r"\b\d{4}\s*[-–]\s*[A-Za-z]", line))
                    for m_row in re.finditer(r"\b(\d{5})\s*(?:[-–:|]+|\s+)\s*([A-Za-z][^|\n]{4,140})", line):
                        code, desc = m_row.group(1), _TRAILING_ACTIVITY_WORDS.sub("", m_row.group(2)).strip(" |:-")
                        # When NIC 2, 4, 5 sit side-by-side on the same OCR line, use token x-coordinates to avoid pulling NIC 2/4 text!
                        if is_multi_col and ctx.tokens and ctx.page_dims:
                            code_tok = next((t for t in ctx.tokens if code in t.text), None)
                            if code_tok and len(code_tok.bbox) == 4:
                                col_x0 = code_tok.bbox[0] - 12.0
                                col_y0 = code_tok.bbox[1] - 6.0
                                col_y1 = code_tok.bbox[3] + max(45.0, ctx.page_dims[1] * 0.045)
                                act_tok = next((t for t in ctx.tokens if t.text.lower() in {"manufacturing", "services", "trading"} and t.bbox[0] > code_tok.bbox[2] and abs(t.bbox[1] - code_tok.bbox[1]) < 40), None)
                                col_x1 = (act_tok.bbox[0] - 6.0) if act_tok else (code_tok.bbox[0] + ctx.page_dims[0] * 0.28)
                                col_toks = [
                                    t for t in ctx.tokens
                                    if len(t.bbox) == 4 and col_x0 <= t.bbox[0] <= col_x1 and col_y0 <= t.bbox[1] <= col_y1
                                    and code not in t.text and t.text not in {"-", "–", "|"}
                                ]
                                col_toks.sort(key=lambda t: (int(t.bbox[1] / 14.0), t.bbox[0]))
                                reconstructed = _TRAILING_ACTIVITY_WORDS.sub("", " ".join(t.text for t in col_toks)).strip(" |:-")
                                if len(reconstructed) >= 6:
                                    desc = reconstructed
                        elif not is_multi_col and i + 1 < len(nic_lines) and not re.match(r"^[\d|]", nic_lines[i + 1]) and len(desc) < 40 and not any(k in nic_lines[i + 1].lower() for k in ("date of", "disclaimer", "msme")):
                            nxt_part = _TRAILING_ACTIVITY_WORDS.sub("", nic_lines[i + 1]).strip(" |:-")
                            if nxt_part and nxt_part.lower() not in _GENERIC_MAJOR_ACT:
                                desc = f"{desc} {nxt_part}".strip()
                        if desc and desc.lower() not in _GENERIC_MAJOR_ACT:
                            nic5_codes.append(code)
                            if desc not in nic5_descriptions:
                                nic5_descriptions.append(desc)

            # 3. Fallback to NIC 4 / NIC 2 ONLY if NIC 5-digit is genuinely missing
            if not nic5_descriptions:
                for lbl in ("NIC 4 Digit", "NIC 2 Digit"):
                    h = match_label_or_next_line(nic_sec, (lbl,))
                    if h and is_meaningful_value(h[0]):
                        cm = re.match(r"^(\d{2,4})\s*[-–:|]?\s*(.+)$", h[0])
                        if cm:
                            nic_fallback_codes.append(cm.group(1))
                            desc = _TRAILING_ACTIVITY_WORDS.sub("", cm.group(2)).strip(" |-")
                            if desc and desc.lower() not in _GENERIC_MAJOR_ACT and desc not in nic_fallback_descriptions:
                                nic_fallback_descriptions.append(desc)

        if nic5_descriptions:
            combined_act = "; ".join(nic5_descriptions)
            ev_str = f"NIC 5-Digit [{', '.join(nic5_codes)}]: {combined_act}"
            out.candidates.append(
                make_candidate(
                    "FIRM_ACTIVITY", "FIRM", combined_act, p, ev_str, "TABLE_CELL", doc_t, conf,
                    source_label="NIC 5 Digit", source_table="NATIONAL INDUSTRY CLASSIFICATION CODE(S)",
                    page_width=pw, page_height=ph,
                )
            )
        elif nic_fallback_descriptions:
            combined_act = "; ".join(nic_fallback_descriptions)
            ev_str = f"NIC Table [{', '.join(nic_fallback_codes)}]: {combined_act}"
            out.candidates.append(
                make_candidate(
                    "FIRM_ACTIVITY", "FIRM", combined_act, p, ev_str, "TABLE_CELL", doc_t, conf,
                    source_label="NIC Code", source_table="NATIONAL INDUSTRY CLASSIFICATION CODE(S)",
                    page_width=pw, page_height=ph,
                )
            )

        # Only the Udyam registration label identifies the certificate registration date.
        inc_dt = match_label_or_next_line(
            text,
            ("Date of Udyam Registration", "Udyam Registration Date"),
        )
        if inc_dt:
            md = DATE_RE.search(inc_dt[0])
            if md:
                out.candidates.append(
                    make_candidate(
                        "FIRM_UDYAM_DATE", "FIRM", md.group(1), p, inc_dt[1], "EXACT_LABEL", doc_t, conf,
                        source_label="Date of Udyam Registration", page_width=pw, page_height=ph,
                    )
                )
        elif ctx.tokens:
            pos_inc = find_value_by_position(ctx.tokens, ("Date of Udyam Registration", "Udyam Registration Date"), ctx.page_dims)
            if pos_inc:
                md = DATE_RE.search(pos_inc[0])
                if md:
                    out.candidates.append(
                        make_candidate(
                            "FIRM_UDYAM_DATE", "FIRM", md.group(1), p, pos_inc[3], "POSITION_BASED", doc_t, pos_inc[2] or conf,
                            bounding_box=pos_inc[1], source_label="Date of Udyam Registration", page_width=pw, page_height=ph,
                        )
                    )

        owner_hit = match_label_or_next_line(text, ("Owner Name", "Name of Proprietor", "Proprietor Name"))
        comm_dt = match_label_or_next_line(text, ("Date of Commencement of Production/Business", "Date of Commencement"))
        comm_val = DATE_RE.search(comm_dt[0]).group(1) if comm_dt and DATE_RE.search(comm_dt[0]) else None
        ent_type = match_label_or_next_line(text, ("Enterprise Type", "Type of Enterprise", "Classification"))
        ent_clean = None
        if ent_type:
            m_ent = re.search(r"\b(Micro|Small|Medium)\b", ent_type[0], re.IGNORECASE)
            ent_clean = m_ent.group(1).capitalize() if m_ent else ent_type[0]
        org_type = match_label_or_next_line(text, ("Type of Organisation", "Organisation Type", "Constitution"))

        contact = re.search(r"(?im)^\s*(?:(?:registered|contact|enterprise|firm)\s+)?e[- ]?mail(?:\s+(?:id|address))?[ \t:|.-]*(?:\r?\n[ \t]*)?([^\s|]+@[^\s|]+)", text)
        em = EMAIL_RE.search(contact.group(1).replace("¥", "Y")) if contact else None
        if not em:
            # Handle hyphen-wrapped email across two lines (e.g. "USER33IT-\nEmail: 56@YAHOO.COM")
            m_wrap = re.search(r"([A-Za-z0-9._%+\-]{3,})-\s*[|]?\s*\n[^\n]*?e[- ]?mail\s*[:\-]?\s*([A-Za-z0-9._%+\-]+@[A-Za-z0-9.¥\-]+\.[A-Za-z]{2,})", text, re.IGNORECASE)
            if m_wrap:
                joined_em = (m_wrap.group(1) + m_wrap.group(2)).replace("¥", "Y")
                em = EMAIL_RE.search(joined_em)
        if em:
            out.candidates.append(
                make_candidate("FIRM_EMAIL", "FIRM", em.group(1).lower(), p, f"Email: {em.group(1)}", "REGEX_VALIDATED", doc_t, conf, page_width=pw, page_height=ph)
            )
        mb = MOBILE_RE.search(text)
        if mb:
            out.candidates.append(
                make_candidate("FIRM_MOBILE", "FIRM", mb.group(1), p, f"Mobile: {mb.group(1)}", "REGEX_VALIDATED", doc_t, conf, page_width=pw, page_height=ph)
            )

        out.background_facts.append(
            BackgroundFacts(
                sourceDocumentType=doc_t,
                firmName=clean_ent_name or (name_hit[0] if name_hit else None),
                proprietorName=owner_hit[0] if owner_hit else None,
                businessAddress=reg_addr_val,
                businessActivity="; ".join(nic5_descriptions or nic_fallback_descriptions) if (nic5_descriptions or nic_fallback_descriptions) else None,
                constitution=org_type[0] if org_type else None,
                commencementDate=comm_val,
                establishmentInfo=ent_clean,
                sourceDocument=ctx.filename,
                pageNumbers=[p],
            )
        )
        return out
