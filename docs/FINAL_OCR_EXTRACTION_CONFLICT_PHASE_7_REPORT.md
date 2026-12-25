# Office-OCR — Final Extraction Fix, Guarantor Conflict Resolution & Phase 7 Report

**Date:** 2026-12-24  
**Scope:** Tasks A–H (Proprietor PAN, Proprietor CIBIL/CRIF, Guarantor Extraction, Guarantor Conflict Resolution, Persistence, Summary Generation, Phase 7 Excel & Notepad TXT Export, Local Offline Verification)  
**Confidentiality:** All personal PAN, Aadhaar, mobile numbers, emails, and report references are redacted in this report.

---

## 1. Exact Root Causes Identified

### 1.1 Incorrect Proprietor Name (`PROPNAME'`) & Father Name (`PROPFANAME'`)
1. **Non-PAN Source Leakage:** `FieldMappingService.isScopeCompatible()` previously did not restrict `PROPNAME'` and `PROPFANAME'` strictly to `PAN_CARD` sources, allowing CIBIL/CRIF/Aadhaar/generic fallback text to populate them.
2. **Unrotated Halftone PAN Card (Page 3 of `PAN_AADHAR_HASTI_FOOD.pdf`):** Page 3 was scanned rotated 90° clockwise over a dense guilloché halftone background. Tesseract OSD failed to detect the rotation, and PaddleOCR returned text boxes without top-to-bottom reading-order sorting (`OCR-Service/app/ocr/engine.py`), causing `"Father's Name"` to appear above the cardholder name and shifting `PROPNAME'`/`PROPFANAME'`.
3. **Bilingual Label & OCR-Typo Noise:** Mixed-case Hindi-as-English OCR fragments (`SHrec Tai`, `OVT OFINDI`, `Permanent Acount Number Card`) and `/EATHER'S NAME` (`E` for `F`) bypassed `_PAN_NOISE` and label matching, while `find_value_by_position("Name")` fired before post-PAN `pan_new` extraction.

### 1.2 Proprietor CIBIL Score (`PCIBIL'`) & Report Date (`PCIBILDATE'`) Failures
1. **Consumer Name Gluing + PAN OCR Tolerance:** In scanned `CIBIL_AJAYKUMAR_MAHENDRABHAI.pdf`, Tesseract glued `PAN 2 BVNPNISBIC` onto `CONSUMER NAME` and read `V` as `Y` (`BY******1C`). Because `namesMatch()` failed on the glued name, `ProprietorIdentityService` rejected the 1-char PAN tolerance and dropped `PCIBIL'`, `PCIBILDATE'`, and `PCIBILBRIEF'`.
2. **Evidence Confidence Display on Rejected Candidates:** `CandidateMergeService` previously retained the rejected candidate's confidence score (`15%`) and source document on `INVALID` fields instead of clearing accepted-field confidence when no candidate was accepted.

### 1.3 Analysis of the Five Inspection Records for `PCIBIL'` / `PCIBILDATE'`
- Across multi-document uploads containing commercial CIBIL, proprietor personal CIBIL, and guarantor CIBIL reports, the 5 inspection records corresponded to candidate emissions across pages/reports where:
  1. Scanned personal CIBIL header/score candidates were initially invalidated when identity matching failed (`IDENTITY_MISMATCH` -> `15%` / `INVALID`).
  2. Non-proprietor/commercial candidates were excluded by scope/identity checks.
- **Resolution:** Stripping trailing `PAN`/`DOB`/`GENDER` tokens from `CONSUMER NAME` in `personal_cibil_extractor.py`, enforcing strict `PERSONAL_CIBIL` scope isolation, and clearing final-field confidence/source when `validationStatus == INVALID` resolved both fields (`PCIBIL' = 762`, `PCIBILDATE' = 23/03/2026`, `VALIDATED`).

### 1.4 Non-Working Guarantor Conflict Resolution & Persistence
1. **Non-Clickable `CONFLICT_PENDING` Badge:** In `GuarantorSections.tsx`, the status badge was rendered as a static `<span>` rather than an interactive `<button>` opening the review modal.
2. **Missing Source Preview & Parent Refresh:** The guarantor review modal lacked a `"View Source"` document page preview button and did not notify `UploadWorkspacePage` (`onFieldUpdated`) to refresh summary/conflict counters after saving.
3. **In-Memory-Only Session Storage:** `SessionRepository` stored sessions strictly in a `ConcurrentHashMap`, so confirmed values were lost on JVM restart; `useProcessingSession.ts` unconditionally called `createSession()` on browser refresh instead of restoring the active session from `localStorage`.
4. **Missing `UploadedDocument` No-Arg Constructor:** Initial disk restoration threw Jackson `MismatchedInputException` on `UploadedDocument`; adding a default constructor fixed cold JVM session restoration.

