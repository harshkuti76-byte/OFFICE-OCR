"""Table key-value extraction for text tables and HTML tables (BeautifulSoup or stdlib fallback)."""

from __future__ import annotations

import re
from html.parser import HTMLParser

from app.extraction.label_matcher import is_meaningful_value

try:
    from bs4 import BeautifulSoup  # type: ignore
except Exception:
    BeautifulSoup = None


class _StdlibTableParser(HTMLParser):
    def __init__(self) -> None:
        super().__init__()
        self.rows: list[list[str]] = []
        self._in_tr = False
        self._in_cell = False
        self._skip_depth = 0
        self._cur_row: list[str] = []
        self._cur_cell: list[str] = []

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        t = tag.lower()
        if t in {"script", "style", "noscript"}:
            self._skip_depth += 1
        elif t == "tr" and self._skip_depth == 0:
            self._in_tr = True
            self._cur_row = []
        elif t in {"th", "td"} and self._in_tr and self._skip_depth == 0:
            self._in_cell = True
            self._cur_cell = []

    def handle_endtag(self, tag: str) -> None:
        t = tag.lower()
        if t in {"script", "style", "noscript"} and self._skip_depth > 0:
            self._skip_depth -= 1
        elif t in {"th", "td"} and self._in_cell:
            txt = re.sub(r"\s+", " ", "".join(self._cur_cell)).strip()
            if txt:
                self._cur_row.append(txt)
            self._in_cell = False
        elif t == "tr" and self._in_tr:
            if self._cur_row:
                self.rows.append(self._cur_row)
            self._in_tr = False

    def handle_data(self, data: str) -> None:
        if self._skip_depth == 0 and self._in_cell:
            self._cur_cell.append(data)


def extract_kv_from_text_tables(text: str) -> dict[str, tuple[str, str]]:
    """Parse pipe-separated or double-space/tab separated rows into {norm_key: (val, raw_line)}."""
    pairs: dict[str, tuple[str, str]] = {}
    for line in text.splitlines():
        s = line.strip()
        if not s:
            continue
        parts: list[str] = []
        if "|" in s:
            parts = [p.strip() for p in s.split("|") if p.strip()]
        elif "\t" in s:
            parts = [p.strip() for p in s.split("\t") if p.strip()]
        elif re.search(r"\s{3,}", s):
            parts = [p.strip() for p in re.split(r"\s{3,}", s) if p.strip()]
        if len(parts) == 2 and is_meaningful_value(parts[1]):
            key = re.sub(r"[:\-]+$", "", parts[0]).strip().lower()
            if key and len(key) <= 60:
                pairs[key] = (parts[1], s)
    return pairs


def extract_kv_from_html_tables(raw_html: str) -> dict[str, tuple[str, str]]:
    """Extract clean label -> value pairs from HTML tables safely (scripts stripped)."""
    pairs: dict[str, tuple[str, str]] = {}
    if BeautifulSoup is not None:
        soup = BeautifulSoup(raw_html, "html.parser")
        for tag in soup(["script", "style", "noscript", "link", "meta"]):
            tag.decompose()
        for tr in soup.find_all("tr"):
            cells = [
                re.sub(r"\s+", " ", c.get_text(" ", strip=True)).strip()
                for c in tr.find_all(["th", "td"])
            ]
            cells = [c for c in cells if c]
            if len(cells) >= 2 and is_meaningful_value(cells[1]):
                key = re.sub(r"[:\-]+$", "", cells[0]).strip().lower()
                if key and len(key) <= 70:
                    pairs[key] = (cells[1], f"{cells[0]} | {cells[1]}")
        return pairs

    parser = _StdlibTableParser()
    parser.feed(raw_html)
    for cells in parser.rows:
        if len(cells) >= 2 and is_meaningful_value(cells[1]):
            key = re.sub(r"[:\-]+$", "", cells[0]).strip().lower()
            if key and len(key) <= 70:
                pairs[key] = (cells[1], f"{cells[0]} | {cells[1]}")
    return pairs
