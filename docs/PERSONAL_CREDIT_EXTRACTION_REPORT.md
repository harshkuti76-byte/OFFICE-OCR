# Personal CIBIL & CRIF OCR Field Extraction Fix Report

## 1. Objective & Scope
Corrected extraction, formatting, and strict document isolation for:
- **`PCIBILDATE'`** (Row 52) — Upper-left `Report Date & Time` from the verified personal CIBIL report only, time/seconds/AM-PM/timezone stripped, formatted `DD-MM-YYYY`.
- **`PCRIFDATE'`** (Row 55) — Upper-right `Date of Issue:` from the verified personal CRIF report only, formatted `DD-MM-YYYY`.
- **`PCIBIL'`** (Row 51) — Prominent large-font numeric CIBIL score (`300–900`) from the verified personal CIBIL report score section using bounding-box height and layout rules, preserving explicit special statuses (`NH`, `-1`, etc.) for review without numeric invention.
- **Strict document isolation:** `PCIBILDATE'` and `PCRIFDATE'` never copy from or overwrite each other (`null` / `MISSING` if their own source report is absent), and personal credit fields remain strictly isolated from firm credit fields (`FCCIBIL'`, `FCDATE'`, `FCRIF'`, `FCRIFDATE'`).

## 2. Files Modified
- **Python (`OCR-Service`):**
  - `OCR-Service/app/extractors/regex_patterns.py` — Added `normalize_date_dd_mm_yyyy` helper (strips time, `(HH:MM:SS)`, AM/PM, IST/UTC/offset -> `DD-MM-YYYY`).
  - `OCR-Service/app/extractors/cibil_layout.py` — Page-relative consumer CIBIL header/gauge extraction using `DD-MM-YYYY` date normalization and large-height gauge ranking (`300–900` / special codes).
  - `OCR-Service/app/extractors/personal_cibil_extractor.py` — Uses `cibil_layout`, preserves special score statuses (`REVIEW_REQUIRED`), full-text `PAN_RE` fallback (`if not pan_val`), `_extract_consumer_name` fallback for noisy/uncoloned OCR lines.
  - `OCR-Service/app/extractors/personal_crif_extractor.py` — Prioritizes upper-right `Date of Issue:` token lookup + `DD-MM-YYYY` normalization, glued `DOB/Age:` name splitting, inquiry-only `PROP_DOB`, and `PERFORM CONSUMER 2.2300-900 <score>` block extraction.
  - `OCR-Service/app/classification/classification_rules.py` & `document_classifier.py` — Negative patterns on `PAN_CARD` / `AADHAAR_CARD` for bureau headers, mutual exclusion between personal/commercial bureau types and bureau vs KYC co-tagging.
  - `OCR-Service/app/classification/filename_normalizer.py` — Combined person + firm filenames (`CIBIL <PERSON> <FIRM>.pdf`) defer to internal document headings (`report_scope_hint = None`).
  - `OCR-Service/app/api/internal_routes.py` — Targeted Page 1 PaddleOCR crop `[0.04..0.62]` on scanned personal CIBIL, CRIF skip/score crop optimization, `async def` status/result/health routes, and `scale=1.6` rendering on pages 3+ of multi-page bureaus.
  - `config/document_templates/personal_cibil.json` & `personal_crif.json` — Updated `DD-MM-YYYY` & strict isolation rules.
- **Java (`Backend`):**
  - `Backend/src/main/java/com/officeocr/extraction/FieldNormalizationService.java` — Strips time, `(HH:MM:SS)`, AM/PM, timezone in `parseUnambiguousDate`.
  - `Backend/src/main/java/com/officeocr/validation/FieldValidationService.java` — Formats `PCIBILDATE'` & `PCRIFDATE'` strictly as `dd-MM-yyyy`; validates `PCIBIL'`/`PCRIF'` in `300–900`; returns `REVIEW_REQUIRED` for special personal CIBIL statuses (`NH`, `NA`, `-1`, `000-1`, etc.).
  - `Backend/src/main/java/com/officeocr/extraction/FieldMappingService.java` — Replaced shared cross-report date copying with strict `applyIsolatedPersonalCreditDates`; added bureau-vs-KYC field isolation guards.
  - `Backend/src/main/java/com/officeocr/conflict/ConflictResolutionService.java` & `CandidateMergeService.java` — Removed cross-copying between `PCIBILDATE'` and `PCRIFDATE'`; surfaced `REVIEW_REQUIRED` score candidates as `AMBIGUOUS` / `CONFIRMATION_REQUIRED`.
  - `Backend/src/main/java/com/officeocr/extraction/ProprietorIdentityService.java` — Concatenated & reordered token matching (`namesMatch`) with full shorter-name coverage (rejects spouse/surname-only) and 1-char OCR PAN tolerance when full name matches.
  - `Backend/src/main/java/com/officeocr/client/OcrServiceClient.java`, `ProcessingJobService.java`, & `application.yml` — Uses configured `requestTimeoutMs` (`180000ms`) instead of hardcoded `30s`.
- **Frontend (`Frontend`):**
  - `Frontend/src/hooks/useProcessingSession.ts` — Polls every `1500ms` up to `600` iterations (`900s`) with transient network-error tolerance so multi-document local CPU batches do not prematurely time out in the UI.
