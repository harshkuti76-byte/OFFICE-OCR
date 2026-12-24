"""Read-only OpenPyXL master template loader and validation report generator."""

from __future__ import annotations

import re
from collections import Counter
from pathlib import Path

from openpyxl import load_workbook

from backend.app.core.exceptions import TemplateError
from backend.app.schemas.template import (
    EntityCategory,
    FieldDefinition,
    TemplateFieldsResponse,
    TemplateInconsistency,
    TemplateValidationReport,
    WorkbookInspectionSummary,
)

EXPECTED_FIELD_COUNT = 114

_FINANCIAL_CODES = {
    "C.C.EXIS'",
    "C.C.PROP'",
    "T.L.EXIS'",
    "T.L.PROP'",
    "LIMIT'",
    "TOTALLIM'",
    "FEXISITNGLIM'",
    "FPROPLIM'",
    "GEXISTINGLIM'",
    "GPROPLIM'",
    "BOBRAT'",
    "BOBRATDATE'",
    "ROI'",
    "YEILD",
}
_BANK_CODES = {
    "BRNAME'",
    "REG'",
    "ZON'",
    "CROFFICER'",
    "BMANAGER'",
    "DUE DATE REVIEW'",
}
_SANCTION_INSPECTION_CODES = {
    "SANCDATE'",
    "AGREDATE'",
    "INSPDATE'",
    "INSPOFFICER'",
}


def _classify_entity_type(field_code: str) -> EntityCategory:
    code = field_code.upper()
    if code in _BANK_CODES:
        return "bank"
    if code in _SANCTION_INSPECTION_CODES:
        return "sanction_inspection"
    if code in _FINANCIAL_CODES:
        return "financial_limits"
    if "CIBIL" in code or code in {"FCDATE'", "FCBRIEF'"}:
        return "cibil"
    if "CRIF" in code:
        return "crif"
    if "BACKGROUND" in code:
        return "background_summary"
    if code.startswith("PROP") or code.startswith("PCIBIL") or code.startswith("PCRIF"):
        return "proprietor"
    if code.startswith("G1"):
        return "guarantor_1"
    if code.startswith("G2"):
        return "guarantor_2"
    if code.startswith("G3"):
        return "guarantor_3"
    if code.startswith("ASSOC"):
        return "associates"
    return "firm"


def _infer_data_type_and_rules(field_code: str) -> tuple[str, list[str], bool]:
    """Infer non-ambiguous data type and validation rules without guessing uncertain meanings."""
    code = field_code.upper().rstrip("'")
    summary_required = "BACKGROUND" in code or "BRIEF" in code
    if summary_required:
        return "summary", ["non_empty_summary"], True
    if code.endswith("DATE") or code in {"DUE DATE REVIEW", "PROPDOB", "G1DOB", "G2DOB", "G3DOB"}:
        return "date", ["valid_date"], False
    if code.endswith("CIBIL") or code.endswith("CRIF"):
        return "score", ["credit_score"], False
    if code in {
        "C.C.EXIS",
        "C.C.PROP",
        "T.L.EXIS",
        "T.L.PROP",
        "LIMIT",
        "TOTALLIM",
        "FEXISITNGLIM",
        "FPROPLIM",
        "GEXISTINGLIM",
        "GPROPLIM",
        "ROI",
        "PROPAGE",
    }:
        return "number", ["numeric"], False

    rules: list[str] = []
    if "PAN" in code:
        rules.append("pan_format")
    elif "GST" in code:
        rules.append("gstin_format")
    elif "ADHAR" in code or "AADHAR" in code:
        rules.append("aadhaar_format")
    elif "MOB" in code:
        rules.append("mobile_format")
    elif "EMAIL" in code:
        rules.append("email_format")
    elif "UDYAM" in code:
        rules.append("udyam_format")
    return "text", rules, False


