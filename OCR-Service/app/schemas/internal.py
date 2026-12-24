"""Internal schemas for Java <-> Python OCR-Service contract (re-exports)."""

from __future__ import annotations

from app.schemas.background_facts import BackgroundFacts
from app.schemas.credit_report_facts import CreditReportFacts
from app.schemas.extraction_result import (
    InternalDocumentResult,
    InternalJobResult,
    InternalJobStatus,
    JobStatus,
    PageClassification,
)
from app.schemas.field_candidate import SemanticCandidate
from app.schemas.source_evidence import SourceEvidenceModel

__all__ = [
    "BackgroundFacts",
    "CreditReportFacts",
    "InternalDocumentResult",
    "InternalJobResult",
    "InternalJobStatus",
    "JobStatus",
    "PageClassification",
    "SemanticCandidate",
    "SourceEvidenceModel",
]
