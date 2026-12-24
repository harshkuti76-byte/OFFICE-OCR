"""Label, next-line/colon-less OCR, multi-line value, section-aware, and RapidFuzz label matchers."""

from __future__ import annotations

import re
from difflib import SequenceMatcher

try:
    from rapidfuzz import fuzz as _rf_fuzz  # type: ignore
except Exception:
    _rf_fuzz = None


_NA_VALUES = {"nil", "none", "null", "na", "n/a", "-", "--"}


def is_meaningful_value(val: str | None) -> bool:
    if not val:
        return False
    return val.strip().lower() not in _NA_VALUES


def match_labeled_value(text: str, labels: tuple[str, ...]) -> tuple[str, str] | None:
    """Find single-line label: value matches case-insensitively."""
    for lbl in labels:
        pat = re.compile(
            rf"(?im)^\s*(?:[\*\-\u2022\d.)]+\s*)?{re.escape(lbl)}\s*[:\-]\s*(.+?)\s*$"
        )
        m = pat.search(text)
        if m and is_meaningful_value(m.group(1)):
            return m.group(1).strip(), m.group(0).strip()
    return None


def match_label_or_next_line(text: str, labels: tuple[str, ...]) -> tuple[str, str] | None:
    """Match label with colon/separator, inline space separator, or value on the immediate next line."""
    hit = match_labeled_value(text, labels)
    if hit:
        return hit

    lines = text.splitlines()
    for lbl in labels:
        # Anchored line-start label without colon (e.g., "From 01/07/2017" or "Issue Date   12/01/2025")
        # Anchoring prevents "Name" from matching inside "Father's Name: ..."
        inline_pat = re.compile(
            rf"(?i)^\s*(?:[\*\-\u2022\d.)]+\s*)?{re.escape(lbl)}(?:\s*[:|\-]\s*|\s+)(.+?)\s*$"
        )
        for idx, line in enumerate(lines):
            s = line.strip()
            if not s:
                continue
            m = inline_pat.match(s)
            if m and is_meaningful_value(m.group(1)):
                val = m.group(1).strip(" :-|")
                if val and len(val) <= 180:
                    return val, s
            # Exact label on a line by itself -> value on next non-empty line
            exact_pat = re.compile(rf"(?i)^\s*(?:[\*\-\u2022\d.)]+\s*)?{re.escape(lbl)}\s*[:\-]?\s*$")
            if exact_pat.match(s) and idx + 1 < len(lines):
                nxt = lines[idx + 1].strip()
                if nxt and is_meaningful_value(nxt):
                    return nxt, f"{s} -> {nxt}"
    return None


def match_multiline_value(
    text: str,
    labels: tuple[str, ...],
    stop_labels: tuple[str, ...] = (),
    max_lines: int = 5,
) -> tuple[str, str] | None:
    """Capture label: value (or next-line table value) plus continuation lines."""
    lines = text.splitlines()
    norm_stops = tuple(s.lower() for s in stop_labels)
    for idx, line in enumerate(lines):
        for lbl in labels:
            pat = re.compile(
                rf"^\s*(?:[\*\-\u2022\d.)]+\s*)?{re.escape(lbl)}\s*[:\-]?\s*(.*)$",
                re.IGNORECASE,
            )
            m = pat.match(line)
            if not m:
                continue
            # Avoid matching partial mid-sentence mentions when colon absent unless line starts cleanly with label
            rest = m.group(1).strip()
            if ":" not in line and "-" not in line and rest and len(line.strip()) > len(lbl) + 80:
                continue
            collected: list[str] = []
            if rest and is_meaningful_value(rest):
                collected.append(rest)
            raw_lines = [line.strip()]
            for offset in range(1, max_lines + 1):
                if idx + offset >= len(lines):
                    break
                nxt = lines[idx + offset].strip()
                if not nxt:
                    if collected:
                        break
                    continue
                if re.match(r"^[A-Za-z0-9\s/().'-]{2,45}\s*[:\-]\s*.+$", nxt):
                    break
                nxt_low = nxt.lower()
                if any(nxt_low.startswith(st) for st in norm_stops):
                    break
                collected.append(nxt)
                raw_lines.append(nxt)
            if collected:
                joined = ", ".join(part.rstrip(",") for part in collected)
                return joined.strip(), " | ".join(raw_lines)
    return None


def fuzzy_match_label(
    text: str,
    target_labels: tuple[str, ...],
    threshold: int = 88,
) -> tuple[str, str] | None:
    """RapidFuzz-backed key-value matching for noisy OCR labels."""
    for line in text.splitlines():
        if ":" not in line:
            continue
        left, right = line.split(":", 1)
        key = re.sub(r"\s+", " ", left).strip()
        val = right.strip()
        if not key or not is_meaningful_value(val):
            continue
        for target in target_labels:
            if _rf_fuzz is not None:
                score = _rf_fuzz.ratio(key.lower(), target.lower())
            else:
                score = int(SequenceMatcher(None, key.lower(), target.lower()).ratio() * 100)
            if score >= threshold:
                return val, line.strip()
    return None


def extract_section(text: str, start_heading: str, end_headings: tuple[str, ...] = ()) -> str:
    """Slice text beginning at a section heading until the next major heading."""
    m = re.search(re.escape(start_heading), text, re.IGNORECASE)
    if not m:
        return ""
    tail = text[m.start():]
    if not end_headings:
        return tail
    earliest = len(tail)
    for eh in end_headings:
        em = re.search(re.escape(eh), tail[len(start_heading):], re.IGNORECASE)
        if em:
            earliest = min(earliest, len(start_heading) + em.start())
    return tail[:earliest]
