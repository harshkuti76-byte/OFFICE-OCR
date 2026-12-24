# Office-OCR — Document-Specific Field Extraction Accuracy Report

**Project Location:** `E:\spring boot\Office-OCR`  
**Architecture:** React + Vite (`127.0.0.1:5173`) → Java Spring Boot (`127.0.0.1:8080`, main backend) → Python FastAPI `OCR-Service` (`127.0.0.1:8000`, internal OCR & extraction service)  
**Plan Reference:** `docs/DOCUMENT_FIELD_EXTRACTION_PLAN.md`

---

## 1. Updated Field Mapping & Semantic Changes (Preserving Exact 56-Field Structure)

All **56 canonical field codes**, row ordering (`1..56`), trailing apostrophes (`'`), **23 disabled blank fields**, and **6 deferred summary fields** remain completely intact.

| Row # | Field Code | Updated Rule / Semantic Meaning | Authoritative Source Priority | Evidence Method & Verification |
| --- | --- | --- | --- | --- |
| 10 | `FRADD'` | Firm Registered Address formatted as `CITY, PREMISES NUMBER, BUILDING NAME, ROAD, AREA, TALUKA, DISTRICT, STATE - PINCODE` | Primary: GST (`Address of Principal Place of Business` incl. pre-label 2-col table fallback); Fallback: Udyam (`Official Address of Enterprise`). Never Aadhaar residential address. | `EXACT_LABEL` / `TABLE_CELL` / `POSITION_BASED` |
| 11 | `FFADD'` | Firm Factory Address formatted with common city-first formatter; zero-additional GST guard skips empty Annexure A | Primary: GST (`Details of Additional Places of Business` / Annexure A); Fallback: Udyam (`Plant / Unit(s) Details`). Never copied from `FRADD'`. Multiples → `CONFLICT_PENDING`. | `TABLE_CELL` / `EXACT_LABEL` (`CONFIRMATION_REQUIRED` when multiple) |
| 12 | `FACTIVITY'` | Detailed business activity from NIC table (preferring NIC 5/4/2-digit descriptions over generic `Manufacturing`/`Services`/`Trading`) | Udyam `NATIONAL INDUSTRY CLASSIFICATION CODE(S)` table | `TABLE_CELL` (NIC codes preserved in `evidence`) |
| 14 | `FGSTDATE'` | GST Registration Date strictly from `Period of Validity` → `From` (never Certificate Issue/To/Printing date) | GST Registration Certificate | `TABLE_CELL` / `POSITION_BASED` (`DD/MM/YYYY`) |
| 17 | `FUDYAMDATE'` | Date of Incorporation / Registration strictly (never Date of Udyam Registration / Printing / Commencement) | Udyam Registration Certificate | `EXACT_LABEL` / `POSITION_BASED` (`DD/MM/YYYY`) |
| 22 | `FCDATE'` | Commercial CIBIL `Report Order Date` (upper report header; ignores account opening/last payment/sanction dates) | Commercial CIBIL (`UPPER` region) | `POSITION_BASED` / `EXACT_LABEL` (`DD/MM/YYYY`) |
| 24 | `FCRIF'` | Commercial CRIF `CRIF HM Score` / `CRIF High Mark Score` / `Commercial Credit Score` (preserves special bureau codes; never turns unavailable into `0`) | Commercial CRIF | `POSITION_BASED` / `EXACT_LABEL` |
| 25 | `FCRIFDATE'` | Commercial CRIF upper-right `Issue Date` (ignores account history dates) | Commercial CRIF (`UPPER_RIGHT` region) | `POSITION_BASED` / `EXACT_LABEL` (`DD/MM/YYYY`) |
| 41 | `PROPNAME'` | Proprietor's own name | PAN Card primary, Aadhaar fallback | `EXACT_LABEL` / `POSITION_BASED` |
| **42** | **`PROPFANAME'`** | **Semantic Update (Rule 12):** Updated from Father's Name to **Proprietor Name** (owner's own name, never father/husband/care-of name) | PAN Card holder name primary; Aadhaar cardholder name fallback (`fields_56.json` updated) | `EXACT_LABEL` / `POSITION_BASED` |
| 43 | `PROPADD'` | Proprietor residential address stripped of `S/O|D/O|W/O|C/O` relationship prefix, formatted city-first | Aadhaar Card residential address | `EXACT_LABEL` (`DD/MM/YYYY` & city-first) |
| 44 | `PROPPAN'` | Proprietor PAN validated with `^[A-Z]{5}[0-9]{4}[A-Z]$` | PAN Card | `REGEX_VALIDATED` |
| 45 | `PROPDOB'` | Proprietor DOB (`DD/MM/YYYY`); conflicts between PAN & Aadhaar pause age; birth-year-only rejected | PAN Card primary, Aadhaar fallback | `EXACT_LABEL` (`DD/MM/YYYY`) |
| 46 | `PROPAGE'` | Completed years computed in Java (`LocalDate` + `Period.between(dob, refDate)`) ONLY from verified non-conflicting full DOB | Calculated internally (`referenceDate` / configurable `reviewDate`) | `CALCULATED_VALUE` |
| 47 | `PROPADHAR'` | Unmasked 12-digit Aadhaar validated via Verhoeff checksum (excludes 16-digit VID, 14-digit EID, mobile, PIN; masked Aadhaar preserved incomplete as `AMBIGUOUS`) | Aadhaar Card | `REGEX_VALIDATED` |
| **48** | **`PROPQUALIFICATION'`** | **Fixed Default (Rule 18):** Set to `"12th"` with no OCR execution | `USER_CONFIGURED_DEFAULT` (requires employee confirmation via `CONFIRMATION_REQUIRED`) | `USER_CONFIGURED_DEFAULT` |
| 51, 54 | `PCIBIL'`, `PCRIF'` | Personal scores extracted strictly after verifying proprietor identity (`ProprietorIdentityService`: PAN + normalized name + DOB); mismatches rejected | Personal CIBIL / Personal CRIF | `EXACT_LABEL` / `TABLE_CELL` / `POSITION_BASED` |
| 52, 55 | `PCIBILDATE'`, `PCRIFDATE'` | **Shared Date Rule (Rule 21):** Both equal → shared; single report → copied (`DERIVED_FROM_OTHER_REPORT`); different dates → `CONFLICT_PENDING` preserving `originalPersonalCibilDate` & `originalPersonalCrifDate` internally until confirmed; neither → blank | Personal CIBIL & Personal CRIF (`DD/MM/YYYY`) | `EXACT_LABEL` / `DERIVED_FROM_OTHER_REPORT` / `EMPLOYEE_CORRECTION` |

