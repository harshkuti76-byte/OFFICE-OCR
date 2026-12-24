# Office-OCR — Phase 4 Implementation Plan

## 1. Phase 1–3 Baseline
- **Phase 1–3 Test Report:** `docs/PHASE_1_TO_3_TEST_REPORT.md` — 26/26 executed tests passed (Python `pytest` 1/1, Java `mvnw.cmd test` 4/4, Frontend `typecheck` & `build` 0, Live E2E TC1–TC8 passed).
- **Architecture:** React (`127.0.0.1:5173`) → Java Spring Boot (`127.0.0.1:8080`) → Python FastAPI `OCR-Service` (`127.0.0.1:8000`).
- **Authorized Local Samples:** Available under `data/` and `.user_uploaded/` (Nandika Cold Storage document set). Aman Enterprise / Mehta Ilaben documents listed in section 32 are absent on disk and will be marked `BLOCKED` if not provided locally.

## 2. Frozen Shared Contracts
- **Python → Java (`InternalJobResult` / `InternalJobResultDto`):**
  - `SemanticCandidate`: `semanticField`, `entityType`, `value`, `rawValue`, `pageNumber`, `evidence`, `extractionMethod`, `ocrConfidence`, `modelConfidence`, `modelVersion`, `boundingBox`, `documentType`, `validationStatus`.
  - `InternalDocumentResult`: `documentId`, `filename`, `documentType`, `totalPages`, `processedPages`, `failedPages`, `textChars`, `ocrEngine`, `processingDurationMs`, `candidates`, `errors`, `pageClassifications`, `creditReportFacts`, `backgroundFacts`, `warnings`.
- **Java → React (`/api/sessions/{id}/...`):**
  - `GET /api/sessions/{id}/documents`
  - `GET /api/sessions/{id}/fields` (exact 56 ordered fields)
  - `GET /api/sessions/{id}/extraction-summary`
  - `GET /api/sessions/{id}/fields/{fieldCode}/evidence` (plus `?code=` support)

## 3. Workstream Ownership
- **Workstream A (Classification & Schemas):** `OCR-Service/app/schemas/*`, `OCR-Service/app/classification/*`, `OCR-Service/app/extraction/*`.
- **Workstream B (Identity Extractors):** `udyam_extractor.py`, `gst_extractor.py`, `pan_extractor.py`, `aadhaar_extractor.py`.
- **Workstream C (Credit Extractors):** `commercial_cibil_extractor.py`, `commercial_crif_extractor.py`, `personal_cibil_extractor.py`, `personal_crif_extractor.py`.
- **Workstream D (Financial & Supporting Extractors):** `audit_extractor.py`, `itr_extractor.py`, `sales_register_extractor.py`, `purchase_register_extractor.py`, `generic_extractor.py`.
- **Workstream E (Java Backend):** `fields_56.json`, `FieldRegistryService`, `FieldMappingService`, `FieldNormalizationService`, `CandidateMergeService`, `ProcessingJobService`, `SessionController`, DTOs/Entities.
- **Workstream F (Frontend):** `frontend/src/types/api.ts`, `services/api.ts`, `hooks/useProcessingSession.ts`, `components/FieldExtractionPreview.tsx`, `pages/UploadWorkspacePage.tsx`.
- **Workstream G (QA & Reporting):** Python unit/integration tests, Java JUnit 5 tests, live E2E & local authorized document run, Playwright/browser UI check on synthetic fixtures, `docs/PHASE_4_TEST_REPORT.md`.

## 4. Phase 4 Acceptance Gates
1. Exactly 56 fields in canonical order with trailing apostrophes preserved.
2. Exactly 23 disabled fields always blank (`DISABLED`).
3. Exactly 33 enabled fields: 26 direct extraction + 1 calculated (`PROPAGE'` from verified full DOB via `LocalDate` & `Period`) + 6 deferred summary fields (`DEFERRED_SUMMARY`, kept blank until Phase 6).
4. Content-based document classification across 15 types including multi-type/mixed PDFs.
5. Source evidence preserved for every extracted candidate and inspectable in React UI.
6. All unit, integration, frontend build, live E2E, and browser checks executed and reported without fabricated metrics or unmasked PII.

