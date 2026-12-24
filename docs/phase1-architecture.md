# Office-OCR Phase 1 Architecture

## Overview

Phase 1 delivers the offline foundation of **Office-OCR**:

1. **Dynamic Excel Field Registry (`backend/app/field_mapping/registry.py`)**:
   - Inspects `templates/DATA- BLANK SHEET WITH FULL FORM.xlsx` (and `templates/OCR_Code_and_Data.xlsx` when supplied) in read-only mode via OpenPyXL.
   - Preserves all 114 original field codes, exact row order (`1..114`), trailing apostrophes, punctuation/spaces, descriptions, and existing default values.
   - Reports source inconsistencies without modifying the original workbooks.

2. **Isolated Processing Sessions (`backend/app/sessions/manager.py`)**:
   - Creates UUIDv4 session IDs paired with per-session high-entropy access tokens (`X-Session-Token`).
   - Persists only non-sensitive metadata in SQLite (`temporary_storage/office_ocr.db`) and isolates uploaded files inside `temporary_storage/<session_id>/documents/`.

3. **Secure Multi-Document Ingestion (`backend/app/ingestion/`)**:
   - Validates extensions, configurable file size (`MAX_FILE_SIZE_MB`), and magic-byte signatures for PDF, JPG, JPEG, PNG, TIFF, BMP, TXT, DOCX, XLS, and XLSX.
   - Detects intra-session duplicates via SHA-256 without cross-session leakage.
   - Never executes macros or scripts inside uploaded files.

4. **Phase 2 Modular Interfaces**:
   - Minimal protocol stubs under `parsers/`, `preprocessing/`, `ocr/`, `classification/`, `extraction/`, `entity_resolution/`, `validation/`, `conflicts/`, `summaries/`, `local_ai/`, and `excel_export/`.