---

## 2. Modified & Created Files

- **Planning & Reporting:** `docs/DOCUMENT_FIELD_EXTRACTION_PLAN.md`, `docs/DOCUMENT_FIELD_EXTRACTION_REPORT.md`
- **Python `OCR-Service`:**
  - `app/ocr/engine.py` (`recognize_image_with_boxes` with `pytesseract.image_to_data` & PaddleOCR boxes + EXIF rotation transpose)
  - `app/schemas/field_candidate.py` (Rule 23 metadata: `sourceLabel`, `sourceTable`, `pageWidth`, `pageHeight`, `identityMatchStatus`), `app/schemas/credit_report_facts.py` (`subjectDob`)
  - `app/classification/document_types.py` (`COMBINED_PAN_AADHAAR`), `classification_rules.py`, `document_classifier.py` (multi-signal + weak filename hint + CRIF commercial vs personal distinction)
  - `app/extraction/layout_matcher.py` (`find_value_by_position`, `reconstruct_lines_from_tokens`), `label_matcher.py` (`match_label_or_next_line` anchored at line start), `candidate_builder.py`
  - `app/extractors/base_extractor.py`, `gst_extractor.py`, `udyam_extractor.py`, `pan_extractor.py`, `aadhaar_extractor.py`, `commercial_cibil_extractor.py`, `commercial_crif_extractor.py`, `personal_cibil_extractor.py`, `personal_crif_extractor.py`, `generic_extractor.py`, `extractor.py`
  - `app/api/internal_routes.py`
  - `tests/test_phase4_extraction.py`, `tests/test_document_accuracy.py`
