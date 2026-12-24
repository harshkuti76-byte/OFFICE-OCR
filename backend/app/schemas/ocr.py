"""Phase 2 OCR, layout, table, and document classification schemas."""

from __future__ import annotations

from typing import Literal

from pydantic import BaseModel, Field

DocumentType = Literal[
    "GST_CERTIFICATE",
    "UDYAM_CERTIFICATE",
    "PAN_CARD",
    "AADHAAR_CARD",
    "ELECTRICITY_BILL",
    "GPCB_CERTIFICATE",
    "FSSAI_CERTIFICATE",
    "CIBIL_REPORT",
    "CRIF_REPORT",
    "SANCTION_LETTER",
    "AGREEMENT",
    "INSPECTION_REPORT",
    "FINANCIAL_STATEMENT",
    "NOTEPAD",
    "GENERIC",
]


class TextBlock(BaseModel):
    text: str
    bbox: list[float] | None = None
    confidence: float | None = None


class TableCell(BaseModel):
    row: int
    column: int
    text: str
    worksheet: str | None = None
    cell_reference: str | None = None


class PageResult(BaseModel):
    document_id: str
    page_number: int
    worksheet: str | None = None
    text: str = ""
    blocks: list[TextBlock] = Field(default_factory=list)
    tables: list[list[TableCell]] = Field(default_factory=list)
    method: str = "direct"
    ocr_confidence: float | None = None
    errors: list[str] = Field(default_factory=list)


class DocumentOCRResult(BaseModel):
    document_id: str
    session_id: str
    filename: str
    file_type: str
    document_type: DocumentType = "GENERIC"
    page_count: int = 0
    pages: list[PageResult] = Field(default_factory=list)
    errors: list[str] = Field(default_factory=list)
    processing_ms: float = 0.0


class ProcessSessionResponse(BaseModel):
    session_id: str
    processed_documents: int
    documents: list[DocumentOCRResult] = Field(default_factory=list)
    errors: list[str] = Field(default_factory=list)

