"""Generic key-value extractor for TXT/DOCX/supporting documents."""

from __future__ import annotations

from app.extraction.candidate_builder import make_candidate
from app.extraction.label_matcher import fuzzy_match_label, match_labeled_value
from app.extraction.table_extractor import extract_kv_from_text_tables
from app.extractors.base_extractor import BaseExtractor, ExtractionContext, ExtractionOutput

GENERIC_LABEL_MAP: list[tuple[tuple[str, ...], str, str]] = [
    (("Firm Name", "FNAME'", "Trade Name", "Borrower Name", "Name of Enterprise"), "FIRM_NAME", "FIRM"),
    (("Firm Mobile Number", "FMOBNO'", "Mobile No", "Mobile Number"), "FIRM_MOBILE", "FIRM"),
    (("Firm Email ID", "Firm Email", "Enterprise Email", "Business Email", "FEMAILID'"), "FIRM_EMAIL", "FIRM"),
    (("Firm Registered Address", "Firm Register Address", "FRADD'", "Registered Address"), "FIRM_REG_ADDRESS", "FIRM"),
    (("Firm Factory Address", "FFADD'", "Factory Address", "Plant Address"), "FIRM_FACTORY_ADDRESS", "FIRM"),
    (("Firm Activity", "FACTIVITY'", "Business Activity", "Nature of Business"), "FIRM_ACTIVITY", "FIRM"),
    (("Proprietor Name", "PROPNAME'", "Owner Name"), "PROP_NAME", "PROPRIETOR"),
    (("Proprietor Father's Name", "Proprietor Father Name", "PROPFANAME'"), "PROP_FATHER_NAME", "PROPRIETOR"),
    (("Proprietor Qualification", "Proprietor Education", "PROPQUALIFICATION'"), "PROP_QUALIFICATION", "PROPRIETOR"),
    (("Proprietor Address", "PROPADD'", "Residential Address"), "PROP_ADDRESS", "PROPRIETOR"),
    (("Proprietor PAN", "PROPPAN'"), "PROP_PAN", "PROPRIETOR"),
    (("Proprietor DOB", "PROPDOB'"), "PROP_DOB", "PROPRIETOR"),
]


class GenericExtractor(BaseExtractor):
    document_type = "SUPPORTING_DOCUMENT"

    def extract(self, ctx: ExtractionContext) -> ExtractionOutput:
        out = ExtractionOutput()
        text = ctx.text
        p = ctx.page_number
        conf = ctx.ocr_confidence
        doc_t = ctx.doc_type or "UNKNOWN"
        pw, ph = ctx.page_dims if ctx.page_dims else (None, None)
        table_kv = extract_kv_from_text_tables(text)

        for lbls, sem, ent in GENERIC_LABEL_MAP:
            hit = match_labeled_value(text, lbls)
            method = "EXACT_LABEL"
            if not hit:
                for lbl in lbls:
                    if lbl.lower() in table_kv:
                        hit = table_kv[lbl.lower()]
                        method = "TABLE_CELL"
                        break
            if not hit and sem not in {"PROP_NAME", "PROP_FATHER_NAME", "PROP_QUALIFICATION", "FIRM_EMAIL"}:
                hit = fuzzy_match_label(text, lbls, threshold=90)
                if hit:
                    method = "EXACT_LABEL"
            if hit:
                out.candidates.append(
                    make_candidate(
                        sem, ent, hit[0], p, hit[1], method, doc_t, conf,
                        source_label=lbls[0], page_width=pw, page_height=ph,
                    )
                )

        return out
