"""Facade for page-level semantic extraction (delegates to extractor_registry)."""

from __future__ import annotations

from app.extraction.layout_matcher import OcrTokenBox
from app.extractors.base_extractor import ExtractionContext, ExtractionOutput
from app.extractors.extractor_registry import run_extractors_for_page
from app.schemas.field_candidate import SemanticCandidate


def extract_page_bundle(
    doc_type: str,
    text: str,
    page_num: int,
    ocr_conf: float | None = None,
    filename: str = "",
    detected_types: list[str] | None = None,
    html_tables: dict[str, tuple[str, str]] | None = None,
    tokens: list[OcrTokenBox] | None = None,
    page_dims: tuple[int, int] | None = None,
) -> ExtractionOutput:
    ctx = ExtractionContext(
        doc_type=doc_type,
        text=text,
        page_number=page_num,
        filename=filename,
        ocr_confidence=ocr_conf,
        html_tables=html_tables or {},
        tokens=tokens or [],
        page_dims=page_dims,
    )
    return run_extractors_for_page(ctx, detected_types=detected_types)


def extract_page_candidates(
    doc_type: str,
    text: str,
    page_num: int,
    ocr_conf: float | None = None,
) -> list[SemanticCandidate]:
    return extract_page_bundle(doc_type, text, page_num, ocr_conf).candidates
