"""Income Tax Return (ITR) extractor keeping AY and FY distinct."""

from __future__ import annotations

import re

from app.classification import document_types as dt
from app.extraction.candidate_builder import make_candidate
from app.extraction.label_matcher import match_labeled_value, match_multiline_value
from app.extraction.regex_patterns import AY_RE, FY_RE, PAN_RE, parse_indian_decimal
from app.extractors.base_extractor import BaseExtractor, ExtractionContext, ExtractionOutput
from app.schemas.background_facts import BackgroundFacts


class ItrExtractor(BaseExtractor):
    document_type = dt.INCOME_TAX_RETURN

    def extract(self, ctx: ExtractionContext) -> ExtractionOutput:
        out = ExtractionOutput()
        text = ctx.text
        p = ctx.page_number
        conf = ctx.ocr_confidence
        doc_t = dt.INCOME_TAX_RETURN

        assessee = match_labeled_value(text, ("Name of Assessee", "Assessee Name", "Name"))
        if assessee:
            out.candidates.append(make_candidate("PROP_NAME", "PROPRIETOR", assessee[0], p, assessee[1], "LABEL_MATCH", doc_t, conf))

        bname = match_labeled_value(text, ("Name of Business", "Trade Name", "Business Name", "Firm Name"))
        if bname:
            out.candidates.append(make_candidate("FIRM_NAME", "FIRM", bname[0], p, bname[1], "LABEL_MATCH", doc_t, conf))

        pan_val = None
        mp = PAN_RE.search(text.upper())
        if mp:
            pan_val = mp.group(1)
            out.candidates.append(
                make_candidate("PROP_PAN", "PROPRIETOR", pan_val, p, f"ITR PAN: {pan_val[:2]}******{pan_val[-2:]}", "REGEX", doc_t, conf)
            )

        addr_hit = match_multiline_value(text, ("Address", "Business Address"), stop_labels=("PAN", "Assessment Year", "Filing Status"))
        act_hit = match_labeled_value(text, ("Nature of Business", "Business Activity"))
        if act_hit:
            out.candidates.append(make_candidate("FIRM_ACTIVITY", "FIRM", act_hit[0], p, act_hit[1], "LABEL_MATCH", doc_t, conf))

        ay_m = AY_RE.search(text)
        fy_m = FY_RE.search(text)
        gti_hit = match_labeled_value(text, ("Gross Total Income", "Total Income", "Business Turnover"))
        gti_dec = parse_indian_decimal(gti_hit[0]) if gti_hit else None

        out.background_facts.append(
            BackgroundFacts(
                sourceDocumentType=doc_t,
                firmName=bname[0] if bname else None,
                proprietorName=assessee[0] if assessee else None,
                pan=pan_val[:2] + "******" + pan_val[-2:] if pan_val else None,
                businessAddress=addr_hit[0] if addr_hit else None,
                businessActivity=act_hit[0] if act_hit else None,
                assessmentYear=re.sub(r"\s+", "", ay_m.group(1)) if ay_m else None,
                financialYear=re.sub(r"\s+", "", fy_m.group(1)) if fy_m else None,
                turnoverAmount=str(gti_dec) if gti_dec is not None else None,
                sourceDocument=ctx.filename,
                pageNumbers=[p],
            )
        )
        return out

