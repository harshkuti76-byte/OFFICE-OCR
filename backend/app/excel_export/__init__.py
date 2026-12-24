"""Phase 2 interface: two-column Excel export (field code + fetched data only)."""

from typing import Protocol


class ExcelExporter(Protocol):
    def export(self, fields: list[dict], values: dict[str, str]) -> bytes: ...

