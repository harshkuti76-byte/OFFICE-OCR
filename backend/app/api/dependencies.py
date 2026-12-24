"""Dependency injection helpers accessing app.state services."""

from __future__ import annotations

from fastapi import Header, Request

from backend.app.config import Settings
from backend.app.field_mapping.registry import TemplateRegistry
from backend.app.ingestion.upload_service import UploadService
from backend.app.sessions.manager import SessionManager


def get_app_settings(request: Request) -> Settings:
    return request.app.state.settings


def get_template_registry(request: Request) -> TemplateRegistry:
    return request.app.state.template_registry


def get_session_manager(request: Request) -> SessionManager:
    return request.app.state.session_manager


def get_upload_service(request: Request) -> UploadService:
    return request.app.state.upload_service


def get_session_token(
    x_session_token: str | None = Header(default=None, alias="X-Session-Token"),
) -> str | None:
    return x_session_token