- **Tests:**
  - `OCR-Service/tests/test_personal_credit_fields.py`, `OCR-Service/tests/test_final_extraction_rules.py`
  - `Backend/src/test/java/com/officeocr/ProprietorCreditMatchingTests.java`, `Backend/src/test/java/com/officeocr/DocumentAccuracyTests.java`

## 3. Automated Test & Build Results
- **Python (`OCR-Service`):** `.venv\Scripts\python.exe -m pytest tests -v` -> **41 passed, 0 failed** (`8.14s`).
- **Java (`Backend`):** `mvn.cmd clean test package -DskipTests=false` -> **21 tests run, 0 failures, 0 errors, 1 skipped** (all `ProprietorCreditMatchingTests`, `DocumentAccuracyTests`, `Phase4MappingTests` passed; repackaged JAR built cleanly).
- **Frontend (`Frontend`):** `npm.CMD run typecheck` -> **RC 0**; `npm.CMD run build` (`vite build`) -> **RC 0**.
- **Document Field Model (`ML`):** `ML/models/document_field_model.json` (`doc_fields_nb_v2`) -> strict 36-client holdout (`24 train / 5 val / 7 test`): Val `0.8929` overall / `1.0` semantic field accuracy; Unseen test `0.8929` overall / `1.0` semantic field accuracy.

## 4. Synthetic Isolation Scenario Verification (Live Python `:8011` + Java `:8091`)
- **Same Date + Spouse Rejection (`5.82s`):** `PCIBIL' = 768`, `PCIBILDATE' = 14-02-2026`, `PCRIF' = 734`, `PCRIFDATE' = 14-02-2026`, `CRIF GEETABEN PATEL.txt` rejected.
- **Only Personal CIBIL Uploaded (`1.07s`):** `PCIBIL' = 768`, `PCIBILDATE' = 14-02-2026`, `PCRIF' = null (MISSING)`, `PCRIFDATE' = null (MISSING)`.
- **Only Personal CRIF Uploaded (`1.07s`):** `PCRIF' = 734`, `PCRIFDATE' = 14-02-2026`, `PCIBIL' = null (MISSING)`, `PCIBILDATE' = null (MISSING)`.

## 5. Actual Authorized Document Extraction Results (Live Python `:8011` + Java `:8091`, 7 Real PDFs, `463.44s`)
Uploaded: `PAN AADHAR ASHOKBHAI...`, `GST CERTIFICATE...`, `CIBIL ASHOKBHAI KABABHAI SANKHAT  NANDIKA COLD STORAGE.pdf`, `CRIF SANKHAT ASHOKBHAI KABABHAI.pdf`, `CIBIL NANDIKA COLD  STOREGE.pdf`, `CRIF  NANDIKA COLD STORAGE.pdf`, and `CRIF USHABEN SANKHAT.pdf`.

| Field | Extracted Value | Status | Source Filename | Page | Matched Label | Method | OCR Confidence | Bounding Box |
|---|---|---|---|---:|---|---|---:|---|
| `PCIBIL'` | **`751`** | `EXTRACTED` | `CIBIL ASHOKBHAI KABABHAI SANKHAT  NANDIKA COLD STORAGE.pdf` | 1 | `CIBIL Score` | `POSITION_BASED` | `0.88` (gauge token `0.999996`) | `[956.0, 1400.0, 1104.0, 1469.0]` |
| `PCIBILDATE'` | **`10-02-2026`** | `EXTRACTED` | `CIBIL ASHOKBHAI KABABHAI SANKHAT  NANDIKA COLD STORAGE.pdf` | 1 | `Report Date & Time` | `POSITION_BASED` | `0.929` | `[127.41, 96.68, 657.99, 114.13]` |
| `PCRIF'` | **`721`** | `EXTRACTED` | `CRIF SANKHAT ASHOKBHAI KABABHAI.pdf` | 1 | `CRIF Score` | `TABLE_CELL` | `N/A` (digital PDF) | `N/A` |
| `PCRIFDATE'` | **`24-02-2026`** | `EXTRACTED` | `CRIF SANKHAT ASHOKBHAI KABABHAI.pdf` | 1 | `Date of Issue:` | `EXACT_LABEL` | `N/A` (digital PDF) | `N/A` |

Firm credit & KYC isolation checks in the same session:
- `FCCIBIL' = CMR-6` (`CIBIL NANDIKA COLD  STOREGE.pdf`, page 1, conf `0.704`)
- `FCDATE' = 10/02/2026` (`CIBIL NANDIKA COLD  STOREGE.pdf`, page 2, `Report Order Date`, conf `0.675`)
- `FCRIF' = 716` (`CRIF  NANDIKA COLD STORAGE.pdf`, page 1, `CRIF HM Score`, conf `0.596`)
- `FCRIFDATE' = 10/02/2026` (`CRIF  NANDIKA COLD STORAGE.pdf`, page 1, `Issue Date`, conf `0.596`)
- `PROPPAN' = EK******6Q`, `PROPDOB' = 31/08/1961`, `PROPAGE' = 65`
- `CRIF USHABEN SANKHAT.pdf` rejected cleanly (`Report DOB does not match proprietor DOB`).

