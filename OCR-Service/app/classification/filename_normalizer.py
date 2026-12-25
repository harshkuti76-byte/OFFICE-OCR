"""Reusable filename normalization & entity/type hint extraction (supporting English & Gujarati names)."""

from __future__ import annotations

import re
import unicodedata
from dataclasses import dataclass, field
from pathlib import Path

from app.classification import document_types as dt

# Normalized spelling typo replacements
_SPELLING_MAP: tuple[tuple[re.Pattern[str], str], ...] = (
    (re.compile(r"\bcirf\b", re.IGNORECASE), "crif"),
    (re.compile(r"\bcibl\b", re.IGNORECASE), "cibil"),
    (re.compile(r"\bpan[\s_\-]*(?:aa?d+h[ae]+r)(?:card)?\b", re.IGNORECASE), "pan aadhaar"),
    (re.compile(r"\b(?:aa?d+h[ae]+r)[\s_\-]*pan(?:card)?\b", re.IGNORECASE), "aadhaar pan"),
    (re.compile(r"\b(?:aa?d+h[ae]+r)card\b", re.IGNORECASE), "aadhaar card"),
    (re.compile(r"\b(?:aa?d+h[ae]+r)\b", re.IGNORECASE), "aadhaar"),
    (re.compile(r"\budhyam\b", re.IGNORECASE), "udyam"),
    (re.compile(r"\budyamregistration\b", re.IGNORECASE), "udyam"),
    (re.compile(r"\bpancard\b", re.IGNORECASE), "pan card"),
    (re.compile(r"\bstorege\b", re.IGNORECASE), "storage"),
)

_STOP_TOKENS = {
    "pan", "aadhaar", "card", "udyam", "gst", "certificate", "cibil", "crif",
    "audit", "report", "itr", "sales", "register", "purchase", "review",
    "proposal", "copy", "scan", "final", "new", "old", "page", "doc", "file",
}


_BUSINESS_WORDS = {
    "enterprise", "enterprises", "cold", "storage", "industries", "company", "firm",
    "traders", "mills", "pvt", "ltd", "limited", "llp", "associates", "agro", "foods",
    "exports", "imports", "plastics", "textiles", "solar", "systems", "spices", "dairy",
}


@dataclass(frozen=True)
class FilenameHint:
    original_filename: str
    normalized_stem: str
    extension: str
    tokens: list[str] = field(default_factory=list)
    doc_type_hints: list[str] = field(default_factory=list)
    candidate_entity_name: str | None = None
    report_scope_hint: str | None = None
    entity_words: list[str] = field(default_factory=list)


def normalize_filename(filename: str) -> FilenameHint:
    """Normalize uppercase/lowercase, underscores, hyphens, duplicate suffixes, and common typos."""
    p = Path(filename or "")
    ext = p.suffix.lower()
    stem = unicodedata.normalize("NFKC", p.stem)

    # Remove Windows duplicate copy suffixes e.g. "(1)", "(2)", "- copy"
    stem = re.sub(r"\(\s*\d+\s*\)$", "", stem)
    stem = re.sub(r"(?i)[\s_-]+copy$", "", stem)

    # Replace separators with spaces, collapse multiple spaces
    cleaned = re.sub(r"[_\-\(\)\[\],.]+", " ", stem)
    cleaned = re.sub(r"\s+", " ", cleaned).strip()

    for pat, repl in _SPELLING_MAP:
        cleaned = pat.sub(repl, cleaned)
    cleaned = re.sub(r"\s+", " ", cleaned).strip()
    low = cleaned.lower()

    raw_tokens = [tok for tok in low.split() if tok]
    # Remove trailing numeric date/version noise tokens from entity inference
    entity_words = [
        tok for tok in cleaned.split()
        if tok.lower() not in _STOP_TOKENS and not re.fullmatch(r"\d+(?:\.\d+)*", tok)
    ]
    entity_name = " ".join(entity_words).strip() or None

    hints: list[str] = []
    has_pan = "pan" in raw_tokens
    has_aadhaar = "aadhaar" in raw_tokens
    if has_pan and has_aadhaar:
        hints.append(dt.COMBINED_PAN_AADHAAR)
    elif has_pan:
        hints.append(dt.PAN_CARD)
    elif has_aadhaar:
        hints.append(dt.AADHAAR_CARD)

    if "udyam" in raw_tokens:
        hints.append(dt.UDYAM_CERTIFICATE)
    if "gst" in raw_tokens or "gstin" in raw_tokens:
        hints.append(dt.GST_CERTIFICATE)
    has_cibil = "cibil" in raw_tokens
    has_crif = "crif" in raw_tokens
    has_biz_word = any(t in _BUSINESS_WORDS for t in raw_tokens)
    report_scope_hint: str | None = None
    if (has_cibil or has_crif) and not has_pan and not has_aadhaar:
        if has_biz_word and len(entity_words) <= 4:
            report_scope_hint = "COMMERCIAL"
        elif not has_biz_word and entity_words:
            report_scope_hint = "PERSONAL"
        else:
            # Combined person + firm filenames must be verified by internal report headings, not forced COMMERCIAL.
            report_scope_hint = None

    if has_cibil:
        if report_scope_hint == "COMMERCIAL":
            hints.extend([dt.COMMERCIAL_CIBIL, dt.PERSONAL_CIBIL])
        else:
            hints.extend([dt.PERSONAL_CIBIL, dt.COMMERCIAL_CIBIL])
    if has_crif:
        if report_scope_hint == "COMMERCIAL":
            hints.extend([dt.COMMERCIAL_CRIF, dt.PERSONAL_CRIF])
        else:
            hints.extend([dt.PERSONAL_CRIF, dt.COMMERCIAL_CRIF])
    if "audit" in raw_tokens or "balance" in raw_tokens:
        hints.append(dt.AUDIT_REPORT)
    if "itr" in raw_tokens or ("income" in raw_tokens and "tax" in raw_tokens):
        hints.append(dt.INCOME_TAX_RETURN)
    if "sales" in raw_tokens and "register" in raw_tokens:
        hints.append(dt.SALES_REGISTER)
    if "purchase" in raw_tokens and "register" in raw_tokens:
        hints.append(dt.PURCHASE_REGISTER)

    return FilenameHint(
        original_filename=filename,
        normalized_stem=low,
        extension=ext,
        tokens=raw_tokens,
        doc_type_hints=list(dict.fromkeys(hints)),
        candidate_entity_name=entity_name,
        report_scope_hint=report_scope_hint,
        entity_words=entity_words,
    )

