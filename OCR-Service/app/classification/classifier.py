"""Backward-compatible wrapper around content-based document classifier."""

from __future__ import annotations

from app.classification.document_classifier import classify_page, classify_page_text

__all__ = ["classify_page", "classify_page_text"]
