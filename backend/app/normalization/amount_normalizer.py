"""Decimal-based financial amount & percentage normalization (no floating-point math)."""

from __future__ import annotations

import re
from decimal import Decimal, InvalidOperation

_PERCENT_RE = re.compile(r"^\s*([+-]?\d+(?:\.\d+)?)\s*%\s*$")
_AMOUNT_RE = re.compile(
    r"^\s*(?:rs\.?|inr|₹)?\s*([+-]?\d[\d,]*(?:\.\d+)?)\s*(lakhs?|lacs?|crores?|cr\.?|thousand|k)?\s*$",
    re.IGNORECASE,
)


def normalize_amount(value: str) -> tuple[str, str | None, str | None]:
    """Return (normalized_value, detected_unit, warning) using Decimal arithmetic."""
    raw = re.sub(r"\s+", " ", (value or "").strip())
    if not raw:
        return "", None, None

    m_pct = _PERCENT_RE.fullmatch(raw)
    if m_pct:
        try:
            dec = Decimal(m_pct.group(1))
            return f"{dec.normalize() if dec == dec.to_integral() else dec}%", "PERCENT", None
        except InvalidOperation:
            return raw, "PERCENT", f"Invalid percentage '{raw}'"

    m_amt = _AMOUNT_RE.fullmatch(raw)
    if not m_amt:
        return raw, None, f"Uncertain financial amount format '{raw}'"

    num_str = m_amt.group(1).replace(",", "")
    unit_raw = (m_amt.group(2) or "").lower().rstrip(".")
    try:
        dec = Decimal(num_str)
    except InvalidOperation:
        return raw, None, f"Invalid numeric amount '{raw}'"

    multiplier = Decimal("1")
    unit = "INR"
    if unit_raw in {"lakh", "lakhs", "lac", "lacs"}:
        multiplier = Decimal("100000")
        unit = "LAKH"
    elif unit_raw in {"crore", "crores", "cr"}:
        multiplier = Decimal("10000000")
        unit = "CRORE"
    elif unit_raw in {"thousand", "k"}:
        multiplier = Decimal("1000")
        unit = "THOUSAND"

    scaled = dec * multiplier
    # Format cleanly without scientific notation
    if scaled == scaled.to_integral():
        norm_str = str(scaled.quantize(Decimal("1")))
    else:
        norm_str = format(scaled.normalize(), "f")
    return norm_str, unit, None