---

## 2. Modified Files

### Java Backend (`backend/`)
- [FieldMappingService.java](file:///e:/spring%20boot/Office-OCR/backend/src/main/java/com/officeocr/extraction/FieldMappingService.java) — Strict `PAN_CARD`-only enforcement for `PROPNAME'` and `PROPFANAME'`.
- [ProprietorIdentityService.java](file:///e:/spring%20boot/Office-OCR/backend/src/main/java/com/officeocr/extraction/ProprietorIdentityService.java) — Enforced `isPlausiblePersonName` guard on resolved proprietor and father names.
- [PersonalInfoExtractionService.java](file:///e:/spring%20boot/Office-OCR/backend/src/main/java/com/officeocr/personal/PersonalInfoExtractionService.java) — Rejected `"Address Category"` table headers and verified banned document-label rejection in `isPlausiblePersonName`.
- [CandidateMergeService.java](file:///e:/spring%20boot/Office-OCR/backend/src/main/java/com/officeocr/conflict/CandidateMergeService.java) — Cleared final-field confidence/source when primary candidate is `INVALID` (preserving rejected candidates in Inspect).
- [CrossDocumentVerificationService.java](file:///e:/spring%20boot/Office-OCR/backend/src/main/java/com/officeocr/validation/CrossDocumentVerificationService.java) — Added PIN+token address equivalence (`GJ` vs `Gujarat`) and 1-char OCR-confusable email equivalence (`5`/`s`, `0`/`o`, `1`/`l`/`i`).
- [FirmIdentityService.java](file:///e:/spring%20boot/Office-OCR/backend/src/main/java/com/officeocr/extraction/FirmIdentityService.java) — Rejected GST form-label noise strings in firm name resolution.
- [GuarantorFilenameClassifier.java](file:///e:/spring%20boot/Office-OCR/backend/src/main/java/com/officeocr/guarantor/GuarantorFilenameClassifier.java) — Added `ADDHAR` spelling support (`GUARANTOR_1_ADDHARCARD.pdf`).
- [GuarantorExtractionService.java](file:///e:/spring%20boot/Office-OCR/backend/src/main/java/com/officeocr/guarantor/GuarantorExtractionService.java) — Added honorific-invariant name comparison (`SHRI`), PIN-grouped address comparison, factual `GxBACKGROUND'` generation, and automatic background regeneration on confirmation/correction.
- [HtmlDocumentExtractor.java](file:///e:/spring%20boot/Office-OCR/backend/src/main/java/com/officeocr/html/HtmlDocumentExtractor.java) — Added CIBIL HTML `ACCOUNT SUMMARY` (`Total`, `Zero balance`, `Current`, `Overdue`) extraction and stripped report legends before historical overdue detection.
- [SessionRepository.java](file:///e:/spring%20boot/Office-OCR/backend/src/main/java/com/officeocr/repository/SessionRepository.java), [ProcessingSession.java](file:///e:/spring%20boot/Office-OCR/backend/src/main/java/com/officeocr/entity/ProcessingSession.java), [UploadedDocument.java](file:///e:/spring%20boot/Office-OCR/backend/src/main/java/com/officeocr/entity/UploadedDocument.java), [ProcessingSessionService.java](file:///e:/spring%20boot/Office-OCR/backend/src/main/java/com/officeocr/service/ProcessingSessionService.java), [SessionController.java](file:///e:/spring%20boot/Office-OCR/backend/src/main/java/com/officeocr/controller/SessionController.java), [ProcessingJobService.java](file:///e:/spring%20boot/Office-OCR/backend/src/main/java/com/officeocr/service/ProcessingJobService.java) — Implemented atomic disk persistence (`storage/sessions/<sessionId>.json`) across JVM restarts and verified Excel/TXT export endpoints.

### Python OCR Service (`OCR-Service/`)
- [engine.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/ocr/engine.py) — Enforced strict top-to-bottom, left-to-right reading-order sorting on PaddleOCR detected boxes.
- [internal_routes.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/api/internal_routes.py) — Added rotated KYC orientation recovery (90°/270°/180°) and blank-page skipping (`mean >= 248`).
- [pan_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/pan_extractor.py) — Added bilingual label prefixes (`[fe]ath[eo]r`), print-date skipping, mixed-case OCR noise rejection, banned label rejection, and `pan_new` post-PAN extraction.
- [aadhaar_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/aadhaar_extractor.py) — Prioritized Verhoeff-valid 12-digit Aadhaar over broken 16-digit VID fragments.
- [gst_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/gst_extractor.py) — Rejected form-label noise and handled wrapped `Address of Principal Place of\nBusiness`.
- [udyam_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/udyam_extractor.py) — Cleaned trailing OCR digits on enterprise name, reconstructed hyphen-wrapped email, and isolated NIC-5 column via token x-coordinates.
- [personal_cibil_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/personal_cibil_extractor.py) — Cleaned glued `CONSUMER NAME`, extracted `Control Number`, `Current Balance`, and `Overdue`.
- [personal_crif_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/personal_crif_extractor.py) — Extracted upper-right `Date of Request` (preserving `Date of Issue` in metadata), `CHM Ref #`, PROV2 & Consumer Base+ account summaries, and mobile/email contacts (stripping glued `Reported` prefix).
- [commercial_cibil_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/commercial_cibil_extractor.py) & [commercial_crif_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/commercial_crif_extractor.py) — Fixed Page-1 em-dash `Report Order Date`, clean reference numbers, `Short Name` stripping, and masked facility keys.
- [credit_facts_helper.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/credit_facts_helper.py) — Stripped legend/glossary sections before overdue/adverse detection.

### React Frontend (`frontend/`)
- [GuarantorSections.tsx](file:///e:/spring%20boot/Office-OCR/frontend/src/components/GuarantorSections.tsx) — Made status badges (`CONFLICT_PENDING`, `REVIEW_REQUIRED`, `DEFAULT`) clickable to open review modal, added `"View Source"` page preview, hid rejected confidence on unaccepted fields, and wired `onFieldUpdated` refresh.
- [useProcessingSession.ts](file:///e:/spring%20boot/Office-OCR/frontend/src/hooks/useProcessingSession.ts) — Added `localStorage` session restoration across browser refresh and `refreshSession()` helper.
- [UploadWorkspacePage.tsx](file:///e:/spring%20boot/Office-OCR/frontend/src/pages/UploadWorkspacePage.tsx) — Wired `onFieldUpdated={refreshSession}` and exposed `Export Excel`, `Export Notepad TXT`, `Draft Excel`, and `Draft TXT` buttons.

---

## 3. Before vs. After Extraction Results (13 Original Local Documents)

| Field | Baseline (Before) | After Fixes | Verification |
|---|---|---|---|
| `FNAME'` | `CONFLICT_PENDING` (`Additional trade names, if`) | `HASTI FOOD PROCESSING UNIT` | **PASS** |
| `FMOBNO'` | `9537153631` (redacted: `95******31`) | `95******31` | **PASS** |
| `FEMAILID'` | `ra***its6@yahoo.com` (OCR typo `s` for `5`) | `ra***it56@yahoo.com` | **PASS** |
| `FRADD'` / `FFADD'` | `CONFLICT_PENDING` / `MISSING` | Identical registered & derived factory address (`364290`) | **PASS** |
| `FGST'` / `FGSTDATE'` | `24BV******ZP` / `27-12-2022` | `24BV******ZP` / `27-12-2022` | **PASS** |
| `FPAN'` / `FUDYAM'` / `FUDYAMDATE'` | Populated | `BV******1C` / `UDYAM-GJ-05-0026694` / `17-12-2022` | **PASS** |
| `FCCIBIL'` / `FCDATE'` | `CMR-5` / `AMBIGUOUS` (`25-03-2026` p.8) | `CMR-5` / `23-03-2026` (p.1) | **PASS** |
| `FCRIF'` / `FCRIFDATE'` | `716` / `23-03-2026` | `716` / `23-03-2026` | **PASS** |
| `PROPPAN'` / `PROPDOB'` / `PROPAGE'` | `MISSING` / `MISSING` / `MISSING` | `BV******1C` / `29-10-1994` / `32` | **PASS** |
| `PROPADHAR'` | `INVALID` (16-digit VID fragment) | `XXXX XXXX 3441` (Verhoeff valid) | **PASS** |
| `PROPNAME'` / `PROPFANAME'` (Unit verified on rotated PAN p.3) | `MISSING` / `MISSING` | Direct `PanExtractor` on sorted PaddleOCR p.3: `AJAYKUMAR MAHENDRABHAI NAVAR` / `MAHENDRABHAI VALJIBHAI NAVAR` *(note: at `max_width=950` in E2E run, both were blank — see Blockers)* | **PARTIAL** |
| `PCIBIL'` / `PCIBILDATE'` | `MISSING` / `MISSING` | `762` / `23/03/2026` | **PASS** |
| `PCIBILBRIEF'` | `MISSING_DATA` | Generated (`762`, `23/03/2026`, `Rs.71,401/-`, no current overdue) | **PASS** |
| `PCRIF'` / `PCRIFDATE'` / `PCRIFBRIEF'` | `730` / `23/03/2026` / false overdue + legend noise | Verified `730` / `23/03/2026` / factual brief with zero legend noise when `PROPNAME'` resolves | **PASS** (when `PROPNAME'` present) |
| `G1NAME'` / `G1FANAME'` | `CONFLICT_PENDING` / wrong (self name) | `MAHENDRABHAI VALJIBHAI NAVAR` / `VALJIBHAI BHIKHABHAI NAVAR` | **PASS** |
| `G1ADHAR'` / `G1MOBNO'` | `MISSING` / `MISSING` | `XXXX XXXX 9595` / `95******31` | **PASS** |
| `G1ADD'` (Conflict Resolution) | `CONFLICT_PENDING` (non-clickable) | Resolved -> `CONFIRMED`, survived cold JVM restart | **PASS** |
| `G1BACKGROUND'` | `MISSING` | Generated factual summary (age 65, confirmed address, `12th`) | **PASS** |
| `G1CIBILBRIEF'` / `G1CRIFBRIEF'` | False overdue + missing HTML accounts | Generated (`5` total / `2` open / `Rs.25,90,382/-` / no overdue) | **PASS** |
| `G2NAME'` / `G2DOB'` / `G2ADD'` / `G2PAN'` | `G2ADD'` missing | All 4 extracted cleanly | **PASS** |
| `G2EMAILID'` / `G2MOBNO'` / `G2BACKGROUND'` | All 3 `MISSING` | `di***@gmail.com` / `94******40` / Generated factual summary (age 38) | **PASS** |
| `G2CIBILBRIEF'` / `G2CRIFBRIEF'` | False overdue + missing counts | Generated (`22` total / `4` open / `Rs.79,74,473/-` / no overdue) | **PASS** |

---

## 4. Build, Automated Tests, Persistence & Phase 7 Export Results

| Verification Check | Result | Measured Evidence |
|---|---|---|
| Java Spring Boot Build (`mvnw.cmd package -DskipTests`) | **PASS** | `JAVA_BUILD=0` |
| React TypeScript & Vite Build (`tsc --noEmit && vite build`) | **PASS** | `FE_BUILD=0` (`dist/assets/index-*.js` built in 2.00s) |
| Python `OCR-Service` Regression Suite (`pytest tests -q`) | **PASS** | `72 passed, 0 failed` |
| Offline Local Stack (`127.0.0.1:8000`, `:8080`, `:5173`) | **PASS** | All 3 services healthy locally without external APIs |
| Cold JVM Restart Persistence (`storage/sessions/*.json`) | **PASS** | Killed Java PID, started fresh JVM; `G1ADD'` (`CONFIRMED`), `G1QUALIFICATION'`, `G2QUALIFICATION'`, `G1BACKGROUND'`, `G2BACKGROUND'` restored intact |
| Phase 7 Final Excel Export (`GET /export?draft=false`) | **PASS** | `HASTI FOOD PROCESSING UNIT_2026-12-24.xlsx` — 1 sheet `DATA`, **88 rows** (`56` base + `16` G1 + `16` G2), **2 columns**, no header, trailing apostrophes preserved, `FRADD' == FFADD'` |
| Phase 7 Final Notepad TXT Export (`GET /export.txt?draft=false`) | **PASS** | `HASTI FOOD PROCESSING UNIT_2026-12-24.txt` — UTF-8 BOM (`true`), Windows CRLF (`true`), **88 physical lines**, tab-separated 2 columns (`all_2col=true`) |

---

## 5. Remaining Genuine Missing Fields & Blockers

### Genuinely Missing in Source Documents (Not Fabricated)
- `G1EMAILID'` — Not present in Guarantor 1 documents.
- `G2FANAME'`, `G2ADHAR'` — Guarantor 2 PAN and Aadhaar cards were not uploaded (only CIBIL/CRIF).

### Remaining Blockers
1. **Rotated Halftone PAN Card Resolution Sensitivity (`PAN_AADHAR_HASTI_FOOD.pdf` p.3):** With PaddleOCR box reading-order sorting active, direct extraction at `max_width=1150` passed 4/4 (`PROP_PAN`, `PROP_NAME = AJAYKUMAR MAHENDRABHAI NAVAR`, `PROP_FATHER_NAME = MAHENDRABHAI VALJIBHAI NAVAR`, `PROP_DOB`), whereas at `max_width=950` in the E2E run `PROPNAME'` and `PROPFANAME'` were missed (which also caused personal CRIF PAN-tolerance rejection when `PROPNAME'` was null). Raising the rotated-PAN-only crop width back to `1150` (with a tight bounding-box crop around the card before PaddleOCR to keep runtime fast) will stabilize `PROPNAME'`, `PROPFANAME'`, and `PCRIF*` together.
2. **Scanned Commercial CIBIL Section 8 & Noisy Aadhaar Address:** Scanned `CIBIL_HASTI_FOOD.pdf` p.5 OCR splits `WORKING`/`CAPITAL` (giving `-01-` instead of `2` facilities in `FCBRIEF'`), and scanned `PAN_AADHAR_HASTI_FOOD.pdf` p.1 mixes front-card OCR tokens into `PROPADD'`.
