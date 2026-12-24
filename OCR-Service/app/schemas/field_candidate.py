"""Semantic field candidate schema preserving Phase 3/4 contract + Rule 23 + Template metadata."""

from __future__ import annotations

from pydantic import BaseModel


class SemanticCandidate(BaseModel):
    semanticField: str
    entityType: str = "FIRM"
    value: str
    rawValue: str
    pageNumber: int = 1
    evidence: str = ""
    extractionMethod: str = "EXACT_LABEL"
    ocrConfidence: float | None = None
    modelConfidence: float | None = None
    modelVersion: str | None = None
    boundingBox: list[float] | None = None
    documentType: str | None = None
    validationStatus: str | None = None
    sourceLabel: str | None = None
    sourceTable: str | None = None
    pageWidth: int | None = None
    pageHeight: int | None = None
    identityMatchStatus: str | None = None
    templateId: str | None = None
    cardType: str | None = None
    ocrEngine: str | None = None
    semanticLabel: str | None = None
