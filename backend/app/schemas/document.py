"""Document metadata and upload response schemas."""

from __future__ import annotations

from typing import Literal

from pydantic import BaseModel, Field

DocumentStatus = Literal["UPLOADED", "REJECTED", "FAILED"]


class DocumentMetadata(BaseModel):
    document_id: str
    session_id: str
    original_filename: str
    file_type: str
    file_size: int
    sha256: str
    uploaded_at: str
    status: DocumentStatus = "UPLOADED"
    document_type: str | None = None
    page_count: int | None = None
    error: str | None = None


class RejectedFileItem(BaseModel):
    filename: str
    reason: str
    code: str


class DocumentUploadResponse(BaseModel):
    session_id: str
    uploaded: list[DocumentMetadata] = Field(default_factory=list)
    duplicates: list[DocumentMetadata] = Field(default_factory=list)
    rejected: list[RejectedFileItem] = Field(default_factory=list)
    total_documents: int


class DocumentListResponse(BaseModel):
    session_id: str
    total_documents: int
    documents: list[DocumentMetadata] = Field(default_factory=list)


class DocumentDeleteResponse(BaseModel):
    session_id: str
    document_id: str
    deleted: bool
    total_documents: int

