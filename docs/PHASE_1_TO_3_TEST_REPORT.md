# Office-OCR — Phase 1 to Phase 3 Test Report

**Project Location:** `E:\spring boot\Office-OCR`  
**Architecture:** React + Vite (`127.0.0.1:5173`) → Java Spring Boot (`127.0.0.1:8080`) → Python FastAPI `OCR-Service` (`127.0.0.1:8000`)  
**Scope:** Phase 1 (Python OCR Engine & Parsers), Phase 2 (Java Spring Boot Backend), Phase 3 (Java-Python Integration, Automatic Processing, Live E2E & Frontend Build)  
**Exclusions:** Phase 4 (Conflict Resolution UI & Final Excel Export) was not started.

---

## 1. Executive Summary

| Metric | Observed Result |
| --- | --- |
| **Total tests executed** | **26** (9 Phase 1 OCR/parser/pytest tests + 7 Phase 2 Java unit/API failure tests + 10 Phase 3 integration/E2E/frontend checks) |
| **Passed tests** | **26** |
| **Failed tests** | **0** |
| **Blocked tests** | **0** |
| **Actual documents processed (E2E + Phase 1)** | **11** (Synthetic digital PDF, real 1-page scanned PDF `0d8dd0fe5cfa.pdf`, synthetic Udyam PNG, multi-doc batch [2 docs], real 3-page scanned PDF `0cdc51530127.pdf`, HTML fixture, blank PNG, corrupt/empty/encrypted negative PDFs, restart verification PDF) |
| **Actual pages processed (valid docs)** | **10** pages across valid E2E & Phase 1 runs (plus 3 negative-test PDFs failed as expected) |
| **Failed pages (unexpected)** | **0** (all 3 invalid/corrupted/encrypted PDF tests failed cleanly with expected error messages) |
| **Recognized text character count (sampled)** | `0d8dd0fe5cfa.pdf` (1-pg scanned): `4,526` chars (PaddleOCR) / `1,129` chars (Tesseract); `page.html`: `38` chars; `blank.png`: `0` chars |
| **OCR engines used** | `PaddleOCR` (primary for images, `enable_mkldnn=False`), `Tesseract` (`eng`, `guj`, `hin`, `osd`; fallback + auto-routed default for scanned PDF pages via `OCR_PDF_ENGINE=auto`), `pypdf` (digital PDFs), `BeautifulSoup` (HTML) |
| **Java–Python communication status** | **PASS** — Asynchronous `POST /internal/jobs`, polling `GET /internal/jobs/{jobId}`, result retrieval `GET /internal/jobs/{jobId}/result`, bounded retries, and `30s` status timeout verified |
| **Automatic processing status** | **PASS** — Fixed `useProcessingSession.ts` so `uploadFiles()` automatically triggers `POST /api/sessions/{sessionId}/process` and polls `GET /api/sessions/{sessionId}/progress` until terminal state |
| **Peak RAM usage (Python OCR worker)** | **646.1 MB** (during PaddleOCR image inference in TC3; `288.2 MB` for 1-page scanned PDF via Tesseract; `565.4 MB` for 3-page scanned PDF) — well within a 16 GB RAM Windows office PC |
| **Remaining limitations** | 1. On Windows CPU without GPU/MKL-DNN, `PaddleOCR` 3.2.0 takes `251.38s`–`292.42s` per scanned PDF page vs `0.93s` for `Tesseract`. Scanned PDF pages therefore default to `Tesseract` (`OCR_PDF_ENGINE=auto`) while images use `PaddleOCR`; users can force `OCR_PDF_ENGINE=paddleocr` if maximum dense-table accuracy is needed over speed.<br>2. Gujarati/Hindi (`guj`, `hin`) language packs are installed and verified in Tesseract (`['eng', 'guj', 'hin', 'osd']`), though live E2E tests used English/numeric financial & Udyam documents. |

---

## 2. Root Causes & Fixes Applied

### Issue 1: Uploaded documents did not start processing automatically (Reported Bug)
- **Root Cause:**
  1. `frontend/src/hooks/useProcessingSession.ts`: `uploadFiles()` uploaded files to `POST /api/sessions/{sessionId}/documents` and stopped without invoking `POST /api/sessions/{sessionId}/process`.
  2. `processAndExtract()` called a non-existent `/extract-fields` endpoint (`404` on Java) instead of polling `GET /api/sessions/{sessionId}/progress`.
  3. `TERMINAL_STATES` included `OCR_COMPLETED`, causing frontend polling to terminate before Java finished `FieldMappingService` (`READY_FOR_EXPORT`).
