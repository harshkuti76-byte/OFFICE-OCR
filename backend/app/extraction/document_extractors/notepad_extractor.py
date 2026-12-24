"""Notepad / structured text / Word / Excel office note extractor."""

from __future__ import annotations

from backend.app.extraction.document_extractors.generic_extractor import extract_generic
from backend.app.schemas.field_candidate import FieldCandidate
from backend.app.schemas.ocr import DocumentOCRResult
from backend.app.schemas.template import FieldDefinition


def extract_notepad(doc: DocumentOCRResult, registry_fields: list[FieldDefinition]) -> list[FieldCandidate]:
    return extract_generic(doc, registry_fields)

