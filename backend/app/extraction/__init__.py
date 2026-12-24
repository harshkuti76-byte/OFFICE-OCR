"""Phase 2 interface: structured field candidate extraction."""

from typing import Protocol


class FieldExtractor(Protocol):
    def extract(self, parsed_document: dict) -> list[dict]: ...

