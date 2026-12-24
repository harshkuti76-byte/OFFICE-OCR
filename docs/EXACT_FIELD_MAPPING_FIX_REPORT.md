# Office-OCR Exact Field Mapping Fix Report

**Date:** 2026-12-23  
**Scope:** Approved office-level exact field mappings for Firm, Proprietor, and all Guarantors (strictly offline, no external AI APIs, no PDFBox, no hardcoded client values).

---

## 1. Exact Field Mapping Changes

| Field Code(s) | Previous Behavior | Exact Source / Rule | Fix Implemented | Validation Status |
|---|---|---|---|---|
| **`PCRIFDATE'`**, **`G1CRIFDATE'`**, **`G2CRIFDATE'`**, **`G3CRIFDATE'`** | Extracted `Date of Issue` in Python (`personal_crif_extractor.py`) and HTML (`HtmlDocumentExtractor.java`). | Upper-right heading area, exact label **`Date of Request`** (`Date of Request:`, `Date ofRequest:`, `Request Date`). Never silently substitute `Date of Issue`. | Updated [personal_crif_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/personal_crif_extractor.py) (position-based upper-right + text fallback) and [HtmlDocumentExtractor.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/html/HtmlDocumentExtractor.java) (personal CRIF branch) to extract `Date of Request` exclusively; `Date of Issue` preserved separately in `rawEvidence`. | **PASS** (Java + Python unit tests) |
| **`PCRIFBRIEF'`**, **`G1CRIFBRIEF'`**, **`G2CRIFBRIEF'`**, **`G3CRIFBRIEF'`** | Guarantor brief used unpadded counts (`-1-`, `-3-`), `dd-MM-yyyy` dates, and `vide ref no. REF`. | Exact format: `Having CRIF score of {score} as per report dated {DD/MM/YYYY} vide ref no.{ref}.` + `There is a total -{XX}- account(s) reported out of which -{XX}- account(s) ... with total current outstanding of Rs.{amount}/-.` + `{overdueSummary}`. | Updated `populateCreditBrief` in [GuarantorExtractionService.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/guarantor/GuarantorExtractionService.java) to use `-%02d-` zero-padded counts, `DD/MM/YYYY` dates, `vide ref no.{ref}.`, singular/plural grammar, and `currencyFormatter.formatProposalRupees` without double `/-`. Existing proprietor `SummaryTemplateRegistry` already matches this exact format. | **PASS** (`ExtractionAccuracyFixTests`) |
| **CRIF Reference Number** (`FCRIFBRIEF'`, `PCRIFBRIEF'`, `GxCRIFBRIEF'`) | Python `personal_crif_extractor.py` passed raw `ref[0]` without truncating adjacent metadata labels. | `Reference No.` / `Reference Number` / `Ref No` / `CHM Ref #` / `Report ID` — stop at next metadata label. | Added stop-boundary truncation in [personal_crif_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/personal_crif_extractor.py) (alongside earlier fixes in `credit_facts_helper.py` and `HtmlDocumentExtractor.java`), stopping before `Prepared For`, `Bank Name`, `Application ID`, `Date of Request`, `Report Date`, `Date of Issue`, etc. | **PASS** (Java + Python tests) |
| **`PCIBIL'`**, **`GxCIBIL'`** | Previously risked selecting `300` from range legend. | `CIBIL TRANSUNION SCORE(S)` actual score only (PDF/HTML/HTM). | Preserved range-legend exclusion and context-window filtering in [HtmlDocumentExtractor.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/html/HtmlDocumentExtractor.java) and `cibil_layout.py`. | **PASS** (`ExtractionAccuracyFixTests` + `test_cibil_layout.py`) |
| **`FEMAILID'`**, **`FRADD'`**, **`FFADD'`**, **`FCRIF'`**, **`PROPFANAME'`** | Covered by existing Phase 4–6 + alias/ownership extractors (`ReportedFieldAliasTests`, `test_supporting_field_ownership.py`). | Approved multi-source rules (`Udyam`, `CIBIL`, `CRIF`, `PAN AADHAR`, `FFADD' = FRADD'`). | Verified intact with zero regressions across all 77 Java tests and 73 Python tests. | **PASS** |

---

## 2. Automated Verification Results

| Suite | Command | Result |
|---|---|---|
| **Backend (Java / Maven)** | `mvn clean test package -DskipTests=false -B` | **PASS (`rc=0`)** — **77 tests run, 0 failures, 0 errors, 1 skipped** (`BUILD SUCCESS`) |
| **OCR-Service (Python)** | `pytest tests -v --tb=short` | **PASS (`rc=0`)** — **73 passed, 0 failed, 2 warnings (30.17s)** |

Updated Python regression tests:
- [test_cibil_layout.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/tests/test_cibil_layout.py): `test_dates_independent` updated to verify `Date of Request` extraction and independence from `Date of Issue` and CIBIL `Report Date & Time`.
- [test_personal_credit_fields.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/tests/test_personal_credit_fields.py): updated to verify `Date of Request` extraction (position-based upper-right and text fallback) and verify `Date of Issue` is retained separately in `credit_facts[].rawEvidence`.

New Java regression test:
- [ExtractionAccuracyFixTests.java](file:///e:/spring%20boot/Office-OCR/Backend/src/test/java/com/officeocr/ExtractionAccuracyFixTests.java): `testHtmlPersonalCrifUsesDateOfRequestOnlyAndNeverSubstitutesDateOfIssue` and updated `testApprovedBankingProposalCibilAndCrifBriefTemplates`.

---

## 3. Privacy & Remaining Notes

- No full PAN, Aadhaar, or raw client report contents are included in this report.
- Restart both the rebuilt Java backend jar (`Backend\target\office-ocr-backend-0.1.0.jar`) and Python OCR service (`OCR-Service`) to verify against live authorized client document sets in the browser UI.

