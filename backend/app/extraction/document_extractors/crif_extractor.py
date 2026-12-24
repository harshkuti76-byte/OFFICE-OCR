"""CRIF Commercial & Personal report extractor (preserves CRIF terminology)."""

from __future__ import annotations

import re

from backend.app.extraction.candidate_builder import build_candidate
from backend.app.extraction.label_extractor import extract_labeled_value
from backend.app.extraction.regex_extractor import DATE_PATTERN
from backend.app.schemas.field_candidate import FieldCandidate
from backend.app.schemas.ocr import DocumentOCRResult

_SCORE_RE = re.compile(r"\b([3-9]\d{2})\b")


def extract_crif(doc: DocumentOCRResult) -> list[FieldCandidate]:
    candidates: list[FieldCandidate] = []
    full_text = "\n".join(p.text for p in doc.pages)
    is_commercial = "commercial" in full_text.lower() or "crif commercial" in full_text.lower()

    for page in doc.pages:
        txt = page.text or ""
        if not txt.strip():
            continue

        score_label = extract_labeled_value(
            txt,
            ("CRIF Score", "CRIF High Mark Score", "Risk Indicator", "Commercial Rank", "Score"),
        )
        if score_label:
            m_s = _SCORE_RE.search(score_label[0])
            val = m_s.group(1) if m_s else score_label[0]
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FCRIF'" if is_commercial else "PCRIF'",
                    original_value=val,
                    supporting_text=score_label[1],
                    extraction_method="label_value",
                    entity_role="FIRM" if is_commercial else "ENTITY_UNRESOLVED",
                )
            )

        rep_date = extract_labeled_value(txt, ("Report Date", "Date of Report"))
        if rep_date:
            m_d = DATE_PATTERN.search(rep_date[0])
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FCRIFDATE'" if is_commercial else "PCRIFDATE'",
                    original_value=m_d.group(1) if m_d else rep_date[0],
                    supporting_text=rep_date[1],
                    extraction_method="label_value",
                    entity_role="FIRM" if is_commercial else "ENTITY_UNRESOLVED",
                )
            )

        subj = extract_labeled_value(txt, ("Report Subject", "Borrower Name", "Company Name", "Name"))
        if subj:
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FNAME'" if is_commercial else "PROPNAME'",
                    original_value=subj[0],
                    supporting_text=subj[1],
                    extraction_method="label_value",
                    entity_role="FIRM" if is_commercial else "ENTITY_UNRESOLVED",
                )
            )

    return candidates