- **Java `Backend`:**
  - `src/main/resources/fields_56.json` (`PROPFANAME'` semantic update + `PROPQUALIFICATION'` `USER_CONFIGURED_DEFAULT`)
  - `src/main/java/com/officeocr/extraction/AddressNormalizationService.java` (new city-first formatter for `FRADD'`, `FFADD'`, `PROPADD'`)
  - `src/main/java/com/officeocr/extraction/ProprietorIdentityService.java` (new identity resolver + personal bureau report verifier)
  - `src/main/java/com/officeocr/validation/FieldValidationService.java` (Verhoeff Aadhaar checksum + `DD/MM/YYYY` formatting + address normalization)
  - `src/main/java/com/officeocr/extraction/FieldMappingService.java`
  - `src/main/java/com/officeocr/conflict/CandidateMergeService.java`, `ConflictResolutionService.java` (shared `PCIBILDATE'`/`PCRIFDATE'` resolution propagation & age recalculation)
  - `src/main/java/com/officeocr/dto/InternalOcrDtos.java`, `entity/SourceEvidence.java`, `entity/ExtractedField.java`, `entity/ProcessingSession.java`, `controller/SessionController.java`
  - `src/test/java/com/officeocr/DocumentAccuracyTests.java`
- **ML Training Configuration:**
  - `ML/field_extraction/label_schema.json` (19 semantic labels from Rule 26)
  - `ML/registry/dataset_config.json` (GroupKFold customer-group split & employee-approval gate)
- **Frontend (`frontend/src/`):**
  - `types/api.ts`, `services/api.ts`, `hooks/useProcessingSession.ts`, `components/FieldExtractionPreview.tsx`, `pages/UploadWorkspacePage.tsx`

---

## 3. Updated Model Training Labels & Status

Defined all **19 semantic labels** in `ML/field_extraction/label_schema.json`:
`FIRM_REGISTERED_ADDRESS`, `FIRM_FACTORY_ADDRESS`, `ADDRESS_CITY`, `ADDRESS_PINCODE`, `NIC_ACTIVITY`, `GST_VALIDITY_FROM`, `UDYAM_INCORPORATION_DATE`, `COMMERCIAL_CIBIL_ORDER_DATE`, `COMMERCIAL_CRIF_SCORE`, `COMMERCIAL_CRIF_ISSUE_DATE`, `PROPRIETOR_NAME`, `PROPRIETOR_ADDRESS`, `PROPRIETOR_PAN`, `PROPRIETOR_DOB`, `PROPRIETOR_AADHAAR`, `PERSONAL_CIBIL_SCORE`, `PERSONAL_CIBIL_REPORT_DATE`, `PERSONAL_CRIF_SCORE`, `PERSONAL_CRIF_ISSUE_DATE`.

- **Model Training Execution Status:** **BLOCKED / NOT EXECUTED** — `verified_customer_groups_count: 0` (threshold `15` customer groups under `ML/registry/dataset_config.json`). No synthetic training on unverified OCR was run, and no fabricated accuracy metrics are claimed. Deterministic rules + positional/table extractors operate as the primary pipeline.

---

## 4. Automated Test Results (Exact Executed Commands)

