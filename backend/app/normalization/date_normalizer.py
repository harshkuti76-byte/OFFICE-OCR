"""Date normalization to ISO YYYY-MM-DD with explicit ambiguity detection."""

from __future__ import annotations

import re
from datetime import datetime

_ISO_RE = re.compile(r"^\s*(\d{4})[-/](\d{1,2})[-/](\d{1,2})\s*$")
_DMY_NUM_RE = re.compile(r"^\s*(\d{1,2})[-/.](\d{1,2})[-/.](\d{2,4})\s*$")
_TEXT_MONTH_FORMATS = (
    "%d %b %Y",
    "%d-%b-%Y",
    "%d %B %Y",
    "%d-%B-%Y",
    "%d %b, %Y",
    "%d %B, %Y",
    "%b %d, %Y",
    "%B %d, %Y",
)


def normalize_date(value: str) -> tuple[str, bool, str | None]:
    """Return (normalized_date, is_ambiguous, warning). Never guesses ambiguous DD/MM vs MM/DD."""
    raw = re.sub(r"\s+", " ", (value or "").strip())
    if not raw:
        return "", False, None

    m_iso = _ISO_RE.fullmatch(raw)
    if m_iso:
        y, m, d = int(m_iso.group(1)), int(m_iso.group(2)), int(m_iso.group(3))
        try:
            dt = datetime(y, m, d)
            return dt.strftime("%Y-%m-%d"), False, None
        except ValueError:
            return raw, False, f"Invalid calendar date '{raw}'"

    m_num = _DMY_NUM_RE.fullmatch(raw)
    if m_num:
        p1, p2, yr = int(m_num.group(1)), int(m_num.group(2)), int(m_num.group(3))
        if yr < 100:
            yr += 2000 if yr <= 50 else 1900
        # Ambiguous if both first and second components could be valid month & day (<=12 and distinct)
        if 1 <= p1 <= 12 and 1 <= p2 <= 12 and p1 != p2:
            return raw, True, f"Ambiguous date '{raw}' (could be DD/MM or MM/DD)"
        # Try DD/MM/YYYY first (Indian office standard), then MM/DD/YYYY if p2 > 12
        day, month = (p2, p1) if p2 > 12 else (p1, p2)
        try:
            dt = datetime(yr, month, day)
            return dt.strftime("%Y-%m-%d"), False, None
        except ValueError:
            return raw, False, f"Invalid calendar date '{raw}'"

    for fmt in _TEXT_MONTH_FORMATS:
        try:
            dt = datetime.strptime(raw, fmt)
            return dt.strftime("%Y-%m-%d"), False, None
        except ValueError:
            continue

    return raw, False, f"Unrecognized date format '{raw}'"

