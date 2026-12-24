# Office-OCR — Filename-Aware Model Training & Field Extraction Fix Report

Generated: 2026-12-16 (Asia/Kolkata)

## 1. Confirmed Root Causes

1. **`PROPFANAME'` Semantic Inversion:** Row 42 (`PROPFANAME'`) in `Backend/src/main/resources/fields_56.json` and `FieldMappingService.java` had previously been mapped to duplicate the proprietor's own name (`PROP_NAME`), while `PROP_FATHER_NAME` was skipped.
2. **PAN Older & Scanned Format Failures (`PROPDOB'`, `PROPNAME'`, `PROPFANAME'`, `PROPPAN'`):** Full-page Tesseract at high scale struggled on older laminated/scanned PAN cards (e.g., reading `31/08/1961` as invalid text and missing `EK******6Q`). In addition, `pan_extractor.py` previously stopped scanning for unlabeled names when `Permanent Account Number` appeared above the name block.
3. **`FCDATE'` Month Abbreviation Parsing (`10-FEB-2026`):** Commercial CIBIL placed `REPORT ORDER DATE:` on one header line with `10-FEB-2026` two lines below in a two-column layout, and Java's `DateTimeFormatter` lacked case-insensitive `dd-MMM-uuuu` (`Locale.ENGLISH`), causing valid uppercase month dates to fail parsing.
4. **`FCRIF'` Degraded Bureau Score Reading (`716`):** Tesseract misread `716` inside `CRIF__NANDIKA_COLD_STORAGE.pdf` Page 1; targeted OpenCV middle-band crop `[0.22..0.58]` + resized PaddleOCR recovers `CRIF HM Score` (`716`) cleanly.
5. **`FACTIVITY'` NIC 5-Digit Reconstruction:** `udyam_extractor.py` required an exact section heading before scanning HTML tables or NIC rows, missing structured `NIC 5 Digit` table cells without the literal heading banner.
6. **Personal Bureau Leakage Across Entities:** `FieldMappingService.java` blocked `PCIBIL*` and `PCRIF*` candidates on mismatched `PERSONAL_*` reports, but did not block other proprietor candidates (`PROPNAME'`, `PROPDOB'`) if emitted from a mismatched spouse/guarantor report.
7. **OCR Trigger Performance & Proposal Misclassification:**
   - Checking substring `"nic"` matched words such as `"electronic"`/`"organisation"` on Udyam pages, triggering unnecessary full-page PaddleOCR retries (~171s).
   - Checking KYC words inside bureau/registration ID tables triggered slow PaddleOCR retries on `CIBIL_USHABEN` (~123s) and `CRIF_USHABEN` (~123s) even when bureau hit was `NA` (`Enquired entity doesn't exist in bureau`).
   - `REVIEW_-Proposal_Nandika_Cold_Storage_-15.01.2025.docx` discussed CRIF scores in narrative paragraphs and was initially misclassified as `COMMERCIAL_CRIF` instead of `SUPPORTING_DOCUMENT`.
   - `COMBINED_PAN_AADHAAR` filename hints flagged individual `PAN_CARD`/`AADHAAR_CARD` pages as false filename mismatches.

---

## 2. Corrected Field & Identity Architecture

- **`PROPFANAME'` (Row 42):** Restored to **Proprietor's Father's Name** (`PROP_FATHER_NAME`). Extracted from PAN card line 2 (older unlabeled PAN layout) or `Father's Name` label (newer layout). `FieldMappingService.prioritizePanOnPropFatherName(...)` guarantees `PROPFANAME'` is never copied from `PROPNAME'`.
- **`PROPNAME'` (Row 41):** Proprietor's own cardholder name from PAN Card (`ASHOXBHAIKABABHAISANKHAT` / `RAMESH SHANKAR DESHMUKH`) matched against firm ownership documents.
- **`PROPDOB'` (Row 45) & `PROPAGE'` (Row 46):**
  - `PROPDOB'` prioritizes validated `PAN_CARD` full dates (`dd/MM/uuuu`), rejecting future dates via `LocalDate.now(ZoneId.of("Asia/Kolkata"))`.
  - `PROPAGE'` computes completed years via `Period.between(dob, refDate)` using `ZoneId.of("Asia/Kolkata")`, stores `(years, months, days)` on `ProcessingSession` (`ageMonths`, `ageDays`), recalculates when an employee edits `PROPDOB'` via `ConflictResolutionService`, and stays blank if `PROPDOB'` is missing, invalid, or conflicting.
