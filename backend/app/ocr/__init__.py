"""Phase 2 interface: offline OCR engines (PaddleOCR, PP-StructureV3, Tesseract)."""

from typing import Protocol


class OCREngine(Protocol):
    def recognize(self, image_path: str) -> dict: ...

