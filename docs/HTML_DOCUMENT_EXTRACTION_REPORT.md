# Office-OCR — HTML and HTM Document Extraction Report

**Date:** 2026-12-19  
**Project:** `E:\spring boot\Office-OCR`  
**Parser Library:** `org.jsoup:jsoup:1.18.3` (pure Java 17, zero transitive dependencies, local `.m2` cache verified)

---

## 1. HTML Parsing Architecture & Mixed-Session Routing

HTML and HTM files (`.html`, `.htm`, `.HTML`, `.HTM`) are now supported alongside PDF, image (`JPG`, `JPEG`, `PNG`, `TIFF`, `BMP`), `TXT`, `DOCX`, `XLS`, and `XLSX` files within the same isolated processing session:

- **Direct Java DOM Parse (`HTML_DIRECT_PARSE`):** [ProcessingJobService.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/service/ProcessingJobService.java) intercepts `.html`/`.htm` uploads and routes them directly to [HtmlDocumentExtractor.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/html/HtmlDocumentExtractor.java) **without invoking Python OCR**.
- **Embedded-Image OCR Fallback (`HTML_EMBEDDED_IMAGE_OCR`):** Only when a required score/rank is missing from DOM text **and** a valid base64 `data:image/(png|jpeg|jpg|bmp|tiff);base64,...` image (`<= 5 MB`, magic-byte verified) is present, Java calls the new lightweight Python endpoint `POST /internal/ocr-image` via [OcrServiceClient.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/client/OcrServiceClient.java).
- **Unified Phase 4–6 Pipeline:** HTML `InternalDocumentResultDto` results merge seamlessly with Python results into one `InternalJobResultDto`, then flow through the existing `FieldMappingService` → `CandidateMergeService` → `SummaryGenerationService` (`phase6-banking-v2`).
- **56-Field Registry Preserved:** Exact `56` ordered rows (`33` enabled, `23` disabled blank).

---

## 2. Jsoup Dependency & Encoding Support

