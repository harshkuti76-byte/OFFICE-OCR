"""Aadhaar Card extractor (never reconstructs masked Aadhaar or birth-year-only DOB)."""

from __future__ import annotations

from backend.app.extraction.candidate_builder import build_candidate
from backend.app.extraction.label_extractor import extract_labeled_value
from backend.app.extraction.regex_extractor import (
    AADHAAR_PATTERN,
    DATE_PATTERN,
    MASKED_AADHAAR_PATTERN,
)
from backend.app.schemas.field_candidate import FieldCandidate
from backend.app.schemas.ocr import DocumentOCRResult


def extract_aadhaar(doc: DocumentOCRResult) -> list[FieldCandidate]:
    candidates: list[FieldCandidate] = []
    for page in doc.pages:
        txt = page.text or ""
        if not txt.strip():
            continue

        m_aadhaar = AADHAAR_PATTERN.search(txt)
        m_masked = MASKED_AADHAAR_PATTERN.search(txt) if not m_aadhaar else None
        if m_aadhaar:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="PROPADHAR'",
                    original_value=m_aadhaar.group(1),
                    supporting_text="Aadhaar identifier detected",
                    extraction_method="document_regex",
                    entity_role="ENTITY_UNRESOLVED",
                )
            )
        elif m_masked:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="PROPADHAR'",
                    original_value=m_masked.group(1),
                    supporting_text="Masked Aadhaar detected (not reconstructed)",
                    extraction_method="document_regex",
                    entity_role="ENTITY_UNRESOLVED",
                )
            )

        name = extract_labeled_value(txt, ("Name",))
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

        # Only accept full DOB (never infer exact DOB from Year of Birth alone)
        dob = extract_labeled_value(txt, ("DOB", "Date of Birth"))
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

        addr = extract_labeled_value(txt, ("Address", "Residential Address"))
        if addr:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="PROPADD'",
                    original_value=addr[0],
                    supporting_text=addr[1],
                    extraction_method="label_value",
                    entity_role="ENTITY_UNRESOLVED",
                )
            )

    return candidates

