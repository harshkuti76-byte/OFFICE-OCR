"""Identifier normalization for PAN, GSTIN, Aadhaar, Udyam, Email, Mobile, and Credit Scores."""

from __future__ import annotations

import re


def normalize_pan(value: str) -> str:
    return re.sub(r"\s+", "", (value or "").strip()).upper()


def normalize_gstin(value: str) -> str:
    return re.sub(r"\s+", "", (value or "").strip()).upper()


def normalize_aadhaar(value: str) -> str:
    # Preserve X/masked characters without reconstructing missing digits
    return re.sub(r"[\s-]+", "", (value or "").strip()).upper()


def normalize_udyam(value: str) -> str:
    return re.sub(r"\s+", "", (value or "").strip()).upper()


def normalize_mobile(value: str) -> str:
    digits = re.sub(r"\D", "", value or "")
    if len(digits) == 12 and digits.startswith("91"):
        digits = digits[2:]
    elif len(digits) == 11 and digits.startswith("0"):
        digits = digits[1:]
    return digits


def normalize_email(value: str) -> str:
    return (value or "").strip().lower()


def normalize_credit_score(value: str) -> str:
    return re.sub(r"\s+", " ", (value or "").strip()).upper()