- **`FCDATE'` (Row 22):** Supports `dd-MMM-uuuu` (`10-FEB-2026` → `10/02/2026`), `d-MMM-uuuu`, `dd/MMM/uuuu`, `d/MMM/uuuu` case-insensitively in `FieldNormalizationService` and multi-line CIBIL lookahead.
- **`FCRIF'` (Row 24):** Extracts `CRIF HM Score` (`716`) using targeted `[0.22..0.58]` OpenCV band crop + resized `max_width=700` PaddleOCR when page 1 lacks a valid 3-digit score; ignores `NA` / `Enquired entity doesn't exist in bureau`.
- **`FACTIVITY'` (Row 12):** Prefers NIC 5-digit description from `NATIONAL INDUSTRY CLASSIFICATION CODE(S)` and structured HTML NIC tables while preserving 5-digit NIC code evidence (`52101`, `27104`).
- **Identity Verification:** Added `FirmIdentityService` and updated `ProprietorIdentityService` (`fatherName`, `verifiedAgainstFirm`). Mismatched personal CIBIL/CRIF reports reject ALL candidates from that document cleanly without corrupting proprietor fields.
- **56-Field Output Contract:** All 56 field codes, ordering, and trailing apostrophes remain intact; 23 disabled fields stay blank (`DISABLED`) and 6 summary fields stay deferred (`DEFERRED_SUMMARY`); `PROPQUALIFICATION'` preserves `12th` (`USER_CONFIGURED_DEFAULT`, `CONFIRMATION_REQUIRED`).

---

## 3. Modified & Created Files

### Python OCR & ML (`OCR-Service/` and `ML/`)
- `OCR-Service/app/classification/filename_normalizer.py` (created) — normalizes separators, case, duplicate suffixes `(1)`, spelling typos (`CIRF`→`CRIF`, `ADHAR`/`AADHAR`→`AADHAAR`, `UDHYAM`→`UDYAM`, `CIBL`→`CIBIL`), and extracts candidate English/Gujarati entity names.
- `OCR-Service/app/classification/model_classifier.py` (created) — `FilenameContentNaiveBayes` multi-class classifier over structural/keyword/filename features (no client PII memorized).
- `OCR-Service/app/classification/document_types.py` — added `AADHAAR_FRONT`, `AADHAAR_BACK`.
- `OCR-Service/app/classification/classification_rules.py` — noisy OCR variants for PAN/Aadhaar.
- `OCR-Service/app/classification/document_classifier.py` — integrates `normalize_filename`, `FilenameContentNaiveBayes` fallback, `.docx` `review`/`proposal` routing to `SUPPORTING_DOCUMENT`, Aadhaar front/back tagging, and expanded `COMBINED_PAN_AADHAAR` compatibility check.
- `OCR-Service/app/preprocessing/__init__.py`, `OCR-Service/app/preprocessing/image_ops.py` (created) — OpenCV grayscale/CLAHE contrast enhancement, EXIF transpose resize, and normalized band cropping (`crop_normalized_band`).
- `OCR-Service/app/ocr/engine.py` — added `recognize_crop_paddle`.
- `OCR-Service/app/api/internal_routes.py` — wired surgical targeted PaddleOCR retries (`max_width=700`) for degraded KYC/PAN pages, missing-score Commercial CRIF `[0.22..0.58]`, and missing-NIC Udyam `[0.45..0.92]` while excluding bureau ID tables and missing-bureau CRIF docs; propagates `filename_mismatch` warnings.
- `OCR-Service/app/extraction/regex_patterns.py` — added `dd-MMM-yyyy` date matching.
- `OCR-Service/app/extractors/extractor_registry.py`, `pan_extractor.py`, `aadhaar_extractor.py`, `commercial_cibil_extractor.py`, `commercial_crif_extractor.py`, `personal_crif_extractor.py`, `udyam_extractor.py` — layout/label/table extraction precision updates.
- `OCR-Service/tests/test_filename_and_precision.py` (created), `OCR-Service/tests/test_document_accuracy.py` (updated).
- `ML/field_extraction/label_schema.json`, `ML/classification/train_filename_classifier.py`, `ML/models/filename_doc_classifier.json`, `ML/registry/classifier_eval_report.json`.

