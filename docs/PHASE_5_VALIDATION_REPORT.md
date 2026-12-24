# Office-OCR — Phase 5 Validation, Entity Matching & Conflict Resolution Report

> **Status:** Phase 5 Implemented & Verified (Stopped before Phase 6)  
> **Scope Guard:** Phase 6 summary generation (`FCBRIEF'`, `FCRIFBRIEF'`, `FBACKGROUND'`, `PROPBACKGROUND'`, `PCIBILBRIEF'`, `PCRIFBRIEF'`) remains `DEFERRED_SUMMARY`. Phase 7 Excel export layout (56 rows, 23 blank disabled rows) and custom ML training remain unchanged.

---

## 1. Phase 4 Regression Baseline vs Phase 5 Verification

| Suite | Command | Phase 4 Baseline | Phase 5 Result | Notes |
| --- | --- | --- | --- | --- |
| Python OCR Service | `pytest tests -v` | 60 passed | **63 passed, 0 failed** | Added `test_phase5_reextract_and_render.py` (3 tests); 2 deprecation/ccache warnings |
| Java Backend | `mvn clean test package -DskipTests=false` | 21 passed, 1 skipped | **25 passed, 0 failed, 1 skipped** | Added `Phase5ValidationAndConflictTests` (4 tests); 1 skipped is property-gated `CreditReplayTests` (`credit.replay`) |
| React Frontend | `npm run typecheck` & `npm run build` | Compiled | **PASS (`rc=0`)** | `tsc --noEmit` + Vite production bundle (34 modules) |
| Live E2E Verification | Temporary Python (`:8011`) + Java (`:8091`) | Baseline verified | **PASS (`rc=0`)** | Tested 8 authorized real Nandika files + 2-doc synthetic conflict session |
| Browser UI Automation | Chrome DevTools (`DevToolsActivePort`) | Blocked | **BLOCKED** | `C:\Users\MAYUR\AppData\Local\Google\Chrome\User Data\DevToolsActivePort` not present on host; no screenshots fabricated |

---

## 2. Phase 5 Architecture Overview

Phase 5 keeps document parsing/OCR inside Python (`OCR-Service`) and enforces centralized business rules, source priority ranking, calibrated confidence scoring, cross-document consistency, conflict grouping, dependent recalculation, and audit logging inside Java (`Backend`):

1. **Java Validation & Confidence Pipeline:**
   - `FieldValidationService`: Formats and validates GSTIN (15 chars, valid Indian state code `01..38, 97, 99`, mod-36 checksum, embedded PAN extraction), PAN (`^[A-Z]{5}[0-9]{4}[A-Z]$`), Aadhaar (12-digit Verhoeff checksum or preserved masked format), DOB bounds (year `>= 1900`, not future, age `>= 14`, calendar validity), non-future GST/Udyam dates, 6-digit Indian PIN warning on addresses, generic NIC activity warning (`FACTIVITY'`), mobile (`FMOBNO'`), email (`FEMAILID'`), and bureau scores/ranks (`CMR-1..10`, `300..900`, special no-hit statuses preserved for review).
   - `SourcePriorityEngine`: Field-specific authoritative hierarchy (`PAN_CARD > AADHAAR_CARD > GST_CERTIFICATE` for proprietor KYC; `GST_CERTIFICATE > UDYAM_CERTIFICATE` for `FGST'`/`FRADD'`; `UDYAM_CERTIFICATE` NIC-5 for `FACTIVITY'`; isolated personal vs commercial bureau priorities).
   - `FieldConfidenceCalculator`: Configurable composite score (`officeocr.validation.min-confidence-threshold: 0.55`, `high-confidence-threshold: 0.80`) bounded `<= 0.98` (never artificial 100%) using OCR confidence, extraction method reliability, field-specific priority, entity match status, and format validity.
   - `CrossDocumentVerificationService`: Collapses benign formatting differences (business suffixes, capitalization, punctuation) without collapsing differing PIN codes, building numbers, dates, scores, or identifiers; checks `FGST'` embedded PAN vs `FPAN'` and proprietorship (`4th char == 'P'`) `PROPPAN'` without false conflicts on company/LLP (`'C'`) entities.
