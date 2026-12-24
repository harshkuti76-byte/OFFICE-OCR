# Commercial CIBIL & CRIF ACE Template Extraction Report

**Date:** 2026-12-23  
**Templates Registered:** `COMMERCIAL_CIBIL_V1`, `COMMERCIAL_CRIF_ACE_V1` (alongside existing `PERSONAL_CIBIL` & `PERSONAL_CRIF`).  
**Demo Documents Verified Locally:** `CIBIL - AMAN ENTERPRISE(1).pdf` (8 pages) and `CRIF - AMAN ENTERPRISE(1).pdf` (4 pages). Zero hardcoded client values, strictly offline, no PDFBox, no external AI APIs.

---

## 1. Templates & Code Updated

- Created [commercial_cibil_v1.json](file:///e:/spring%20boot/Office-OCR/config/document_templates/commercial_cibil_v1.json) (`COMMERCIAL_CIBIL_V1`).
- Created [commercial_crif_ace_v1.json](file:///e:/spring%20boot/Office-OCR/config/document_templates/commercial_crif_ace_v1.json) (`COMMERCIAL_CRIF_ACE_V1`).
- Upgraded [commercial_cibil_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/commercial_cibil_extractor.py):
  - Extracts `FIRM_NAME`, `FIRM_MOBILE` (normalizes `+91-91...` / `+91-...` to 10 digits), `FIRM_EMAIL` (skips `-` and bureau footers), `FIRM_REG_ADDRESS`, `FIRM_PAN`, `FIRM_UDYAM`, `COMM_CIBIL_RANK`, `COMM_CIBIL_DATE` (inline `REPORT ORDER DATE : DD-MMM-YYYY`), and clean `reportReference` (stops before `REPORT ORDER DATE`).
  - Parses Section 11 (`11. CREDIT FACILITY DETAILS - AS BORROWER`) for deduplicated `ACCOUNT NO`, `Open`/`Closed` status, 2-column `OUTSTANDING BALANCE` & `OVERDUE`, and verifies `0 DPD` / `No Amount Overdue Information Reported`.
- Upgraded [commercial_crif_extractor.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/commercial_crif_extractor.py):
  - Extracts `FIRM_NAME` (strips `Short Name:`), `FIRM_MOBILE` (`Phone #:`), `FIRM_EMAIL` (ignores disclaimer `customerservice@crifhighmark.com`), `FIRM_REG_ADDRESS` (strips glued `Other Address 1:`), `FIRM_PAN`, `COMM_CRIF_SCORE` (`PERFORM COMMERCIAL 2.0` excluding `Score Range : 300-900`), `COMM_CRIF_DATE` (full-page glued `Date of Issue:`), and `CHM Ref #`.
  - Parses `Loan Terms For:` account cards on all pages in exact INR (`Current Balance:` preferred over Crores summary, `ACTIVE`/`CLOSED` status, `Amount Overdue:`).
- Upgraded [credit_facts_helper.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/extractors/credit_facts_helper.py):
  - Deduplicates `accountRecords` by `accountKey` (merging richer attributes), aggregates `closedAccounts` and `currentOverdue`, preserves `INR` unit for exact account balances, ignores `"Not a Suit Filed Case"` / `"DETAILS"` headings, recognizes `0 DPD` / `000/xxx` / `xxx/STD` clean grids, and excludes Appendix glossary pages from historical-overdue false positives.

---

## 2. Actual Demo PDF Verification Results

### A. `CIBIL - AMAN ENTERPRISE(1).pdf` (`COMMERCIAL_CIBIL_V1`)
| Field / Fact | Expected | Actual Extracted | Status |
|---|---|---|---|
| `FNAME'` | `AMAN ENTERPRISE` | `AMAN ENTERPRISE` | **PASS** |
| `FMOBNO'` | `9825674508` | `9825674508` | **PASS** |
| `FEMAILID'` | `MISSING` (`-` in source) | `MISSING` (not fabricated) | **PASS** |
| `FRADD'` | `SHOP NO 06 MARKETING YARD MAHUVA, MAHUVA, GUJARAT, 364290` | `SHOP NO 06 MARKETING YARD MAHUVA, MAHUVA, GUJARAT, 364290` | **PASS** |
| `FPAN'` | `AP******6C` | `AP******6C` | **PASS** |
| `FUDYAM'` | `UDYAM-GJ-05-0040525` | `UDYAM-GJ-05-0040525` | **PASS** |
| `FCCIBIL'` | `CMR-3` | `CMR-3` | **PASS** |
| `FCDATE'` | `07/12/2026` | `07-DEC-2026` → `07/12/2026` | **PASS** |
| Report No. | `W-666556219` | `W-666556219` | **PASS** |
| Total / Open / Closed Accounts | `1` / `1` / `0` | `1` / `1` / `0` | **PASS** |
| Outstanding / Current Overdue | `1413839` / `0` (`INR`) | `1413839` / `0` (`INR`) | **PASS** |
| Historical Overdue Absent | `true` (`0 DPD` / `STD`) | `true` | **PASS** |

### B. `CRIF - AMAN ENTERPRISE(1).pdf` (`COMMERCIAL_CRIF_ACE_V1`)
| Field / Fact | Expected | Actual Extracted | Status |
|---|---|---|---|
| `FNAME'` | `AMAN ENTERPRISE` | `AMAN ENTERPRISE` | **PASS** |
| `FMOBNO'` | `9825674508` | `9825674508` | **PASS** |
| `FEMAILID'` | `MISSING` (blank in source; disclaimer ignored) | `MISSING` (not fabricated) | **PASS** |
| `FRADD'` | `SHOP NO 5 BHAVNAGAR 364290 GJ` | `SHOP NO 5 BHAVNAGAR 364290 GJ` | **PASS** |
| `FPAN'` | `AP******6C` | `AP******6C` | **PASS** |
| `FCRIF'` | `772` | `772` | **PASS** |
| `FCRIFDATE'` | `07/12/2026` | `07-12-2026` → `07/12/2026` | **PASS** |
| CHM Ref # | `BANK261207CR856436303` | `BANK261207CR856436303` | **PASS** |
| Total / Active / Closed Accounts | `2` / `1` / `1` | `2` / `1` / `1` | **PASS** |
| Outstanding / Current Overdue | `1413839` / `0` (`INR`) | `1413839` / `0` (`INR`) | **PASS** |
| Historical Overdue Absent | `true` (`000/xxx`, `xxx/STD`) | `true` | **PASS** |

---

## 3. Notes
- `PyMuPDF` (`fitz`) is not installed in `.venv`; existing `pypdf` + `pdfplumber` + `PaddleOCR`/`Tesseract` offline stack was reused cleanly without adding dependencies.
- Restart the Python `OCR-Service` (`:8000`) and Java `Backend` (`:8080`) to use the updated commercial templates in live browser sessions.

