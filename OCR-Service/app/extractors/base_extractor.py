"""Base extractor interface and shared output bundle with OCR token boxes."""

from __future__ import annotations

from dataclasses import dataclass, field

from app.extraction.layout_matcher import OcrTokenBox
from app.schemas.background_facts import BackgroundFacts
from app.schemas.credit_report_facts import CreditReportFacts
from app.schemas.field_candidate import SemanticCandidate


@dataclass
class ExtractionContext:
    doc_type: str
    text: str
    page_number: int = 1
    filename: str = ""
    ocr_confidence: float | None = None
    html_tables: dict[str, tuple[str, str]] = field(default_factory=dict)
    raw_html: str | None = None
    tokens: list[OcrTokenBox] = field(default_factory=list)
    page_dims: tuple[int, int] | None = None


@dataclass
class ExtractionOutput:
    candidates: list[SemanticCandidate] = field(default_factory=list)
    credit_facts: list[CreditReportFacts] = field(default_factory=list)
    background_facts: list[BackgroundFacts] = field(default_factory=list)
    warnings: list[str] = field(default_factory=list)


class BaseExtractor:
    document_type: str = "UNKNOWN"

    def extract(self, ctx: ExtractionContext) -> ExtractionOutput:
        raise NotImplementedError
