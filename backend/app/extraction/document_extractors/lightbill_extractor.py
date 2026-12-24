"""Electricity bill extractor (Consumer Number -> LIGHTBILL', never Bill Number)."""

from __future__ import annotations

from backend.app.extraction.candidate_builder import build_candidate
from backend.app.extraction.label_extractor import extract_labeled_value
from backend.app.schemas.field_candidate import FieldCandidate
from backend.app.schemas.ocr import DocumentOCRResult


def extract_lightbill(doc: DocumentOCRResult) -> list[FieldCandidate]:
    candidates: list[FieldCandidate] = []
    for page in doc.pages:
        txt = page.text or ""
        if not txt.strip():
            continue

        consumer_no = extract_labeled_value(
            txt,
            ("Consumer Number", "Consumer No", "Consumer No.", "Service Number", "Service No"),
        )
        if consumer_no:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="LIGHTBILL'",
                    original_value=consumer_no[0],
                    supporting_text=consumer_no[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )

        consumer_name = extract_labeled_value(txt, ("Consumer Name", "Name"))
        if consumer_name:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FNAME'",
                    original_value=consumer_name[0],
                    supporting_text=consumer_name[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )

        # Premises address on electricity bill is mapped to Factory/Premises only if explicitly labeled Factory/Plant
        factory_addr = extract_labeled_value(txt, ("Factory Address", "Plant Address", "Premises Address", "Installation Address"))
        if factory_addr:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FFADD'",
                    original_value=factory_addr[0],
                    supporting_text=factory_addr[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )

    return candidates

