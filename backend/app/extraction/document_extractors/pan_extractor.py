"""PAN Card extractor (leaves entity role unresolved until identity matching)."""

from __future__ import annotations

from backend.app.extraction.candidate_builder import build_candidate
from backend.app.extraction.label_extractor import extract_labeled_value
from backend.app.extraction.regex_extractor import DATE_PATTERN, PAN_PATTERN
from backend.app.schemas.field_candidate import FieldCandidate
from backend.app.schemas.ocr import DocumentOCRResult


def extract_pan(doc: DocumentOCRResult) -> list[FieldCandidate]:
    candidates: list[FieldCandidate] = []
    for page in doc.pages:
        txt = page.text or ""
        if not txt.strip():
            continue

        m_pan = PAN_PATTERN.search(txt.upper())
        if m_pan:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="PROPPAN'",
                    original_value=m_pan.group(1),
                    supporting_text=m_pan.group(0),
                    extraction_method="document_regex",
                    entity_role="ENTITY_UNRESOLVED",
                )
            )

        name = extract_labeled_value(txt, ("Name", "Cardholder Name"))
        if name:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="PROPNAME'",
                    original_value=name[0],
                    supporting_text=name[1],
                    extraction_method="label_value",
                    entity_role="ENTITY_UNRESOLVED",
                )
            )

        father = extract_labeled_value(txt, ("Father's Name", "Father Name", "Fathers Name"))
        if father:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="PROPFANAME'",
                    original_value=father[0],
                    supporting_text=father[1],
                    extraction_method="label_value",
                    entity_role="ENTITY_UNRESOLVED",
                )
            )

        dob = extract_labeled_value(txt, ("Date of Birth", "DOB", "Birth Date"))
        if dob:
            m_d = DATE_PATTERN.search(dob[0])
            if m_d:
                candidates.append(
                    build_candidate(
                        doc=doc,
                        page=page,
                        field_code="PROPDOB'",
                        original_value=m_d.group(1),
                        supporting_text=dob[1],
                        extraction_method="label_value",
                        entity_role="ENTITY_UNRESOLVED",
                    )
                )

    return candidates