### Java Backend (`Backend/`)
- `Backend/src/main/resources/fields_56.json` — Row 42 (`PROPFANAME'`) set to `PROPRIETOR FATHER NAME` / `PROP_FATHER_NAME`.
- `Backend/src/main/java/com/officeocr/extraction/FirmIdentityService.java` (created).
- `Backend/src/main/java/com/officeocr/extraction/ProprietorIdentityService.java` — added `fatherName`, `verifiedAgainstFirm`, firm cross-verification.
- `Backend/src/main/java/com/officeocr/extraction/FieldNormalizationService.java` — case-insensitive `dd-MMM-uuuu` / `d-MMM-uuuu` date parsing.
- `Backend/src/main/java/com/officeocr/validation/FieldValidationService.java` — `ZoneId.of("Asia/Kolkata")` default, future DOB rejection, `DetailedAge(years, months, days)`.
- `Backend/src/main/java/com/officeocr/entity/ProcessingSession.java` — stores `ageMonths`, `ageDays`, `firmNameResolved`, `proprietorFatherNameResolved`.
- `Backend/src/main/java/com/officeocr/extraction/FieldMappingService.java` — maps `PROP_FATHER_NAME` → `PROPFANAME'`, blocks mismatched personal bureau leakage across all fields, computes `PROPAGE'` via IST `Period`.
- `Backend/src/main/java/com/officeocr/conflict/ConflictResolutionService.java` — recalculates `PROPAGE'` + `ageMonths`/`ageDays` in `Asia/Kolkata` on DOB update.
- `Backend/src/test/java/com/officeocr/DocumentAccuracyTests.java` — updated `PROPFANAME'`, non-proprietor leakage, `10-FEB-2026`, future DOB, and IST boundary/leap-year age tests.

### Frontend (`frontend/`)
- `frontend/src/hooks/useProcessingSession.ts` — increased polling iterations (`360` → `600`) to accommodate targeted PaddleOCR batches.

---

## 4. Model Training & Held-Out Unseen Evaluation

- **Model (`ML/models/filename_doc_classifier.json`):** Pure-Python `FilenameContentMultinomialNaiveBayes` using normalized filename tokens + structural/content features across 14 document labels (`ML/field_extraction/label_schema.json`: 14 classification classes + 19 semantic extraction labels keeping `PROPRIETOR_NAME` and `PROPRIETOR_FATHER_NAME` strictly distinct). Zero external AI APIs; zero client PII stored in weights.
- **Strict Client-Holdout Split (`ML/registry/classifier_eval_report.json`):**
  - Training: **15 synthetic clients** (218 samples).
  - Validation: **4 synthetic clients** (58 samples) → **1.0000 accuracy** (58/58) vs rule-only baseline **0.9310**.
  - Unseen Held-Out Test: **5 completely unseen synthetic clients** (72 samples) → **1.0000 accuracy** (72/72) vs rule-only baseline **0.9306**.

---

## 5. Verification Results (Actual Commands & Live Runs)

| Suite | Command / Target | Result | Timing / Memory |
|---|---|---|---|
| Python Unit & Precision Tests | `.venv\Scripts\python.exe -m pytest tests -v` (in `OCR-Service`) | **PASSED (22/22, RC=0)** | 14.34s |
| Java Spring Boot Tests | `mvn.cmd clean test` (in `Backend`) | **PASSED (13/13, RC=0)** | 32.66s |
| Java JAR Package | `mvn.cmd package -DskipTests` (in `Backend`) | **PASSED (RC=0)** | 8.19s |
| Frontend Typecheck & Build | `npm run typecheck && npm run build` (in `frontend`) | **PASSED (RC=0)** | 11.17s |
| Live E2E Suite A (Synthetic + Disguised Filename + 56x2 Export) | Live Python `:8011` + Java JAR `:8091` (`e2e_verify.py`) | **PASSED (RC=0, 16 extracted + 1 calculated, `READY_FOR_EXPORT`, 56x2 `.xlsx` verified)** | 32.38s |
| Live E2E Suite B (Real 8-Doc / 31-Page Nandika Batch) | Live Python `:8011` + Java JAR `:8091` (`e2e_verify.py`) | **PASSED (`8/8` docs `OCR_COMPLETED`, `failed_documents=0`, `REVIEW_REQUIRED`)** | 232.98s (~3.9m); Active Python WS ~305 MB (`3,12,060 K`), Java Peak RSS `218.9 MB` |
| Browser Automation | `chrome_devtools` against `:5173` | **BLOCKED** (`DevToolsActivePort` `ENOENT` in environment — not faked) | — |

### Live Suite B Field Summary (PII Masked)

