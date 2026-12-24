"""Date validation helper."""

from __future__ import annotations

import re

_ISO_DATE = re.compile(r"^\d{4}-\d{2}-\d{2}$")


def validate_date_value(normalized_date: str, is_ambiguous: bool, warning: str | None) -> tuple[str, list[str]]:
    if is_ambiguous:
        return "AMBIGUOUS", [warning] if warning else ["Ambiguous date format"]
    if _ISO_DATE.fullmatch(normalized_date):
        return "VALID", []
    return "INVALID", [warning] if warning else ["Invalid date value"]

