# Proprietor credit extraction verification

The local job replay used eleven existing documents in an isolated processing session. The React FieldExtractionPreview component rendered the two rows from the Spring response. No live session was overwritten.

| Row | Field | Result | Page | OCR confidence |
|---|---|---|---|---|
| 51 | PCIBIL' | 751 | 1 | 0.88 |
| 52 | PCIBILDATE' | 10/02/2026 | 1 | 0.678 |

The CRIF issue date remained 24-02-2026. The replay compared values and statuses for all 56 registry rows. Only 51 and 52 changed. The initial replay returned the gauge bound 300 and two candidate dates. The exact previously missing state could not be reproduced. The previous position heuristic could select a tall, narrow gauge label and direct PDF extraction had no word boxes. The absence of a KYC baseline also admitted unrelated personal reports. The primary fix isolates the dial and uses the trusted proprietor identity, with an individual GST PAN and legal name as fallback. Commercial and unrelated bureau values are excluded. A missing or ambiguous score is never inferred from credit limits or account data.

The active Java SessionRepository is in memory. Save current work before restarting the Java and OCR services to load the new packaged backend and Python sources. The work did not add an external service, PDFBox or UI changes.

## Files

- OCR-Service/app/api/internal_routes.py
- OCR-Service/app/extractors/cibil_layout.py
- OCR-Service/app/extractors/personal_cibil_extractor.py
- OCR-Service/app/extractors/personal_crif_extractor.py
- OCR-Service/app/ocr/cibil_retry.py
- OCR-Service/app/ocr/engine.py
- OCR-Service/tests/test_cibil_layout.py
- backend/src/main/java/com/officeocr/extraction/FieldMappingService.java
- backend/src/main/java/com/officeocr/conflict/CandidateMergeService.java
- backend/src/main/java/com/officeocr/validation/FieldValidationService.java
- backend/src/test/java/com/officeocr/CreditReplayTests.java
- backend/src/test/java/com/officeocr/DocumentAccuracyTests.java
- backend/src/test/java/com/officeocr/ProprietorCreditMatchingTests.java

60 Python tests and 21 Spring tests passed. The scanned report and a separate PNG rendering both yielded the values above. Digital PDF and HTML behavior was checked with fixtures. One Python dependency emitted a deprecation warning. No test data was added to customer records.
