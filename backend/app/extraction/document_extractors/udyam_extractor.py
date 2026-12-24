"""Udyam Registration Certificate extractor."""

from __future__ import annotations

from backend.app.extraction.candidate_builder import build_candidate
from backend.app.extraction.label_extractor import extract_labeled_value
from backend.app.extraction.regex_extractor import DATE_PATTERN, UDYAM_PATTERN
from backend.app.schemas.field_candidate import FieldCandidate
from backend.app.schemas.ocr import DocumentOCRResult


def extract_udyam(doc: DocumentOCRResult) -> list[FieldCandidate]:
    candidates: list[FieldCandidate] = []
    for page in doc.pages:
        txt = page.text or ""
        if not txt.strip():
            continue

        m_u = UDYAM_PATTERN.search(txt)
        if m_u:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FUDYAM'",
                    original_value=m_u.group(1),
                    supporting_text=m_u.group(0),
                    extraction_method="document_regex",
                    entity_role="FIRM",
                )
            )

        ent_name = extract_labeled_value(txt, ("Name of Enterprise", "Enterprise Name"))
        if ent_name:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FNAME'",
                    original_value=ent_name[0],
                    supporting_text=ent_name[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )

        # Explicitly match Udyam Registration Date (do NOT confuse with Date of Commencement)
        reg_date = extract_labeled_value(txt, ("Date of Udyam Registration", "Udyam Registration Date", "Date of Registration"))
        if reg_date:
            m_d = DATE_PATTERN.search(reg_date[0])
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FUDYAMDATE'",
                    original_value=m_d.group(1) if m_d else reg_date[0],
                    supporting_text=reg_date[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )

        activity = extract_labeled_value(txt, ("Major Activity", "National Industry Classification Code", "Activity"))
        if activity:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FACTIVITY'",
                    original_value=activity[0],
                    supporting_text=activity[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )

        official_addr = extract_labeled_value(txt, ("Official Address of Enterprise", "Official Address"))
        if official_addr:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FRADD'",
                    original_value=official_addr[0],
                    supporting_text=official_addr[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )

        unit_addr = extract_labeled_value(txt, ("Location of Plant / Unit", "Unit Address", "Plant Address", "Factory Address"))
        if unit_addr:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FFADD'",
                    original_value=unit_addr[0],
                    supporting_text=unit_addr[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )

    return candidates

