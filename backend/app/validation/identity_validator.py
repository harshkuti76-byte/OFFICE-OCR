"""Deterministic format and checksum validation for Indian identity & registration numbers."""

from __future__ import annotations

import re

_PAN_RE = re.compile(r"^[A-Z]{5}[0-9]{4}[A-Z]$")
_GSTIN_RE = re.compile(r"^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$")
_UDYAM_RE = re.compile(r"^UDYAM-[A-Z]{2}-[0-9]{2}-[0-9]{7}$")
_MOBILE_RE = re.compile(r"^[6-9][0-9]{9}$")
_EMAIL_RE = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")

_GST_CHARSET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"

_VERHOEFF_D = (
    (0, 1, 2, 3, 4, 5, 6, 7, 8, 9),
    (1, 2, 3, 4, 0, 6, 7, 8, 9, 5),
    (2, 3, 4, 0, 1, 7, 8, 9, 5, 6),
    (3, 4, 0, 1, 2, 8, 9, 5, 6, 7),
    (4, 0, 1, 2, 3, 9, 5, 6, 7, 8),
    (5, 9, 8, 7, 6, 0, 4, 3, 2, 1),
    (6, 5, 9, 8, 7, 1, 0, 4, 3, 2),
    (7, 6, 5, 9, 8, 2, 1, 0, 4, 3),
    (8, 7, 6, 5, 9, 3, 2, 1, 0, 4),
    (9, 8, 7, 6, 5, 4, 3, 2, 1, 0),
)
_VERHOEFF_P = (
    (0, 1, 2, 3, 4, 5, 6, 7, 8, 9),
    (1, 5, 7, 6, 2, 8, 3, 0, 9, 4),
    (5, 8, 0, 3, 7, 9, 6, 1, 4, 2),
    (8, 9, 1, 6, 0, 4, 3, 5, 2, 7),
    (9, 4, 5, 3, 1, 2, 6, 8, 7, 0),
    (4, 2, 8, 6, 5, 7, 3, 9, 0, 1),
    (2, 7, 9, 3, 8, 0, 6, 4, 1, 5),
    (7, 0, 4, 6, 9, 1, 3, 2, 5, 8),
)


def validate_pan(pan: str) -> tuple[bool, list[str]]:
    if not _PAN_RE.fullmatch(pan):
        return False, ["Invalid PAN format (expected AAAAA9999A)"]
    return True, []


def validate_gstin(gstin: str) -> tuple[bool, list[str]]:
    if not _GSTIN_RE.fullmatch(gstin):
        return False, ["Invalid GSTIN format (expected 15-character GSTIN)"]
    total = 0
    for idx, ch in enumerate(gstin[:14]):
        val = _GST_CHARSET.index(ch)
        factor = 1 if idx % 2 == 0 else 2
        prod = val * factor
        total += (prod // 36) + (prod % 36)
    check_val = (36 - (total % 36)) % 36
    if gstin[14] != _GST_CHARSET[check_val]:
        return False, ["GSTIN checksum mismatch"]
    return True, []


def validate_aadhaar(aadhaar: str) -> tuple[bool, list[str]]:
    if "X" in aadhaar or "*" in aadhaar:
        return False, ["Masked Aadhaar number cannot be reconstructed or checksum-verified"]
    if not re.fullmatch(r"[2-9][0-9]{11}", aadhaar):
        return False, ["Invalid Aadhaar format (expected 12 digits starting 2-9)"]
    c = 0
    for i, ch in enumerate(reversed(aadhaar)):
        c = _VERHOEFF_D[c][_VERHOEFF_P[i % 8][int(ch)]]
    if c != 0:
        return False, ["Aadhaar Verhoeff checksum mismatch"]
    return True, []


def validate_udyam(udyam: str) -> tuple[bool, list[str]]:
    if not _UDYAM_RE.fullmatch(udyam):
        return False, ["Invalid Udyam format (expected UDYAM-XX-00-0000000)"]
    return True, []


def validate_mobile(mobile: str) -> tuple[bool, list[str]]:
    if not _MOBILE_RE.fullmatch(mobile):
        return False, ["Invalid 10-digit Indian mobile number"]
    return True, []


def validate_email(email: str) -> tuple[bool, list[str]]:
    if not _EMAIL_RE.fullmatch(email):
        return False, ["Invalid email address format"]
    return True, []