- **Fix:** Updated `useProcessingSession.ts`, `api.ts`, `types/api.ts`, `DocumentUploadArea.tsx`, and `UploadWorkspacePage.tsx` to automatically trigger processing after upload completion and poll `/api/sessions/{sessionId}/progress` until `READY_FOR_EXPORT`, `REVIEW_REQUIRED`, `COMPLETED`, `FAILED`, or `CANCELLED`.

### Issue 2: JSON Property Casing & Template Endpoint Schema Mismatches
- **Root Cause:** Java `UploadedDocument` serialized camelCase (`documentId`, `originalFilename`, `fileSize`), whereas the React frontend expected snake_case (`document_id`, `original_filename`, `file_size`). `/api/template/fields` and `/api/template/validation` also lacked expected snake_case fields.
- **Fix:** Added `@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)` to `UploadedDocument.java` and updated `HealthController.java` responses.

### Issue 3: PaddleOCR 3.2.0 Windows CPU MKL-DNN Crash & Timeout
- **Root Cause:**
  1. PaddleOCR 3.2.0 on Windows CPU raised `NotImplementedError` in `onednn_instruction.cc:118` when MKL-DNN / orientation sub-models were active.
  2. First-time PaddleOCR model load on CPU exceeded `OcrServiceClient`'s `10s` `getJobStatus` timeout, failing jobs prematurely.
  3. On CPU without MKL-DNN, PaddleOCR took `251.38s`–`292.42s` for a single scanned PDF page compared to `0.93s` for Tesseract.
- **Fix:**
  - `OCR-Service/app/ocr/engine.py`: Set `enable_mkldnn=False`, `use_doc_orientation_classify=False`, `use_doc_unwarping=False`, `use_textline_orientation=False` on `PaddleOCR` initialization; added `prefer_tesseract` routing parameter.
  - `OCR-Service/app/api/internal_routes.py`: Added `OCR_PDF_ENGINE` (`auto` default routes scanned PDF pages to Tesseract while keeping PaddleOCR primary for images), plus `ocrEngine`, `processingDurationMs`, and privacy-safe logging (`office_ocr.internal`).
  - `OCR-Service/app/schemas/internal.py` & `Backend/src/main/java/com/officeocr/dto/InternalOcrDtos.java`: Added `ocrEngine` and `processingDurationMs`.
  - `Backend/src/main/java/com/officeocr/client/OcrServiceClient.java` & `ProcessingJobService.java`: Increased `getJobStatus` timeout from `10s` to `30s`, added 3 transient poll retries, and added privacy-safe SLF4J lifecycle logging.

### Issue 4: Windows Launcher Health-Check Timeout on Cold Restart
- **Root Cause:** `scripts/_launcher.py` used a `25s` HTTP health wait for `OCR-Service` and `30s` for Java, which timed out during a cold restart in TC8.
- **Fix:** Increased health-check wait timeouts in `scripts/_launcher.py` to `60s` (Python) and `45s` (Java).

---

## 3. Detailed Test Execution Matrix

### Phase 1 — Python `OCR-Service` Tests

