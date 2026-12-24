"""Financial Statement extractor for limits and ratios."""

from __future__ import annotations

from backend.app.extraction.document_extractors.sanction_extractor import extract_sanction
from backend.app.schemas.field_candidate import FieldCandidate
from backend.app.schemas.ocr import DocumentOCRResult


def extract_financial(doc: DocumentOCRResult) -> list[FieldCandidate]:
    return extract_sanction(doc)

