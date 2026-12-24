"""Address normalization collapsing multi-line OCR text cleanly."""

from __future__ import annotations

import re

_MULTI_SPACE = re.compile(r"\s+")
_MULTI_COMMA = re.compile(r"\s*,\s*")


def normalize_address(value: str) -> str:
    cleaned = _MULTI_SPACE.sub(" ", (value or "").replace("\n", ", ").strip())
    cleaned = _MULTI_COMMA.sub(", ", cleaned)
    return cleaned.strip(" ,")

