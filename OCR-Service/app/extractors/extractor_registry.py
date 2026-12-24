"""Extractor registry dispatching one or more document-type extractors per page."""

from __future__ import annotations

from app.classification import document_types as dt
from app.extraction.candidate_builder import dedup_candidates
from app.extractors.aadhaar_extractor import AadhaarExtractor
from app.extractors.audit_extractor import AuditExtractor
from app.extractors.base_extractor import BaseExtractor, ExtractionContext, ExtractionOutput
from app.extractors.commercial_cibil_extractor import CommercialCibilExtractor
from app.extractors.commercial_crif_extractor import CommercialCrifExtractor
from app.extractors.generic_extractor import GenericExtractor
from app.extractors.gst_extractor import GstExtractor
from app.extractors.itr_extractor import ItrExtractor
from app.extractors.pan_extractor import PanExtractor
from app.extractors.personal_cibil_extractor import PersonalCibilExtractor
from app.extractors.personal_crif_extractor import PersonalCrifExtractor
from app.extractors.purchase_register_extractor import PurchaseRegisterExtractor
from app.extractors.sales_register_extractor import SalesRegisterExtractor
from app.extractors.udyam_extractor import UdyamExtractor

_REGISTRY: dict[str, BaseExtractor] = {
    dt.UDYAM_CERTIFICATE: UdyamExtractor(),
    dt.GST_CERTIFICATE: GstExtractor(),
    dt.PAN_CARD: PanExtractor(),
    dt.AADHAAR_CARD: AadhaarExtractor(),
    dt.AADHAAR_FRONT: AadhaarExtractor(),
    dt.AADHAAR_BACK: AadhaarExtractor(),
    dt.COMMERCIAL_CIBIL: CommercialCibilExtractor(),
    dt.COMMERCIAL_CRIF: CommercialCrifExtractor(),
    dt.PERSONAL_CIBIL: PersonalCibilExtractor(),
    dt.PERSONAL_CRIF: PersonalCrifExtractor(),
    dt.AUDIT_REPORT: AuditExtractor(),
    dt.INCOME_TAX_RETURN: ItrExtractor(),
    "ITR": ItrExtractor(),
    dt.SALES_REGISTER: SalesRegisterExtractor(),
    dt.PURCHASE_REGISTER: PurchaseRegisterExtractor(),
}
_GENERIC = GenericExtractor()


def run_extractors_for_page(ctx: ExtractionContext, detected_types: list[str] | None = None) -> ExtractionOutput:
    merged = ExtractionOutput()
    if not ctx.text.strip():
        return merged

    types_to_run: list[str] = []
    if detected_types:
        types_to_run.extend(detected_types)
    if ctx.doc_type and ctx.doc_type not in types_to_run:
        types_to_run.append(ctx.doc_type)

    ran_specific = False
    for d_type in types_to_run:
        extractor = _REGISTRY.get(d_type)
        if extractor is not None:
            res = extractor.extract(ctx)
            merged.candidates.extend(res.candidates)
            merged.credit_facts.extend(res.credit_facts)
            merged.background_facts.extend(res.background_facts)
            merged.warnings.extend(res.warnings)
            ran_specific = True

    # Run generic labeled fallback for UNKNOWN / SUPPORTING / DOCX / TXT / unfilled labels
    if not ran_specific or ctx.doc_type in {dt.UNKNOWN, dt.SUPPORTING_DOCUMENT, dt.FINANCIAL_STATEMENT}:
        gres = _GENERIC.extract(ctx)
        merged.candidates.extend(gres.candidates)
        merged.warnings.extend(gres.warnings)
    else:
        gres = _GENERIC.extract(ctx)
        existing_pairs = {(c.semanticField, c.entityType) for c in merged.candidates}
        for c in gres.candidates:
            if (c.semanticField, c.entityType) not in existing_pairs:
                merged.candidates.append(c)

    merged.candidates = dedup_candidates(merged.candidates)
    return merged