2. **Merge, Conflict & Resolution Engine:**
   - `CandidateMergeService`: Sorts candidates by validation rank -> source priority -> confidence, groups by formatting equivalence, emits `CONFLICT_PENDING` (`NEEDS_REVIEW`, `CONFIRMATION_REQUIRED`) only on genuine conflicts, retains NIC-5 over generic `FACTIVITY'`, enforces `FFADD' = FRADD'` (preserving any distinct factory address warning when `factoryAddressFollowsRegistered = true`), and transitions sessions with unresolved conflicts/ambiguous/invalid fields to `REVIEW_REQUIRED`.
   - `ConflictResolutionService` + `CorrectionStoreService`: Handles `CONFIRM`, `SELECT_CANDIDATE`, `MANUAL_CORRECT` (with reason & strict format validation blocking bad PAN/GSTIN/dates), and `REJECT`. Automatically recalculates `FRADD' -> FFADD'`, `PROPDOB' -> PROPAGE'` (`LocalDate` + `Period` in `Asia/Kolkata`), `FGST'/FPAN'/PROPPAN'` PAN-GSTIN consistency, and `PROPNAME'` personal credit identity re-verification, resetting stale confirmed statuses on affected downstream fields. Appends PII-masked records to `storage/corrections/corrections.jsonl`.
   - `ExcelExportService`: Continues generating the exact 56-row workbook while blocking export when any `CONFLICT_PENDING` or `INVALID` field remains unresolved.
3. **Targeted Page Preview & Re-extraction:**
   - Python `POST /internal/render-page` (cached PNG rendering via `pypdfium2`/PIL with `X-Page-Width`/`X-Page-Height`) and `POST /internal/reextract-field` (reuses `_OCR_CACHE` when available, otherwise targeted single-page/bbox crop retry).
   - Java exposes `POST /api/sessions/{id}/fields/action`, `POST /api/sessions/{id}/fields/reextract`, `GET /api/sessions/{id}/documents/{docId}/pages/{page}/image`, `GET /api/sessions/{id}/corrections`, and extended Phase 5 counters/timings on `/extraction-summary`.

---

## 3. Modified & Added Files

### Java Backend (`Backend/`)
- Added:
  - `src/main/java/com/officeocr/validation/SourcePriorityEngine.java`
  - `src/main/java/com/officeocr/validation/FieldConfidenceCalculator.java`
  - `src/main/java/com/officeocr/validation/CrossDocumentVerificationService.java`
  - `src/main/java/com/officeocr/service/CorrectionStoreService.java`
  - `src/test/java/com/officeocr/Phase5ValidationAndConflictTests.java`
- Updated:
  - `src/main/resources/application.yml`
  - `src/main/java/com/officeocr/entity/{FieldCandidate,ExtractedField,FieldConflict,EmployeeCorrection,ProcessingSession}.java`
  - `src/main/java/com/officeocr/validation/FieldValidationService.java`
  - `src/main/java/com/officeocr/extraction/{FirmIdentityService,FieldMappingService}.java`
  - `src/main/java/com/officeocr/conflict/{CandidateMergeService,ConflictResolutionService}.java`
  - `src/main/java/com/officeocr/dto/InternalOcrDtos.java`
  - `src/main/java/com/officeocr/client/OcrServiceClient.java`
  - `src/main/java/com/officeocr/service/ProcessingJobService.java`
  - `src/main/java/com/officeocr/excel/ExcelExportService.java`
  - `src/main/java/com/officeocr/controller/SessionController.java`

### Python OCR Service (`OCR-Service/`)
- Updated: `app/api/internal_routes.py` (`POST /internal/render-page`, `POST /internal/reextract-field`)
- Added: `tests/test_phase5_reextract_and_render.py`