- **Dependency Added in [pom.xml](file:///e:/spring%20boot/Office-OCR/Backend/pom.xml):** `org.jsoup:jsoup:1.18.3`.
- **Encoding Detection (`HtmlDocumentExtractor.decodeHtmlBytes`):** Supports `UTF-8` BOM, `UTF-16BE`/`UTF-16LE` BOM, declared `<meta charset="...">` / `http-equiv="Content-Type"`, strict `UTF-8` decode validation with automatic `Windows-1252` fallback, HTML entity decoding, non-breaking space (`\u00A0`) normalization, `₹`/`Rs.`, and Gujarati/Hindi Unicode preservation.
- **Malformed HTML & Limits:** Uses `Jsoup.parse(decoded, "", Parser.htmlParser())` (empty base URI — never resolves external links). Enforces max file bytes, max `250` tables, `2000` rows/table, `60` cols/table, and `200` DOM nesting depth.

---

## 3. Report Classification & Extraction Mappings

| Document Type | Classification Signals | Extracted Fields & Facts | Summary Field |
| :--- | :--- | :--- | :--- |
| `COMMERCIAL_CIBIL` | `Commercial Credit Information Report`, `MSME Rank`, `CMR`, `Borrower Name`, `Credit Facilities` | `FNAME'`, `FCCIBIL'` (`CMR-x`), `FCDATE'` (`Report Order Date`), `reportReference` (`Report No`), totals/accounts (`rowspan`/`colspan` aware), outstanding, overdue, DPD, historical overdue | `FCBRIEF'` |
| `PERSONAL_CIBIL` | `Consumer Credit Information Report`, `Consumer Name`, `CIBIL TransUnion Score` | `PROPNAME'`, `PROPPAN'`, `PROPDOB'`, `PCIBIL'` (`300–900` or special status), `PCIBILDATE'` (date only, strips time/AM/PM/TZ), `Order No`, accounts, overdue | `PCIBILBRIEF'` |
| `COMMERCIAL_CRIF` | `CRIF` / `High Mark`, `Commercial Summary`, `Company Name`, `Firm Name`, `Perform Commercial` | `FNAME'`, `FCRIF'`, `FCRIFDATE'` (`Date of Issue`), `Ref No`, accounts, outstanding, overdue | `FCRIFBRIEF'` |
| `PERSONAL_CRIF` | `CRIF` / `High Mark`, `Perform Consumer`, `Consumer Name` | `PROPNAME'`, `PROPPAN'`, `PROPDOB'`, `PCRIF'`, `PCRIFDATE'`, `Ref No`, accounts, overdue | `PCRIFBRIEF'` |

### Table Extraction, Currency & Deduplication
- **2D Grid Expansion:** Expands `rowspan` and `colspan` cleanly; extracts child nested tables independently; scores up to 4 header rows so multi-row headers (`Account No` / `Status` + `Current Balance` / `Overdue Amount`) resolve accurately; skips repeated header rows and `Total` summary rows.
- **Financial Precision:** Uses `BigDecimal` via `IndianCurrencyFormatter` handling Indian & international grouping (`23,07,818`, `71,86,379`, `23,00,000.00`, `Rs.23,07,818/-`, `₹71,86,379`). Never converts missing amounts to `0` and never confuses sanctioned/limit amounts with current outstanding.
- **Duplicate PDF + HTML Reports:** [CreditReportFactsAggregator.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/summary/CreditReportFactsAggregator.java) deduplicates matching `(bureau, reportScope, reportReference, reportDate)` snapshots across PDF and HTML formats, keeps the richer record when consistent, and emits review warnings when values conflict.

---

## 4. HTML Evidence Tracking

[SourceEvidence.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/entity/SourceEvidence.java) and `SemanticCandidateDto` in [InternalOcrDtos.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/dto/InternalOcrDtos.java) now preserve:
- `documentHash` (SHA-256), `sectionHeading`, `domPath`, `tableIndex`, `rowIndex`, `columnIndex`, `extractionMethod` (`HTML_DIRECT_PARSE` or `HTML_EMBEDDED_IMAGE_OCR`), `supportingText`, `value`, `validationStatus`.
- `pageNumber` and `boundingBox` stay `null` for direct HTML DOM text (no invented page numbers or coordinates).

---

## 5. Security Controls & Test Results

- **Signature Guard ([DocumentValidationService.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/service/DocumentValidationService.java)):** Blocks disguised PDF/JPG/PNG/ZIP/EXE binaries and stray null bytes inside `.html`/`.htm` uploads (allowing UTF-16 BOM).
- **Untrusted HTML Handling:** Never executes JavaScript, strips `<script>`, `<style>`, `<iframe>`, `<object>`, `<embed>`, `<applet>`, `<form>`, `<link>`, `<base>`, ignores `on*` event handlers, blocks remote `http://`/`https://`/`file://`/`ftp://` image downloads, and flags documents `REVIEW_REQUIRED` when essential data is missing alongside active scripts/external refs.
- **React Safety ([DocumentUploadArea.tsx](file:///e:/spring%20boot/Office-OCR/Frontend/src/components/DocumentUploadArea.tsx)):** Displays sanitized plain-text `<pre>` previews (never renders raw HTML or `dangerouslySetInnerHTML`).

---

## 6. Actual Test Results & Timing

| Suite | Outcome | Details |
| :--- | :--- | :--- |
| Java `mvn clean test package -DskipTests=false` (`Backend/`) | **PASS** | `Tests run: 37, Failures: 0, Errors: 0, Skipped: 1` (`CreditReplayTests` property-gated; `36` active tests passed including all `5` new `HtmlDocumentExtractionTests` in `0.421 s`; `BUILD SUCCESS` in `21.787 s`, `rc=0`) |
| Python `pytest tests -v` (`OCR-Service/`) | **PASS** | `69 passed, 2 warnings in 60.69s` (`rc=0`) |
| Frontend `npm run typecheck` (`Frontend/`) | **PASS** | `tsc --noEmit` (`rc=0`, `8.06s`) |
| Frontend `npm run build` (`Frontend/`) | **PASS** | `vite build` (`34 modules transformed`, `rc=0`, `34.15s`) |

### Verified Scenarios in [HtmlDocumentExtractionTests.java](file:///e:/spring%20boot/Office-OCR/Backend/src/test/java/com/officeocr/HtmlDocumentExtractionTests.java)
- Commercial CIBIL `.HTML` with nested tables, `rowspan`/`colspan` multi-row header, duplicate account rows (`LN-101`), repeated header row, `Total` row, `₹`/`Rs.` formatting (`Rs.23,07,818/-`), `maxDpd: 45`, and DOM provenance (`pageNumber == null`, `boundingBox == null`, `documentHash`, `sectionHeading`, `domPath`, `tableIndex`).
- Personal CIBIL `.htm` (strips time/AM/PM/IST -> `12/12/2026`, `ORD-88210`, `786`, explicit clean history verified) and Commercial CRIF `.html` (`COMMERCIAL_CRIF`, `732`, `CHM-2026-5541`, missing historical overdue left `null`).
- Malformed HTML, `<script>`/`<iframe>`/`<form>`/remote image security guards, Gujarati & Hindi Unicode preservation, disguised PDF rejected, uppercase `.HTML`/`.htm` allowed, oversized HTML rejected, embedded valid base64 PNG triggering `HTML_EMBEDDED_IMAGE_OCR` (`774`).
- Mixed session (`GST.pdf` + `PAN.pdf` + `COMM_CIBIL.HTML` + duplicate `COMM_CIBIL.pdf` + third-party `CIBIL_SEEMA.html`) deduplicating the duplicate PDF+HTML report, excluding `SEEMA SHAH`, preserving all `23` disabled blank rows, and processing a second consecutive client (`OMEGA POLYMERS`) with zero cross-client leakage.

---

## 7. Modified Files

- **Java (`Backend/`):** [pom.xml](file:///e:/spring%20boot/Office-OCR/Backend/pom.xml), [HtmlDocumentExtractor.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/html/HtmlDocumentExtractor.java), [SourceEvidence.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/entity/SourceEvidence.java), [UploadedDocument.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/entity/UploadedDocument.java), [InternalOcrDtos.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/dto/InternalOcrDtos.java), [DocumentValidationService.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/service/DocumentValidationService.java), [OcrServiceClient.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/client/OcrServiceClient.java), [ProcessingJobService.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/service/ProcessingJobService.java), [FieldMappingService.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/extraction/FieldMappingService.java), [CreditReportFactsAggregator.java](file:///e:/spring%20boot/Office-OCR/Backend/src/main/java/com/officeocr/summary/CreditReportFactsAggregator.java), [HtmlDocumentExtractionTests.java](file:///e:/spring%20boot/Office-OCR/Backend/src/test/java/com/officeocr/HtmlDocumentExtractionTests.java).
- **Python (`OCR-Service/`):** [internal_routes.py](file:///e:/spring%20boot/Office-OCR/OCR-Service/app/api/internal_routes.py) (`POST /internal/ocr-image` for embedded HTML images only).
- **Frontend (`Frontend/`):** [api.ts](file:///e:/spring%20boot/Office-OCR/Frontend/src/types/api.ts), [DocumentUploadArea.tsx](file:///e:/spring%20boot/Office-OCR/Frontend/src/components/DocumentUploadArea.tsx), [FieldExtractionPreview.tsx](file:///e:/spring%20boot/Office-OCR/Frontend/src/components/FieldExtractionPreview.tsx).

---

## 8. Remaining Blockers

- No real authorized customer `.html`/`.htm` CIBIL/CRIF files were attached in this session, so verification used comprehensive synthetic HTML/HTM fixtures covering all required layouts, encodings, and security scenarios.
- No live browser screenshot automation (`DevToolsActivePort` absent on host).
- No Git push performed; Phase 7 has not been started.

