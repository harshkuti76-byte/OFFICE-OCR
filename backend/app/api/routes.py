"""Phase 1-3 REST API endpoints for health, templates, sessions, uploads, OCR, and field extraction."""

from __future__ import annotations

import json
import time
from collections import Counter
from typing import Annotated
from urllib.parse import unquote

from fastapi import APIRouter, Depends, File, Query, UploadFile

from backend.app.api.dependencies import (
    get_app_settings,
    get_session_manager,
    get_session_token,
    get_template_registry,
    get_upload_service,
)
from backend.app.classification.classifier import classify_document
from backend.app.config import Settings
from backend.app.core.exceptions import BadRequestError, NotFoundError, TemplateError
from backend.app.extraction.extraction_engine import run_extraction_pipeline
from backend.app.field_mapping.field_mapper import map_to_114_fields
from backend.app.field_mapping.registry import TemplateRegistry
from backend.app.ingestion.upload_service import UploadService
from backend.app.parsers.document_parser import OfflineDocumentParser
from backend.app.schemas.common import HealthResponse
from backend.app.schemas.document import (
    DocumentDeleteResponse,
    DocumentListResponse,
    DocumentUploadResponse,
)
from backend.app.schemas.entity import EntityRecord
from backend.app.schemas.field_result import (
    ExtractionDiagnostics,
    ExtractionSummaryResponse,
    FieldCandidatesResponse,
    SessionFieldsResponse,
)
from backend.app.schemas.ocr import DocumentOCRResult, ProcessSessionResponse
from backend.app.schemas.session import (
    SessionCreateResponse,
    SessionDeleteResponse,
    SessionState,
)
from backend.app.schemas.template import TemplateFieldsResponse, TemplateValidationReport
from backend.app.sessions.manager import SessionManager

router = APIRouter(prefix="/api")

_PARSER = OfflineDocumentParser()


def _run_session_ocr(session_id: str, token: str | None, session_manager: SessionManager) -> ProcessSessionResponse:
    records_with_paths = session_manager.get_document_records_with_paths(session_id, token)
    if not records_with_paths:
        raise BadRequestError("No documents uploaded in this session to process.", code="NO_DOCUMENTS")

    results: list[DocumentOCRResult] = []
    errors: list[str] = []
    for row, file_path in records_with_paths:
        doc_res = _PARSER.parse(
            file_path=file_path,
            document_id=row["document_id"],
            session_id=session_id,
            original_filename=row["original_filename"],
            file_type=row["file_type"],
        )
        combined_text = "\n".join(p.text for p in doc_res.pages)
        doc_res.document_type = classify_document(combined_text, row["original_filename"], row["file_type"])
        session_manager.save_ocr_result(
            session_id=session_id,
            document_id=row["document_id"],
            doc_type=doc_res.document_type,
            page_count=doc_res.page_count,
            result_json=doc_res.model_dump_json(),
        )
        results.append(doc_res)
        errors.extend(doc_res.errors)

    session_manager.invalidate_extraction_cache(session_id)
    return ProcessSessionResponse(
        session_id=session_id,
        processed_documents=len(results),
        documents=results,
        errors=errors,
    )


def _load_cached_extraction(session_id: str, token: str | None, session_manager: SessionManager) -> SessionFieldsResponse:
    raw = session_manager.get_extraction_result(session_id, token)
    if not raw:
        raise BadRequestError(
            "Field extraction has not been executed for this session yet. Call POST /extract-fields first.",
            code="EXTRACTION_NOT_RUN",
        )
    return SessionFieldsResponse.model_validate_json(raw)


@router.get("/health", response_model=HealthResponse, tags=["System"])
def health_check(
    settings: Annotated[Settings, Depends(get_app_settings)],
    registry: Annotated[TemplateRegistry, Depends(get_template_registry)],
) -> HealthResponse:
    template_loaded = False
    field_count = 0
    try:
        loaded = registry.load_fields()
        template_loaded = loaded.is_valid_count
        field_count = loaded.total_fields
    except TemplateError:
        template_loaded = False

    return HealthResponse(
        status="ok",
        app_name=settings.app_name,
        offline_only=True,
        ocr_enabled=settings.ocr_enabled,
        local_ai_enabled=settings.local_ai_enabled,
        template_loaded=template_loaded,
        template_field_count=field_count,
    )


@router.get("/template/fields", response_model=TemplateFieldsResponse, tags=["Template"])
def get_template_fields(
    registry: Annotated[TemplateRegistry, Depends(get_template_registry)],
) -> TemplateFieldsResponse:
    return registry.load_fields()


@router.get("/template/validation", response_model=TemplateValidationReport, tags=["Template"])
def get_template_validation(
    registry: Annotated[TemplateRegistry, Depends(get_template_registry)],
) -> TemplateValidationReport:
    return registry.validate_templates()


@router.post("/sessions", response_model=SessionCreateResponse, status_code=201, tags=["Sessions"])
def create_session(
    session_manager: Annotated[SessionManager, Depends(get_session_manager)],
) -> SessionCreateResponse:
    return session_manager.create_session()


