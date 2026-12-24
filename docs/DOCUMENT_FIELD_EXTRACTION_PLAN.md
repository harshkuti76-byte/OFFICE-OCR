# Office-OCR — Document-Specific Field Extraction Accuracy Plan

## 1. Root Causes Identified
1. **Scanned OCR Table / Multi-Line Fragmentation:** Colon-only regex matching failed when Tesseract/PaddleOCR emitted table cells without colons (`Period of Validity` → `From` on next line, `Date of Incorporation / Registration`, `Official Address of Enterprise` columns, `NATIONAL INDUSTRY CLASSIFICATION CODE(S)` table, `Report Order Date`, `Issue Date`).
2. **Missing Position & Bounding-Box Awareness:** Commercial CIBIL (`Report Order Date` upper block) and Commercial CRIF (`Issue Date` upper-right block, `CRIF HM Score`) lacked resolution-independent positional region filtering (`UPPER`, `UPPER_RIGHT`) using OCR token bounding boxes (`OcrTokenBox`).
3. **Date Role Confusion & Formatting:** `FGSTDATE'` risked picking certificate issue date instead of `Period of Validity -> From`; `FUDYAMDATE'` used `Date of Udyam Registration` instead of `Date of Incorporation / Registration`; normalized dates used `YYYY-MM-DD` rather than `DD/MM/YYYY`.
4. **Structured Address Formatting:** `FRADD'`, `FFADD'`, and `PROPADD'` lacked a common parser/formatter emitting `CITY, PREMISES NUMBER, BUILDING NAME, ROAD, AREA, TALUKA, DISTRICT, STATE - PINCODE` with uppercase English, preserved Gujarati/Hindi text, duplicate city/district removal, and 6-digit PIN validation.
5. **Proprietor Identity Resolution & Semantic Rules:**
   - `PROPFANAME'` previously stored father's name; updated per specification to **Proprietor Name** (primary: PAN Card holder name, fallback: Aadhaar cardholder name).
   - `PROPQUALIFICATION'` requires fixed default **`12th`** (`USER_CONFIGURED_DEFAULT`, no OCR, employee review confirmation).
   - `PCIBIL'` / `PCRIF'` lacked proprietor identity verification (PAN + normalized name + DOB) before mapping personal credit scores.
   - `PCIBILDATE'` / `PCRIFDATE'` lacked the 4-case shared output date rule (both equal, single derived `DERIVED_FROM_OTHER_REPORT`, different dates conflict preserving originals internally, both missing).

## 2. Workstream Ownership
- **Workstream 1 (GST & Udyam):** `OCR-Service/app/extractors/gst_extractor.py`, `udyam_extractor.py`.
- **Workstream 2 (PAN & Aadhaar):** `OCR-Service/app/extractors/pan_extractor.py`, `aadhaar_extractor.py`.
- **Workstream 3 (Commercial Credit):** `OCR-Service/app/extractors/commercial_cibil_extractor.py`, `commercial_crif_extractor.py`.
- **Workstream 4 (Personal Credit & Classification/OCR):** `OCR-Service/app/ocr/engine.py`, `classification/*`, `extraction/*`, `personal_cibil_extractor.py`, `personal_crif_extractor.py`, `api/internal_routes.py`, `schemas/*`.
- **Workstream 5 (Java Authority):** `Backend/src/main/resources/fields_56.json`, `AddressNormalizationService.java`, `ProprietorIdentityService.java`, `FieldNormalizationService.java`, `FieldValidationService.java`, `FieldMappingService.java`, `CandidateMergeService.java`, `ConflictResolutionService.java`, `ProcessingSession.java`, `SourceEvidence.java`, `SessionController.java`.
- **Workstream 6 (ML Config, Frontend & QA):** `ML/field_extraction/label_schema.json`, `ML/registry/dataset_config.json`, `frontend/src/*`, `OCR-Service/tests/test_document_accuracy.py`, `Backend/src/test/java/com/officeocr/DocumentAccuracyTests.java`, `docs/DOCUMENT_FIELD_EXTRACTION_REPORT.md`.

## 3. Acceptance Criteria
- Exact 56-field order, trailing apostrophes, and 23 blank disabled fields preserved.
- `FRADD'`, `FFADD'`, `PROPADD'` follow city-first structured formatting without cross-contamination or duplicate city/district names.
- `FACTIVITY'` extracts detailed NIC descriptions from `NATIONAL INDUSTRY CLASSIFICATION CODE(S)`.
- `FGSTDATE'` = `Period of Validity -> From`; `FUDYAMDATE'` = `Date of Incorporation / Registration`; `FCDATE'` = `Report Order Date`; `FCRIFDATE'` = upper-right `Issue Date`.
- `PROPFANAME'` documented and mapped to proprietor's own name; `PROPQUALIFICATION'` defaults to `12th` (`USER_CONFIGURED_DEFAULT`) with employee confirmation.
- `PCIBILDATE'` and `PCRIFDATE'` implement all 4 shared-date cases while preserving original personal report dates internally.
- Real OCR, bounding boxes, Verhoeff Aadhaar validation, proprietor identity separation, frontend confirmation/evidence preview, and `docs/DOCUMENT_FIELD_EXTRACTION_REPORT.md` completed cleanly.

