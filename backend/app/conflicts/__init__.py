"""Phase 2 interface: cross-document conflict detection and employee questions."""

from typing import Protocol


class ConflictDetector(Protocol):
    def detect(self, candidates: list[dict]) -> list[dict]: ...

