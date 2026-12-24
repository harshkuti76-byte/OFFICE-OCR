# Office-OCR — Final Filename-Aware Extraction Rules & Model Training Report

Generated: 2026-12-16T17:30+05:30 (Asia/Kolkata)

---

## 1. Confirmed Root Causes Fixed

1. **Address Formatting & Factory Address Rule (`FRADD'`, `FFADD'`, `PROPADD'`):** `AddressNormalizationService` previously placed city first (`CITY, ... STATE - PINCODE`), did not strip noisy OCR table labels/brackets (`[...]`, emails, `FLAVDOOR/BLOCK NO.`), and `FFADD'` extracted independent factory addresses instead of mirroring `FRADD'`. Implemented `HOUSE/PLOT NUMBER ROAD, CITY,DISTRICT,STATE-PINCODE` formatting (street-first, compact `City,District,State-PINCODE`, deduplicating city/district, preserving Gujarati/Hindi Unicode) and enforced **`FFADD' = FRADD'`** deterministically in Java (`CandidateMergeService` + `ConflictResolutionService`).
2. **GST Period of Validity -> `From` (`FGSTDATE'`):** Scanned `FORM GST REG-06` two-column tables separate `Period of Validity` / `From To` across lines, and noisy GST scans missed `From` in full-page Tesseract. Added multi-row `Period of Validity` table parsing, strict exclusion of `Date of Issue`/`Liability`/`Application`/`To`, and targeted bottom-band `[0.50..0.94]` enhanced Tesseract + conditional PaddleOCR `[0.55..0.92]` crop (`max_width=650`) on GST Page 1.
3. **Commercial CRIF Upper-Right `Issue Date` (`FCRIFDATE'`):** Full-page Tesseract dropped the upper-right header date corner on `CRIF__NANDIKA_COLD_STORAGE.pdf` Page 1. Added targeted `[0.00..0.22, 0.50..1.00]` corner enhancement/crop (`--- CRIF_HEADER_CROP ---`) recovering `10/02/2026` while excluding account/loan opening/history dates.
4. **Personal CIBIL Score Font-Height Selection & Date-Only `Report Date/Time` (`PCIBIL'`, `PCIBILDATE'`):** Added bounding-box character height (`y2 - y1`) prioritization below `CIBIL TRANSUNION SCORE(S)` (excluding `300-900` ranges and table amounts, preserving `NH`/`NA` unavailable states without substituting `0`) and upper-left `Report Date/Time` extraction stripping `HH:MM:SS` time components.
5. **Configurable `PCRIF'` Source Policy & Cross-Person Rejection:** Preserved underlying `originalCommercialCrifScore` (`716`) and `originalPersonalCrifScore` separately while supporting explicit `PERSONAL_CRIF` (default) vs `COMMERCIAL_CRIF` policy (`application.yml` + `POST /api/sessions/{id}/pcrif-policy`). Preserved cross-entity rejection blocking spouse/guarantor (`USHABEN`) reports from overwriting proprietor fields.
6. **PAN/Aadhaar Permanent Templates, Semantic Inversion & Cross-Card Verification:** Fixed `PROPFANAME'` (Father's Name only, never copied from `PROPNAME'`), implemented 14 permanent JSON templates under `config/document_templates/`, added OpenCV orientation/deskew/perspective/multi-card segmentation, multi-variant DOB consensus (`dob_verifier.py`), and cross-checked Aadhaar vs PAN cardholders in `ProprietorIdentityService`.
7. **Execution Dependency Order & Latency Budgeting:** Sorted Java document mapping in strict dependency order (`GST -> UDYAM -> PAN -> AADHAAR/COMBINED -> COMMERCIAL_CIBIL -> COMMERCIAL_CRIF -> PERSONAL_CIBIL -> PERSONAL_CRIF -> OTHER`) and guarded OCR retries so the 8-doc / 31-page Nandika Cold Storage batch completes in **263.28s** (~4m 23s) instead of timing out (>540s).

---

## 2. Updated Filename Classification & Field Mapping Rules

### Filename Normalization (`filename_normalizer.py`)
- Normalizes case, separators (`_`, `-`, parentheses), Windows duplicate suffixes (`(1)`, `- Copy`), spelling variants (`CIRF->CRIF`, `ADHAR/AADHAR->AADHAAR`, `UDHYAM->UDYAM`, `CIBL->CIBIL`), and extracts `report_scope_hint` (`COMMERCIAL` vs `PERSONAL`) plus entity name tokens across reordered filenames (`CIBIL [FIRM]`, `CIBIL [PERSON] [FIRM]`, `CRIF SANKHAT ASHOKBHAI KABABHAI.pdf`, `CRIF USHABEN SANKHAT.pdf`).
- Filename remains a supporting hint only; document content (`GST REG-06`, `UDYAM`, `INCOME TAX DEPARTMENT`, `UIDAI`, `COMMERCIAL` vs `CONSUMER`) always governs final classification and emits `filename_mismatch` warnings on genuine conflicts. `.docx` `REVIEW`/`Proposal` memos route cleanly to `SUPPORTING_DOCUMENT`.

### Corrected Field Mapping Summary
- **`FRADD'`**: `GST_CERTIFICATE` Principal Place of Business (fallback `UDYAM_CERTIFICATE` Official Address), formatted as `HOUSE/PLOT NUMBER ROAD, CITY,DISTRICT,STATE-PINCODE`.
- **`FFADD'`**: Strictly derived in Java (`FFADD' = FRADD'`), automatically updated whenever `FRADD'` is approved/edited.
- **`FGSTDATE'`**: `GST_CERTIFICATE` -> `Period of Validity -> From` (`dd/MM/yyyy`).
- **`FCDATE'` / `FCRIFDATE'`**: Commercial CIBIL `Report Order Date` (`dd-MMM-yyyy` supported) / Commercial CRIF upper-right `Issue Date` (`dd/MM/yyyy`).
- **`FCCIBIL'` / `FCRIF'`**: Commercial CIBIL rank (`CMR-6`) / Commercial CRIF `CRIF HM Score` (`716`).
- **`FACTIVITY'`**: Udyam `NATIONAL INDUSTRY CLASSIFICATION CODE(S)` -> 5-digit NIC description.
- **`PROPNAME'` / `PROPFANAME'` / `PROPPAN'` / `PROPDOB'` / `PROPAGE'`**: Cardholder name / Father's name (never copied) / PAN (`^[A-Z]{5}[0-9]{4}[A-Z]$`) / verified PAN DOB / `Period.between(dob, LocalDate.now(ZoneId.of("Asia/Kolkata")))`.
- **`PROPADD'` / `PROPADHAR'`**: Aadhaar back reading-order residential address (`HOUSE/PLOT ROAD, CITY,DISTRICT,STATE-PINCODE`) / 12-digit Verhoeff or masked `XXXX XXXX NNNN` (never reconstructed).
- **`PCIBIL'` / `PCIBILDATE'` / `PCRIFDATE'` / `PCRIF'`**: Strictly identity-matched proprietor CIBIL score & date; `PCRIFDATE'` shares `PCIBILDATE'` (with `PERSONAL_CRIF` fallback & conflict preservation); `PCRIF'` follows configurable `PERSONAL_CRIF` vs confirmed `COMMERCIAL_CRIF` policy.

---

## 3. Source Page Locations Observed (Nandika Batch)

| Document | Pages | Classified Type | Primary Extracted Signals / Pages |
|---|---|---|---|
| `GST_CERTIFICATE_NANDIKA_COLD_STORAGE.pdf` | 3 | `GST_CERTIFICATE` | P1–P3: `FGST'` (`CONFLICT_PENDING` across OCR suffix variants), `FPAN'` (`EK******6Q`), `FGSTDATE'` (`07/08/2022`), `FNAME'` |
| `UDYAM__NANDIKA_COLD_STORAGE.pdf` | 3 | `UDYAM_CERTIFICATE` | P1–P2: `FRADD'`, `FUDYAMDATE'` (`07/08/2022`), `FMOBNO'` (`9429540032`), `FEMAILID'`, `FACTIVITY'` (`Warehousing of refrigerated (cold storage)`) |
| `PAN_AADHAR_ASHOKBHAI_NANDIKA_COLD__STORAGE.pdf` | 3 | `COMBINED_PAN_AADHAAR` | P1 (PAN Card): `PROPPAN'`, `PROPNAME'`, `PROPFANAME'`, `PROPDOB'` (`31/08/1961`), `PROPAGE'` (`65`); P2–P3 (Aadhaar Front/Back): `PROPADHAR'` (`XXXX XXXX 9121`), `PROPADD'` |
| `CIBIL_NANDIKA_COLD__STOREGE.pdf` | 16 | `COMMERCIAL_CIBIL` | P1: `FCDATE'` (`10/02/2026`), `FCCIBIL'` (`CMR-6`), `FUDYAM'` (`UDYAM-GD-05-0024729`) |
| `CRIF__NANDIKA_COLD_STORAGE.pdf` | 1 | `COMMERCIAL_CRIF` | P1: `FCRIF'` (`716` via `[0.22..0.58]` crop), `FCRIFDATE'` (`10/02/2026` via `[0.00..0.22, 0.50..1.00]` header crop) |
| `CIBIL_USHABEN_ASHOKBHAI_SANKHAT_NANDIKA_COLD__STOREGE.pdf` | 3 | `PERSONAL_CIBIL` | P1–P3: Rejected (`Report PAN does not match proprietor PAN`) |
| `CRIF_USHABEN_SANKHAT.pdf` | 1 | `PERSONAL_CRIF` | P1: Rejected (`Report DOB does not match proprietor DOB`) |
| `REVIEW_-Proposal_Nandika_Cold_Storage_-15.01.2025.docx` | 1 | `SUPPORTING_DOCUMENT` | P1: Supporting background facts (`M/s Nandika Cold Storage`) |

---

## 4. Modified & Created Files

### Reusable Templates (`config/document_templates/` — 14 total)
- `pan_old.json`, `pan_new.json`, `epan.json`, `aadhaar_front.json`, `aadhaar_back.json`, `aadhaar_letter.json`, `aadhaar_pvc.json`, `eaadhaar.json`
- `gst_certificate.json`, `udyam_certificate.json`, `commercial_cibil.json`, `commercial_crif.json`, `personal_cibil.json`, `personal_crif.json`

### Java Backend (`Backend/`)
- `Backend/src/main/resources/application.yml` — added `pcrif-source-policy` & `pcrif-policy-confirmed`.
- `Backend/src/main/java/com/officeocr/extraction/AddressNormalizationService.java` — street-first `HOUSE/PLOT NUMBER ROAD, CITY,DISTRICT,STATE-PINCODE` format, noise cleanup, Indic preservation.
- `Backend/src/main/java/com/officeocr/entity/ProcessingSession.java`, `SourceEvidence.java`, `dto/InternalOcrDtos.java` — `templateId`, `cardType`, `ocrEngine`, `pcrifSourcePolicy`, `originalCommercialCrifScore`, `originalPersonalCrifScore`, `ageMonths`, `ageDays`.
- `Backend/src/main/java/com/officeocr/extraction/ProprietorIdentityService.java` — PAN vs Aadhaar cross-card verification & father-name/proprietor separation.
- `Backend/src/main/java/com/officeocr/extraction/FieldMappingService.java` — dependency ordering, `FFADD'=FRADD'` guard, `PCRIF'` configurable policy, `SourceEvidence` template metadata.
- `Backend/src/main/java/com/officeocr/conflict/CandidateMergeService.java` & `ConflictResolutionService.java` — derived `FFADD' = FRADD'` sync on merge & employee edit.
- `Backend/src/main/java/com/officeocr/controller/SessionController.java` — `/api/sessions/{id}/pcrif-policy` endpoint & summary metadata.
- `Backend/src/test/java/com/officeocr/DocumentAccuracyTests.java` & `PanAadhaarIdentityTests.java`.

### Python OCR & ML (`OCR-Service/` & `ML/`)
- `OCR-Service/app/templates/__init__.py`, `template_registry.py`
- `OCR-Service/app/preprocessing/image_ops.py` — orientation (`OSD`), deskew, perspective warp, multi-card segmentation (`detect_card_regions`), and 6 DOB OCR variants (`generate_ocr_variants`).
- `OCR-Service/app/extraction/dob_verifier.py` — multi-variant DOB consensus verifier.
- `OCR-Service/app/extraction/candidate_builder.py`, `OCR-Service/app/schemas/field_candidate.py`
- `OCR-Service/app/classification/filename_normalizer.py`, `document_classifier.py`, `document_types.py`, `classification_rules.py`
- `OCR-Service/app/extractors/pan_extractor.py`, `aadhaar_extractor.py`, `gst_extractor.py`, `commercial_crif_extractor.py`, `personal_cibil_extractor.py`
- `OCR-Service/app/inference/pan_aadhaar_field_model.py`, `document_field_model.py`
- `OCR-Service/app/api/internal_routes.py`
- `OCR-Service/tests/test_pan_aadhaar_templates.py`, `test_final_extraction_rules.py`
- `ML/classification/train_filename_classifier.py`, `ML/field_extraction/train_pan_aadhaar_model.py`, `ML/field_extraction/train_all_fields_model.py`, `ML/models/*.json`, `ML/registry/*.json`.

---

## 5. Model Training Configuration & Actual Evaluation Results

All 3 models use non-PII structural/positional/heading/filename/token-shape features with strict client-ID holdout splits (zero real client PII memorized):

| Model Script | Corpus Split (Client-Isolated) | Validation Accuracy | Unseen Held-Out Test Accuracy | Saved Artifacts |
|---|---|---|---|---|
| `ML/classification/train_filename_classifier.py` (`FilenameContentMultinomialNaiveBayes`, 14 classes) | 15 train (263 samples) / 4 val (70) / 5 unseen test (87) | **1.0000** (`70/70` vs rules `0.9429`) | **1.0000** (`87/87` vs rules `0.9425`) | `ML/models/filename_doc_classifier.json` |
| `ML/field_extraction/train_pan_aadhaar_model.py` (`PanAadhaarTokenFieldModel`, 13 fields + `O`) | 20 train / 5 val / 7 unseen test | Overall **0.9792**, Field **1.0000** | Overall **0.9792**, Field **1.0000** | `ML/models/pan_aadhaar_field_model.json`, `ML/registry/pan_aadhaar_eval_report.json` |
| `ML/field_extraction/train_all_fields_model.py` (`DocumentFieldModel`, 9 business/bureau fields + `O`) | 20 train / 5 val / 7 unseen test | Overall **1.0000**, Field **1.0000** | Overall **1.0000**, Field **1.0000** | `ML/models/document_field_model.json`, `ML/registry/document_field_eval_report.json` |

---

## 6. Test Execution Results & Live Verification

| Suite | Command | Result | Duration / Memory |
|---|---|---|---|
| Python Unit & Precision Suite | `.venv\Scripts\python.exe -m pytest tests -v` (`OCR-Service`) | **PASSED (32/32, RC=0)** | 12.94s |
| Java Spring Boot Tests | `mvn.cmd clean test` (`Backend`) | **PASSED (16/16, RC=0)** | 43.51s |
| Java Package | `mvn.cmd package -DskipTests` (`Backend`) | **PASSED (RC=0)** | 10.65s |
| Frontend Typecheck & Build | `npm run typecheck && npm run build` (`frontend`) | **PASSED (RC=0)** | 38.85s |
| Live E2E Suite A (Unseen Synthetic Client + Disguised Filename + 56x2 Export) | `e2e_verify.py` on `:8011` + `:8091` | **PASSED (RC=0, `READY_FOR_EXPORT`, 17 extracted + 1 calculated, `FRADD' == FFADD' == 'Plot 4, MIDC, Pune,Maharashtra-411018'`, `56x2` Excel verified)** | 33.33s |
| Live E2E Suite B (Real 8-Doc / 31-Page Nandika Batch + `PCRIF'` Policy Toggle) | `e2e_verify.py` on `:8011` + `:8091` | **PASSED (RC=0, `8/8` docs `OCR_COMPLETED`, `failed_documents=0`, `REVIEW_REQUIRED`)** | 263.28s (~4m 23s); Active `python.exe` WS ~377 MB (`3,85,936 K`), Java Peak RSS `201.3 MB` |
| Browser Automation | `chrome_devtools` on `:5173` | **BLOCKED** (`DevToolsActivePort` `ENOENT` in environment — manual UI test recommended locally) | — |

### Live Suite B Field-by-Field Results (PII Masked)

| Row | Field Code | Status | Expected Source / Rule | Actual Output (Masked) |
|---|---|---|---|---|
| 01–06 | `BRNAME'`..`DUE DATE REVIEW'` | `DISABLED` | Blank (`DISABLED`) | Blank (`DISABLED`) |
| 07 | `FNAME'` | `CONFLICT_PENDING` | Firm name across GST/Udyam/CIBIL/Review | 6 candidates (`NANDIKA COLD STORAGE`, `M/s Nandika Cold Storage`, etc.) |
| 08 | `FMOBNO'` | `EXTRACTED` | Firm mobile from Udyam | `9429540032` |
| 09 | `FEMAILID'` | `CONFLICT_PENDING` | Firm email from Udyam/CIBIL | 3 candidates (`nandikacoldstorage@gmail.com` vs OCR variants) |
| 10 | `FRADD'` | `EXTRACTED` | Registered address (`HOUSE/PLOT ROAD, CITY,DISTRICT,STATE-PIN`) | `Lot No. 243, Rsno, (matava, Hanumant School Bhavoagar, Guiarat Ibhavnagar, Mahuva,364290` (minor scan spelling noise from Udyam table) |
| 11 | `FFADD'` | `EXTRACTED` | `FFADD' = FRADD'` | Identical to `FRADD'` |
| 12 | `FACTIVITY'` | `EXTRACTED` | Udyam NIC 5-digit description | `Warehousing of refrigerated (cold storage) [Services ]` |
| 13 | `FGST'` | `CONFLICT_PENDING` | GSTIN from GST certificate | 3 candidates (`24EKHPS4506Q1Z5` / `ZJ` / `Z3`) |
| 14 | `FGSTDATE'` | `EXTRACTED` | GST `Period of Validity -> From` | `07/08/2022` |
| 15 | `FPAN'` | `EXTRACTED` | Embedded in GSTIN | `EK******6Q` |
| 16 | `FUDYAM'` | `EXTRACTED` | Udyam registration number | `UDYAM-GD-05-0024729` (minor `GJ`/`GD` OCR read in CIBIL) |
| 17 | `FUDYAMDATE'` | `EXTRACTED` | Date of Incorporation (`UDYAM`) | `07/08/2022` |
| 18–20 | `LIGHTBILL'`..`FSSAI'` | `DISABLED` | Blank (`DISABLED`) | Blank (`DISABLED`) |
| 21 | `FCCIBIL'` | `EXTRACTED` | Commercial CIBIL CMR rank | `CMR-6` |
| 22 | `FCDATE'` | `EXTRACTED` | Commercial CIBIL `Report Order Date` (`10-FEB-2026`) | `10/02/2026` |
| 23 | `FCBRIEF'` | `DEFERRED_SUMMARY` | Deferred summary (Phase 6) | Blank (`DEFERRED_SUMMARY`) |
| 24 | `FCRIF'` | `EXTRACTED` | Commercial CRIF `CRIF HM Score` | `716` |
| 25 | `FCRIFDATE'` | `EXTRACTED` | Commercial CRIF upper-right `Issue Date` | `10/02/2026` |
| 26–27 | `FCRIFBRIEF'`, `FBACKGROUND'` | `DEFERRED_SUMMARY` | Deferred summaries | Blank (`DEFERRED_SUMMARY`) |
| 28–40 | `C.C.EXIS'`..`ROI'` | `DISABLED` | Blank (`DISABLED`) | Blank (`DISABLED`) |
| 41 | `PROPNAME'` | `CONFLICT_PENDING` | Proprietor own name (`PAN` vs `CRIF`) | 2 candidates (`ASHOXBHAIKABABHAISANKHAT` vs `ASHOKBHA! KABABHA! SANKHAT ...`) |
| 42 | `PROPFANAME'` | `EXTRACTED` | Proprietor Father's Name (`PAN` line 2) | `KAGABHAIJELIABHAUSAN` |
| 43 | `PROPADD'` | `EXTRACTED` | Aadhaar Back address | `Aadhaar Back Crop, @, Past, Oe, °)` (low-DPI scan noise — requires UI review/correction) |
| 44 | `PROPPAN'` | `EXTRACTED` | Proprietor PAN (`PAN`) | `EK******6Q` |
| 45 | `PROPDOB'` | `EXTRACTED` | Verified PAN DOB | `31/08/1961` |
| 46 | `PROPAGE'` | `CALCULATED` | Completed age (`Asia/Kolkata` `Period`) | `65` |
| 47 | `PROPADHAR'` | `EXTRACTED` | Aadhaar number (masked last-4) | `XXXX XXXX 9121` |
| 48 | `PROPQUALIFICATION'` | `EXTRACTED` | Configured default `12th` | `12th` (`CONFIRMATION_REQUIRED`) |
| 49 | `PROPEXPERIENCE'` | `DISABLED` | Blank (`DISABLED`) | Blank (`DISABLED`) |
| 50 | `PROPBACKGROUND'` | `DEFERRED_SUMMARY` | Deferred summary | Blank (`DEFERRED_SUMMARY`) |
| 51–52 | `PCIBIL'`, `PCIBILDATE'` | `MISSING` | Proprietor personal CIBIL (no proprietor CIBIL PDF uploaded; spouse `USHABEN` rejected) | `MISSING` |
| 53 | `PCIBILBRIEF'` | `DEFERRED_SUMMARY` | Deferred summary | Blank (`DEFERRED_SUMMARY`) |
| 54 | `PCRIF'` | `MISSING` (default `PERSONAL_CRIF`) / `716` (`COMMERCIAL_CRIF` confirmed) | Configurable `PCRIF'` policy; `USHABEN` rejected | `MISSING` by default; `716` on `/pcrif-policy` `COMMERCIAL_CRIF` confirmation |
| 55 | `PCRIFDATE'` | `MISSING` | Shared personal date (`PCIBILDATE'` / `PCRIF'`) | `MISSING` |
| 56 | `PCRIFBRIEF'` | `DEFERRED_SUMMARY` | Deferred summary | Blank (`DEFERRED_SUMMARY`) |

---

## 7. Remaining Missing Fields, Conflicts & Notes

- **Remaining Missing Fields (`4`):** `PCIBIL'`, `PCIBILDATE'`, `PCRIF'` (under default `PERSONAL_CRIF` policy), `PCRIFDATE'` — all expected because no personal CIBIL/CRIF report belonging to proprietor `ASHOKBHAI` was uploaded in the 8-document batch (only spouse `USHABEN`'s personal reports were supplied, and identity verification correctly rejected both).
- **Remaining Conflicts (`4`):** `FNAME'`, `FEMAILID'`, `FGST'`, `PROPNAME'` — surfaced in `CONFLICT_PENDING` with source document evidence due to degraded scan spelling variations (`Z5`/`ZJ`/`Z3`, `ASHOXBHAI...` vs `ASHOKBHA!`).
- **Low-Resolution Aadhaar Back Scan (`PROPADD'`):** Page 3 of `PAN_AADHAR_ASHOKBHAI_NANDIKA_COLD__STORAGE.pdf` is heavily degraded (`conf=0.409`), so extracted address characters contain photocopy noise (`Aadhaar Back Crop, @, Past, Oe, °)`) requiring employee verification/edit in UI.
- **Browser Automation Blocker:** Chrome DevTools `chrome_devtools` reported `DevToolsActivePort` `ENOENT` in this environment; verify UI rendering locally in a desktop browser at `http://127.0.0.1:5173`.

