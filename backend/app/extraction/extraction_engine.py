"""Phase 3 Extraction Engine orchestrating document extractors and entity resolution."""

from __future__ import annotations

from backend.app.entity_resolution.entity_identifier import resolve_entities_and_candidates
from backend.app.extraction.document_extractors.aadhaar_extractor import extract_aadhaar
from backend.app.extraction.document_extractors.agreement_extractor import extract_agreement
from backend.app.extraction.document_extractors.cibil_extractor import extract_cibil
from backend.app.extraction.document_extractors.crif_extractor import extract_crif
from backend.app.extraction.document_extractors.financial_extractor import extract_financial
from backend.app.extraction.document_extractors.fssai_extractor import extract_fssai
from backend.app.extraction.document_extractors.generic_extractor import extract_generic
from backend.app.extraction.document_extractors.gpcb_extractor import extract_gpcb
from backend.app.extraction.document_extractors.gst_extractor import extract_gst
from backend.app.extraction.document_extractors.inspection_extractor import extract_inspection
from backend.app.extraction.document_extractors.lightbill_extractor import extract_lightbill
from backend.app.extraction.document_extractors.notepad_extractor import extract_notepad
from backend.app.extraction.document_extractors.pan_extractor import extract_pan
from backend.app.extraction.document_extractors.sanction_extractor import extract_sanction
from backend.app.extraction.document_extractors.udyam_extractor import extract_udyam
from backend.app.schemas.entity import EntityRecord
from backend.app.schemas.field_candidate import FieldCandidate
from backend.app.schemas.ocr import DocumentOCRResult
from backend.app.schemas.template import FieldDefinition


def run_extraction_pipeline(
    docs: list[DocumentOCRResult],
    registry_fields: list[FieldDefinition],
) -> tuple[list[EntityRecord], list[FieldCandidate], list[str]]:
    """Extract candidates from stored OCR results without re-running OCR."""
    all_candidates: list[FieldCandidate] = []
    extractors_executed: list[str] = []

    specialized_map = {
        "GST_CERTIFICATE": ("gst_extractor", extract_gst),
        "UDYAM_CERTIFICATE": ("udyam_extractor", extract_udyam),
        "PAN_CARD": ("pan_extractor", extract_pan),
        "AADHAAR_CARD": ("aadhaar_extractor", extract_aadhaar),
        "ELECTRICITY_BILL": ("lightbill_extractor", extract_lightbill),
        "GPCB_CERTIFICATE": ("gpcb_extractor", extract_gpcb),
        "FSSAI_CERTIFICATE": ("fssai_extractor", extract_fssai),
        "CIBIL_REPORT": ("cibil_extractor", extract_cibil),
        "CRIF_REPORT": ("crif_extractor", extract_crif),
        "SANCTION_LETTER": ("sanction_extractor", extract_sanction),
        "AGREEMENT": ("agreement_extractor", extract_agreement),
        "INSPECTION_REPORT": ("inspection_extractor", extract_inspection),
        "FINANCIAL_STATEMENT": ("financial_extractor", extract_financial),
    }

    for doc in docs:
        doc_cands: list[FieldCandidate] = []
        if doc.document_type in specialized_map:
            ext_name, ext_fn = specialized_map[doc.document_type]
            extractors_executed.append(ext_name)
            doc_cands = ext_fn(doc)

            # Supplement with exact field codes, table cells, and explicit labeled lines
            existing_codes_and_vals = {(c.field_code, c.normalized_value) for c in doc_cands}
            existing_codes = {c.field_code for c in doc_cands}
            for gc in extract_generic(doc, registry_fields):
                if (gc.field_code, gc.normalized_value) in existing_codes_and_vals:
                    continue
                if gc.extraction_method in {"exact_field_code", "table_cell"} or (
                    gc.extraction_method == "label_value" and gc.field_code not in existing_codes
                ):
                    doc_cands.append(gc)
                    existing_codes_and_vals.add((gc.field_code, gc.normalized_value))
        elif doc.document_type == "NOTEPAD":
            extractors_executed.append("notepad_extractor")
            doc_cands = extract_notepad(doc, registry_fields)
        else:
            extractors_executed.append("generic_extractor")
            doc_cands = extract_generic(doc, registry_fields)

        all_candidates.extend(doc_cands)

    entities, resolved_candidates = resolve_entities_and_candidates(docs, all_candidates)
    return entities, resolved_candidates, extractors_executed
