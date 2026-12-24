"""Name normalization preserving original values."""

from __future__ import annotations

import re

_MULTI_SPACE = re.compile(r"\s+")
_PREFIX_RE = re.compile(r"^(?:M/S\.?|MR\.?|MRS\.?|MS\.?|SHRI|SMT\.?|DR\.?)\s+", re.IGNORECASE)


def normalize_name(value: str, strip_prefix: bool = False) -> str:
    cleaned = _MULTI_SPACE.sub(" ", (value or "").strip())
    if strip_prefix:
        cleaned = _PREFIX_RE.sub("", cleaned).strip()
    return cleaned.upper()

