"""Phase 2 interface: document parsers (pypdf, pypdfium2, pdfplumber, python-docx, openpyxl)."""

from typing import Protocol


class DocumentParser(Protocol):
    def parse(self, file_path: str) -> dict: ...

