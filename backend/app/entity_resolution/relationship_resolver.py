"""Explicit relationship and role detection from document text (never by upload order)."""

from __future__ import annotations

import re

from backend.app.schemas.entity import EntityRole

_ROLE_PATTERNS: list[tuple[EntityRole, re.Pattern[str]]] = [
    ("GUARANTOR_1", re.compile(r"\bguarantor\s*[-:#]?\s*1\b", re.IGNORECASE)),
    ("GUARANTOR_2", re.compile(r"\bguarantor\s*[-:#]?\s*2\b", re.IGNORECASE)),
    ("GUARANTOR_3", re.compile(r"\bguarantor\s*[-:#]?\s*3\b", re.IGNORECASE)),
    ("PROPRIETOR", re.compile(r"\b(?:proprietor|sole\s+proprietor|applicant\s+proprietor)\b", re.IGNORECASE)),
    ("ASSOCIATE", re.compile(r"\b(?:associate\s+(?:firm|concern|entity)|sister\s+concern)\b", re.IGNORECASE)),
]


def detect_explicit_role(text: str, filename: str) -> EntityRole | None:
    """Return an explicit EntityRole only when unambiguous role text is present."""
    haystack = f"{filename}\n{text[:8000]}"
    matched_roles: set[EntityRole] = set()
    for role, pattern in _ROLE_PATTERNS:
        if pattern.search(haystack):
            matched_roles.add(role)

    # If multiple personal roles appear in one general document, do not guess which one owns a single KYC card
    if len(matched_roles) == 1:
        return next(iter(matched_roles))
    return None