- `FNAME'`: `CONFLICT_PENDING` (6 candidates including `NANDIKA COLD STORAGE`, `M/s Nandika Cold Storage`)
- `FMOBNO'`: `EXTRACTED` — `9429540032`
- `FEMAILID'`: `CONFLICT_PENDING` (`nandikacoldstorage@gmail.com` vs OCR variants)
- `FRADD'`: `CONFLICT_PENDING` (GST vs Udyam address candidates)
- `FACTIVITY'`: `EXTRACTED` — `Warehousing of refrigerated (cold storage) [Services ]`
- `FGST'`: `CONFLICT_PENDING` (3 GSTIN OCR variations across GST pages)
- `FPAN'`: `EXTRACTED` — `EK******6Q`
- `FUDYAM'`: `EXTRACTED` — `UDYAM-GD-05-0024729` (from Commercial CIBIL)
- `FUDYAMDATE'`: `EXTRACTED` — `07/08/2022` (Incorporation Date)
- `FCCIBIL'`: `EXTRACTED` — `CMR-6`
- `FCDATE'`: `EXTRACTED` — `10/02/2026`
- `FCRIF'`: `EXTRACTED` — `716` (from cropped Commercial CRIF `CRIF HM Score`)
- `PROPNAME'`: `CONFLICT_PENDING` (`ASHOXBHAIKABABHAISANKHAT` from degraded PAN scan vs `ASHOKBHA! KABABHA! SANKHAT ...` from CRIF — queued for employee review rather than silently guessing)
- `PROPFANAME'`: `EXTRACTED` — `KAGABHAIJELIABHAUSAN` (Father's Name from PAN line 2, separate from `PROPNAME'`)
- `PROPPAN'`: `EXTRACTED` — `EK******6Q`
- `PROPDOB'`: `EXTRACTED` — `31/08/1961`
- `PROPAGE'`: `CALCULATED` — `65` (`Asia/Kolkata` `Period` as of 2026-12-16)
- `PROPADHAR'`: `EXTRACTED` — `XXXX XXXX 9121`
- `PROPQUALIFICATION'`: `EXTRACTED` — `12th` (`USER_CONFIGURED_DEFAULT`, `CONFIRMATION_REQUIRED`)
- `PCIBIL'` / `PCIBILDATE'` / `PCRIF'` / `PCRIFDATE'`: `MISSING` (Spouse `USHABEN` Personal CIBIL & Personal CRIF accurately **REJECTED** due to PAN/DOB mismatch)
- All **23 disabled fields** (`BRNAME'`..`DUE DATE REVIEW'`, `LIGHTBILL'`, `GPCB'`, `FSSAI'`, `C.C.EXIS'`..`ROI'`, `PROPEXPERIENCE'`): `DISABLED` (blank)
- All **6 deferred summary fields** (`FCBRIEF'`, `FCRIFBRIEF'`, `FBACKGROUND'`, `PROPBACKGROUND'`, `PCIBILBRIEF'`, `PCRIFBRIEF'`): `DEFERRED_SUMMARY` (blank)

---

## 6. Known Limitations & Local Startup Instructions

- **Degraded Scan Noise on Older PAN/Udyam Scans:** Low-resolution photocopy noise on `PAN_AADHAR` and `GST`/`UDYAM` creates minor character confusions (`ASHOXBHAI...`, `24EKHPS4506Q1ZJ` vs `Z5`), which are surfaced cleanly under `CONFLICT_PENDING` with source evidence for 1-click employee verification before Excel export.
- **Browser UI Check:** Automated Chrome DevTools browser verification is recorded as `BLOCKED` in this environment (`DevToolsActivePort` unavailable); manual UI inspection at `http://127.0.0.1:5173` is recommended once started locally.

### Running Locally on Windows

1. **Python Internal OCR-Service (`127.0.0.1:8000`):**
   ```bat
   cd /d "E:\spring boot\Office-OCR\OCR-Service"
   ..\.venv\Scripts\python.exe -m uvicorn app.main:app --host 127.0.0.1 --port 8000
   ```
2. **Java Spring Boot Main Backend (`127.0.0.1:8080`):**
   ```bat
   cd /d "E:\spring boot\Office-OCR\Backend"
   java -jar target\office-ocr-backend-0.1.0.jar
   ```
3. **React Frontend (`http://127.0.0.1:5173`):**
   ```bat
   cd /d "E:\spring boot\Office-OCR\frontend"
   npm run dev -- --host 127.0.0.1 --port 5173
   ```
   (Or run `scripts\start.bat` from the repository root.)

