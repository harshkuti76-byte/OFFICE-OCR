"""Deterministic local document classifier for office financial & KYC documents."""

from __future__ import annotations

import re

from backend.app.schemas.ocr import DocumentType

_RULES: list[tuple[DocumentType, tuple[str, ...]]] = [
    ("UDYAM_CERTIFICATE", ("udyam registration", "udyam-", "ministry of micro, small and medium")),
    ("GST_CERTIFICATE", ("gstin", "goods and services tax", "form gst reg-06", "gst registration")),
    ("CIBIL_REPORT", ("transunion cibil", "commercial rank", "cibil score", "cibil report")),
    ("CRIF_REPORT", ("crif high mark", "high mark score", "crif commercial", "crif report")),
    ("SANCTION_LETTER", ("sanction letter", "sanctioned limit", "cash credit", "term loan", "rate of interest")),
    ("AGREEMENT", ("agreement date", "loan agreement", "hypothecation", "deed of guarantee")),
    ("INSPECTION_REPORT", ("inspection report", "inspecting officer", "inspection date", "unit visit")),
    ("ELECTRICITY_BILL", ("electricity bill", "consumer no", "pgvcl", "dgvcl", "ugvcl", "mgvcl", "kwh")),
    ("GPCB_CERTIFICATE", ("gujarat pollution control board", "gpcb", "consolidated consent")),
    ("FSSAI_CERTIFICATE", ("fssai", "food safety and standards authority of india", "fssai license")),
    ("PAN_CARD", ("income tax department", "permanent account number")),
    ("AADHAAR_CARD", ("unique identification authority", "uidai", "mera aadhaar")),
    ("FINANCIAL_STATEMENT", ("balance sheet", "profit and loss", "audited financials", "sundry debtors")),
]

_FILENAME_WORD_RULES: list[tuple[DocumentType, re.Pattern[str]]] = [
    ("PAN_CARD", re.compile(r"\bpan\b", re.IGNORECASE)),
    ("AADHAAR_CARD", re.compile(r"\b(?:aadhaar|aadhar)\b", re.IGNORECASE)),
    ("ELECTRICITY_BILL", re.compile(r"\b(?:lightbill|electricity)\b", re.IGNORECASE)),
]


def classify_document(text: str, filename: str, file_type: str) -> DocumentType:
    """Classify a document deterministically from extracted text and filename."""
    haystack = f"{filename}\n{text[:12000]}".lower()

    for doc_type, keywords in _RULES:
        if any(kw in haystack for kw in keywords):
            return doc_type

    for doc_type, pattern in _FILENAME_WORD_RULES:
        if pattern.search(filename):
            return doc_type

    if file_type == "TXT":
        return "NOTEPAD"
    return "GENERIC"
