"""Phase 2 interface: format & domain validation rules (PAN, GSTIN, Aadhaar, CIBIL/CRIF)."""

from typing import Protocol


class FieldValidator(Protocol):
    def validate(self, field_code: str, value: str) -> str | None: ...