def _inspect_workbook_raw(path: Path) -> tuple[WorkbookInspectionSummary, list[dict]]:
    """Read an Excel workbook in read-only mode without altering the file."""
    if not path.exists():
        return (
            WorkbookInspectionSummary(
                filename=path.name,
                exists=False,
                path=str(path),
                error=f"Workbook not found at {path}",
            ),
            [],
        )

    wb_formulas = None
    wb_values = None
    try:
        wb_formulas = load_workbook(filename=path, read_only=True, data_only=False)
        wb_values = load_workbook(filename=path, read_only=True, data_only=True)
        sheet_names = list(wb_formulas.sheetnames)
        active_name = wb_formulas.active.title if wb_formulas.active else (sheet_names[0] if sheet_names else None)
        if not active_name:
            return (
                WorkbookInspectionSummary(
                    filename=path.name,
                    exists=True,
                    path=str(path),
                    sheet_names=sheet_names,
                    error="Workbook contains no worksheets",
                ),
                [],
            )

        ws_f = wb_formulas[active_name]
        ws_v = wb_values[active_name]

        rows_data: list[dict] = []
        total_scanned = 0
        max_cols = 0

        for idx, (row_f, row_v) in enumerate(
            zip(ws_f.iter_rows(values_only=True), ws_v.iter_rows(values_only=True)),
            start=1,
        ):
            total_scanned = idx
            max_cols = max(max_cols, len(row_f))
            code_val = row_f[0] if len(row_f) > 0 else None
            desc_raw_val = row_f[1] if len(row_f) > 1 else None
            desc_eval_val = row_v[1] if len(row_v) > 1 else None
            default_val = row_v[2] if len(row_v) > 2 else None
            if default_val is None and len(row_f) > 2:
                default_val = row_f[2]

            if code_val is None and desc_raw_val is None and default_val is None:
                continue

            rows_data.append(
                {
                    "row_number": idx,
                    "field_code": None if code_val is None else str(code_val),
                    "raw_description": None if desc_raw_val is None else str(desc_raw_val),
                    "eval_description": None if desc_eval_val is None else str(desc_eval_val),
                    "default_value": None if default_val is None else str(default_val),
                }
            )

        summary = WorkbookInspectionSummary(
            filename=path.name,
            exists=True,
            path=str(path),
            sheet_names=sheet_names,
            active_sheet=active_name,
            total_rows_scanned=total_scanned,
            non_empty_field_rows=len(rows_data),
            column_count=max_cols,
        )
        return summary, rows_data
    except Exception as exc:
        return (
            WorkbookInspectionSummary(
                filename=path.name,
                exists=True,
                path=str(path),
                error=f"Failed to read workbook: {exc}",
            ),
            [],
        )
    finally:
        if wb_formulas is not None:
            wb_formulas.close()
        if wb_values is not None:
            wb_values.close()


def _detect_description_mismatch(row_num: int, field_code: str, description: str) -> str | None:
    """Detect clear cross-entity mismatches in source descriptions without modifying them."""
    code_upper = field_code.upper()
    desc_upper = description.upper()
    if code_upper.startswith("G3") and "GUARANTOR 2" in desc_upper:
        return f"Row {row_num} field '{field_code}' references 'GUARANTOR 2' in its description '{description}'."
    if code_upper.startswith("G2") and ("GUARANTOR 1" in desc_upper or "GUARANTOR 3" in desc_upper):
        return f"Row {row_num} field '{field_code}' references wrong guarantor number in '{description}'."
    if code_upper.startswith("G1") and ("GUARANTOR 2" in desc_upper or "GUARANTOR 3" in desc_upper):
        return f"Row {row_num} field '{field_code}' references wrong guarantor number in '{description}'."
    return None


