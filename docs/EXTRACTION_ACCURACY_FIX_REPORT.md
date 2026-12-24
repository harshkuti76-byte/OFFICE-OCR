# Office-OCR Extraction Accuracy Fix Report

**Date:** 2026-12-21  
**Scope:** Firm, Proprietor, and Dynamic Guarantor extraction accuracy fixes (56 base fields + 16 × N guarantor fields preserved; no external AI APIs, no PDFBox, no hardcoded client values).

---

## 1. Root Causes Identified & Fixes Implemented

| Area / Field(s) | Previous Problem | Root Cause | Fix Implemented | File(s) |
|---|---|---|---|---|
| **HTML CIBIL Score** (`PCIBIL'`, `G1CIBIL'`, `G2CIBIL'`, `G3CIBIL'`) | Extracted `300` with ~97% confidence | `extractScoreOrRank` matched `300` from score-range legends (`"300 - 900"`, `"Minimum Score: 300"`) and prose descriptions. | Rejected keys containing `range`/`min`/`max`/`legend`/`factor`/`band`/`example`/`description`/`explanation`/`scale`/`guideline`/`tooltip`; stripped `300-900` legends; added `SCORE_LEGEND_RE` context-window filter on fallback regex. | [HtmlDocumentExtractor.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/html/HtmlDocumentExtractor.java) |
| **HTML CIBIL Report Date** (`G1CIBILDATE'`, `G2CIBILDATE'`) | Missing on non-table HTML layouts | `extractReportDate` only checked table key-value pairs (`kvs`), missing dates inside nested `div`/`p`/`span` elements. | Added fallback labeled regex scan over `visibleText` supporting `Report Date & Time`, `Report Date and Time`, `Report Generated Date`, `Report Date`, `Date of Report`, and `Date of Issue`; strips time portion and normalizes date. | [HtmlDocumentExtractor.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/html/HtmlDocumentExtractor.java) |
| **Person Name Validation** (`G2NAME'`, etc.) | Accepted `"D.O.B:22/10/1988"` as a name | `extractSubjectName` and `isPlausiblePersonName` did not reject digits, colons, slashes, or metadata labels. | Added strict `PersonalInfoExtractionService.isPlausiblePersonName(...)` rejecting digits, `:`, `/`, `@`, `D.O.B`, `Date of Birth`, `Occupation Code`, `PAN`, `Aadhaar`, report headers, and single-word noise while preserving valid Indian names and initials (`R. K. PATEL`). Applied across HTML, Personal Info, and Guarantor services. | [PersonalInfoExtractionService.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/personal/PersonalInfoExtractionService.java), [HtmlDocumentExtractor.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/html/HtmlDocumentExtractor.java), [GuarantorExtractionService.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/guarantor/GuarantorExtractionService.java) |
| **Formatting / Token-Order Name Conflicts** (`G1NAME'`) | Equivalent names flagged `CONFLICT_PENDING` | `normalizeForCompare` stripped punctuation without sorting tokens (`ALPHA BETA GAMMA` ≠ `GAMMA ALPHA BETA`). | Updated `normalizeForCompare` for `NAME'` / `FANAME'` to compare sorted alphanumeric token sets, resolving formatting/token-order differences cleanly while preserving genuine identity conflicts. | [GuarantorExtractionService.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/guarantor/GuarantorExtractionService.java) |
| **Background / Qualification Headings** (`G1BACKGROUND'`) | Accepted `"Occupation Codes"` as background | Labeled line parser matched `occupation` keyword without rejecting bare section headings. | Added `PersonalInfoExtractionService.isPlausibleBackgroundOrQualification(...)` rejecting `"Occupation Codes"`, `"Employment Details"`, `"Profile"`, `"Codes"`, and similar heading-only values. Enforced in both `PersonalInfoExtractionService` and `GuarantorExtractionService`. | [PersonalInfoExtractionService.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/personal/PersonalInfoExtractionService.java), [GuarantorExtractionService.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/guarantor/GuarantorExtractionService.java) |
| **CRIF Reference Number** (`FCRIFBRIEF'`, `PCRIFBRIEF'`, `GxCRIFBRIEF'`) | Concatenated `Prepared For`, `Bank Name`, `Application ID`, `Date of Request` | Stop-boundary regex only split on `report date`, `date`, `time`, `borrower`, `name`. | Expanded stop-boundary regex in both Python (`credit_facts_helper.py`) and Java (`HtmlDocumentExtractor.java`) to stop at `Prepared For`, `Bank Name`, `Bank`, `Application ID`, `App ID`, `Date of Request`, `Request Date`, `Issue Date`, `Order Date`, `Member`, `Applicant`, `Consumer`, etc. | [credit_facts_helper.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/credit_facts_helper.py), [HtmlDocumentExtractor.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/html/HtmlDocumentExtractor.java) |
| **CIBIL & CRIF Brief Summaries** (`GxCIBILBRIEF'`, `GxCRIFBRIEF'`) | Shorthand incomplete text marked `EXTRACTED` | `populateCreditBrief` used a condensed single-line format instead of the approved banking proposal template. | Replaced with the exact approved multi-paragraph banking proposal templates (singular/plural aware) using `order no.` (CIBIL) and `ref no.` (CRIF), total/open/active account counts, outstanding balance in `Rs.{amount}/-`, and `OverdueSummaryGenerator`. Marks `GENERATED` only when complete; `PARTIAL` when facts are missing. | [GuarantorExtractionService.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/guarantor/GuarantorExtractionService.java) |

---

## 2. Automated Verification Results

| Suite | Command | Result |
|---|---|---|
| **Backend (Java / Maven)** | `mvn clean test package -DskipTests=false -B` | **PASS (`rc=0`)** — **54 tests run, 0 failures, 0 errors, 1 skipped** (`BUILD SUCCESS`) |
| **OCR-Service (Python)** | `pytest tests -v --tb=short` | **PASS (`rc=0`)** — **69 passed, 0 failed, 2 warnings (27.02s)** |

New regression tests added in [ExtractionAccuracyFixTests.java](file:///e:/spring%20boot/Office-OCR/Backend/src/test/java/com/officeocr/ExtractionAccuracyFixTests.java):
- `testHtmlCibilScoreLegend300IsNeverSelectedAsActualScore`
- `testHtmlCibilExtractsActualScoreAndReportDateDespiteRangeLegend`
- `testRejectsDobAsNameAndOccupationCodesAsBackground`
- `testTokenOrderNameVariationsResolveWithoutFalseConflict`
- `testApprovedBankingProposalCibilAndCrifBriefTemplates`

---

## 3. Remaining Limitations & Follow-Ups

- **Original client file re-run not executed in this environment:** Synthetic fixtures verified all targeted root causes above. Run the rebuilt backend jar against your original authorized client PDFs/HTMLs locally to verify each field directly against source pages.
- **Gujarati Aadhaar address OCR (`G1ADD'`):** Installed Tesseract Gujarati language data (`guj`) and image preprocessing pipeline already exist in `OCR-Service`; scanned low-quality page-2 Aadhaar cards with stamps/watermarks should be reviewed manually when flagged `REVIEW_REQUIRED`.
- **Calibrated multi-factor confidence:** Score/name/background semantic rejection is now enforced regardless of OCR confidence, and partial summaries are marked `PARTIAL` (`0.60`), though full Bayesian multi-factor calibration across all 56 base extractors remains a future improvement.

