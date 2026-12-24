# Office-OCR — Repeated Missing Fields Root-Cause & Live Debugging Report

**Date:** 2026-12-23  
**Scope:** End-to-end root-cause debugging of the 5 repeatedly missing proprietor fields (`PROPFANAME'`, `PCIBIL'`, `PCRIF'`, `PCRIFDATE'`, `PCRIFBRIEF'`) + live process/service audit + diagnostic reason codes. Strictly offline, zero external AI APIs, zero PDFBox, redacted values only.

---

## 1. Live Service & Process Audit

- Discovered **two competing Python Uvicorn processes** bound to `127.0.0.1:8000` (`PID 21040` from `.venv` and `PID 30516` from `C:\Python311\python.exe`), which caused live OCR jobs to hang/stall behind queued requests.
- **Required action:** Stop **both** running `python.exe` uvicorn processes and `java.exe`, then start a **single** `.venv` Uvicorn instance on `127.0.0.1:8000` and the newly built `Backend\target\office-ocr-backend-0.1.0.jar` on `127.0.0.1:8080`.

---

## 2. Exact Root Cause & Fix for Each Failing Field

| Row | Field Code | Actual Failure Stage | Exact Root Cause Verified on Real Documents | Modified File & Method | Fix Implemented |
|---|---|---|---|---|---|
| 42 | `PROPFANAME'` | `DOCUMENT_NOT_FOUND` / `TEXT_LAYER_EMPTY` | Direct local inspection of `2f9008e9` across all 4 rotations (`0°`, `90°`, `180°`, `270°`) proved pages 2–4 have `1`, `0`, and `0` readable characters (blank scan pages) and page 1 is an Aadhaar photocopy (not a PAN card). Additionally, unlabeled guarantor PAN (`ac5322f8.jpeg`) previously overwrote proprietor identity in `ProprietorIdentityService`. | [ProprietorIdentityService.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/extraction/ProprietorIdentityService.java) (`resolveFromDocuments`), [CandidateMergeService.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/conflict/CandidateMergeService.java) (`diagnoseMissingReason`) | Prevented non-proprietor PANs from overwriting sole-proprietorship identity; added explicit `DOCUMENT_NOT_FOUND` / `LABEL_NOT_FOUND` diagnostic reason in the Review panel when no readable PAN card is present. |
| 51 | `PCIBIL'` | `SCORE_NOT_FOUND` (dual-gauge conflict + Tesseract color-gauge miss) | On `14efdded` (`CIBIL AJAYKUMAR NAVAR.pdf`), TransUnion CIBIL renders **two stacked blue score gauges** (`762` height `100px` CreditVision Score at top, `733` height `99px` Personal Loan Score below). (1) `cibil_retry.py` only ran Tesseract (`prefer_tesseract=True`), which missed the colored gauge; (2) `cibil_layout.py` rejected the top gauge (`762`) because a second gauge of similar height (`99 >= 100 * 0.92`) existed below it (`return None`). | [cibil_layout.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/cibil_layout.py) (`score`), [cibil_retry.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/ocr/cibil_retry.py) (`recover`) | Updated `cibil_layout.score` to pick the **topmost** primary gauge closest to `CIBIL TRANSUNION SCORE(S)` when two gauges are stacked vertically (only rejecting horizontal same-band conflicts); added PaddleOCR (`prefer_tesseract=False`) regional fallback on `(0, 0.25, 0.60, 0.78)` in `cibil_retry.recover` when Tesseract misses the colored gauge. |
| 54 | `PCRIF'` | `IDENTITY_MISMATCH` | Python already extracted `PERS_CRIF_SCORE = 730` on `51fa81f8` (and `748` on `4f89365d`), but Java `FieldMappingService` assigned `FIRM_NAME` into `creditOwner.fullName()` and checked `docPersonalMatch` instead of `creditMatch`, rejecting the report. | [FieldMappingService.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/extraction/FieldMappingService.java) (`mapResults`), [ProprietorIdentityService.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/extraction/ProprietorIdentityService.java) | Stopped passing `FIRM_NAME` as `creditOwner.fullName()`, unified `creditMatch` checks across `PERSONAL_CIBIL` & `PERSONAL_CRIF`, and recovered proprietor name from personal bureau reports matching sole-prop `firmPan`. |
| 55 | `PCRIFDATE'` | `IDENTITY_MISMATCH` / glued `Date ofRequest:` | Same `creditOwner` / `creditMatch` rejection blocked `23-03-2026` on `51fa81f8`; on digital CRIF PDFs (`4f89365d`), `pypdf` glued `Application ID:Date ofRequest:18-04-2026` with zero spaces. | [personal_crif_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/personal_crif_extractor.py), [FieldMappingService.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/extraction/FieldMappingService.java) | Added inline glued `Date of Request` regex (never silently substituting `Date of Issue`) and fixed Java `creditMatch` routing. |
| 56 | `PCRIFBRIEF'` | `SUMMARY_DEPENDENCY_MISSING` | Blocked upstream by `PCRIF'`/`PCRIFDATE'` rejection + glued `CHM Ref #:` + unparsed CRIF `Account Summary` horizontal row. | [personal_crif_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/personal_crif_extractor.py), [credit_facts_helper.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/credit_facts_helper.py), [CreditSummaryGenerationHelper.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/summary/CreditSummaryGenerationHelper.java) | Fixed ref-number zero-space boundary, CRIF horizontal `Account Summary` parser, and `creditMatch` unblocking. |

---

## 3. Diagnostic Reason Codes Added

Added `diagnoseMissingReason(session, fieldCode)` in [CandidateMergeService.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/conflict/CandidateMergeService.java) emitting privacy-safe reason codes (`DOCUMENT_NOT_FOUND`, `IDENTITY_MISMATCH`, `SCORE_NOT_FOUND`, `DATE_PARSE_FAILED`, `LABEL_NOT_FOUND`, `TEXT_EXTRACTION_FAILED`) directly in `validationReason` for display in the existing Review panel.

---

## 4. Genuine Source Limitations Found

- In session `c4353d88`, `2f9008e9` pages 2–4 are blank scan pages (`0–1` OCR characters across all 4 rotations) with no readable PAN card; `PROPFANAME'` will correctly show `MISSING` with diagnostic `DOCUMENT_NOT_FOUND: No readable proprietor PAN card detected in session` until a readable proprietor PAN card is uploaded.

