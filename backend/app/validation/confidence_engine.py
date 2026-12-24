"""Uncalibrated heuristic confidence indicator for extracted candidates."""

from __future__ import annotations


def compute_heuristic_confidence(
    extraction_method: str,
    validation_status: str,
    ocr_confidence: float | None,
    has_entity: bool,
) -> float:
    """Compute a heuristic [0.0, 1.0] indicator (not a calibrated probability)."""
    base_by_method = {
        "exact_field_code": 0.92,
        "document_regex": 0.88,
        "table_cell": 0.85,
        "label_value": 0.80,
        "generic_regex": 0.70,
    }
    score = base_by_method.get(extraction_method, 0.72)
    if validation_status == "VALID":
        score += 0.06
    elif validation_status in {"INVALID", "AMBIGUOUS"}:
        score -= 0.35
    elif validation_status == "LOW_CONFIDENCE":
        score -= 0.25

    if ocr_confidence is not None:
        score = (score * 0.65) + (max(0.0, min(1.0, ocr_confidence)) * 0.35)
    if not has_entity:
        score -= 0.10

    return round(max(0.05, min(0.99, score)), 3)

