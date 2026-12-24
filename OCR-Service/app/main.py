"""Internal Python FastAPI OCR & ML Service entrypoint (port 8000)."""

from __future__ import annotations

from fastapi import FastAPI

from app.api.internal_routes import router as internal_router

app = FastAPI(title="Office-OCR Internal OCR & ML Service", version="0.1.0")
app.include_router(internal_router)

