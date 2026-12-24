"""Compiled deterministic regex patterns for Indian office & financial documents."""

from __future__ import annotations

import re

PAN_PATTERN = re.compile(r"\b([A-Z]{5}[0-9]{4}[A-Z])\b")
GSTIN_PATTERN = re.compile(r"\b([0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z])\b")
UDYAM_PATTERN = re.compile(r"\b(UDYAM-[A-Z]{2}-[0-9]{2}-[0-9]{7})\b", re.IGNORECASE)
AADHAAR_PATTERN = re.compile(r"\b([2-9][0-9]{3}[\s-]?[0-9]{4}[\s-]?[0-9]{4})\b")
MASKED_AADHAAR_PATTERN = re.compile(r"\b([X*]{4}[\s-]?[X*]{4}[\s-]?[0-9]{4})\b", re.IGNORECASE)
EMAIL_PATTERN = re.compile(r"\b([A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,})\b")
MOBILE_PATTERN = re.compile(r"(?:\+91[\s-]?)?\b([6-9][0-9]{9})\b")
PERCENT_PATTERN = re.compile(r"\b([0-9]{1,2}(?:\.[0-9]{1,2})?\s*%)\b")
CMR_PATTERN = re.compile(r"\b(CMR[-\s]?(?:10|[1-9]))\b", re.IGNORECASE)
DATE_PATTERN = re.compile(
    r"\b(\d{4}[-/]\d{1,2}[-/]\d{1,2}|\d{1,2}[-/.]\d{1,2}[-/.]\d{2,4}|\d{1,2}\s+(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*[\s,]+\d{4})\b",
    re.IGNORECASE,
)
AMOUNT_PATTERN = re.compile(
    r"(?:rs\.?|inr|₹)?\s*([0-9][0-9,]*(?:\.[0-9]+)?(?:\s*(?:lakhs?|lacs?|crores?|cr\.?|thousand|k))?)",
    re.IGNORECASE,
)

