"""Entity identification schemas for Phase 3."""

from __future__ import annotations

from typing import Literal

from pydantic import BaseModel, Field

EntityRole = Literal[
    "BANK",
    "FIRM",
    "PROPRIETOR",
    "GUARANTOR_1",
    "GUARANTOR_2",
    "GUARANTOR_3",
    "ASSOCIATE",
    "ENTITY_UNRESOLVED",
]


class EntityRecord(BaseModel):
    entity_id: str
    role: EntityRole = "ENTITY_UNRESOLVED"
    display_name: str = ""
    identifiers: dict[str, str] = Field(default_factory=dict)
    addresses: list[str] = Field(default_factory=list)
    dates_of_birth: list[str] = Field(default_factory=list)
    relationships: list[str] = Field(default_factory=list)
    supporting_document_ids: list[str] = Field(default_factory=list)
    supporting_document_names: list[str] = Field(default_factory=list)
    confidence: float = 0.0
    unresolved_reason: str | None = None

