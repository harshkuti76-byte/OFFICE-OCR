"""Extraction & job result schemas for Java <-> Python internal contract."""

from __future__ import annotations

from typing import Literal

from pydantic import BaseModel, Field

from app.schemas.background_facts import BackgroundFacts
from app.schemas.credit_report_facts import CreditReportFacts
from app.schemas.field_candidate import SemanticCandidate

JobStatus = Literal["QUEUED", "PROCESSING", "COMPLETED", "FAILED", "CANCELLED"]


class PageClassification(BaseModel):
    pageNumber: int
    documentType: str = "UNKNOWN"
    detectedTypes: list[str] = Field(default_factory=list)
    confidence: float = 0.0
    matchedSignals: list[str] = Field(default_factory=list)


class InternalDocumentResult(BaseModel):
    documentId: str
    filename: str
    documentType: str = "UNKNOWN"
    totalPages: int = 0
    processedPages: int = 0
    failedPages: int = 0
    textChars: int = 0
    ocrEngine: str = "direct"
    processingDurationMs: float = 0.0
    candidates: list[SemanticCandidate] = Field(default_factory=list)
    pageClassifications: list[PageClassification] = Field(default_factory=list)
    creditReportFacts: list[CreditReportFacts] = Field(default_factory=list)
    backgroundFacts: list[BackgroundFacts] = Field(default_factory=list)
    warnings: list[str] = Field(default_factory=list)
    errors: list[str] = Field(default_factory=list)


class InternalJobStatus(BaseModel):
    jobId: str
    status: JobStatus
    idempotencyKey: str | None = None
    totalDocuments: int = 0
    processedDocuments: int = 0
    error: str | None = None


class InternalJobResult(BaseModel):
    jobId: str
    status: JobStatus
    documents: list[InternalDocumentResult] = Field(default_factory=list)
    errors: list[str] = Field(default_factory=list)

