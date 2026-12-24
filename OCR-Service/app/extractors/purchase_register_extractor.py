"""Purchase Register extractor using strict Decimal Indian number parsing."""

from __future__ import annotations

import re

from app.classification import document_types as dt
from app.extraction.candidate_builder import make_candidate
from app.extraction.label_matcher import match_labeled_value
from app.extraction.regex_patterns import FY_RE, parse_indian_decimal
from app.extractors.base_extractor import BaseExtractor, ExtractionContext, ExtractionOutput
from app.schemas.background_facts import BackgroundFacts


class PurchaseRegisterExtractor(BaseExtractor):
    document_type = dt.PURCHASE_REGISTER

    def extract(self, ctx: ExtractionContext) -> ExtractionOutput:
        out = ExtractionOutput()
        text = ctx.text
        p = ctx.page_number
        conf = ctx.ocr_confidence
        doc_t = dt.PURCHASE_REGISTER

        firm = match_labeled_value(text, ("Firm Name", "Company Name", "Name of Business"))
        if firm:
            out.candidates.append(make_candidate("FIRM_NAME", "FIRM", firm[0], p, firm[1], "LABEL_MATCH", doc_t, conf))

        period = match_labeled_value(text, ("Reporting Period", "Period", "From Date"))
        fy_m = FY_RE.search(text)
        total_hit = match_labeled_value(text, ("Total Purchases", "Total Purchase", "Gross Purchases", "Total Inward Supplies"))
        total_dec = parse_indian_decimal(total_hit[0]) if total_hit else None

        out.background_facts.append(
            BackgroundFacts(
                sourceDocumentType=doc_t,
                firmName=firm[0] if firm else None,
                financialYear=re.sub(r"\s+", "", fy_m.group(1)) if fy_m else None,
                reportingPeriod=period[0] if period else None,
                purchaseTotal=str(total_dec) if total_dec is not None else None,
                sourceDocument=ctx.filename,
                pageNumbers=[p],
            )
        )
        return out

