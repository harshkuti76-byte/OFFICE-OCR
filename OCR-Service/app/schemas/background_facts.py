"""Structured background facts schema for deferred Phase 6 summary generation."""

from __future__ import annotations

from pydantic import BaseModel, Field


class BackgroundFacts(BaseModel):
    sourceDocumentType: str
    firmName: str | None = None
    legalName: str | None = None
    proprietorName: str | None = None
    pan: str | None = None
    gstin: str | None = None
    businessAddress: str | None = None
    additionalAddresses: list[str] = Field(default_factory=list)
    businessActivity: str | None = None
    constitution: str | None = None
    financialYear: str | None = None
    assessmentYear: str | None = None
    commencementDate: str | None = None
    establishmentInfo: str | None = None
    businessExperience: str | None = None
    creditPurpose: str | None = None
    turnoverAmount: str | None = None
    purchaseAmount: str | None = None
    salesTotal: str | None = None
    purchaseTotal: str | None = None
    reportingPeriod: str | None = None
    notes: list[str] = Field(default_factory=list)
    sourceDocument: str = ""
    pageNumbers: list[int] = Field(default_factory=list)