| Test ID | Phase | Test Description | Expected Result | Actual Result | Status | Duration | Error Details | Root Cause | Modified Files | Retest Result |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| P1-01 | Phase 1 | `OCR-Service` pytest suite (`tests/test_internal_api.py`) | `/internal/health` & `/internal/models/status` pass | `1 passed, 1 warning` (`rc=0`) | **PASS** | `4.47s` | None | — | `OCR-Service/app/schemas/internal.py` | **PASS** |
| P1-02 | Phase 1 | Verify PaddlePaddle, PaddleOCR & Tesseract (`eng`, `guj`, `hin`, `osd`) | All engines & language packs available | Paddle `True`, Tesseract `True` (`['eng', 'guj', 'hin', 'osd']`) | **PASS** | `<2s` | None | — | — | **PASS** |
| P1-03 | Phase 1 | PaddleOCR image inference on synthetic Udyam PNG (`UDYAM-GJ-05-0024729`) | Recognizes Udyam number with confidence | Extracted `UDYAM-GJ-05-0024729`, `conf=0.9991`, `err=None` | **PASS** | `8.08s` | Initial MKL-DNN `NotImplementedError` fixed prior to pass | PaddleOCR 3.2.0 MKL-DNN bug on Windows CPU | `OCR-Service/app/ocr/engine.py` | **PASS** |
| P1-04 | Phase 1 | Simulated PaddleOCR failure → Tesseract fallback test | Fallback executes and returns `tesseract:eng` text | `method=tesseract:eng` succeeded | **PASS** | `<2s` | None | — | — | **PASS** |
| P1-05 | Phase 1 | Real 1-page scanned PDF (`0d8dd0fe5cfa.pdf`) CPU benchmark | Readable, `1` page, actual text extracted | `status=COMPLETED`, `doc=PERSONAL_CRIF`, `pages=1`, `chars=4526` (Paddle) / `1129` (Tesseract) | **PASS** | `251.38s` (Paddle) / `0.93s` (Tesseract) | None | — | `OCR-Service/app/api/internal_routes.py` | **PASS** |
| P1-06 | Phase 1 | Corrupted PDF (`corrupt.pdf`) failure handling | Job fails cleanly with descriptive error | `FAILED: Stream has ended unexpectedly` | **PASS** | `<1s` | Expected failure | — | — | **PASS** |
| P1-07 | Phase 1 | Empty PDF (`empty.pdf`) failure handling | Job fails cleanly without crash | `FAILED: Cannot read an empty file` | **PASS** | `<1s` | Expected failure | — | — | **PASS** |
| P1-08 | Phase 1 | Password-protected PDF (`encrypted.pdf`) failure handling | Job fails cleanly with decryption error | `FAILED: File has not been decrypted` | **PASS** | `<1s` | Expected failure | — | — | **PASS** |
| P1-09 | Phase 1 | Blank PNG (`blank.png`) & HTML (`page.html`) parsing | Blank PNG completes with 0 chars; HTML extracts visible text | `blank.png`: `COMPLETED, chars=0`; `page.html`: `COMPLETED, chars=38` | **PASS** | `<1s` | None | — | — | **PASS** |

### Phase 2 — Java Spring Boot Backend Tests

| Test ID | Phase | Test Description | Expected Result | Actual Result | Status | Duration | Error Details | Root Cause | Modified Files | Retest Result |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| P2-01 | Phase 2 | `Backend/mvnw.cmd test` (JUnit 5 suite) | All unit/context tests pass (`BUILD SUCCESS`) | `Tests run: 4, Failures: 0, Errors: 0, Skipped: 0` | **PASS** | `9.90s` | None | — | `OfficeOcrApplicationTests.java`, `InternalOcrDtos.java` | **PASS** |
| P2-02 | Phase 2 | `Backend/mvnw.cmd clean package -DskipTests` | Executable JAR builds cleanly | `BUILD SUCCESS` (`office-ocr-backend-0.1.0.jar`) | **PASS** | `<15s` | None | — | — | **PASS** |
| P2-03 | Phase 2 | Java failure: Empty multipart upload | HTTP 4xx error without crash | Returned expected 4xx structured error | **PASS** | `<1s` | None | — | — | **PASS** |
| P2-04 | Phase 2 | Java failure: Invalid file type upload | Rejected with HTTP 4xx | Returned expected 4xx structured error | **PASS** | `<1s` | None | — | — | **PASS** |
| P2-05 | Phase 2 | Java failure: Invalid session ID access | Rejected with HTTP 404/403 | Returned expected 4xx structured error | **PASS** | `<1s` | None | — | — | **PASS** |
| P2-06 | Phase 2 | Java failure: Missing document ID lookup/delete | Rejected with HTTP 404 | Returned expected 404 structured error | **PASS** | `<1s` | None | — | — | **PASS** |
| P2-07 | Phase 2 | Java session isolation & duplicate request handling | Sessions isolated; duplicate upload handled cleanly | `JAVA FAILURE TESTS: PASS` | **PASS** | `<2s` | None | — | `UploadedDocument.java` | **PASS** |

### Phase 3 — Java–Python Integration, E2E & Frontend Verification

