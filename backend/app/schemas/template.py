"""Schemas for the Excel field registry and template validation report."""

from __future__ import annotations

from typing import Literal

from pydantic import BaseModel, Field

EntityCategory = Literal[
    "bank",
    "firm",
    "proprietor",
    "guarantor_1",
    "guarantor_2",
    "guarantor_3",
    "associates",
    "financial_limits",
    "cibil",
    "crif",
    "background_summary",
    "sanction_inspection",
]


class FieldDefinition(BaseModel):
    row_number: int
    field_code: str
    description: str
    raw_description: str | None = None
    default_value: str | None = None
    entity_type: EntityCategory
    data_type: Literal["text", "date", "number", "score", "summary"] = "text"
    extraction_strategy: str | None = None
    validation_rules: list[str] = Field(default_factory=list)
    summary_required: bool = False


class TemplateFieldsResponse(BaseModel):
    template_file: str
    sheet_name: str
    total_fields: int
    expected_fields: int = 114
    is_valid_count: bool
    fields: list[FieldDefinition]


class WorkbookInspectionSummary(BaseModel):
    filename: str
    exists: bool
    path: str
    sheet_names: list[str] = Field(default_factory=list)
    active_sheet: str | None = None
    total_rows_scanned: int = 0
    non_empty_field_rows: int = 0
    column_count: int = 0
    error: str | None = None


class TemplateInconsistency(BaseModel):
    severity: Literal["info", "warning", "error"]
    category: str
    row_number: int | None = None
    field_code: str | None = None
    message: str


class TemplateValidationReport(BaseModel):
    valid: bool
    master_workbook: WorkbookInspectionSummary
    output_workbook: WorkbookInspectionSummary
    total_fields: int
    expected_fields: int = 114
    row_sequence_intact: bool
    trailing_apostrophe_count: int
    fields_without_trailing_apostrophe: list[str] = Field(default_factory=list)
    fields_with_spaces_or_punctuation: list[str] = Field(default_factory=list)
    existing_defaults: dict[str, str] = Field(default_factory=dict)
    duplicate_field_codes: list[str] = Field(default_factory=list)
    missing_descriptions: list[int] = Field(default_factory=list)
    formula_descriptions: list[dict[str, str | int]] = Field(default_factory=list)
    inconsistent_descriptions: list[dict[str, str | int]] = Field(default_factory=list)
    issues: list[TemplateInconsistency] = Field(default_factory=list)

