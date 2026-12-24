"""Phase 2 interface: factual summary generation for background/brief fields."""

from typing import Protocol


class SummaryGenerator(Protocol):
    def summarize(self, field_code: str, evidence: list[str]) -> str: ...

