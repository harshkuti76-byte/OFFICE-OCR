"""Source evidence schema for Phase 4 traceable extraction."""

from __future__ import annotations

from pydantic import BaseModel


class SourceEvidenceModel(BaseModel):
    documentId: str
    documentType: str = "UNKNOWN"
    pageNumber: int = 1
    boundingBox: list[float] | None = None
    supportingText: str = ""
    extractionMethod: str = "LABEL_MATCH"
    ocrConfidence: float | None = None
    modelConfidence: float | None = None
    validationStatus: str | None = None