class TemplateRegistry:
    """Inspects Excel templates and builds the dynamic 114-field registry."""

    def __init__(self, template_dir: Path, master_filename: str, output_filename: str) -> None:
        self.template_dir = template_dir
        self.master_path = template_dir / master_filename
        self.output_path = template_dir / output_filename

    def load_fields(self) -> TemplateFieldsResponse:
        """Load all fields dynamically from the master workbook; fail loudly if missing or invalid."""
        summary, rows_data = _inspect_workbook_raw(self.master_path)
        if not summary.exists:
            raise TemplateError(
                f"Master Excel template is missing: {self.master_path}",
                details={"expected_path": str(self.master_path)},
            )
        if summary.error:
            raise TemplateError(summary.error, details={"path": str(self.master_path)})

        fields: list[FieldDefinition] = []
        for row in rows_data:
            code = row["field_code"]
            if code is None or code == "":
                raise TemplateError(
                    f"Missing field code at row {row['row_number']} in {self.master_path.name}"
                )
            desc = row["eval_description"] if row["eval_description"] is not None else (row["raw_description"] or "")
            data_type, rules, summary_req = _infer_data_type_and_rules(code)
            fields.append(
                FieldDefinition(
                    row_number=row["row_number"],
                    field_code=code,
                    description=desc,
                    raw_description=row["raw_description"],
                    default_value=row["default_value"],
                    entity_type=_classify_entity_type(code),
                    data_type=data_type,  # type: ignore[arg-type]
                    extraction_strategy=None,
                    validation_rules=rules,
                    summary_required=summary_req,
                )
            )

        codes = [f.field_code for f in fields]
        duplicates = [code for code, count in Counter(codes).items() if count > 1]
        if duplicates:
            raise TemplateError(
                "Duplicate field codes detected in master template",
                details={"duplicate_field_codes": duplicates},
            )

        if len(fields) != EXPECTED_FIELD_COUNT:
            raise TemplateError(
                f"Expected {EXPECTED_FIELD_COUNT} fields in master template, found {len(fields)}",
                details={"found": len(fields), "expected": EXPECTED_FIELD_COUNT},
            )

        return TemplateFieldsResponse(
            template_file=self.master_path.name,
            sheet_name=summary.active_sheet or "",
            total_fields=len(fields),
            expected_fields=EXPECTED_FIELD_COUNT,
            is_valid_count=len(fields) == EXPECTED_FIELD_COUNT,
            fields=fields,
        )

    def validate_templates(self) -> TemplateValidationReport:
        """Inspect both master and output workbooks and return a detailed validation report."""
        master_summary, master_rows = _inspect_workbook_raw(self.master_path)
        output_summary, output_rows = _inspect_workbook_raw(self.output_path)

        issues: list[TemplateInconsistency] = []
        if not master_summary.exists:
            issues.append(
                TemplateInconsistency(
                    severity="error",
                    category="missing_master_template",
                    message=f"Master template '{self.master_path.name}' not found in '{self.template_dir}'.",
                )
            )
        elif master_summary.error:
            issues.append(
                TemplateInconsistency(
                    severity="error",
                    category="unreadable_master_template",
                    message=master_summary.error,
                )
            )

        if not output_summary.exists:
            issues.append(
                TemplateInconsistency(
                    severity="warning",
                    category="missing_output_template",
                    message=f"Reference output workbook '{self.output_path.name}' was not found in '{self.template_dir}'.",
                )
            )
        elif output_summary.error:
            issues.append(
                TemplateInconsistency(
                    severity="error",
                    category="unreadable_output_template",
                    message=output_summary.error,
                )
            )

        row_numbers = [r["row_number"] for r in master_rows]
        row_sequence_intact = row_numbers == list(range(1, len(master_rows) + 1)) and len(master_rows) == EXPECTED_FIELD_COUNT
        if master_rows and not row_sequence_intact:
            issues.append(
                TemplateInconsistency(
                    severity="error",
                    category="row_sequence",
                    message=f"Row sequence mismatch or unexpected count ({len(master_rows)} rows).",
                )
            )

        codes = [r["field_code"] for r in master_rows if r["field_code"] is not None]
        duplicates = [code for code, count in Counter(codes).items() if count > 1]
        for dup in duplicates:
            issues.append(
                TemplateInconsistency(
                    severity="error",
                    category="duplicate_field_code",
                    field_code=dup,
                    message=f"Duplicate field code '{dup}' found in master workbook.",
                )
            )

        without_apostrophe: list[str] = []
        with_spaces_or_punct: list[str] = []
        existing_defaults: dict[str, str] = {}
        missing_descriptions: list[int] = []
        formula_descriptions: list[dict[str, str | int]] = []
        inconsistent_descriptions: list[dict[str, str | int]] = []
        trailing_apostrophe_count = 0

        for r in master_rows:
            rn = r["row_number"]
            code = r["field_code"] or ""
            raw_desc = r["raw_description"]
            eval_desc = r["eval_description"] if r["eval_description"] is not None else (raw_desc or "")
            default_val = r["default_value"]

            if code.endswith("'"):
                trailing_apostrophe_count += 1
            else:
                without_apostrophe.append(code)
                issues.append(
                    TemplateInconsistency(
                        severity="warning",
                        category="missing_trailing_apostrophe",
                        row_number=rn,
                        field_code=code,
                        message=f"Row {rn} field code '{code}' does not end with a trailing apostrophe (preserved as-is).",
                    )
                )

            core_code = code[:-1] if code.endswith("'") else code
            if re.search(r"[\s.]", core_code):
                with_spaces_or_punct.append(code)

            if default_val is not None and default_val != "":
                existing_defaults[code] = default_val

            if not eval_desc.strip():
                missing_descriptions.append(rn)
                issues.append(
                    TemplateInconsistency(
                        severity="warning",
                        category="missing_description",
                        row_number=rn,
                        field_code=code,
                        message=f"Row {rn} field '{code}' has an empty description.",
                    )
                )

            if raw_desc and raw_desc.startswith("="):
                formula_descriptions.append(
                    {
                        "row_number": rn,
                        "field_code": code,
                        "formula": raw_desc,
                        "evaluated": eval_desc,
                    }
                )

            mismatch = _detect_description_mismatch(rn, code, eval_desc)
            if mismatch:
                inconsistent_descriptions.append(
                    {
                        "row_number": rn,
                        "field_code": code,
                        "description": eval_desc,
                        "issue": mismatch,
                    }
                )
                issues.append(
                    TemplateInconsistency(
                        severity="warning",
                        category="inconsistent_description",
                        row_number=rn,
                        field_code=code,
                        message=mismatch,
                    )
                )

            if eval_desc != eval_desc.strip() or "  " in eval_desc:
                issues.append(
                    TemplateInconsistency(
                        severity="info",
                        category="description_whitespace",
                        row_number=rn,
                        field_code=code,
                        message=f"Row {rn} description contains extra leading/trailing or double spaces: '{eval_desc}'.",
                    )
                )

        # Cross-check output workbook against master workbook when present
        if output_summary.exists and not output_summary.error:
            if output_summary.column_count > 2:
                issues.append(
                    TemplateInconsistency(
                        severity="warning",
                        category="output_workbook_columns",
                        message=f"Output workbook has {output_summary.column_count} columns; expected 2 (field code and data).",
                    )
                )
            out_codes = [r["field_code"] for r in output_rows if r["field_code"] is not None]
            if out_codes != codes:
                issues.append(
                    TemplateInconsistency(
                        severity="warning",
                        category="output_workbook_sequence_mismatch",
                        message="Output workbook field codes or order differ from master workbook.",
                    )
                )

        valid = (
            master_summary.exists
            and master_summary.error is None
            and len(master_rows) == EXPECTED_FIELD_COUNT
            and row_sequence_intact
            and len(duplicates) == 0
        )

        return TemplateValidationReport(
            valid=valid,
            master_workbook=master_summary,
            output_workbook=output_summary,
            total_fields=len(master_rows),
            expected_fields=EXPECTED_FIELD_COUNT,
            row_sequence_intact=row_sequence_intact,
            trailing_apostrophe_count=trailing_apostrophe_count,
            fields_without_trailing_apostrophe=without_apostrophe,
            fields_with_spaces_or_punctuation=with_spaces_or_punct,
            existing_defaults=existing_defaults,
            duplicate_field_codes=duplicates,
            missing_descriptions=missing_descriptions,
            formula_descriptions=formula_descriptions,
            inconsistent_descriptions=inconsistent_descriptions,
            issues=issues,
        )