| Test ID | Phase | Test Description | Expected Result | Actual Result | Status | Duration | Error Details | Root Cause | Modified Files | Retest Result |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| TC1 | Phase 3 | Digital PDF upload → automatic processing → extraction | `READY_FOR_EXPORT` with `FNAME'='ABC DIGITAL MILLS'` | `status=READY_FOR_EXPORT`, `FNAME='ABC DIGITAL MILLS'` | **PASS** | `1.28s` | None | — | `extractor.py`, `useProcessingSession.ts` | **PASS** |
| TC2 | Phase 3 | Real 1-page scanned PDF (`0d8dd0fe5cfa.pdf`) E2E | Classifies `PERSONAL_CRIF`, processes 1 page | `status=READY_FOR_EXPORT`, `type=PERSONAL_CRIF`, `pages=1`, `ram_mb=288.2` | **PASS** | `4.16s` | Initial 10s poll timeout fixed | `getJobStatus` timeout too short for CPU load | `OcrServiceClient.java`, `ProcessingJobService.java` | **PASS** |
| TC3 | Phase 3 | Image OCR (PaddleOCR) on Udyam PNG | `READY_FOR_EXPORT` with `FUDYAM'` extracted | `status=READY_FOR_EXPORT`, `FUDYAM='UDYAM-GJ-05-0024729'`, `ram_mb=646.1` | **PASS** | `15.31s` | None | — | `engine.py` | **PASS** |
| TC4 | Phase 3 | Multiple documents uploaded in one batch | Both documents processed, no duplicate jobs | `status=READY_FOR_EXPORT`, `total_docs=2` | **PASS** | `0.43s` | None | — | — | **PASS** |
| TC5 | Phase 3 | Real 3-page scanned PDF (`0cdc51530127.pdf`) E2E | Async page-level processing within RAM budget | `status=READY_FOR_EXPORT`, `type=PERSONAL_CIBIL`, `pages=3`, `ram_mb=565.4` | **PASS** | `5.92s` | None | — | `internal_routes.py` | **PASS** |
| TC6 | Phase 3 | Stop Python service → submit doc → restart Python → retry | Initial job `FAILED` (`Retries exhausted: 2/2`); retry `READY_FOR_EXPORT` | `TC6a: FAILED` (`1.55s`); `TC6b: READY_FOR_EXPORT` (`4.11s`) | **PASS** | `5.66s` | Initial script race before Python `/internal/health` | Script didn't wait for health check on restart | — | **PASS** |
| TC7 | Phase 3 | Corrupted PDF upload E2E | Job fails gracefully without crashing backend | `status=FAILED`, `errs=['Stream has ended unexpectedly']` | **PASS** | `0.42s` | Expected failure | — | — | **PASS** |
| TC8 | Phase 3 | Full app restart (`stop.bat` → `start.bat`) & reprocess | Clean shutdown/startup and successful document processing | `before: READY_FOR_EXPORT (5.66s)`; `after: READY_FOR_EXPORT (4.66s)` | **PASS** | `48.00s` | Cold Python restart exceeded 25s health wait | `_launcher.py` 25s timeout too short | `scripts/_launcher.py` | **PASS** |
| FE-01 | Phase 3 | Frontend TypeScript check (`npm run typecheck`) | Exit code `0` with zero type errors | `typecheck rc: 0` | **PASS** | `<5s` | None | — | `useProcessingSession.ts`, `api.ts`, `types/api.ts` | **PASS** |
| FE-02 | Phase 3 | Frontend production build (`npm run build`) | Exit code `0`, Vite bundle emitted | `dist/assets/index-CYQ360BU.js` (`167.49 kB`), `rc: 0` | **PASS** | `1.16s` | None | — | `DocumentUploadArea.tsx`, `UploadWorkspacePage.tsx` | **PASS** |

---

## 4. Performance Benchmarks (16 GB RAM Windows Host)

| Scenario | Pages | OCR Engine | Total Duration | Avg Time / Page | Peak Worker RAM |
| --- | --- | --- | --- | --- | --- |
| Digital PDF (TC1) | 1 | `pypdf` | `1.28s` | `1.28s` | `< 288 MB` |
| Synthetic Udyam PNG (TC3) | 1 | `PaddleOCR` (`enable_mkldnn=False`) | `15.31s` (E2E) / `8.08s` (OCR) | `8.08s`–`15.31s` | `646.1 MB` |
| Real 1-page Scanned PDF (`0d8dd0fe5cfa.pdf`) | 1 | `Tesseract` (auto PDF route) | `4.16s` (E2E) / `0.93s` (OCR) | `0.93s` | `288.2 MB` |
| Real 1-page Scanned PDF (`0d8dd0fe5cfa.pdf`) | 1 | `PaddleOCR` (CPU, no MKL-DNN) | `251.38s`–`292.42s` | `251.38s`–`292.42s` | `~650 MB` |
| Real 3-page Scanned PDF (`0cdc51530127.pdf`, TC5) | 3 | `Tesseract` (auto PDF route) | `5.92s` (E2E) | `1.97s` | `565.4 MB` |

---

## 5. Privacy-Safe Diagnostic Logging Verification

- **Java (`ProcessingJobService`):** Logs `session=<uuid>`, `job=<jobId>`, `event=job_queued|job_dispatched|ocr_result_received|processing_failed`, document counts, and error summaries without logging document text, PAN, Aadhaar, or financial values.
- **Python (`office_ocr.internal`):** Logs job lifecycle events, page counts, OCR engine used, and duration in milliseconds without logging raw extracted PII.

