"""FSSAI Licence extractor."""

from __future__ import annotations

import re

from backend.app.extraction.candidate_builder import build_candidate
from backend.app.extraction.label_extractor import extract_labeled_value
from backend.app.schemas.field_candidate import FieldCandidate
from backend.app.schemas.ocr import DocumentOCRResult

_FSSAI_NO_RE = re.compile(r"\b([12]\d{13})\b")


def extract_fssai(doc: DocumentOCRResult) -> list[FieldCandidate]:
    candidates: list[FieldCandidate] = []
    for page in doc.pages:
        txt = page.text or ""
        if not txt.strip():
            continue

        lic = extract_labeled_value(
            txt,
            ("FSSAI License No", "FSSAI Licence No", "License Number", "Licence Number", "Registration No"),
        )
        if lic:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FSSAI'",
                    original_value=lic[0],
                    supporting_text=lic[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )
        else:
            m_f = _FSSAI_NO_RE.search(txt)
            if m_f:
                candidates.append(
                    build_candidate(
                        doc=doc,
                        page=page,
                        field_code="FSSAI'",
                        original_value=m_f.group(1),
                        supporting_text=m_f.group(0),
                        extraction_method="document_regex",
                        entity_role="FIRM",
                    )
                )

        fbo = extract_labeled_value(txt, ("Name of Food Business Operator", "FBO Name", "Name"))
        if fbo:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FNAME'",
                    original_value=fbo[0],
                    supporting_text=fbo[1],
                    extraction_method="label_value",
                    entity_role="FIRM",
                )
            )

    return candidates

