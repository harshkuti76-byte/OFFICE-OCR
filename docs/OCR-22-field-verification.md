# Offline OCR verification

The user reported all 22 fields missing. A before-fix per-document baseline is unavailable. The first-stage offline audit read 36 scanned pages in eight distinct PDFs. Review correctness requires a finished review response and comparison with source evidence. All 22 template alias tests passed.

| Field | Previous result | Finding or remaining dependency | Verified review result |
|---|---|---|---|
| FEMAILID | Reported missing | Firm contact labels only; no firm email candidate in the first pass. | NOT TESTED |
| FRADD | Reported missing | Registered address candidate in one PDF; address completeness unverified. | NOT TESTED |
| FFADD | Reported missing | Generic additional premises previously treated as factories. Now requires factory or unit evidence. | NOT TESTED |
| FGSTDATE | Reported missing | Validity From matched separately from issue and To dates; no first-pass candidate. | NOT TESTED |
| FUDYAMDATE | Reported missing | Registration anchor replaces incorporation anchor; one PDF produced a candidate. | NOT TESTED |
| PROPFANAME | Reported missing | Father-name alias previously routed to proprietor name in supporting documents. | NOT TESTED |
| PCIBIL | Reported missing | No personal score candidate in the first pass; gauge extraction needs end-to-end verification. | NOT TESTED |
| PCRIF | Reported missing | No personal CRIF score candidate in the first pass. | NOT TESTED |
| PCRIFDATE | Reported missing | One issue-date candidate; proprietor assignment and date correctness unverified. | NOT TESTED |
| PCRIFBRIEF | Reported missing | Account summary requires verified proprietor CRIF facts. | NOT TESTED |
| G1EMAILID | Reported missing | Personal email requires a verified G1 identity. | NOT TESTED |
| G1MOBNO | Reported missing | Phone normalization covers 0091; G1 assignment unverified. | NOT TESTED |
| G1QUALIFICATION | Reported missing | Documented education takes priority. Default requires identified guarantor and employee confirmation. | NOT TESTED |
| G1BACKGROUND | Reported missing | Requires documented G1 background evidence. | NOT TESTED |
| G1CIBIL | Reported missing | Requires a personal CIBIL score matched to G1. | NOT TESTED |
| G2ADD | Reported missing | Requires address matched to G2. | NOT TESTED |
| G2ADHAR | Reported missing | Requires identity evidence matched to G2. | NOT TESTED |
| G2MOBNO | Reported missing | Phone normalization covers 0091; G2 assignment unverified. | NOT TESTED |
| G2QUALIFICATION | Reported missing | Documented education takes priority. Default requires identified guarantor and employee confirmation. | NOT TESTED |
| G2BACKGROUND | Reported missing | Requires documented G2 background evidence. | NOT TESTED |
| G2CIBIL | Reported missing | Requires a personal CIBIL score matched to G2. | NOT TESTED |
| G2FANAME | Reported missing | Requires explicit father-name evidence matched to G2. | NOT TESTED |

Correct review values independently verified: 0 of 22. Actual extraction accuracy and count of defaults are undetermined. The existing Java session repository stores results in memory. The current guarantor registry supports three slots.
