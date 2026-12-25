# Office-OCR — Permanent OCR Extraction Replacement & Verification Report

**Date:** 2026-12-24  
**Scope:** Removal of defective fallback logic, permanent PAN-only name extraction, shared structured CIBIL/CRIF facts projection (`PersonalCibilFacts`), guarantor conflict resolution hardening, clean rebuild, and end-to-end live verification on all 13 original local documents.  
**Confidentiality:** All personal PAN, Aadhaar, mobile numbers, emails, and report references are redacted in this report.

---

## 1. Root-Cause Analysis

### 1.1 Why CIBIL Was Incorrectly Used for `PROPNAME'` and `PROPFANAME'`
1. **CIBIL Legend Page Misclassified as `PAN_CARD`:** On Page 11 (Appendix/Legend) of a CIBIL PDF (e.g., `CIBIL DINESHBHAI NAVAR.pdf`), the identification glossary lists `"Income Tax ID Number (PAN)"`, `"Permanent Account Number"`, `"Ration Card Number"`, `"Universal ID Number (UID)"`, `"Passport Number"`, and `"Driver's License Number"`. Because Page 11 does not repeat the Page-1 `"CIBIL TRANSUNION SCORE"` header, `classification_rules.py` lacked bureau/legend negative patterns on `PAN_CARD` and misclassified Page 11 as `PAN_CARD`, causing `PanExtractor` to run on a CIBIL legend page.
2. **Candidate-Only Scope Check Without Document-Level Gate:** `FieldMappingService.isScopeCompatible()` checked only `sc.documentType()` (which was `"PAN_CARD"` from the misclassified Page 11) and did not reject candidates whose parent `doc.documentType()` was `PERSONAL_CIBIL`, `COMMERCIAL_CIBIL`, `PERSONAL_CRIF`, or `COMMERCIAL_CRIF`.
3. **Sideways Halftone PAN Card Skipping Rotation Recovery:** On `PAN_AADHAR_HASTI_FOOD.pdf` Page 3 (`729x1200` portrait), upright PaddleOCR read the sideways PAN number (`BV******1C`) without rotating the card. Because `PAN_RE.search(txt)` matched, the 90°/270° rotation loop was skipped, leaving `PROP_NAME` and `PROP_FATHER_NAME` empty.

### 1.2 Why Document Labels Passed Name Validation
- `PersonalInfoExtractionService.isPlausiblePersonName()` and `pan_extractor.py`'s `_PAN_NOISE` previously relied on a narrow blacklist of earlier bad values (`Passport Number`, `Driver's License`) and did not reject structural ID-label tokens (`Ration`, `Universal`, `UID`, `Number`, `Card`, `Identification`, `Section`, `Legend`, `Glossary`, `Description`, `Code`, `Type`, `Status`) or parenthesized abbreviations like `(UID)`.

### 1.3 Why `PCIBILBRIEF'` Contained Correct Values While `PCIBIL'` and `PCIBILDATE'` Were Missing
- `CreditSummaryGenerationHelper.generate(...)` resolved the verified proprietor CIBIL report via `CreditReportFactsAggregator.selectForBureau(session, "CIBIL", "PERSONAL")` and read `facts.scoreOrRank()` and `facts.reportDate()` directly from `session.getCreditReportFacts()`.
- Meanwhile, `FieldMappingService` populated `PCIBIL'` and `PCIBILDATE'` through a separate `SemanticCandidateDto` path filtered by `eligibleReports` without projecting from `CreditReportFactsAggregator`, allowing the direct fields to remain `MISSING` even when verified structured bureau facts were present for `PCIBILBRIEF'`.

### 1.4 Guarantor Conflict-Resolution Root Cause
1. In `GuarantorSections.tsx`, `CONFLICT_PENDING` badges were previously static `<span>` elements, the modal lacked `"View Source"` preview, and saving did not refresh parent counters.
2. In `SessionController.java`, `GET /{id}/summary` counted `CONFLICT_PENDING` only across the 56 base fields (`s.getFields()`) and excluded guarantor fields (`g1Fields`, `g2Fields`, `g3Fields`), and `POST /{id}/fields/action` did not delegate guarantor field codes (`G[1-3]*`) to `GuarantorExtractionService`.

---

## 2. Obsolete Logic Removed / Disconnected & Replacements Implemented

### Removed / Disconnected
- **Bureau-to-PAN Candidate Leakage:** Disconnected all CIBIL/CRIF documents from ever emitting `PAN_CARD`/`AADHAAR_CARD` candidates (`internal_routes.py`) and removed the obsolete `PERSONAL_*` `PROPNAME'` fallback branch in `FieldMappingService.java`.
- **Narrow Blacklist Name Check:** Replaced the narrow string blacklist in `PersonalInfoExtractionService.isPlausiblePersonName()` with structural symbol/parenthesis rejection + comprehensive document/ID/table/legend token rejection (while preserving English, Gujarati, and Hindi Unicode names).

