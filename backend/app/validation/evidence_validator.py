"""Source evidence presence validation."""

from __future__ import annotations

from backend.app.schemas.field_candidate import FieldCandidate


def validate_evidence(candidate: FieldCandidate) -> list[str]:
    warnings: list[str] = []
    if not candidate.source_document_id or not candidate.source_document_name:
        warnings.append("Missing source document attribution")
    if not candidate.supporting_text.strip():
        warnings.append("Missing supporting text snippet")
    return warnings

