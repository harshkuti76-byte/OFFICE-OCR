"""Field candidate schema preserving source evidence and normalization."""

from __future__ import annotations

from typing import Literal

from pydantic import BaseModel, Field

from backend.app.schemas.entity import EntityRole

ValidationStatus = Literal[
    "VALID",
    "INVALID",
    "LOW_CONFIDENCE",
    "UNVALIDATED",
    "AMBIGUOUS",
]


class FieldCandidate(BaseModel):
    candidate_id: str
    field_code: str
    entity_id: str = ""
    entity_role: EntityRole = "ENTITY_UNRESOLVED"
    original_value: str
    normalized_value: str
    unit: str | None = None
    source_document_id: str
    source_document_name: str
    page_number: int | None = None
    worksheet: str | None = None
    cell_reference: str | None = None
    supporting_text: str = ""
    bounding_box: list[float] | None = None
    extraction_method: str
    ocr_confidence: float | None = None
    validation_status: ValidationStatus = "UNVALIDATED"
    confidence_score: float | None = None
    warnings: list[str] = Field(default_factory=list)