@router.get("/sessions/{sessionId}", response_model=SessionState, tags=["Sessions"])
def get_session(
    sessionId: str,
    session_manager: Annotated[SessionManager, Depends(get_session_manager)],
    token: Annotated[str | None, Depends(get_session_token)],
) -> SessionState:
    return session_manager.get_session(sessionId, token)


@router.post(
    "/sessions/{sessionId}/documents",
    response_model=DocumentUploadResponse,
    tags=["Documents"],
)
async def upload_documents(
    sessionId: str,
    files: Annotated[list[UploadFile], File()],
    upload_service: Annotated[UploadService, Depends(get_upload_service)],
    token: Annotated[str | None, Depends(get_session_token)],
) -> DocumentUploadResponse:
    return await upload_service.upload_documents(sessionId, token, files)


@router.get(
    "/sessions/{sessionId}/documents",
    response_model=DocumentListResponse,
    tags=["Documents"],
)
def list_documents(
    sessionId: str,
    session_manager: Annotated[SessionManager, Depends(get_session_manager)],
    token: Annotated[str | None, Depends(get_session_token)],
) -> DocumentListResponse:
    docs = session_manager.list_documents(sessionId, token)
    return DocumentListResponse(
        session_id=sessionId,
        total_documents=len(docs),
        documents=docs,
    )


@router.delete(
    "/sessions/{sessionId}/documents/{documentId}",
    response_model=DocumentDeleteResponse,
    tags=["Documents"],
)
def delete_document(
    sessionId: str,
    documentId: str,
    upload_service: Annotated[UploadService, Depends(get_upload_service)],
    token: Annotated[str | None, Depends(get_session_token)],
) -> DocumentDeleteResponse:
    return upload_service.delete_document(sessionId, token, documentId)


@router.delete(
    "/sessions/{sessionId}",
    response_model=SessionDeleteResponse,
    tags=["Sessions"],
)
def delete_session(
    sessionId: str,
    session_manager: Annotated[SessionManager, Depends(get_session_manager)],
    token: Annotated[str | None, Depends(get_session_token)],
) -> SessionDeleteResponse:
    return session_manager.delete_session(sessionId, token)


@router.post(
    "/sessions/{sessionId}/process",
    response_model=ProcessSessionResponse,
    tags=["OCR"],
)
def process_session_documents(
    sessionId: str,
    session_manager: Annotated[SessionManager, Depends(get_session_manager)],
    token: Annotated[str | None, Depends(get_session_token)],
) -> ProcessSessionResponse:
    return _run_session_ocr(sessionId, token, session_manager)


@router.get(
    "/sessions/{sessionId}/results",
    response_model=ProcessSessionResponse,
    tags=["OCR"],
)
def get_session_ocr_results(
    sessionId: str,
    session_manager: Annotated[SessionManager, Depends(get_session_manager)],
    token: Annotated[str | None, Depends(get_session_token)],
) -> ProcessSessionResponse:
    raw_list = session_manager.get_ocr_results(sessionId, token)
    docs = [DocumentOCRResult.model_validate_json(x) for x in raw_list]
    errors = [e for d in docs for e in d.errors]
    return ProcessSessionResponse(
        session_id=sessionId,
        processed_documents=len(docs),
        documents=docs,
        errors=errors,
    )


@router.post(
    "/sessions/{sessionId}/extract-fields",
    response_model=SessionFieldsResponse,
    tags=["Extraction"],
)
def extract_session_fields(
    sessionId: str,
    session_manager: Annotated[SessionManager, Depends(get_session_manager)],
    registry: Annotated[TemplateRegistry, Depends(get_template_registry)],
    token: Annotated[str | None, Depends(get_session_token)],
    force: Annotated[bool, Query()] = False,
) -> SessionFieldsResponse:
    session_manager.get_session(sessionId, token)
    if not force:
        cached = session_manager.get_extraction_result(sessionId, token)
        if cached:
            return SessionFieldsResponse.model_validate_json(cached)

    started = time.perf_counter()
    raw_ocr_list = session_manager.get_ocr_results(sessionId, token)
    reused_ocr = True
    if not raw_ocr_list:
        ocr_run = _run_session_ocr(sessionId, token, session_manager)
        docs = ocr_run.documents
        reused_ocr = False
    else:
        docs = [DocumentOCRResult.model_validate_json(x) for x in raw_ocr_list]

    template = registry.load_fields()
    entities, candidates, extractors_executed = run_extraction_pipeline(docs, template.fields)
    structured_fields = map_to_114_fields(template.fields, candidates, entities)
    elapsed_ms = round((time.perf_counter() - started) * 1000.0, 2)

    uploaded_docs = session_manager.list_documents(sessionId, token)
    failed_docs = sum(1 for d in docs if d.errors and not any(p.text.strip() for p in d.pages))
    text_chars = sum(len(p.text) for d in docs for p in d.pages)
    table_count = sum(len(p.tables) for d in docs for p in d.pages)
    classified_counts = dict(Counter(d.document_type for d in docs))

    populated_from_docs = sum(
        1 for f in structured_fields
        if f.status in {"EXTRACTED", "VALIDATED", "LOW_CONFIDENCE", "INVALID", "ENTITY_UNRESOLVED"}
    )
    default_count = sum(1 for f in structured_fields if f.status == "DEFAULT")
    missing_count = sum(1 for f in structured_fields if f.status == "MISSING")
    multiple_count = sum(1 for f in structured_fields if f.status == "MULTIPLE_CANDIDATES")
    flagged_cands = sum(1 for c in candidates if c.validation_status != "VALID" or c.entity_role == "ENTITY_UNRESOLVED")
    mapped_cands = sum(f.candidate_count for f in structured_fields)

    diagnostics = ExtractionDiagnostics(
        uploaded_documents=len(uploaded_docs),
        processed_documents=len(docs) - failed_docs,
        failed_documents=failed_docs,
        extracted_text_chars=text_chars,
        extracted_tables=table_count,
        classified_documents=classified_counts,
        extractors_executed=extractors_executed,
        entities_identified=len(entities),
        raw_candidates_generated=len(candidates),
        candidates_flagged_or_rejected=flagged_cands,
        candidates_mapped=mapped_cands,
        fields_populated_from_documents=populated_from_docs,
        default_fields=default_count,
        missing_fields=missing_count,
        multiple_candidate_fields=multiple_count,
    )

    response = SessionFieldsResponse(
        session_id=sessionId,
        total_fields=len(structured_fields),
        processing_ms=elapsed_ms,
        reused_cached_ocr=reused_ocr,
        fields=structured_fields,
        entities=entities,
        diagnostics=diagnostics,
    )
    session_manager.save_extraction_result(sessionId, response.model_dump_json())
    return response


