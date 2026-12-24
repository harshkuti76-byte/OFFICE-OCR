"""GPCB (Gujarat Pollution Control Board) consent certificate extractor."""

from __future__ import annotations

from backend.app.extraction.candidate_builder import build_candidate
from backend.app.extraction.label_extractor import extract_labeled_value
from backend.app.schemas.field_candidate import FieldCandidate
from backend.app.schemas.ocr import DocumentOCRResult


def extract_gpcb(doc: DocumentOCRResult) -> list[FieldCandidate]:
    candidates: list[FieldCandidate] = []
    for page in doc.pages:
        txt = page.text or ""
        if not txt.strip():
            continue

        consent = extract_labeled_value(
            txt,
            ("Consent Order No", "CCA No", "GPCB Consent No", "Consent No", "Order No"),
        )
        if consent:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="GPCB'",
                    original_value=consent[0],
                    supporting_text=consent[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )

        unit_name = extract_labeled_value(txt, ("Unit Name", "Industry Name", "M/s"))
        if unit_name:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FNAME'",
                    original_value=unit_name[0],
                    supporting_text=unit_name[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )

        plant_addr = extract_labeled_value(txt, ("Plant Address", "Factory Address", "Site Address"))
        if plant_addr:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FFADD'",
                    original_value=plant_addr[0],
                    supporting_text=plant_addr[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )

    return candidates

