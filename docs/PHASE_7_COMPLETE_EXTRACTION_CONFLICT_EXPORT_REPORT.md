# Phase 7 — Extraction, Conflict Resolution and Export Report

## Scope

This report covers the requested offline OCR changes in the existing Office-OCR project. No GitHub push, deployment, cloud OCR, external AI API, PDFBox integration, or destructive data operation was performed.

## Root causes found

The client-specific Hasti PAN/Aadhaar page and the named guarantor documents were not available in the workspace during this run. Therefore, the exact source-page mistake and the correct Hasti name/father-name values cannot be truthfully identified here. The findings below are verified code-path defects and regression fixes; client-value verification remains explicitly blocked.

1. Proprietor person-name validation was ASCII-only at the Java validation boundary. That could reject valid Indic names and did not provide a single final guard for numeric/date-like OCR output. The final validation now uses Unicode letters and rejects numeric, date, email, PAN and Aadhaar-like values for proprietor and guarantor name fields.
2. Guarantor conflicts were represented on the guarantor field as `CONFLICT_PENDING`, but they were not consistently synchronized into the session-level conflict list used by the review/export flow. Reprocessing now synchronizes those conflicts; confirming or manually correcting a guarantor field removes its resolved session conflict.
3. The previous workbook export used an `Export` sheet and a separate `Guarantors` sheet, which did not meet the required two-column single-worksheet format. There was also no TXT export endpoint or review-screen download action.
4. OCR cache entries were changed to include the original filename to prevent stale same-content documents being reused under a different filename. A legacy-key fallback was required for existing in-process cache entries and older tests.

## Implemented changes

### Proprietor and guarantor identity validation

- Added a final Java validation gate for `PROPNAME'`, `PROPFANAME'`, `G[n]NAME'` and `G[n]FANAME'`.
- Preserved Unicode names while rejecting numeric/date/email/identity-number values.
- Kept explicit father-name evidence separate from the person’s own name.
- Preserved PAN, email, mobile and other guarantor manual-correction validation.

### Guarantor conflict handling

- Guarantor `CONFLICT_PENDING` fields are now copied into the session conflict list with candidate evidence.
- Confirm, select-candidate, manual-correct and reject actions persist on the guarantor field.
- Resolved guarantor conflicts are removed from the global conflict list.
- Export validation checks firm and guarantor fields together.
- Export iteration derives active registered guarantor slots instead of always writing all three blocks. The current registry intentionally contains G1, G2 and G3 (48 guarantor fields total); the existing session model does not support G4+ storage.

### Phase 7 exports

- Excel export now creates exactly one worksheet named `DATA`.
- The worksheet has exactly two logical columns: original field code and final value.
- Original apostrophes are preserved, for example `FEMAILID'`, `PCIBIL'`, `PCRIFDATE'`, `G1NAME'`.
- Firm/proprietor rows are followed by registered guarantor rows in registry order.
- Final exports block unresolved conflicts, invalid values and unconfirmed defaults. Draft export remains available through `draft=true` for review/debug use.
- Added `GET /api/sessions/{id}/export.txt`.
- TXT export is UTF-8 with BOM, CRLF line endings, no header, and one `FIELD_CODE<TAB>VALUE` record per row.
- Backend filenames use the resolved firm name and current date, for example `Firm Name_2026-12-24.xlsx` and `.txt`, with `_DRAFT` for draft output.
- Added Extraction Preview buttons for Excel and Notepad TXT downloads.

## Files changed

- `backend/src/main/java/com/officeocr/excel/ExcelExportService.java`
- `backend/src/main/java/com/officeocr/controller/SessionController.java`
- `backend/src/main/java/com/officeocr/personal/PersonalInfoExtractionService.java`
- `backend/src/main/java/com/officeocr/validation/FieldValidationService.java`
- `backend/src/main/java/com/officeocr/guarantor/GuarantorExtractionService.java`
- `backend/src/main/java/com/officeocr/guarantor/GuarantorFieldRegistryService.java`
- `OCR-Service/app/api/internal_routes.py`
- `frontend/src/services/api.ts`
- `frontend/src/pages/UploadWorkspacePage.tsx`
- Existing Java regression tests updated for the intentional Phase 7 export contract.
- `docs/PHASE_7_COMPLETE_EXTRACTION_CONFLICT_EXPORT_REPORT.md`

## Test results

| Check | Result | Evidence |
|---|---|---|
| Java backend tests | PASS | 78 tests, 0 failures, 0 errors, 1 pre-existing skipped test |
| Python OCR tests | PASS | 73 passed, 2 warnings |
| Frontend TypeScript/build | PASS | `tsc --noEmit` and Vite production build completed |
| Excel DATA worksheet contract | PASS | Java regression tests verify one `DATA` sheet and dynamic 56/72/104 row counts for zero/one/three active guarantor slots |
| TXT contract | PASS | Java regression test verifies UTF-8 BOM, tab-separated rows and CRLF ending |
| Conflict blocking before final export | PASS | Java tests cover unresolved conflict/default/invalid export blocking |
| Guarantor conflict persistence | PASS | Java guarantor extraction/action tests pass with session conflict synchronization |
| Actual supplied Hasti Food / guarantor files | BLOCKED | `PAN AADHAR HASTI FOOD.pdf` and the named Hasti guarantor files were not present in `C:\Users\MAYUR\Downloads` during this run |
| 22-field client-value verification | NOT TESTED | Correct review values require the actual supplied source files and a completed upload-to-review run |
| G4 or higher guarantor storage | NOT IMPLEMENTED | Current project model and registry support G1–G3 only; no unrelated schema/model expansion was made |

## Field-wise before/after status

| Field group | Before | After |
|---|---|---|
| `PROPNAME'` / `PROPFANAME'` | Could accept wrong OCR identity text at the final Java validation boundary; Unicode names were at risk | Unicode-aware person-name validation and explicit father-name separation |
| `G1/G2/G3 NAME` and `FANAME` | Guarantor-specific review existed, but final validation/conflict propagation was incomplete | Same person-name validation and session-level conflict synchronization |
| Guarantor email/mobile/PAN | Manual corrections had partial validation | PAN, email and Indian mobile corrections are validated before persistence |
| Guarantor conflict | Field conflict could remain invisible to global export blocking | Conflict is persisted in the session conflict list and cleared only after resolution |
| Excel | Separate `Export` and `Guarantors` sheets | One `DATA` sheet, two columns, registry-order rows |
| Notepad TXT | No endpoint or UI action | UTF-8 BOM, CRLF, no header, field-code/value rows |
| Original field keys | Export path could not provide the requested unified format | Original apostrophe-suffixed keys are retained |

## Remaining verification

The implementation is tested with the project’s deterministic unit/integration fixtures. A final client-data accuracy result for proprietor and all guarantor fields remains blocked until the missing Hasti source PDFs are made available in the workspace and processed through Upload → Processing → Review. The application must continue to show `NOT_FOUND`, `LOW_CONFIDENCE`, `CONFLICT`, or `PARSING_FAILED` rather than inventing values when those documents do not contain the requested information.