### React Frontend (`Frontend/`)
- Updated:
  - `src/types/api.ts`
  - `src/services/api.ts`
  - `src/hooks/useProcessingSession.ts`
  - `src/components/FieldExtractionPreview.tsx` (10 status/validation filter pills, validation badges/reasons, timings, rendered page image + bbox overlay modal, Confirm / Select Candidate / Manual Correct with reason / Reject / Re-extract controls)
  - `src/pages/UploadWorkspacePage.tsx`

---

## 4. Live E2E Results — Real Authorized Documents & Synthetic Conflict Session

### 4.1 Real Authorized Upload Batch (8 Files, 30 Scanned PDF Pages + 1 DOCX)
- **Files processed:** `REVIEW_-Proposal_Nandika_Cold_Storage_-15.01.2025.docx`, `CRIF__NANDIKA_COLD_STORAGE.pdf` (1p), `CIBIL_USHABEN_ASHOKBHAI_SANKHAT_NANDIKA_COLD__STOREGE.pdf` (3p), `CRIF_USHABEN_SANKHAT.pdf` (1p), `CIBIL_NANDIKA_COLD__STOREGE.pdf` (16p), `UDYAM__NANDIKA_COLD__STORAGE.pdf` (3p), `PAN_AADHAR_ASHOKBHAI_NANDIKA_COLD__STORAGE.pdf` (3p), `GST_CERTIFICATE_NANDIKA_COLD_STORAGE.pdf` (3p).
- **Documents:** `8` uploaded, `0` failed.
- **Timings:** `ocr_duration_ms = 254309 ms` (~254.3 s on CPU across 30 scanned pages), `validation_duration_ms = 71 ms`, total session processing wall time `255247.8 ms`. Targeted cached re-extraction (`FGST'`): `0.93 ms` (`reused_cache = true`). Page preview render (`952x1346` PNG): `203886` bytes (`200 OK`).
- **Identity Verification:**
  - `firm_identity_verified = true` (`firm_name_resolved = "NANDIKA COLD STORAGE"`)
  - `proprietor_identity_verified = true` (`PROPPAN' = EK*******Q`, `PROPDOB' = 31/08/1961`, `PROPAGE' = 65`)
  - Non-proprietor personal credit reports (`Ushaben`) were **rejected** from `PCIBIL'` / `PCRIF'` (left `MISSING`, zero identity leakage).

