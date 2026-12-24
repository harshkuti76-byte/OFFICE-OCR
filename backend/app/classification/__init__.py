"""Phase 2 interface: local document classification."""

from typing import Protocol


class DocumentClassifier(Protocol):
    def classify(self, text: str, filename: str) -> str: ...