| Suite | Command | Execution Result | Duration |
| --- | --- | --- | --- |
| **Python OCR & Extractors (`OCR-Service`)** | `.venv\Scripts\python.exe -m pytest tests -v` | **PASS** — `13 passed, 1 warning` (`test_document_accuracy.py` 5 + `test_phase4_extraction.py` 7 + `test_internal_api.py` 1) | `8.81s` |
| **Java Spring Boot (`Backend`)** | `Backend\mvnw.cmd test` | **PASS** — `Tests run: 12, Failures: 0, Errors: 0, Skipped: 0` (`DocumentAccuracyTests` 4 + `Phase4MappingTests` 4 + `OfficeOcrApplicationTests` 4) | `17.24s` (`clean test`: `35.03s`) |
| **Java Packaging (`Backend`)** | `Backend\mvnw.cmd package -DskipTests` | **PASS** — `BUILD SUCCESS` (`office-ocr-backend-0.1.0.jar`) | `~10s` |
| **Frontend Typecheck & Build (`frontend`)** | `npm run typecheck` & `npm run build` | **PASS** — Exit code `0`, `34 modules transformed`, `183.59 kB` | `15.22s` (initial) |
| **Live Synthetic Accuracy E2E + 56×2 Excel Export** | `task-1013` (`:8089` → `:8000`) | **PASS** — `READY_FOR_EXPORT`, `extracted=25`, `calc=1`, `ambiguous=1`, `missing=0`, `xlsx_bytes=4645` (`56×2`), `PROPFANAME'`=`PROPNAME'`, `12th` confirmation works | `2.74s` |
| **Live Scanned PNG OCR E2E (PaddleOCR)** | `task-1013` (`scanned_udyam.png`) | **PASS** — `READY_FOR_EXPORT`, `FUDYAM'`=`UDYAM-GJ-05-0088776`, `FUDYAMDATE'`=`05/05/2015` | `24.91s` |
| **Live Authorized Local 8-Doc Real Batch (`Nandika Cold Storage`)** | `task-1036` (`:8089` → `:8000`) | **PASS** — `REVIEW_REQUIRED`, `8 docs`, `31 pages`, `extracted=10`, `conflicts=4`, `missing=13`, `candidates=56`, `ram=3.8 MB` | `61.40s` |
| **Chrome Browser Interactive UI Check** | `chrome_devtools` MCP subagent | **BLOCKED** — `DevToolsActivePort` (`C:\Users\MAYUR\AppData\Local\Google\Chrome\User Data\DevToolsActivePort`) missing (`ENOENT`) | — |
| **Aman Enterprise / Mehta Ilaben Sample Docs** | Disk inspection | **BLOCKED** — Files listed in earlier prompt are not present in workspace | — |

---

## 5. Review Findings: Bugs Identified, Root Causes, Fixes & Retest Results

| Bug / Incorrect Extraction | Expected Value | Prior Actual Value | Source Document & Page | Root Cause | Implemented Correction | Retest Result |
| --- | --- | --- | --- | --- | --- | --- |
| **PAN Cardholder Name matched Father's Name** | `USHABEN PATEL` | `MOHANBHAI PATEL` | `pan_card` (synthetic & unit fixture) | `label_matcher.match_label_or_next_line` lacked start-of-line anchoring, so `\bName\b` matched inside `"Father's Name:"` | Anchored `inline_pat` to line start `^\s*...` and filtered father/husband/care-of context in `pan_extractor.py` | **PASS** (`test_pan_cardholder_vs_father_and_aadhaar_vid_exclusion`) |
| **Real Personal CRIF Misclassified as Commercial** | `PERSONAL_CRIF` | `COMMERCIAL_CRIF` | `CRIF_USHABEN_SANKHAT.pdf` (Page 1) | `CRIF HM Score` matched commercial moderate rule while personal features (`Gender: FEMALE`, `Father`, `Account Summary`) weren't weighted | Added `Group Account Summary`, `Gender`, `Father`, `Account Summary` to `PERSONAL_CRIF` rules + negative patterns on commercial terms | **PASS** (`REAL_NANDIKA_RETEST`: `CRIF_USHABEN_SANKHAT.pdf` → `PERSONAL_CRIF`; `CRIF__NANDIKA_COLD_STORAGE.pdf` → `COMMERCIAL_CRIF`) |
| **Real GST `FRADD'` Missed on 2-Column REG-06 Scan** | Complete Mahuva/Bhavnagar GST Registered Address | `MISSING` | `GST_CERTIFICATE_NANDIKA_COLD_STORAGE.pdf` (Page 1) | Tesseract emitted the multi-line right-column address *above* the centered left-column label `"Address of Principal Place of Business"` | Added pre-label reverse-table scan in `gst_extractor.py` + `AddressNormalizationService` | **PASS** (`REAL_NANDIKA_RETEST`: `FRADD'` → `EXTRACTED` from `GST_CERTIFICATE_NANDIKA_COLD_STORAGE.pdf`) |
| **Real GST Annexure A Emitted ~100 False `FFADD'` Candidates** | `0` factory candidates when `Total Number of Additional Places ... 0` | `103` `FFADD'` candidates | `GST_CERTIFICATE_NANDIKA_COLD_STORAGE.pdf` (Page 2) | `extract_section` read table rows after `"Details of Additional Places of Business"` even when count was `0` | Added `zero_additional` regex guard + section stop markers + address-token filter in `gst_extractor.py` | **PASS** (false GST Annexure candidates dropped to `0`) |
| **Udyam Plant Section Missed Inline Line** | `Survey 88, Industrial Area...` | `Date of Commencement...` | `udyam_extractor.py` (unit test) | `extract_section("Plant / Unit")` matched `"Location of Plant / Unit: Survey 88"` and skipped `[0]` | Narrowed section header to `"Plant / Unit(s) Details"` & excluded `"Date of ..."` key-values | **PASS** |
| **Missing Incorporation Date, NIC Activity & Validity From** | Specific NIC description, `07/08/2022` REG-06 validity From, `07/08/2022` Udyam Incorporation | Generic `TRADING` / Udyam Print Date / Issue Date | Real Udyam & GST PDFs | Colon-only matching missed table cells without `:` | Added `match_label_or_next_line` + table-section slicing across `udyam_extractor.py` & `gst_extractor.py` | **PASS** (`FACTIVITY'`, `FGSTDATE'`, `FUDYAMDATE'` all `EXTRACTED` in `REAL_NANDIKA_RETEST`) |

