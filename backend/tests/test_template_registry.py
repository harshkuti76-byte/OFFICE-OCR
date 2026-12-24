"""Automated tests for health check, Excel template inspection, and 114-field registry."""

from __future__ import annotations

from pathlib import Path

from fastapi.testclient import TestClient
from openpyxl import Workbook

from backend.app.config import Settings
from backend.app.main import create_app


def test_health_endpoint(client: TestClient) -> None:
    res = client.get("/api/health")
    assert res.status_code == 200
    body = res.json()
    assert body["status"] == "ok"
    assert body["offline_only"] is True
    assert body["ocr_enabled"] is False
    assert body["local_ai_enabled"] is False
    assert body["template_loaded"] is True
    assert body["template_field_count"] == 114


def test_excel_template_114_fields_order_and_defaults(client: TestClient) -> None:
    res = client.get("/api/template/fields")
    assert res.status_code == 200
    data = res.json()

    assert data["total_fields"] == 114
    assert data["expected_fields"] == 114
    assert data["is_valid_count"] is True

    fields = data["fields"]
    assert len(fields) == 114
    assert [f["row_number"] for f in fields] == list(range(1, 115))

    # Verify exact preservation of apostrophes, spaces, punctuation, and spelling.
    by_row = {f["row_number"]: f for f in fields}
    assert by_row[1]["field_code"] == "BRNAME'"
    assert by_row[1]["default_value"] == "MAHUVA"
    assert by_row[2]["default_value"] == "BHAVNAGAR"
    assert by_row[3]["default_value"] == "RAJKOT"
    assert by_row[4]["default_value"] == "MOHIT ANAND"
    assert by_row[5]["default_value"] == "R.R. JHA"

    assert by_row[6]["field_code"] == "DUE DATE REVIEW'"
    assert by_row[6]["default_value"] is None
    assert by_row[28]["field_code"] == "C.C.EXIS'"
    assert by_row[59]["field_code"] == "YEILD"
    assert by_row[114]["field_code"] == "ASSOCCRIFBRIEF'"
    assert by_row[114]["description"] == "ASSOCIATES CRIFBRIEF'"


def test_template_validation_report_flags_inconsistencies(client: TestClient) -> None:
    res = client.get("/api/template/validation")
    assert res.status_code == 200
    report = res.json()

    assert report["valid"] is True
    assert report["total_fields"] == 114
    assert report["row_sequence_intact"] is True
    assert report["trailing_apostrophe_count"] == 113
    assert report["fields_without_trailing_apostrophe"] == ["YEILD"]
    assert "DUE DATE REVIEW'" in report["fields_with_spaces_or_punctuation"]
    assert "C.C.EXIS'" in report["fields_with_spaces_or_punctuation"]
    assert report["duplicate_field_codes"] == []
    assert len(report["formula_descriptions"]) == 15
    assert any(item["field_code"] == "G3DOB'" for item in report["inconsistent_descriptions"])


def test_missing_template_handling(tmp_path: Path) -> None:
    empty_tpl = tmp_path / "empty_templates"
    empty_tpl.mkdir()
    settings = Settings(
        STORAGE_DIR=str(tmp_path / "storage"),
        TEMPLATE_DIR=str(empty_tpl),
        EXPORT_DIR=str(tmp_path / "exports"),
    )
    app = create_app(settings)
    with TestClient(app) as tc:
        fields_res = tc.get("/api/template/fields")
        assert fields_res.status_code == 500
        assert fields_res.json()["error"]["code"] == "TEMPLATE_ERROR"

        val_res = tc.get("/api/template/validation")
        assert val_res.status_code == 200
        assert val_res.json()["valid"] is False
        assert val_res.json()["master_workbook"]["exists"] is False


def test_duplicate_field_detection(tmp_path: Path) -> None:
    tpl_dir = tmp_path / "dup_templates"
    tpl_dir.mkdir()
    wb = Workbook()
    ws = wb.active
    for i in range(1, 115):
        code = "DUP_CODE'" if i in (1, 2) else f"F{i}'"
        ws.cell(i, 1, code)
        ws.cell(i, 2, f"Description {i}")
    wb.save(tpl_dir / "DATA- BLANK SHEET WITH FULL FORM.xlsx")

    settings = Settings(
        STORAGE_DIR=str(tmp_path / "storage"),
        TEMPLATE_DIR=str(tpl_dir),
        EXPORT_DIR=str(tmp_path / "exports"),
    )
    app = create_app(settings)
    with TestClient(app) as tc:
        fields_res = tc.get("/api/template/fields")
        assert fields_res.status_code == 500
        assert "DUP_CODE'" in fields_res.json()["error"]["details"]["duplicate_field_codes"]

        val_res = tc.get("/api/template/validation")
        assert val_res.status_code == 200
        assert val_res.json()["valid"] is False
        assert val_res.json()["duplicate_field_codes"] == ["DUP_CODE'"]