### Replacements Implemented
1. **Strict Document-Level + Candidate-Level PAN-Only Gate:**
   - [classification_rules.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/classification/classification_rules.py): Added bureau/legend negative patterns (`cibil`, `transunion`, `crif`, `ration card number`, `universal id number`, `passport number`, `driver's license`, `voter id`, `identification type`, `section, code description`) to `PAN_CARD`.
   - [internal_routes.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/api/internal_routes.py): Filtered out any `PAN_CARD`/`AADHAAR_CARD` candidates when document-level `doc_type` is a bureau report; added PAN-field-completeness probe so sideways PAN cards missing `PROP_NAME` or `PROP_FATHER_NAME` automatically trigger 90°/270°/180° rotated PaddleOCR at `max_width=1150`.
   - [filename_normalizer.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/classification/filename_normalizer.py) & [GuarantorFilenameClassifier.java](file:///e:/spring%20boot/Office-OCR/backend/src/main/java/com/officeocr/guarantor/GuarantorFilenameClassifier.java): Added support for separate and combined PAN/Aadhaar naming variants (`AADHERCARD`, `ADDHARCARD`, `AADHARCARD`, `PAN AADHARCARD`, `PANAADHERCARD`).
   - [pan_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/pan_extractor.py): Hardened `_PAN_NOISE` and `_is_person_name_line()` against parenthesized labels and ID/legend tokens.
   - [PersonalInfoExtractionService.java](file:///e:/spring%20boot/Office-OCR/backend/src/main/java/com/officeocr/personal/PersonalInfoExtractionService.java): Replaced narrow blacklist with structural + token-based person-name validator.
   - [FieldMappingService.java](file:///e:/spring%20boot/Office-OCR/backend/src/main/java/com/officeocr/extraction/FieldMappingService.java): Enforced both `doc.documentType()` and `effectiveDocType` ∈ `{PAN_CARD, COMBINED_PAN_AADHAAR}` for `PROPNAME'` and `PROPFANAME'`.
2. **Shared Structured Credit Facts Projection & Consistency Enforcement:**
   - [CreditReportFactsProjectionService.java](file:///e:/spring%20boot/Office-OCR/backend/src/main/java/com/officeocr/summary/CreditReportFactsProjectionService.java) *(new)*: Introduces typed `PersonalCibilFacts` record, projects verified `score` and `reportDate` from `CreditReportFactsAggregator.selectForBureau(...)` into `PCIBIL'`/`PCIBILDATE'`, `PCRIF'`/`PCRIFDATE'`, `FCCIBIL'`/`FCDATE'`, and `FCRIF'`/`FCRIFDATE'`, and runs `enforceSummaryConsistency(session)` after summary generation.
   - [ProcessingJobService.java](file:///e:/spring%20boot/Office-OCR/backend/src/main/java/com/officeocr/service/ProcessingJobService.java): Wired `projectDirectFieldsFromFacts(session)` before `generateAllSummaries(session)` and `enforceSummaryConsistency(session)` immediately after.
3. **Unified Guarantor Conflict Resolution & Counter Sync:**
   - [SessionController.java](file:///e:/spring%20boot/Office-OCR/backend/src/main/java/com/officeocr/controller/SessionController.java): Included guarantor `CONFLICT_PENDING` fields in `GET /{id}/summary`'s `conflict_pending_fields` count and routed `G[1-3]*` field codes in `POST /{id}/fields/action` directly to `GuarantorExtractionService.applyGuarantorFieldAction(...)` with atomic disk persistence (`sessionService.save(s)`).
   - [GuarantorSections.tsx](file:///e:/spring%20boot/Office-OCR/frontend/src/components/GuarantorSections.tsx), [useProcessingSession.ts](file:///e:/spring%20boot/Office-OCR/frontend/src/hooks/useProcessingSession.ts), [UploadWorkspacePage.tsx](file:///e:/spring%20boot/Office-OCR/frontend/src/pages/UploadWorkspacePage.tsx): Interactive conflict badges, `"View Source"` preview, parent summary refresh, and `localStorage` session restoration.

---

## 3. Clean Rebuild & Running Build Verification

| Artifact / Suite | Command | Result |
|---|---|---|
| Java Backend JAR | `.\mvnw.cmd clean package -DskipTests -q` | **PASS** (`office-ocr-backend-0.1.0.jar`, built `2026-12-24 15:05:10`) |
| React Frontend Bundle | `npm.cmd run build` (`tsc --noEmit && vite build`) | **PASS** (`dist/assets/index-D_cO96m4.js`, 3.07s) |
| Python OCR-Service Tests | `python -m pytest tests -q` | **PASS** (`72 passed, 0 failed`) |

---

## 4. Actual Before-and-After Live Execution Results (13 Original Documents)

All 6 live end-to-end verification tests were executed locally against the newly built Java JAR (`127.0.0.1:8080`) and Python OCR-Service (`127.0.0.1:8000`) with zero external AI APIs:

| Test Case | Before | After (Measured Live Result) | Status |
|---|---|---|---|
| **Test 1 — CIBIL-Only Upload (No PAN)** | `PROPNAME'`/`PROPFANAME'` leaked CIBIL labels (`Ration Card Number`, `Universal ID Number (UID)`); `PCIBIL'`/`PCIBILDATE'` missing | `PROPNAME'`=`MISSING`, `PROPFANAME'`=`MISSING`; `PCIBIL'`=`762`, `PCIBILDATE'`=`23/03/2026`, `PCIBILBRIEF'` matches `762` & `23/03/2026` | **PASS** |
| **Test 2 — PAN-Only Upload (`PAN_AADHAR_HASTI_FOOD.pdf`)** | `PROPNAME'`=`MISSING`, `PROPFANAME'`=`MISSING` | `PROPNAME'`=`AJAYKUMAR MAHENDRABHAI NAVAR`, `PROPFANAME'`=`MAHENDRABHAI VALJIBHAI NAVAR`, `PROPPAN'`=`BV******1C`, `PROPDOB'`=`29-10-1994`, `PROPADHAR'`=`XXXX XXXX 3441` | **PASS** |
| **Test 3 — Complete 13-Document Set** | `PROPNAME'`/`PROPFANAME'` missing or corrupted; `PCRIF*` rejected when `PROPNAME'` null | `FNAME'`=`HASTI FOOD PROCESSING UNIT`; `FRADD' == FFADD'`; `PROPNAME'`=`AJAYKUMAR MAHENDRABHAI NAVAR`; `PROPFANAME'`=`MAHENDRABHAI VALJIBHAI NAVAR`; `PCIBIL'`=`762`; `PCIBILDATE'`=`23/03/2026`; `PCIBILBRIEF'`=`GENERATED/VALIDATED`; `PCRIF'`=`730`; `PCRIFDATE'`=`23/03/2026`; `PCRIFBRIEF'`=`GENERATED/VALIDATED`; `FCCIBIL'`=`CMR-5`; `FCDATE'`=`23-03-2026`; `FCRIF'`=`716`; `FCRIFDATE'`=`23-03-2026` | **PASS** |
| **Test 4 — Guarantor Conflict Resolution (`G1ADD'`, `G2QUALIFICATION'`)** | `G1ADD'` stuck at `CONFLICT_PENDING` | Resolved `G1ADD'` via `/guarantors/action` and `G2QUALIFICATION'` via unified `/fields/action`; conflict cleared and persisted | **PASS** |
| **Test 5 — Cold JVM Restart Persistence** | Confirmed values lost on JVM restart | Killed Java PID and started fresh JVM; `PROPNAME'`, `PROPFANAME'`, `PCIBIL'`, `PCIBILDATE'`, `G1ADD'` (`CONFIRMED`), and `G2QUALIFICATION'` (`CONFIRMED`) restored intact from `storage/sessions/*.json` | **PASS** |
| **Test 6A — Phase 7 Excel Export (`.xlsx`)** | Unverified with PAN + CIBIL fixes | 1 sheet `DATA`, **88 rows** (`56 + 16 + 16`), **2 columns**, no header, trailing apostrophes preserved, `PROPNAME'`, `PROPFANAME'`, `PCIBIL'`, `PCIBILDATE'`, `FRADD' == FFADD'`, `G1ADD'` verified | **PASS** |
| **Test 6B — Phase 7 Notepad TXT Export (`.txt`)** | Unverified with PAN + CIBIL fixes | UTF-8 BOM=`True`, Windows CRLF=`True`, **88 physical lines**, 2-column tab-separated (`all_2col=True`) | **PASS** |

---

## 5. Remaining Genuinely Missing Fields & Minor Notes

- **Genuinely Missing in Source Documents (Not Fabricated):** `G1EMAILID'` (absent from Guarantor 1 files); `G2FANAME'` and `G2ADHAR'` (Guarantor 2 PAN/Aadhaar not uploaded).
- **Non-Blocking Minor OCR Quality Note:** `PROPADD'` from scanned `PAN_AADHAR_HASTI_FOOD.pdf` p.1 still contains front-card OCR prefix noise alongside the valid Mahuva-364290 address, and `PCRIFBRIEF'` notes `"Partial summary"` because `CRIF_AJAYKUMAR_MAHENDRABHAI_NAVAR.pdf` does not report a separate historical-overdue-absent flag. Both are surfaced cleanly for employee review rather than fabricated.

