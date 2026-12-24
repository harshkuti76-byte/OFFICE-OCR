"""Candidate aggregation preserving conflicting values for Phase 4 resolution."""

from __future__ import annotations

from backend.app.schemas.field_candidate import FieldCandidate
from backend.app.schemas.field_result import FieldStatus


def aggregate_field_candidates(
    candidates: list[FieldCandidate],
) -> tuple[FieldStatus, str | None, str | None, FieldCandidate | None, list[FieldCandidate]]:
    """Aggregate candidates for a single field without auto-resolving genuine conflicts."""
    if not candidates:
        return "MISSING", None, None, None, []

    # Deduplicate exact same source + normalized value
    deduped: list[FieldCandidate] = []
    seen: set[tuple[str, str, int | None, str | None]] = set()
    for c in candidates:
        key = (c.normalized_value, c.source_document_id, c.page_number, c.cell_reference)
        if key not in seen:
            seen.add(key)
            deduped.append(c)

    distinct_norm_values = {c.normalized_value.strip().lower() for c in deduped if c.normalized_value.strip()}
    if len(distinct_norm_values) > 1:
        return "MULTIPLE_CANDIDATES", None, None, None, deduped

    primary = deduped[0]
    if primary.entity_role == "ENTITY_UNRESOLVED":
        return "ENTITY_UNRESOLVED", primary.original_value, primary.normalized_value, primary, deduped
    if primary.validation_status in {"INVALID", "AMBIGUOUS"}:
        return "INVALID", primary.original_value, primary.normalized_value, primary, deduped
    if primary.validation_status == "LOW_CONFIDENCE":
        return "LOW_CONFIDENCE", primary.original_value, primary.normalized_value, primary, deduped
    if primary.validation_status == "VALID":
        return "VALIDATED", primary.original_value, primary.normalized_value, primary, deduped
    return "EXTRACTED", primary.original_value, primary.normalized_value, primary, deduped

