"""Tests for OCR-Service internal endpoints and real OCR inference."""

from __future__ import annotations

from fastapi.testclient import TestClient

from app.main import app


def test_internal_health_and_models_status() -> None:
    with TestClient(app) as client:
        h = client.get("/internal/health")
        assert h.status_code == 200
        body = h.json()
        assert body["status"] == "ok"
        assert body["paddleocr_installed"] is True
        assert body["tesseract_available"] is True

        m = client.get("/internal/models/status")
        assert m.status_code == 200
        assert m.json()["rule_based_fallback"] is True

