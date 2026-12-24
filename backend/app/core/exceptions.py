"""Structured application exceptions and FastAPI error handlers."""

from __future__ import annotations

from typing import Any

from fastapi import HTTPException, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse


class AppError(Exception):
    """Base application exception producing structured JSON error responses."""

    def __init__(
        self,
        code: str,
        message: str,
        status_code: int = 400,
        details: Any = None,
    ) -> None:
        super().__init__(message)
        self.code = code
        self.message = message
        self.status_code = status_code
        self.details = details


class NotFoundError(AppError):
    def __init__(self, message: str, code: str = "NOT_FOUND", details: Any = None) -> None:
        super().__init__(code=code, message=message, status_code=404, details=details)


class UnauthorizedError(AppError):
    def __init__(self, message: str = "Missing or invalid session token", details: Any = None) -> None:
        super().__init__(code="UNAUTHORIZED", message=message, status_code=401, details=details)


class ForbiddenError(AppError):
    def __init__(self, message: str = "Access denied for this session", details: Any = None) -> None:
        super().__init__(code="FORBIDDEN", message=message, status_code=403, details=details)


class BadRequestError(AppError):
    def __init__(self, message: str, code: str = "BAD_REQUEST", details: Any = None) -> None:
        super().__init__(code=code, message=message, status_code=400, details=details)


class PayloadTooLargeError(AppError):
    def __init__(self, message: str, details: Any = None) -> None:
        super().__init__(code="FILE_TOO_LARGE", message=message, status_code=413, details=details)


class ConflictError(AppError):
    def __init__(self, message: str, code: str = "CONFLICT", details: Any = None) -> None:
        super().__init__(code=code, message=message, status_code=409, details=details)


class TemplateError(AppError):
    def __init__(self, message: str, details: Any = None) -> None:
        super().__init__(code="TEMPLATE_ERROR", message=message, status_code=500, details=details)


def _error_payload(code: str, message: str, details: Any = None) -> dict[str, Any]:
    return {"error": {"code": code, "message": message, "details": details}}


async def app_error_handler(_: Request, exc: AppError) -> JSONResponse:
    return JSONResponse(
        status_code=exc.status_code,
        content=_error_payload(exc.code, exc.message, exc.details),
    )


async def http_exception_handler(_: Request, exc: HTTPException) -> JSONResponse:
    return JSONResponse(
        status_code=exc.status_code,
        content=_error_payload(f"HTTP_{exc.status_code}", str(exc.detail)),
    )


async def validation_exception_handler(_: Request, exc: RequestValidationError) -> JSONResponse:
    return JSONResponse(
        status_code=422,
        content=_error_payload("VALIDATION_ERROR", "Request validation failed", exc.errors()),
    )