@router.get(
    "/sessions/{sessionId}/fields",
    response_model=SessionFieldsResponse,
    tags=["Extraction"],
)
def get_session_fields(
    sessionId: str,
    session_manager: Annotated[SessionManager, Depends(get_session_manager)],
    token: Annotated[str | None, Depends(get_session_token)],
) -> SessionFieldsResponse:
    return _load_cached_extraction(sessionId, token, session_manager)


@router.get(
    "/sessions/{sessionId}/entities",
    response_model=list[EntityRecord],
    tags=["Extraction"],
)
def get_session_entities(
    sessionId: str,
    session_manager: Annotated[SessionManager, Depends(get_session_manager)],
    token: Annotated[str | None, Depends(get_session_token)],
) -> list[EntityRecord]:
    return _load_cached_extraction(sessionId, token, session_manager).entities


@router.get(
    "/sessions/{sessionId}/fields/{fieldCode:path}/candidates",
    response_model=FieldCandidatesResponse,
    tags=["Extraction"],
)
def get_field_candidates(
    sessionId: str,
    fieldCode: str,
    session_manager: Annotated[SessionManager, Depends(get_session_manager)],
    token: Annotated[str | None, Depends(get_session_token)],
) -> FieldCandidatesResponse:
    decoded_code = unquote(fieldCode)
    # Strip trailing '/candidates' only if Starlette path captured anything unexpected; standard FastAPI strips suffix
    extraction = _load_cached_extraction(sessionId, token, session_manager)
    match = next((f for f in extraction.fields if f.field_code == decoded_code), None)
    if match is None:
        raise NotFoundError(f"Field code '{decoded_code}' not found in 114-field registry", code="FIELD_NOT_FOUND")
    return FieldCandidatesResponse(
        session_id=sessionId,
        field_code=match.field_code,
        status=match.status,
        selected_value=match.selected_value,
        candidate_count=match.candidate_count,
        candidates=match.candidates,
    )


@router.get(
    "/sessions/{sessionId}/extraction-summary",
    response_model=ExtractionSummaryResponse,
    tags=["Extraction"],
)
def get_extraction_summary(
    sessionId: str,
    session_manager: Annotated[SessionManager, Depends(get_session_manager)],
    token: Annotated[str | None, Depends(get_session_token)],
) -> ExtractionSummaryResponse:
    extraction = _load_cached_extraction(sessionId, token, session_manager)
    docs = session_manager.list_documents(sessionId, token)
    counts = dict(Counter(f.status for f in extraction.fields))
    candidate_count = sum(f.candidate_count for f in extraction.fields)
    warnings: list[str] = []
    if counts.get("ENTITY_UNRESOLVED", 0) > 0:
        warnings.append(f"{counts['ENTITY_UNRESOLVED']} field(s) have unresolved entity ownership.")
    if counts.get("MULTIPLE_CANDIDATES", 0) > 0:
        warnings.append(f"{counts['MULTIPLE_CANDIDATES']} field(s) have multiple conflicting candidates for Phase 4.")
    return ExtractionSummaryResponse(
        session_id=sessionId,
        total_fields=extraction.total_fields,
        status_counts=counts,
        document_count=len(docs),
        entity_count=len(extraction.entities),
        candidate_count=candidate_count,
        processing_ms=extraction.processing_ms,
        cached=extraction.reused_cached_ocr,
        warnings=warnings,
        diagnostics=extraction.diagnostics,
    )
