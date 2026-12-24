"""Compiled regex patterns and Decimal/PII helpers for Indian financial & KYC docs."""

from __future__ import annotations

from datetime import datetime
import re
from decimal import Decimal, InvalidOperation

PAN_RE = re.compile(r"\b([A-Z]{5}[0-9]{4}[A-Z])\b")
GSTIN_RE = re.compile(r"\b([0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z])\b")
UDYAM_RE = re.compile(r"\b(UDYAM-[A-Z]{2}-[0-9]{2}-[0-9]{7})\b", re.IGNORECASE)
AADHAAR_RE = re.compile(r"\b([2-9][0-9]{3}[\s-]?[0-9]{4}[\s-]?[0-9]{4})\b")
MASKED_AADHAAR_RE = re.compile(r"\b([X*]{4}[\s-]?[X*]{4}[\s-]?[0-9]{4})\b", re.IGNORECASE)
EMAIL_RE = re.compile(r"\b([A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,})\b")
MOBILE_RE = re.compile(r"(?:\+?91[\s-]?)?\b([6-9][0-9]{9})\b")
DATE_RE = re.compile(
    r"\b(\d{4}[-/]\d{1,2}[-/]\d{1,2}|\d{1,2}[-/.]\d{1,2}[-/.]\d{2,4}|\d{1,2}[-/\s]+[A-Za-z]{3,9}[-/\s]+\d{4})\b"
)
YEAR_ONLY_RE = re.compile(r"\b((?:19|20)\d{2})\b")
CMR_RE = re.compile(r"\b(CMR[-\s]?(?:10|[1-9]))\b", re.IGNORECASE)
SCORE_RE = re.compile(r"\b([3-9]\d{2})\b")
FY_RE = re.compile(r"\b(?:FY|F\.?Y\.?|Financial\s+Year)\s*[:\-]?\s*((?:20)?\d{2}\s*[-–/]\s*(?:20)?\d{2})\b", re.IGNORECASE)
AY_RE = re.compile(r"\b(?:AY|A\.?Y\.?|Assessment\s+Year)\s*[:\-]?\s*((?:20)?\d{2}\s*[-–/]\s*(?:20)?\d{2})\b", re.IGNORECASE)
AMOUNT_TOKEN_RE = re.compile(
    r"(?:(?:Rs\.?|INR|₹)\s*)?([0-9]{1,3}(?:,[0-9]{2,3})+(?:\.[0-9]+)?|[0-9]+(?:\.[0-9]+)?)\s*(crore|cr|lakh|lac|lakhs)?\b",
    re.IGNORECASE,
)


def parse_indian_decimal(raw_text: str) -> Decimal | None:
    """Parse Indian formatted numbers strictly with Decimal (no float loss)."""
    if not raw_text:
        return None
    m = AMOUNT_TOKEN_RE.search(raw_text.strip())
    if not m:
        return None
    num_str = m.group(1).replace(",", "")
    unit = (m.group(2) or "").lower()
    try:
        val = Decimal(num_str)
    except InvalidOperation:
        return None
    if unit in {"lakh", "lac", "lakhs"}:
        val *= Decimal("100000")
    elif unit in {"crore", "cr"}:
        val *= Decimal("10000000")
    return val.normalize()


def normalize_date_dd_mm_yyyy(raw_text: str) -> str | None:
    """Strip time/AM-PM/timezone noise and format an unambiguous date into DD-MM-YYYY."""
    if not raw_text:
        return None
    cleaned = re.sub(r"\([^)]*\)", " ", raw_text)
    cleaned = re.sub(
        r"(?i)(?:T|\s+)\d{1,2}:\d{2}(?::\d{2})?(?:\s*(?:AM|PM))?(?:\s*(?:IST|UTC|GMT|[+-]\d{2}:?\d{2}))?",
        " ",
        cleaned,
    )
    m = DATE_RE.search(cleaned.strip())
    token = m.group(1) if m else cleaned.strip()
    token = re.sub(r"\s+", " ", token.strip(" :-\t"))
    for fmt in (
        "%Y-%m-%d", "%Y/%m/%d",
        "%d/%m/%Y", "%d-%m-%Y", "%d.%m.%Y",
        "%d/%m/%y", "%d-%m-%y",
        "%d-%b-%Y", "%d/%b/%Y", "%d %b %Y",
        "%d-%B-%Y", "%d/%B/%Y", "%d %B %Y",
    ):
        try:
            dt_obj = datetime.strptime(token, fmt)
            return dt_obj.strftime("%d-%m-%Y")
        except ValueError:
            continue
    return None


def mask_pii(text: str) -> str:
    """Redact PAN and full Aadhaar digits before diagnostic logging."""
    masked = PAN_RE.sub(lambda m: m.group(1)[:2] + "******" + m.group(1)[-2:], text)
    masked = AADHAAR_RE.sub(lambda m: "XXXX XXXX " + re.sub(r"\D", "", m.group(1))[-4:], masked)
    return masked

