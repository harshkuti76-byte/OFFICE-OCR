"""Sanction Letter extractor preserving existing vs proposed limits and Decimal values."""

from __future__ import annotations

from backend.app.extraction.candidate_builder import build_candidate
from backend.app.extraction.label_extractor import extract_labeled_value
from backend.app.extraction.regex_extractor import DATE_PATTERN, PERCENT_PATTERN
from backend.app.schemas.field_candidate import FieldCandidate
from backend.app.schemas.ocr import DocumentOCRResult

_LIMIT_LABELS: list[tuple[str, tuple[str, ...]]] = [
    ("C.C.EXIS'", ("Existing Cash Credit Limit", "Existing Cash Credit", "Cash Credit Existing", "Existing CC")),
    ("C.C.PROP'", ("Proposed Cash Credit Limit", "Proposed Cash Credit", "Cash Credit Proposed", "Proposed CC")),
    ("T.L.EXIS'", ("Existing Term Loan Limit", "Existing Term Loan", "Term Loan Existing", "Existing TL")),
    ("T.L.PROP'", ("Proposed Term Loan Limit", "Proposed Term Loan", "Term Loan Proposed", "Proposed TL")),
    ("FEXISITNGLIM'", ("Firm Existing Limit", "Total Existing Limit")),
    ("FPROPLIM'", ("Firm Proposed Limit", "Total Proposed Limit")),
    ("TOTALLIM'", ("Total Limit", "Aggregate Limit", "Total Sanctioned Limit")),
    ("LIMIT'", ("Sanctioned Limit", "Overall Limit", "Limit")),
]


def extract_sanction(doc: DocumentOCRResult) -> list[FieldCandidate]:
    candidates: list[FieldCandidate] = []
    for page in doc.pages:
        txt = page.text or ""
        if not txt.strip():
            continue

        for code, labels in _LIMIT_LABELS:
            found = extract_labeled_value(txt, labels)
            if found:
                candidates.append(
                    build_candidate(
                        doc=doc,
                        page=page,
                        field_code=code,
                        original_value=found[0],
                        supporting_text=found[1],
                        extraction_method="label_value",
                        entity_role="FIRM",
                    )
                )

        roi = extract_labeled_value(txt, ("Rate of Interest", "Interest Rate", "ROI"))
        if roi:
            m_p = PERCENT_PATTERN.search(roi[0])
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="ROI'",
                    original_value=m_p.group(1) if m_p else roi[0],
                    supporting_text=roi[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )

        sanc_date = extract_labeled_value(txt, ("Sanction Date", "Date of Sanction"))
        if sanc_date:
            m_d = DATE_PATTERN.search(sanc_date[0])
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="SANCDATE'",
                    original_value=m_d.group(1) if m_d else sanc_date[0],
                    supporting_text=sanc_date[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )

        borrower = extract_labeled_value(txt, ("Borrower Name", "Name of Borrower", "Account Name"))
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

