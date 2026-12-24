"""Structured credit report facts schema for Phase 6 summary generation."""

from __future__ import annotations

from typing import Literal

from pydantic import BaseModel, Field


class CreditReportFacts(BaseModel):
    bureau: Literal["CIBIL", "CRIF"]
    reportScope: Literal["COMMERCIAL", "PERSONAL"]
    subjectName: str | None = None
    subjectPan: str | None = None
    subjectDob: str | None = None
    reportDate: str | None = None
    reportReference: str | None = None
    scoreOrRank: str | None = None
    totalAccounts: int | None = None
    activeAccounts: int | None = None
    closedAccounts: int | None = None
    overdueAccountsCount: int | None = None
    securedAccounts: int | None = None
    unsecuredAccounts: int | None = None
    creditLimit: str | None = None
    sanctionedAmount: str | None = None
    outstandingAmount: str | None = None
    currentOverdue: str | None = None
    historicalOverdue: str | None = None
    historicalOverdueVerifiedAbsent: bool | None = None
    historicalOverdueDetected: bool | None = None
    enquiriesCount: int | None = None
    maxDpd: int | None = None
    writtenOffAccounts: int | None = None
    settledAccounts: int | None = None
    suitFiledStatus: str | None = None
    wilfulDefaultStatus: str | None = None
    assetClassification: str | None = None
    amountUnit: str | None = None
    totalsSource: str | None = None
    adverseStatuses: list[str] = Field(default_factory=list)
    paymentHistoryNotes: list[str] = Field(default_factory=list)
    rawEvidence: list[str] = Field(default_factory=list)
    accountRecords: list[dict[str, str | None]] = Field(default_factory=list)
    sourceDocument: str = ""
    pageNumbers: list[int] = Field(default_factory=list)
