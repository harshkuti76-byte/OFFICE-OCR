"""Loan Agreement extractor."""

from __future__ import annotations

from backend.app.extraction.candidate_builder import build_candidate
from backend.app.extraction.label_extractor import extract_labeled_value
from backend.app.extraction.regex_extractor import DATE_PATTERN
from backend.app.schemas.field_candidate import FieldCandidate
from backend.app.schemas.ocr import DocumentOCRResult


def extract_agreement(doc: DocumentOCRResult) -> list[FieldCandidate]:
    candidates: list[FieldCandidate] = []
    for page in doc.pages:
        txt = page.text or ""
        if not txt.strip():
            continue

        agr_date = extract_labeled_value(txt, ("Agreement Date", "Date of Agreement", "Executed On"))
        if agr_date:
            m_d = DATE_PATTERN.search(agr_date[0])
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="AGREDATE'",
                    original_value=m_d.group(1) if m_d else agr_date[0],
                    supporting_text=agr_date[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )

        borrower = extract_labeled_value(txt, ("Borrower", "Borrower Name"))
        if borrower:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FNAME'",
                    original_value=borrower[0],
                    supporting_text=borrower[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )

    return candidates

