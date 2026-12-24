"""Financial amount, percentage, and credit score validation."""

from __future__ import annotations

import re
from decimal import Decimal, InvalidOperation


def validate_financial_amount(normalized_value: str, unit: str | None, warning: str | None) -> tuple[str, list[str]]:
    if warning:
        return "INVALID", [warning]
    if unit == "PERCENT":
        try:
            val = Decimal(normalized_value.rstrip("%"))
            if Decimal("0") <= val <= Decimal("100"):
                return "VALID", []
            return "INVALID", ["Percentage out of 0-100% range"]
        except InvalidOperation:
            return "INVALID", ["Invalid percentage value"]
    try:
        val = Decimal(normalized_value)
        if val < Decimal("0"):
            return "INVALID", ["Negative financial limit/amount"]
        return "VALID", []
    except InvalidOperation:
        return "INVALID", ["Invalid financial amount"]


def validate_credit_score(normalized_score: str, is_commercial: bool = False) -> tuple[str, list[str]]:
    if is_commercial and re.fullmatch(r"CMR[-\s]?([1-9]|10)", normalized_score):
        return "VALID", []
    if re.fullmatch(r"\d{3}", normalized_score):
        num = int(normalized_score)
        if 300 <= num <= 900:
            return "VALID", []
        return "INVALID", ["Credit score outside 300-900 range"]
    if re.fullmatch(r"CMR[-\s]?([1-9]|10)", normalized_score):
        return "VALID", []
    return "INVALID", [f"Unrecognized credit score/rank '{normalized_score}'"]

