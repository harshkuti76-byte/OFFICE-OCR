"""Phase 2 interface: entity resolution across Firm, Proprietor, Guarantors, Associates."""

from typing import Protocol


class EntityResolver(Protocol):
    def resolve(self, candidates: list[dict]) -> list[dict]: ...