### 4.2 Pre-Action Field Counts (56-Field Registry Preserved)
- `total_fields`: **56** | `enabled_fields`: **33** (`direct`: 26, `calculated`: 1, `deferred_summary`: 6) | `disabled_fields`: **23** (all `DISABLED` & blank)
- `extracted_fields`: **19** (includes `PROPQUALIFICATION' = "12th"` with `validationStatus = NEEDS_REVIEW`)
- `calculated_fields_populated`: **1** (`PROPAGE' = "65"`)
- `validated_fields`: **19** | `confirmed_fields`: **0** | `needs_review_fields`: **4** | `invalid_fields`: **0** | `ambiguous_fields`: **0**
- `conflict_pending_fields`: **3** (`FNAME'`, `FEMAILID'`, `FGST'`)
- `missing_fields`: **4** (`PCIBIL'`, `PCIBILDATE'`, `PCRIF'`, `PCRIFDATE'` — expected for this batch because the proprietor's own personal credit reports were not included among the 8 uploaded files)
- `deferred_summary_fields`: **6** (`DEFERRED_SUMMARY`, blank)
- `session.status`: **`REVIEW_REQUIRED`**

### 4.3 Detected Genuine Conflicts & Post-Action Verification (Masked PII)
- **Detected Conflicts (Pre-Action):**
  - `FNAME'`: Multi-document mismatch (`ASHOKBHAI KABABHAI SANKHAT` vs `NANDIKA COLD STORAGE` vs `NAMANDIKA COLD STORAGE`) -> `CONFLICT_PENDING`
  - `FEMAILID'`: Distinct email candidates across `CIBIL` & `UDYAM` (`rohitsankhatss@gmail.com` vs `nandikacoldstorage@gmail.com` vs OCR-typo variant) -> `CONFLICT_PENDING`
  - `FGST'`: Checksum-valid vs OCR-corrupted GSTIN candidates across GST pages (`24EK*******Q1ZJ` vs `...1Z5` vs `...1Z3`) -> `CONFLICT_PENDING`
- **Live Employee Actions & Dependent Recalculation Verified:**
  - `CONFIRM` on `FMOBNO'` -> `APPROVED` / `CONFIRMED`
  - `SELECT_CANDIDATE` on `FNAME'` -> resolved conflict and confirmed `"NANDIKA COLD STORAGE"`
  - `MANUAL_CORRECT` on `PROPPAN'` with `"BADPAN99"` -> **rejected with HTTP `400`** (validation enforced)
  - `MANUAL_CORRECT` on `FRADD'` (`"10 TEST STREET, MAHUVA, BHAVNAGAR, GUJARAT-364290"`) -> normalized `"10 Test Street, Mahuva,Bhavnagar,Gujarat-364290"` and synchronized `FFADD'` identically (`ffadd_synced = true`)
  - `MANUAL_CORRECT` on `PROPDOB'` (`"01/01/1980"`) -> recalculated `PROPAGE' = "46"` automatically
  - `GET /api/sessions/{id}/corrections`: logged `4` corrections; `corrections.jsonl` verified **zero raw PAN / raw Aadhaar leakage** (`leaked_raw_pan = false`, `leaked_raw_aadhaar = false`).

### 4.4 Synthetic Conflict & Export Guard Session
- Uploaded 2 synthetic TXT documents with conflicting `FNAME'` (`ALPHA` vs `BETA`) and conflicting `FRADD'` (Plot 10 / `395003` vs Plot 99 / `360001`).
- Verified session entered `REVIEW_REQUIRED`, `GET /export` returned **HTTP `409`** (blocked), `SELECT_CANDIDATE` on both fields moved session to `READY_FOR_EXPORT`, and `GET /export` succeeded (`200`, `4348` bytes valid `.xlsx`).

---

## 5. Remaining Observations, Blockers & Phase 6 Readiness

1. **Remaining Missing Fields on 8-Doc Real Batch:** `PCIBIL'`, `PCIBILDATE'`, `PCRIF'`, `PCRIFDATE'` (proprietor's personal CIBIL & CRIF reports were not part of the 8-doc batch; Ushaben's personal reports were correctly excluded).
2. **OCR Character Noise Observed on Scanned KYC/Address Crops:** Scanned `PROPFANAME'` (`KAGABHAIJELIABHAUSAN`) and `PROPADD'` (`Aadhaar Back Crop, @, Past, Oe, °)`) on `PAN_AADHAR_ASHOKBHAI_NANDIKA_COLD__STORAGE.pdf` can be corrected/re-extracted cleanly using the Phase 5 Evidence Review Modal and `MANUAL_CORRECT` workflow without touching validation logic.
3. **Browser Screenshot Verification (`BLOCKED`):** Live Chrome DevTools connection is unavailable on this host (`DevToolsActivePort` missing). UI code passed `tsc --noEmit` + Vite production build (`rc=0`), and every backend REST/image endpoint consumed by the UI was verified live (`200 OK` / `400` / `409`).
4. **Property-Gated Test:** `CreditReplayTests` remains skipped unless `-Dcredit.replay=...` is explicitly passed.
5. **Phase 6 Readiness:** **READY.** Validation statuses, source priority, calibrated confidence, entity verification, dependent recalculations, and PII-masked correction persistence are operational while all 6 summary fields remain cleanly deferred for Phase 6.

