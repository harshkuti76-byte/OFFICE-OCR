"""Processing-session schemas."""

from __future__ import annotations

from typing import Any, Literal

from pydantic import BaseModel, Field

from backend.app.schemas.document import DocumentMetadata

SessionStatus = Literal["CREATED", "READY", "CANCELLED"]


class SessionState(BaseModel):
    session_id: str
    created_at: str
    status: SessionStatus = "CREATED"
    uploaded_documents: list[DocumentMetadata] = Field(default_factory=list)
    extracted_fields: dict[str, str | None] = Field(default_factory=dict)
    errors: list[dict[str, Any]] = Field(default_factory=list)
    conflict_questions: list[dict[str, Any]] = Field(default_factory=list)
    approved_values: dict[str, str | None] = Field(default_factory=dict)


class SessionCreateResponse(SessionState):
    access_token: str


class SessionDeleteResponse(BaseModel):
    session_id: str
    deleted: bool
    cleaned_storage: bool

