"""Label and nearby-value deterministic extractor."""

from __future__ import annotations

import re


def extract_labeled_value(text: str, labels: tuple[str, ...]) -> tuple[str, str] | None:
    """Search lines for `Label : Value` or `Label - Value` with whitespace normalization."""
    for label in labels:
        norm_label = re.sub(r"\s+", r"\\s+", re.escape(label.strip()).replace(r"\ ", " "))
        pattern = re.compile(
            rf"(?im)^\s*(?:[\*\-\u2022]\s*)?{norm_label}\s*[:\-]\s*(.+?)\s*$"
        )
        m = pattern.search(text)
        if m:
            val = m.group(1).strip()
            if val:
                return val, m.group(0).strip()
    return None


def extract_all_labeled_values(text: str, labels: tuple[str, ...]) -> list[tuple[str, str]]:
    results: list[tuple[str, str]] = []
    seen_lines: set[str] = set()
    for label in labels:
        pattern = re.compile(
            rf"(?im)^\s*(?:[\*\-\u2022]\s*)?{re.escape(label)}\s*[:\-]\s*(.+?)\s*$"
        )
        for m in pattern.finditer(text):
            val = m.group(1).strip()
            line = m.group(0).strip()
            if val and line not in seen_lines:
                seen_lines.add(line)
                results.append((val, line))
    return results