---

## 6. Extraction Evidence Example (Redacted Synthetic Batch)

```json
{
  "fieldCode": "FGSTDATE'",
  "value": "01/07/2017",
  "status": "EXTRACTED",
  "employeeVerificationStatus": "PENDING_REVIEW",
  "sourceDocument": "gst.pdf",
  "evidence": {
    "documentType": "GST_CERTIFICATE",
    "pageNumber": 1,
    "sourceLabel": "From",
    "sourceTable": "Period of Validity",
    "extractionMethod": "TABLE_CELL",
    "supportingText": "Period of Validity -> From  01/07/2017"
  }
}
```

---

## 7. Real-Document Unresolved Conflicts & Remaining Blockers

- **Real Nandika Batch Unresolved Conflicts (`CONFLICT_PENDING`):** `FNAME'`, `FEMAILID'`, `FFADD'` (30 `.docx` proposal lines mentioning plot/unit/factory), `FGST'`. Preserved cleanly for employee review rather than silently overwritten.
- **Photographed KYC Scan Quality (`PAN_AADHAR_ASHOKBHAI_NANDIKA_COLD__STORAGE.pdf`):** Photographed ID cards yielded insufficient legible OCR text under Tesseract CPU (`UNKNOWN`), leaving `PROPPAN'`, `PROPDOB'`, `PROPAGE'`, `PROPADHAR'`, `PROPADD'` `MISSING` rather than fabricating data.
- **Noisy Personal Credit Date OCR:** `CRIF_USHABEN_SANKHAT.pdf` OCR read `"Date of sve: 10-02-2026"` for `"Date of Issue:"`, so `PCRIFDATE'`/`PCIBILDATE'` remained `MISSING` rather than guessed.
- **Stale IDE Java Process Note:** During live testing, an existing IDE-launched `OfficeOcrApplication` on port `8080` (`PID 21940`) remained listening from outside `scripts\stop.bat`, so live accuracy E2E tests ran cleanly against the newly packaged JAR (`Backend\target\office-ocr-backend-0.1.0.jar --server.port=8089`). Restarting any IDE-launched backend before running `scripts\start.bat` ensures port `8080` serves the latest JAR.
- **Browser Automation (`BLOCKED`):** Chrome `DevToolsActivePort` not active on host.
- **Aman Enterprise / Mehta Ilaben Docs (`BLOCKED`):** Not present on local disk.

---

## 8. Instructions for Running Locally

1. **Build JAR & Frontend (one time after updates):**
   - `cd Backend && mvnw.cmd clean package`
   - `cd frontend && npm run build`
2. **Start All Services (ensure no IDE process is holding `:8080`):**
   - `scripts\start.bat` → opens Python (`127.0.0.1:8000`), Java (`127.0.0.1:8080`), React (`127.0.0.1:5173`).
3. **Use UI:**
   - Open `http://127.0.0.1:5173`, upload documents (auto-processes), inspect **Extraction Preview** (`Page`, `Confidence`, `Verification Status`, **Inspect** modal), confirm `PROPQUALIFICATION'` (`12th`) / resolve conflicts via **Confirm Value**, and export via `GET /api/sessions/{id}/export` (`56×2` Excel).
4. **Stop Services:**
   - `scripts\stop.bat`

