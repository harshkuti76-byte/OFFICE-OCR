"""Multi-page Audit Report extractor (distinguishes borrower firm vs statutory auditor)."""

from __future__ import annotations

import re

from app.classification import document_types as dt
from app.extraction.candidate_builder import make_candidate
from app.extraction.label_matcher import match_labeled_value, match_multiline_value
from app.extraction.regex_patterns import FY_RE, GSTIN_RE, PAN_RE, parse_indian_decimal
from app.extractors.base_extractor import BaseExtractor, ExtractionContext, ExtractionOutput
from app.schemas.background_facts import BackgroundFacts


def _is_auditor_context(line: str) -> bool:
    low = line.lower()
    return any(k in low for k in ("auditor", "chartered accountant", "ca ", "m/s.", "membership no", "frn", "udin"))


class AuditExtractor(BaseExtractor):
    document_type = dt.AUDIT_REPORT

    def extract(self, ctx: ExtractionContext) -> ExtractionOutput:
        out = ExtractionOutput()
        text = ctx.text
        p = ctx.page_number
        conf = ctx.ocr_confidence
        doc_t = dt.AUDIT_REPORT

        firm_hit = match_labeled_value(text, ("Name of Assessee", "Name of Firm", "Assessee Name", "Firm Name", "Borrower Name"))
        if firm_hit and not _is_auditor_context(firm_hit[1]):
            out.candidates.append(make_candidate("FNAME_CAND" if False else "FIRM_NAME", "FIRM", firm_hit[0], p, firm_hit[1], "LABEL_MATCH", doc_t, conf))

        prop_hit = match_labeled_value(text, ("Proprietor Name", "Name of Proprietor", "Partner Name"))
        if prop_hit and not _is_auditor_context(prop_hit[1]):
            out.candidates.append(make_candidate("PROP_NAME", "PROPRIETOR", prop_hit[0], p, prop_hit[1], "LABEL_MATCH", doc_t, conf))

        # Extract assessee PAN/GSTIN while ignoring auditor PAN lines
        pan_val = None
        for line in text.splitlines():
            if _is_auditor_context(line):
                continue
            if "pan" in line.lower() or "assessee" in line.lower() or "firm" in line.lower():
                mp = PAN_RE.search(line.upper())
                if mp:
                    pan_val = mp.group(1)
                    out.candidates.append(
                        make_candidate("FIRM_PAN", "FIRM", pan_val, p, f"Audit PAN: {pan_val[:2]}******{pan_val[-2:]}", "LABEL_MATCH", doc_t, conf)
                    )
                    break

        gst_val = None
        mg = GSTIN_RE.search(text.upper())
        if mg:
            gst_val = mg.group(1)
            out.candidates.append(make_candidate("FIRM_GSTIN", "FIRM", gst_val, p, gst_val, "REGEX", doc_t, conf))

        addr_hit = match_multiline_value(text, ("Address of Assessee", "Business Address", "Registered Office"), stop_labels=("PAN", "Nature", "Financial"))
        if addr_hit and not _is_auditor_context(addr_hit[1]):
            out.candidates.append(make_candidate("FIRM_REG_ADDRESS", "FIRM", addr_hit[0], p, addr_hit[1], "MULTILINE_LABEL", doc_t, conf))

        act_hit = match_labeled_value(text, ("Nature of Business", "Business Activity"))
        if act_hit:
            out.candidates.append(make_candidate("FIRM_ACTIVITY", "FIRM", act_hit[0], p, act_hit[1], "LABEL_MATCH", doc_t, conf))

        fy_hit = FY_RE.search(text)
        const_hit = match_labeled_value(text, ("Constitution", "Status", "Status of Assessee"))
        turn_hit = match_labeled_value(text, ("Total Turnover", "Turnover", "Gross Receipts", "Sales Turnover"))
        purch_hit = match_labeled_value(text, ("Total Purchases", "Purchases"))

        turn_dec = parse_indian_decimal(turn_hit[0]) if turn_hit else None
        purch_dec = parse_indian_decimal(purch_hit[0]) if purch_hit else None

        out.background_facts.append(
            BackgroundFacts(
                sourceDocumentType=doc_t,
                firmName=firm_hit[0] if firm_hit else None,
                proprietorName=prop_hit[0] if prop_hit else None,
                pan=pan_val[:2] + "******" + pan_val[-2:] if pan_val else None,
                gstin=gst_val,
                businessAddress=addr_hit[0] if addr_hit else None,
                businessActivity=act_hit[0] if act_hit else None,
                constitution=const_hit[0] if const_hit else None,
                financialYear=re.sub(r"\s+", "", fy_hit.group(1)) if fy_hit else None,
                turnoverAmount=str(turn_dec) if turn_dec is not None else None,
                purchaseAmount=str(purch_dec) if purch_dec is not None else None,
                sourceDocument=ctx.filename,
                pageNumbers=[p],
            )
        )
        return out

