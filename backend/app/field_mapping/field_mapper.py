"""Maps aggregated candidates onto all 114 original Excel fields in exact row order."""

from __future__ import annotations

from backend.app.field_mapping.candidate_aggregator import aggregate_field_candidates
from backend.app.field_mapping.field_aliases import get_field_strategy
from backend.app.schemas.entity import EntityRecord
from backend.app.schemas.field_candidate import FieldCandidate
from backend.app.schemas.field_result import StructuredFieldResult
from backend.app.schemas.template import FieldDefinition


def map_to_114_fields(
    registry_fields: list[FieldDefinition],
    candidates: list[FieldCandidate],
    entities: list[EntityRecord],
) -> list[StructuredFieldResult]:
    """Produce a structured 114-field result preserving exact codes, order, and defaults."""
    by_code: dict[str, list[FieldCandidate]] = {}
    for c in candidates:
        by_code.setdefault(c.field_code, []).append(c)

    results: list[StructuredFieldResult] = []
    for f in registry_fields:
        strategy = get_field_strategy(f.field_code)
        field_cands = by_code.get(f.field_code, [])

        # Keep configured default values separate from OCR-extracted candidates
        if strategy == "default" and f.default_value is not None:
            results.append(
                StructuredFieldResult(
                    row_number=f.row_number,
                    field_code=f.field_code,
                    description=f.description,
                    entity_type=f.entity_type,
                    default_value=f.default_value,
                    selected_value=f.default_value,
                    normalized_value=f.default_value,
                    status="DEFAULT",
                    entity_role="BANK",
                    candidate_count=len(field_cands),
                    candidates=field_cands,
                )
            )
            continue

        if strategy == "summary_pending" and not field_cands:
            results.append(
                StructuredFieldResult(
                    row_number=f.row_number,
                    field_code=f.field_code,
                    description=f.description,
                    entity_type=f.entity_type,
                    default_value=f.default_value,
                    status="SUMMARY_PENDING",
                )
            )
            continue

        if strategy == "manual_required" and not field_cands:
            results.append(
                StructuredFieldResult(
                    row_number=f.row_number,
                    field_code=f.field_code,
                    description=f.description,
                    entity_type=f.entity_type,
                    default_value=f.default_value,
                    status="MANUAL_REQUIRED",
                )
            )
            continue

        status, selected_val, norm_val, primary, deduped = aggregate_field_candidates(field_cands)
        warnings = list(primary.warnings) if primary else []
        if status == "MULTIPLE_CANDIDATES":
            warnings.append(f"{len(deduped)} conflicting candidates preserved for employee review")

        results.append(
            StructuredFieldResult(
                row_number=f.row_number,
                field_code=f.field_code,
                description=f.description,
                entity_type=f.entity_type,
                default_value=f.default_value,
                selected_value=selected_val,
                normalized_value=norm_val,
                status=status,
                entity_id=primary.entity_id if primary else None,
                entity_role=primary.entity_role if primary else None,
                source_document_id=primary.source_document_id if primary else None,
                source_document_name=primary.source_document_name if primary else None,
                page_number=primary.page_number if primary else None,
                worksheet=primary.worksheet if primary else None,
                cell_reference=primary.cell_reference if primary else None,
                validation_status=primary.validation_status if primary else None,
                confidence_score=primary.confidence_score if primary else None,
                candidate_count=len(deduped),
                candidates=deduped,
                warnings=warnings,
            )
        )

    return results

