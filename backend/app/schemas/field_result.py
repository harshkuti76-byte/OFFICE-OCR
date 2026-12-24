"""Structured 114-field extraction result and summary schemas."""

from __future__ import annotations

from typing import Literal

from pydantic import BaseModel, Field

from backend.app.schemas.entity import EntityRecord, EntityRole
from backend.app.schemas.field_candidate import FieldCandidate

FieldStatus = Literal[
    "DEFAULT",
    "EXTRACTED",
    "VALIDATED",
    "MULTIPLE_CANDIDATES",
    "LOW_CONFIDENCE",
    "INVALID",
    "ENTITY_UNRESOLVED",
    "MISSING",
    "MANUAL_REQUIRED",
    "SUMMARY_PENDING",
]


class StructuredFieldResult(BaseModel):
    row_number: int
    field_code: str
    description: str
    entity_type: str
    default_value: str | None = None
    selected_value: str | None = None
    normalized_value: str | None = None
    status: FieldStatus = "MISSING"
    entity_id: str | None = None
    entity_role: EntityRole | None = None
    source_document_id: str | None = None
    source_document_name: str | None = None
    page_number: int | None = None
    worksheet: str | None = None
    cell_reference: str | None = None
    validation_status: str | None = None
    confidence_score: float | None = None
    candidate_count: int = 0
    candidates: list[FieldCandidate] = Field(default_factory=list)
    warnings: list[str] = Field(default_factory=list)


class ExtractionDiagnostics(BaseModel):
    uploaded_documents: int = 0
    processed_documents: int = 0
    failed_documents: int = 0
    extracted_text_chars: int = 0
    extracted_tables: int = 0
    classified_documents: dict[str, int] = Field(default_factory=dict)
    extractors_executed: list[str] = Field(default_factory=list)
    entities_identified: int = 0
    raw_candidates_generated: int = 0
    candidates_flagged_or_rejected: int = 0
    candidates_mapped: int = 0
    fields_populated_from_documents: int = 0
    default_fields: int = 0
    missing_fields: int = 0
    multiple_candidate_fields: int = 0


class SessionFieldsResponse(BaseModel):
    session_id: str
    total_fields: int
    processing_ms: float = 0.0
    reused_cached_ocr: bool = True
    fields: list[StructuredFieldResult] = Field(default_factory=list)
    entities: list[EntityRecord] = Field(default_factory=list)
    diagnostics: ExtractionDiagnostics = Field(default_factory=ExtractionDiagnostics)


class FieldCandidatesResponse(BaseModel):
    session_id: str
    field_code: str
    status: FieldStatus
    selected_value: str | None = None
    candidate_count: int
    candidates: list[FieldCandidate] = Field(default_factory=list)


class ExtractionSummaryResponse(BaseModel):
    session_id: str
    total_fields: int
    status_counts: dict[str, int] = Field(default_factory=dict)
    document_count: int = 0
    entity_count: int = 0
    candidate_count: int = 0
    processing_ms: float = 0.0
    cached: bool = False
    warnings: list[str] = Field(default_factory=list)
    diagnostics: ExtractionDiagnostics = Field(default_factory=ExtractionDiagnostics)

