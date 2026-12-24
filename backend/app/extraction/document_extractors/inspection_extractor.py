"""Unit Inspection Report extractor."""

from __future__ import annotations

from backend.app.extraction.candidate_builder import build_candidate
from backend.app.extraction.label_extractor import extract_labeled_value
from backend.app.extraction.regex_extractor import DATE_PATTERN
from backend.app.schemas.field_candidate import FieldCandidate
from backend.app.schemas.ocr import DocumentOCRResult


def extract_inspection(doc: DocumentOCRResult) -> list[FieldCandidate]:
    candidates: list[FieldCandidate] = []
    for page in doc.pages:
        txt = page.text or ""
        if not txt.strip():
            continue

        insp_date = extract_labeled_value(txt, ("Inspection Date", "Date of Inspection"))
        if insp_date:
            m_d = DATE_PATTERN.search(insp_date[0])
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="INSPDATE'",
                    original_value=m_d.group(1) if m_d else insp_date[0],
                    supporting_text=insp_date[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )

        officer = extract_labeled_value(txt, ("Inspecting Officer", "Inspected By", "Officer Name"))
        if officer:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="INSPOFFICER'",
                    original_value=officer[0],
                    supporting_text=officer[1],
                    extraction_method="label_value",
                    entity_role="BANK",
                )
            )

        factory_addr = extract_labeled_value(txt, ("Factory Address", "Unit Address", "Site Address"))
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

