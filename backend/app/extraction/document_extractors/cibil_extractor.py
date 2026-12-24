"""CIBIL Commercial & Personal report extractor (structured facts only; no Phase 5 summaries)."""

from __future__ import annotations

import re

from backend.app.extraction.candidate_builder import build_candidate
from backend.app.extraction.label_extractor import extract_labeled_value
from backend.app.extraction.regex_extractor import CMR_PATTERN, DATE_PATTERN
from backend.app.schemas.field_candidate import FieldCandidate
from backend.app.schemas.ocr import DocumentOCRResult

_SCORE_RE = re.compile(r"\b([3-9]\d{2})\b")


def extract_cibil(doc: DocumentOCRResult) -> list[FieldCandidate]:
    candidates: list[FieldCandidate] = []
    full_text = "\n".join(p.text for p in doc.pages)
    is_commercial = any(
        kw in full_text.lower()
        for kw in ("commercial", "cibil rank", "cmr-", "cmr ")
    )

    for page in doc.pages:
        txt = page.text or ""
        if not txt.strip():
            continue

        if is_commercial:
            m_cmr = CMR_PATTERN.search(txt)
            cmr_label = extract_labeled_value(txt, ("CIBIL Rank", "Commercial Rank", "Rank", "CMR"))
            rank_val = m_cmr.group(1) if m_cmr else (cmr_label[0] if cmr_label else None)
            if rank_val:
                candidates.append(
                    build_candidate(
                        doc=doc,
                        page=page,
                        field_code="FCCIBIL'",
                        original_value=rank_val,
                        supporting_text=cmr_label[1] if cmr_label else rank_val,
                        extraction_method="document_regex" if m_cmr else "label_value",
                        entity_role="FIRM",
                    )
                )
        else:
            score_label = extract_labeled_value(txt, ("CIBIL Score", "Credit Score", "Score"))
            if score_label:
                m_s = _SCORE_RE.search(score_label[0])
                if m_s:
                    candidates.append(
                        build_candidate(
                            doc=doc,
                            page=page,
                            field_code="PCIBIL'",
                            original_value=m_s.group(1),
                            supporting_text=score_label[1],
                            extraction_method="label_value",
                            entity_role="ENTITY_UNRESOLVED",
                        )
                    )

        rep_date = extract_labeled_value(txt, ("Report Date", "Date of Report", "Control Date"))
        if rep_date:
            m_d = DATE_PATTERN.search(rep_date[0])
            candidates.append(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FCDATE'" if is_commercial else "PCIBILDATE'",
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

