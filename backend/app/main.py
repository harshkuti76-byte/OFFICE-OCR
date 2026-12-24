"""FastAPI application factory and startup configuration for Office-OCR."""

from __future__ import annotations

from fastapi import FastAPI, HTTPException
from fastapi.exceptions import RequestValidationError
from fastapi.middleware.cors import CORSMiddleware

from backend.app.api.routes import router as api_router
from backend.app.config import Settings, get_settings
from backend.app.core.database import Database
from backend.app.core.exceptions import (
    AppError,
    app_error_handler,
    http_exception_handler,
    validation_exception_handler,
)
from backend.app.field_mapping.registry import TemplateRegistry
from backend.app.ingestion.upload_service import UploadService
from backend.app.sessions.manager import SessionManager


def create_app(settings: Settings | None = None) -> FastAPI:
    """Create and configure the Office-OCR FastAPI application."""
    cfg = settings or get_settings()

    cfg.storage_path.mkdir(parents=True, exist_ok=True)
    cfg.template_path.mkdir(parents=True, exist_ok=True)
    cfg.export_path.mkdir(parents=True, exist_ok=True)

    db = Database(cfg.database_path)
    template_registry = TemplateRegistry(
        template_dir=cfg.template_path,
        master_filename=cfg.master_template_filename,
        output_filename=cfg.output_template_filename,
    )
    session_manager = SessionManager(
        db=db,
        storage_dir=cfg.storage_path,
        template_registry=template_registry,
    )
    upload_service = UploadService(
        db=db,
        session_manager=session_manager,
        max_file_size_bytes=cfg.max_file_size_bytes,
        max_files_per_session=cfg.max_files_per_session,
    )

    app = FastAPI(
        title=cfg.app_name,
        version="0.1.0-phase1",
        docs_url="/api/docs",
        redoc_url=None,
    )

    app.state.settings = cfg
    app.state.db = db
    app.state.template_registry = template_registry
    app.state.session_manager = session_manager
    app.state.upload_service = upload_service

    app.add_middleware(
        CORSMiddleware,
        allow_origins=cfg.cors_origins,
        allow_credentials=False,
        allow_methods=["GET", "POST", "DELETE", "OPTIONS"],
        allow_headers=["Content-Type", "X-Session-Token"],
    )

    app.add_exception_handler(AppError, app_error_handler)
    app.add_exception_handler(HTTPException, http_exception_handler)
    app.add_exception_handler(RequestValidationError, validation_exception_handler)

    app.include_router(api_router)
    return app


app = create_app()

