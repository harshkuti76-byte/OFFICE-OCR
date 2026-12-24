# Repeated Missing Fields — Root-Cause & Live Verification Report

**Date:** 2026-12-23  
**Session Traced:** `c4353d88-0a9a-4945-ac92-59889dc5b2ae` (13 actual uploaded documents: 10 PDFs, 2 HTMLs, 1 JPEG — strictly offline, redacted values only).

---

## 1. Running Process Verification

- Confirmed running services on `127.0.0.1`:
  - Java Spring Boot (`:8080`, PID `20816`, started `2026-12-23 11:14:51`)
  - Python OCR-Service (`:8000`, PID `14248`, started `2026-12-23 11:15:25`)
  - React Vite (`:5173`, PID `32740`, started `2026-12-23 11:15:29`)
- **Action required after this fix:** Restart Python OCR-Service (`:8000`) and Java Spring Boot (`:8080`, using freshly built `Backend\target\office-ocr-backend-0.1.0.jar`) so the updated extractors execute live.

---

## 2. Exact Root Cause & Verified Fix for All 9 Missing Fields

| Row | Field Code | Actual Source Document | Failure Stage | Exact Root Cause Found | File & Fix Implemented | Live Verification Result (Redacted) |
|---|---|---|---|---|---|---|
| 9 | `FEMAILID'` | Commercial CIBIL (`914020af`), Commercial CRIF (`d70b2bf4`), Udyam (`5237e855`) | `EXTRACTOR_NOT_IMPLEMENTED` | Neither `commercial_cibil_extractor.py` nor `commercial_crif_extractor.py` extracted `FIRM_EMAIL` from `Address & Contact Details`, while Udyam OCR garbled `@`. | Added `FIRM_EMAIL` extraction in [commercial_cibil_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/commercial_cibil_extractor.py) (supporting `EMAILID` / `Email ID` / `Email` same/next-line, rejecting bank/bureau emails) and [commercial_crif_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/commercial_crif_extractor.py). | **FIXED** (`ra***@yahoo.com` matched from `EMAILID` next line) |
| 10 | `FRADD'` | Commercial CIBIL (`914020af`), Commercial CRIF (`d70b2bf4`) | `EXTRACTOR_NOT_IMPLEMENTED` | Neither `commercial_cibil_extractor.py` nor `commercial_crif_extractor.py` extracted `FIRM_REG_ADDRESS` from `Registered Office Address` / `Registered:`. | Added `FIRM_REG_ADDRESS` extraction in [commercial_cibil_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/commercial_cibil_extractor.py) and [commercial_crif_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/commercial_crif_extractor.py) with 6-digit PIN validation. | **PASS** — Extracted complete address (`RS NO 131/1P3 PLOT NO 2, NESVAD MAHUVA, BHAVNAGAR, GUJARAT, 364290`) from both Commercial CIBIL and Commercial CRIF |
| 11 | `FFADD'` | Derived from `FRADD'` | `DEPENDENCY_MISSING` | Upstream `FRADD'` was missing/corrupted, leaving `FFADD' = FRADD'` derivation without a valid source. | Restored clean `FRADD'` candidates above; `FieldMappingService` / `CandidateMergeService` derives `FFADD' = FRADD'` automatically. | **PASS** (derives identically from `FRADD'`) |
| 24 | `FCRIF'` | Commercial CRIF (`d70b2bf4`) | `LABEL_NOT_FOUND` / `VALIDATION_REJECTED` | `commercial_crif_extractor.py` block trigger omitted `"crif high mark score"`, and skipped line `"716 scororange:300:500 very Low"` due to `"range"`. | Added `"crif high mark score"` to block triggers in [commercial_crif_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/commercial_crif_extractor.py) and extracted leading standalone 3-digit score (`^\s*([3-8]\d{2}|900)\b`) before checking inline range legend. | **PASS** — Extracted `COMM_CRIF_SCORE = 716` |
| 42 | `PROPFANAME'` | PAN Card JPEG (`ac5322f8.jpeg`) | `LABEL_CONFUSED_AS_VALUE` | `pan_extractor.py` returned `"NAME"` for `PROP_NAME` and `"FATHER’S NAME"` (curly apostrophe `’`) for `PROP_FATHER_NAME` instead of the actual name lines below, which also broke downstream proprietor identity matching! | Added `_is_label_noise` in [pan_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/pan_extractor.py) normalizing curly apostrophes and rejecting label-only strings so positional PAN lines are selected. | **PASS** — Extracted `PROP_NAME` and `PROP_FATHER_NAME` (`VALJIBHAI BHIKHABHAI NAVAR`) cleanly |
| 51 | `PCIBIL'` | Personal CIBIL HTML (`e01782af.html`, `c57406b1.html`) | `LABEL_NOT_FOUND` | Both HTML files print `CREDITVISION® Score:745` / `751` (plus SVG gauge `300900745` / `300900751`) and `REPORT DATE&TIME:18/04/2026` (no spaces around `&`). Neither `cibil_layout.py` nor `HtmlDocumentExtractor.java` matched `CREDITVISION® Score:` or glued `DATE&TIME:`. | Updated [cibil_layout.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/cibil_layout.py) and [HtmlDocumentExtractor.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/html/HtmlDocumentExtractor.java) to match `CREDITVISION®?\s*Score\s*[:\-]\s*([3-8]\d{2}|900)`, SVG gauge `300900XXX`, and glued `REPORT DATE&TIME:`. | **PASS** — Extracted `745` (`18/04/2026`) and `751` (`16/04/2026`) |
| 54 | `PCRIF'` | Personal CRIF PDF (`4f89365d`) | `IDENTITY_MISMATCH` | Python extracted `748`, but Java rejected the personal CRIF report because PAN card `PROP_NAME` had extracted `"NAME"` instead of the actual proprietor name. | Fixed `pan_extractor.py` above so `ProprietorIdentityService` matches the proprietor's actual PAN + name cleanly. | **PASS** — Extracted `PERS_CRIF_SCORE = 748` |
| 55 | `PCRIFDATE'` | Personal CRIF PDF (`4f89365d`) | `LABEL_NOT_FOUND` (glued text) | `pypdf` extracted `Application ID:Date ofRequest:18-04-2026` with zero spaces before `Date ofRequest:`, so line-start label matching missed it completely. | Added inline glued regex `r"(?i)date\s*of\s*request\s*[:\-]?\s*(\d{1,2}[-/.]\d{1,2}[-/.]\d{4})"` in [personal_crif_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/personal_crif_extractor.py). | **PASS** — Extracted `PERS_CRIF_DATE = 18-04-2026` |
| 56 | `PCRIFBRIEF'` | Personal CRIF PDF (`4f89365d`) | `DEPENDENCY_MISSING` / `TABLE_PARSE_FAILED` | (1) `CHM Ref #:` had `Prepared For:` glued with zero spaces; (2) `"Current Balance History:"` falsely matched `"Current Balance"` → `"History"`; (3) horizontal CRIF `Account Summary` row (`5 2 0 2 3 0 25,90,382...`) was not parsed. | Fixed zero-space stop boundary in [personal_crif_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/personal_crif_extractor.py) & [credit_facts_helper.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/credit_facts_helper.py), ignored `"Current Balance History"`, and added horizontal `Account Summary` row parser. | **PASS** — `ref = BANK260418CR007174787`, `totalAccounts = 5`, `activeAccounts = 2`, `outstandingAmount = 25,90,382` |

---

## 3. Automated Test Results

- **Backend (`mvn clean test package -DskipTests=false -B`):** **PASS (`rc=0`)** — `BUILD SUCCESS`, all 77 tests green (0 failures, 0 errors, 1 skipped).
- **OCR-Service (`pytest tests -v`):** **PASS (`rc=0`)** — **73 passed, 0 failed**.

