"""GST Registration Certificate extractor."""

from __future__ import annotations

from backend.app.extraction.candidate_builder import build_candidate
from backend.app.extraction.label_extractor import extract_labeled_value
from backend.app.extraction.regex_extractor import DATE_PATTERN, GSTIN_PATTERN
from backend.app.schemas.field_candidate import FieldCandidate
from backend.app.schemas.ocr import DocumentOCRResult


def extract_gst(doc: DocumentOCRResult) -> list[FieldCandidate]:
    candidates: list[FieldCandidate] = []
    for page in doc.pages:
        txt = page.text or ""
        if not txt.strip():
            continue

        m_gst = GSTIN_PATTERN.search(txt.upper())
        if m_gst:
            gstin = m_gst.group(1)
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FGST'",
                    original_value=gstin,
                    supporting_text=gstin,
                    extraction_method="document_regex",
                    entity_role="FIRM",
                )
            )
            # Embedded PAN (characters 3..12, 0-indexed 2:12)
            embedded_pan = gstin[2:12]
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FPAN'",
                    original_value=embedded_pan,
                    supporting_text=f"Embedded in GSTIN {gstin}",
                    extraction_method="document_regex",
                    entity_role="FIRM",
                )
            )

        # Keep Legal Name and Trade Name distinct
        trade = extract_labeled_value(txt, ("Trade Name", "Trade Name, if any"))
        legal = extract_labeled_value(txt, ("Legal Name", "Legal Name of Business"))
        if trade:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FNAME'",
                    original_value=trade[0],
                    supporting_text=trade[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )
        if legal and (not trade or legal[0].strip().lower() != trade[0].strip().lower()):
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FNAME'",
                    original_value=legal[0],
                    supporting_text=legal[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )

        reg_date = extract_labeled_value(txt, ("Date of Registration", "Registration Date", "Effective Date of Registration"))
        if reg_date:
            m_d = DATE_PATTERN.search(reg_date[0])
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FGSTDATE'",
                    original_value=m_d.group(1) if m_d else reg_date[0],
                    supporting_text=reg_date[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )

        # Principal Place of Business -> Registered Address (never blindly Factory Address)
        principal = extract_labeled_value(txt, ("Principal Place of Business", "Address of Principal Place of Business"))
        if principal:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FRADD'",
                    original_value=principal[0],
                    supporting_text=principal[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )

        # Additional Place of Business -> Factory/Unit candidate only if explicitly present
        additional = extract_labeled_value(txt, ("Additional Place of Business", "Additional Places of Business"))
        if additional and additional[0].lower() not in {"nil", "none", "na", "n/a", "-"}:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FFADD'",
                    original_value=additional[0],
                    supporting_text=additional[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )

        activity = extract_labeled_value(txt, ("Nature of Business Activity", "Business Activity", "Constitution of Business"))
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

    return candidates

