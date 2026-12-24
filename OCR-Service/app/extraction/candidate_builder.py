"""Candidate construction and deduplication helpers."""

from __future__ import annotations

from app.schemas.field_candidate import SemanticCandidate


def make_candidate(
    semantic_field: str,
    entity_type: str,
    value: str,
    page_num: int,
    evidence: str,
    method: str,
    doc_type: str | None = None,
    ocr_conf: float | None = None,
    bounding_box: list[float] | None = None,
    raw_value: str | None = None,
    validation_status: str | None = None,
    source_label: str | None = None,
    source_table: str | None = None,
    page_width: int | None = None,
    page_height: int | None = None,
    identity_match_status: str | None = None,
    template_id: str | None = None,
    card_type: str | None = None,
    ocr_engine: str | None = None,
    semantic_label: str | None = None,
    model_confidence: float | None = None,
    model_version: str | None = None,
) -> SemanticCandidate:
    cleaned = value.strip()
    return SemanticCandidate(
        semanticField=semantic_field,
        entityType=entity_type,
        value=cleaned,
        rawValue=(raw_value or cleaned).strip(),
        pageNumber=page_num,
        evidence=evidence[:300],
        extractionMethod=method,
        ocrConfidence=ocr_conf,
        modelConfidence=model_confidence,
        modelVersion=model_version,
        boundingBox=bounding_box,
        documentType=doc_type,
        validationStatus=validation_status,
        sourceLabel=source_label,
        sourceTable=source_table,
        pageWidth=page_width,
        pageHeight=page_height,
        identityMatchStatus=identity_match_status,
        templateId=template_id,
        cardType=card_type,
        ocrEngine=ocr_engine,
        semanticLabel=semantic_label,
    )


def dedup_candidates(candidates: list[SemanticCandidate]) -> list[SemanticCandidate]:
    seen: set[tuple[str, str, str, int]] = set()
    unique: list[SemanticCandidate] = []
    for c in candidates:
        key = (c.semanticField, c.entityType, c.value.strip().lower(), c.pageNumber)
        if key not in seen:
            seen.add(key)
            unique.append(c)
    return unique
