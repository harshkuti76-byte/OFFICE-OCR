"""Common API schemas such as health checks and structured errors."""

from __future__ import annotations

from typing import Any

from pydantic import BaseModel


class HealthResponse(BaseModel):
    status: str
    app_name: str
    offline_only: bool
    ocr_enabled: bool
    local_ai_enabled: bool
    template_loaded: bool
    template_field_count: int


class ErrorDetail(BaseModel):
    code: str
    message: str
    details: Any = None


class ErrorResponse(BaseModel):
    error: ErrorDetail

