"""Shared candidate builder handling normalization, validation, and heuristic confidence."""

from __future__ import annotations

import uuid

from backend.app.normalization.address_normalizer import normalize_address
from backend.app.normalization.amount_normalizer import normalize_amount
from backend.app.normalization.date_normalizer import normalize_date
from backend.app.normalization.identifier_normalizer import (
    normalize_aadhaar,
    normalize_credit_score,
    normalize_email,
    normalize_gstin,
    normalize_mobile,
    normalize_pan,
    normalize_udyam,
)
from backend.app.normalization.name_normalizer import normalize_name
from backend.app.schemas.entity import EntityRole
from backend.app.schemas.field_candidate import FieldCandidate, ValidationStatus
from backend.app.schemas.ocr import DocumentOCRResult, PageResult
from backend.app.validation.confidence_engine import compute_heuristic_confidence
from backend.app.validation.date_validator import validate_date_value
from backend.app.validation.evidence_validator import validate_evidence
from backend.app.validation.financial_validator import (
    validate_credit_score,
    validate_financial_amount,
)
from backend.app.validation.identity_validator import (
    validate_aadhaar,
    validate_email,
    validate_gstin,
    validate_mobile,
    validate_pan,
    validate_udyam,
)


def build_candidate(
    *,
    doc: DocumentOCRResult,
    page: PageResult,
    field_code: str,
    original_value: str,
    supporting_text: str,
    extraction_method: str,
    entity_role: EntityRole = "ENTITY_UNRESOLVED",
    entity_id: str = "",
    cell_reference: str | None = None,
    bounding_box: list[float] | None = None,
) -> FieldCandidate:
    """Normalize, validate, and score a single extracted candidate."""
    raw = (original_value or "").strip()
    code_u = field_code.upper().rstrip("'")
    normalized = raw
    unit: str | None = None
    val_status: ValidationStatus = "UNVALIDATED"
    warnings: list[str] = []

    if "PAN" in code_u:
        normalized = normalize_pan(raw)
        ok, errs = validate_pan(normalized)
        val_status = "VALID" if ok else "INVALID"
        warnings.extend(errs)
    elif code_u == "FGST":
        normalized = normalize_gstin(raw)
        ok, errs = validate_gstin(normalized)
        val_status = "VALID" if ok else "INVALID"
        warnings.extend(errs)
    elif "ADHAR" in code_u or "AADHAR" in code_u:
        normalized = normalize_aadhaar(raw)
        ok, errs = validate_aadhaar(normalized)
        val_status = "VALID" if ok else "INVALID"
        warnings.extend(errs)
    elif code_u == "FUDYAM":
        normalized = normalize_udyam(raw)
        ok, errs = validate_udyam(normalized)
        val_status = "VALID" if ok else "INVALID"
        warnings.extend(errs)
    elif "MOB" in code_u:
        normalized = normalize_mobile(raw)
        ok, errs = validate_mobile(normalized)
        val_status = "VALID" if ok else "INVALID"
        warnings.extend(errs)
    elif "EMAIL" in code_u:
        normalized = normalize_email(raw)
        ok, errs = validate_email(normalized)
        val_status = "VALID" if ok else "INVALID"
        warnings.extend(errs)
    elif code_u.endswith("DATE") or code_u.endswith("DOB") or code_u == "DUE DATE REVIEW":
        normalized, is_amb, warn = normalize_date(raw)
        v_stat, errs = validate_date_value(normalized, is_amb, warn)
        val_status = v_stat  # type: ignore[assignment]
        warnings.extend(errs)
    elif code_u.endswith("CIBIL") or code_u.endswith("CRIF"):
        normalized = normalize_credit_score(raw)
        is_comm = code_u.startswith(("FC", "ASSOC"))
        v_stat, errs = validate_credit_score(normalized, is_commercial=is_comm)
        val_status = v_stat  # type: ignore[assignment]
        warnings.extend(errs)
    elif code_u in {
        "C.C.EXIS",
        "C.C.PROP",
        "T.L.EXIS",
        "T.L.PROP",
        "LIMIT",
        "TOTALLIM",
        "FEXISITNGLIM",
        "FPROPLIM",
        "GEXISTINGLIM",
        "GPROPLIM",
        "ROI",
    }:
        normalized, unit, warn = normalize_amount(raw)
        v_stat, errs = validate_financial_amount(normalized, unit, warn)
        val_status = v_stat  # type: ignore[assignment]
        warnings.extend(errs)
    elif "ADD" in code_u:
        normalized = normalize_address(raw)
        val_status = "VALID" if normalized else "INVALID"
    elif "NAME" in code_u:
        normalized = normalize_name(raw)
        val_status = "VALID" if normalized else "INVALID"
    else:
        normalized = " ".join(raw.split())
        val_status = "VALID" if normalized else "INVALID"

    if page.ocr_confidence is not None and page.ocr_confidence < 0.65 and val_status == "VALID":
        val_status = "LOW_CONFIDENCE"
        warnings.append(f"Low OCR confidence ({page.ocr_confidence:.2f})")

    candidate = FieldCandidate(
        candidate_id=str(uuid.uuid4()),
        field_code=field_code,
        entity_id=entity_id,
        entity_role=entity_role,
        original_value=raw,
        normalized_value=normalized,
        unit=unit,
        source_document_id=doc.document_id,
        source_document_name=doc.filename,
        page_number=page.page_number,
        worksheet=page.worksheet,
        cell_reference=cell_reference,
        supporting_text=supporting_text[:400],
        bounding_box=bounding_box,
        extraction_method=extraction_method,
        ocr_confidence=page.ocr_confidence,
        validation_status=val_status,
        confidence_score=None,
        warnings=warnings,
    )
    candidate.warnings.extend(validate_evidence(candidate))
    candidate.confidence_score = compute_heuristic_confidence(
        extraction_method=extraction_method,
        validation_status=val_status,
        ocr_confidence=page.ocr_confidence,
        has_entity=entity_role != "ENTITY_UNRESOLVED",
    )
    return candidate

