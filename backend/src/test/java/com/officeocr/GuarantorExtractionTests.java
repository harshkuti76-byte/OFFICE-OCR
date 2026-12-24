package com.officeocr;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.officeocr.dto.FieldDefinitionDto;
import com.officeocr.dto.InternalOcrDtos.CreditReportFactsDto;
import com.officeocr.dto.InternalOcrDtos.InternalDocumentResultDto;
import com.officeocr.dto.InternalOcrDtos.SemanticCandidateDto;
import com.officeocr.entity.ExtractedField;
import com.officeocr.entity.ProcessingSession;
import com.officeocr.entity.UploadedDocument;
import com.officeocr.excel.ExcelExportService;
import com.officeocr.extraction.FieldNormalizationService;
import com.officeocr.guarantor.GuarantorExtractionService;
import com.officeocr.guarantor.GuarantorExtractionService.GuarantorDocInput;
import com.officeocr.guarantor.GuarantorFieldRegistryService;
import com.officeocr.guarantor.GuarantorFilenameClassifier;
import com.officeocr.guarantor.GuarantorFilenameClassifier.Classification;
import com.officeocr.guarantor.GuarantorFilenameClassifier.MatchState;
import com.officeocr.service.FieldRegistryService;
import com.officeocr.summary.IndianCurrencyFormatter;
import com.officeocr.summary.OverdueSummaryGenerator;
import java.io.ByteArrayInputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GuarantorExtractionTests {

    private GuarantorFieldRegistryService guarantorRegistry;
    private GuarantorFilenameClassifier classifier;
    private GuarantorExtractionService service;
    private FieldRegistryService firmRegistry;
    private ExcelExportService excelExportService;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper();
        guarantorRegistry = new GuarantorFieldRegistryService(mapper);
        classifier = new GuarantorFilenameClassifier();
        FieldNormalizationService normalizer = new FieldNormalizationService();
        IndianCurrencyFormatter currencyFormatter = new IndianCurrencyFormatter();
        OverdueSummaryGenerator overdueGen = new OverdueSummaryGenerator(currencyFormatter);
        service = new GuarantorExtractionService(
                guarantorRegistry, classifier, normalizer, currencyFormatter, overdueGen
        );
        firmRegistry = new FieldRegistryService(mapper);
        excelExportService = new ExcelExportService(firmRegistry, guarantorRegistry);
    }

    @Test
    void testAll48UniqueGuarantorFieldsRegisteredInOrder() {
        List<FieldDefinitionDto> all = guarantorRegistry.getAllFields();
        assertEquals(48, all.size());
        Set<String> codes = new HashSet<>();
        int expectedRow = 57;
        for (FieldDefinitionDto def : all) {
            assertEquals(expectedRow++, def.rowNumber());
            assertTrue(def.fieldCode().endsWith("'"), "Missing trailing apostrophe: " + def.fieldCode());
            assertTrue(codes.add(def.fieldCode()), "Duplicate field code: " + def.fieldCode());
        }
        assertEquals(16, guarantorRegistry.getFieldsForGuarantor(1).size());
        assertEquals(16, guarantorRegistry.getFieldsForGuarantor(2).size());
        assertEquals(16, guarantorRegistry.getFieldsForGuarantor(3).size());
        assertTrue(codes.contains("G1EMAILID'"));
        assertTrue(codes.contains("G1MOBNO'"));
        assertTrue(codes.contains("G2EMAILID'"));
        assertTrue(codes.contains("G2MOBNO'"));
        assertTrue(codes.contains("G3EMAILID'"));
        assertTrue(codes.contains("G3MOBNO'"));
    }

    @Test
    void testFilenameClassificationAndBoundedMatching() {
        assertAssigned(classifier.classify("GUARANTOR 1 AADHAR.pdf"), 1, "AADHAAR_CARD");
        assertAssigned(classifier.classify("GUARANTOR 1 PAN CARD.pdf"), 1, "PAN_CARD");
        assertAssigned(classifier.classify("GUARANTOR 1 CIBIL.pdf"), 1, "PERSONAL_CIBIL");
        assertAssigned(classifier.classify("GUARANTOR 1 CRIF.pdf"), 1, "PERSONAL_CRIF");
        assertAssigned(classifier.classify("GUARANTOR 1 PROFILE.pdf"), 1, "GUARANTOR_PROFILE");
        assertAssigned(classifier.classify("GUARANTOR 2 CIBIL.html"), 2, "PERSONAL_CIBIL");
        assertAssigned(classifier.classify("GUARANTOR 3 AADHAAR.pdf"), 3, "AADHAAR_CARD");
        assertAssigned(classifier.classify("G1 PAN.pdf"), 1, "PAN_CARD");
        assertAssigned(classifier.classify("G2 CIBIL.pdf"), 2, "PERSONAL_CIBIL");
        assertAssigned(classifier.classify("G3 CRIF.pdf"), 3, "PERSONAL_CRIF");
        assertAssigned(classifier.classify("GUARANTOR_1_PAN.pdf"), 1, "PAN_CARD");
        assertAssigned(classifier.classify("GUARANTOR-2-AADHAR.pdf"), 2, "AADHAAR_CARD");
        assertAssigned(classifier.classify("GUARANTOR1 CIBIL.pdf"), 1, "PERSONAL_CIBIL");
        assertAssigned(classifier.classify("PAN GUARANTOR 1.pdf"), 1, "PAN_CARD");
        assertAssigned(classifier.classify("CIBIL GUARANTOR 2 PERSON NAME.html"), 2, "PERSONAL_CIBIL");
        assertAssigned(classifier.classify("GUARANTOR 03 CRIF PERSON NAME.pdf"), 3, "PERSONAL_CRIF");
        assertAssigned(classifier.classify("G2 CIRIF.pdf"), 2, "PERSONAL_CRIF");

        // Bounded matching: G10 and GUARANTOR 4 must NOT match G1!
        Classification g10 = classifier.classify("G10 PAN.pdf");
        assertEquals(MatchState.AMBIGUOUS, g10.state());
        assertNull(g10.guarantorNumber());

        Classification g4 = classifier.classify("GUARANTOR 4 CIBIL.pdf");
        assertEquals(MatchState.AMBIGUOUS, g4.state());
        assertNull(g4.guarantorNumber());

        Classification unnumbered = classifier.classify("GUARANTOR PAN.pdf");
        assertEquals(MatchState.AMBIGUOUS, unnumbered.state());
        assertNull(unnumbered.guarantorNumber());

        // Non-guarantor firm/proprietor documents must NOT match
        assertEquals(MatchState.NOT_GUARANTOR, classifier.classify("GST CERTIFICATE SAMPLE FIRM.pdf").state());
        assertEquals(MatchState.NOT_GUARANTOR, classifier.classify("CIBIL SAMPLE PROPRIETOR.pdf").state());
    }

    @Test
    void testThreeGuarantorsRandomOrderStrictIsolationAndIndependentCreditReports() {
        ProcessingSession session = newSessionWithFirmFields();

        // G3 uploaded first, then G1, then G2 (random upload order!)
        GuarantorDocInput g3Crif = new GuarantorDocInput(
                new InternalDocumentResultDto(
                        "doc-g3-crif", "GUARANTOR 03 CRIF TEST THREE.pdf", "PERSONAL_CRIF",
                        2, 2, 0, 500, "pypdf", 12.0,
                        List.of(
                                cand("PERS_CRIF_SCORE", "712", "PERSONAL_CRIF", 1, "CRIF Score: 712"),
                                cand("PERS_CRIF_DATE", "05/03/2026", "PERSONAL_CRIF", 1, "Date of Issue: 05/03/2026")
                        ),
                        List.of(),
                        List.of(new CreditReportFactsDto(
                                "CRIF", "PERSONAL", "TEST THREE", null, "05/03/2026", "CRIF-G3-003",
                                "712", 2, 1, 1, "500000", "200000", "0", "0", 0,
                                List.of(), List.of(), "GUARANTOR 03 CRIF TEST THREE.pdf", List.of(1)
                        )),
                        List.of(), List.of(), List.of()
                ),
                uploadedDoc("doc-g3-crif", "GUARANTOR 03 CRIF TEST THREE.pdf"),
                ""
        );

        GuarantorDocInput g1Pan = new GuarantorDocInput(
                new InternalDocumentResultDto(
                        "doc-g1-pan", "GUARANTOR 1 PAN CARD.pdf", "PAN_CARD",
                        1, 1, 0, 200, "paddle", 10.0,
                        List.of(
                                cand("PROP_NAME", "ALPHA ONE", "PAN_CARD", 1, "Name: ALPHA ONE"),
                                cand("PROP_FATHER_NAME", "ALPHA SENIOR", "PAN_CARD", 1, "Father's Name: ALPHA SENIOR"),
                                cand("PROP_PAN", "ABCDE1234F", "PAN_CARD", 1, "PAN: ABCDE1234F"),
                                cand("PROP_DOB", "14/08/1985", "PAN_CARD", 1, "DOB: 14/08/1985")
                        ),
                        List.of()
                ),
                uploadedDoc("doc-g1-pan", "GUARANTOR 1 PAN CARD.pdf"),
                ""
        );

        GuarantorDocInput g1Aadhaar = new GuarantorDocInput(
                new InternalDocumentResultDto(
                        "doc-g1-aadhaar", "GUARANTOR 1 AADHAR.pdf", "AADHAAR_CARD",
                        2, 2, 0, 300, "tesseract", 15.0,
                        List.of(
                                cand("PROP_AADHAAR", "XXXX XXXX 4321", "AADHAAR_CARD", 1, "Aadhaar: XXXX XXXX 4321"),
                                cand("PROP_ADDRESS", "12, Shanti Nagar, Rajkot, Gujarat - 360001", "AADHAAR_CARD", 2, "Address: 12, Shanti Nagar, Rajkot, Gujarat - 360001"),
                                // YOB only must be rejected for G1DOB'
                                cand("PROP_DOB", "1985", "AADHAAR_CARD", 1, "YOB: 1985")
                        ),
                        List.of()
                ),
                uploadedDoc("doc-g1-aadhaar", "GUARANTOR 1 AADHAR.pdf"),
                "C/O: NOT A FATHER NAME\n"
        );

        GuarantorDocInput g1Profile = new GuarantorDocInput(
                new InternalDocumentResultDto(
                        "doc-g1-profile", "GUARANTOR 1 PROFILE.txt", "GUARANTOR_PROFILE",
                        1, 1, 0, 180, "text", 2.0,
                        List.of(),
                        List.of()
                ),
                uploadedDoc("doc-g1-profile", "GUARANTOR 1 PROFILE.txt"),
                "Qualification: B.Com\nBackground: 12 years in cold storage logistics.\n"
        );

        GuarantorDocInput g2CibilHtml = new GuarantorDocInput(
                new InternalDocumentResultDto(
                        "doc-g2-cibil", "CIBIL GUARANTOR 2 BETA TWO.html", "PERSONAL_CIBIL",
                        1, 1, 0, 900, "jsoup", 5.0,
                        List.of(
                                cand("PERS_CIBIL_SCORE", "785", "PERSONAL_CIBIL", 1, "CIBIL Score: 785"),
                                cand("PERS_CIBIL_DATE", "10/12/2026 04:30:12 PM IST", "PERSONAL_CIBIL", 1, "Report Date & Time: 10/12/2026 04:30:12 PM IST")
                        ),
                        List.of(),
                        List.of(new CreditReportFactsDto(
                                "CIBIL", "PERSONAL", "BETA TWO", null, "10/12/2026 04:30:12 PM", "CN-G2-999",
                                "785", 4, 2, 2, "1200000", "450000", "0", "0", 1,
                                List.of(), List.of(), "CIBIL GUARANTOR 2 BETA TWO.html", List.of(1)
                        )),
                        List.of(), List.of(), List.of()
                ),
                uploadedDoc("doc-g2-cibil", "CIBIL GUARANTOR 2 BETA TWO.html"),
                ""
        );

        service.extractAllGuarantors(session, List.of(g3Crif, g1Pan, g1Aadhaar, g1Profile, g2CibilHtml));

        // G1 assertions
        assertEquals("ALPHA ONE", session.getGuarantorFields(1).get("G1NAME'").getValue());
        assertEquals("ALPHA SENIOR", session.getGuarantorFields(1).get("G1FANAME'").getValue());
        assertEquals("ABCDE1234F", session.getGuarantorFields(1).get("G1PAN'").getValue());
        assertEquals("14-08-1985", session.getGuarantorFields(1).get("G1DOB'").getValue());
        assertEquals("XXXX XXXX 4321", session.getGuarantorFields(1).get("G1ADHAR'").getValue());
        assertTrue(session.getGuarantorFields(1).get("G1ADD'").getValue().contains("Rajkot"));
        assertEquals("B.Com", session.getGuarantorFields(1).get("G1QUALIFICATION'").getValue());
        assertTrue(session.getGuarantorFields(1).get("G1BACKGROUND'").getValue().contains("cold storage"));
        assertNull(session.getGuarantorFields(1).get("G1CIBIL'").getValue());
        assertNull(session.getGuarantorFields(1).get("G1CRIF'").getValue());

        // G2 assertions (HTML CIBIL, time stripped -> DD-MM-YYYY)
        assertEquals("785", session.getGuarantorFields(2).get("G2CIBIL'").getValue());
        assertEquals("10-12-2026", session.getGuarantorFields(2).get("G2CIBILDATE'").getValue());
        assertNotNull(session.getGuarantorFields(2).get("G2CIBILBRIEF'").getValue());
        assertTrue(session.getGuarantorFields(2).get("G2CIBILBRIEF'").getValue().contains("785"));
        // CRIF must remain independent (MISSING when only CIBIL uploaded!)
        assertNull(session.getGuarantorFields(2).get("G2CRIF'").getValue());
        assertNull(session.getGuarantorFields(2).get("G2CRIFDATE'").getValue());
        assertNull(session.getGuarantorFields(2).get("G2CRIFBRIEF'").getValue());
        assertEquals("12th", session.getGuarantorFields(2).get("G2QUALIFICATION'").getValue());
        assertEquals("DEFAULT", session.getGuarantorFields(2).get("G2QUALIFICATION'").getStatus());

        // G3 assertions (CRIF PDF, independent from G2 CIBIL)
        assertEquals("712", session.getGuarantorFields(3).get("G3CRIF'").getValue());
        assertEquals("05-03-2026", session.getGuarantorFields(3).get("G3CRIFDATE'").getValue());
        assertNotNull(session.getGuarantorFields(3).get("G3CRIFBRIEF'").getValue());
        assertNull(session.getGuarantorFields(3).get("G3CIBIL'").getValue());

        // Zero bleed into firm/proprietor 56-field map
        assertEquals(56, session.getFields().size());
        assertNull(session.getFields().get("PROPNAME'").getValue());
    }

    @Test
    void testManualCorrectionPreservedOnReprocess() {
        ProcessingSession session = newSessionWithFirmFields();
        service.ensureInitialized(session);

        ExtractedField g1Name = session.getGuarantorFields(1).get("G1NAME'");
        g1Name.setValue("VERIFIED NAME");
        g1Name.setStatus("CORRECTED");
        g1Name.setEmployeeVerificationStatus("CORRECTED");

        GuarantorDocInput newOcr = new GuarantorDocInput(
                new InternalDocumentResultDto(
                        "doc-g1-pan-2", "G1 PAN.pdf", "PAN_CARD",
                        1, 1, 0, 120, "paddle", 8.0,
                        List.of(cand("PROP_NAME", "OCR OVERWRITE ATTEMPT", "PAN_CARD", 1, "Name: OCR OVERWRITE ATTEMPT")),
                        List.of()
                ),
                uploadedDoc("doc-g1-pan-2", "G1 PAN.pdf"),
                ""
        );

        service.extractAllGuarantors(session, List.of(newOcr));
        assertEquals("VERIFIED NAME", session.getGuarantorFields(1).get("G1NAME'").getValue());
        assertEquals("CORRECTED", session.getGuarantorFields(1).get("G1NAME'").getEmployeeVerificationStatus());
    }

    @Test
    void testAadhaarCareOfIsNeverTreatedAsFatherName() {
        ProcessingSession session = newSessionWithFirmFields();
        GuarantorDocInput doc = new GuarantorDocInput(
                new InternalDocumentResultDto(
                        "doc-g2-aadhaar", "GUARANTOR 2 AADHAAR.pdf", "AADHAAR_CARD",
                        2, 2, 0, 200, "tesseract", 10.0,
                        List.of(cand("PROP_AADHAAR", "XXXX XXXX 8888", "AADHAAR_CARD", 1, "XXXX XXXX 8888")),
                        List.of()
                ),
                uploadedDoc("doc-g2-aadhaar", "GUARANTOR 2 AADHAAR.pdf"),
                "C/O: RAMESH BHAI\nAddress: ગાંધી રોડ, રાજકોટ, ગુજરાત - 360001\n"
        );
        service.extractAllGuarantors(session, List.of(doc));
        assertNull(session.getGuarantorFields(2).get("G2FANAME'").getValue());
        assertEquals("XXXX XXXX 8888", session.getGuarantorFields(2).get("G2ADHAR'").getValue());
    }

    @Test
    void testConflictAndFilenameMismatchAndUnassignedDoc() {
        ProcessingSession session = newSessionWithFirmFields();
        // Ambiguous unnumbered guarantor doc
        GuarantorDocInput unnumbered = new GuarantorDocInput(
                new InternalDocumentResultDto(
                        "doc-amb", "GUARANTOR PAN.pdf", "PAN_CARD",
                        1, 1, 0, 100, "paddle", 5.0,
                        List.of(cand("PROP_PAN", "FGHIJ5678K", "PAN_CARD", 1, "PAN: FGHIJ5678K")),
                        List.of()
                ),
                uploadedDoc("doc-amb", "GUARANTOR PAN.pdf"),
                ""
        );
        // Conflicting PANs for G1
        GuarantorDocInput g1PanA = new GuarantorDocInput(
                new InternalDocumentResultDto(
                        "doc-g1-a", "G1 PAN A.pdf", "PAN_CARD",
                        1, 1, 0, 100, "paddle", 5.0,
                        List.of(cand("PROP_PAN", "AAAAA1111A", "PAN_CARD", 1, "PAN: AAAAA1111A")),
                        List.of()
                ),
                uploadedDoc("doc-g1-a", "G1 PAN A.pdf"),
                ""
        );
        GuarantorDocInput g1PanB = new GuarantorDocInput(
                new InternalDocumentResultDto(
                        "doc-g1-b", "G1 PAN B.pdf", "AADHAAR_CARD", // filename says PAN, content says AADHAAR -> mismatch!
                        1, 1, 0, 100, "paddle", 5.0,
                        List.of(cand("PROP_PAN", "BBBBB2222B", "PAN_CARD", 1, "PAN: BBBBB2222B")),
                        List.of()
                ),
                uploadedDoc("doc-g1-b", "G1 PAN B.pdf"),
                ""
        );
        service.extractAllGuarantors(session, List.of(unnumbered, g1PanA, g1PanB));

        assertTrue(session.getUnassignedGuarantorDocuments().contains("doc-amb"));
        ExtractedField panField = session.getGuarantorFields(1).get("G1PAN'");
        assertEquals("CONFLICT_PENDING", panField.getStatus());
        assertEquals(2, panField.getCandidates().size());
    }

    @Test
    void testExcelExportIncludesFirmAndGuarantorFieldsInSingleDataSheet() throws Exception {
        ProcessingSession session = newSessionWithFirmFields();
        service.ensureInitialized(session);
        session.getGuarantorFields(1).get("G1NAME'").setValue("EXPORT TEST ONE");
        session.getGuarantorFields(1).get("G1EMAILID'").setValue("one@example.com");
        session.getGuarantorFields(1).get("G1CIBILBRIEF'").setValue("line one\nline two");
        session.getGuarantorFields(2).get("G2CIBIL'").setValue("760");
        session.getGuarantorFields(3).get("G3CRIFDATE'").setValue("11-11-2026");

        byte[] xlsx = excelExportService.exportSessionWorkbook(session);
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            assertEquals(1, wb.getNumberOfSheets());
            XSSFSheet data = wb.getSheet("DATA");
            assertNotNull(data);
            assertEquals(104, data.getPhysicalNumberOfRows());
            assertEquals("G1NAME'", data.getRow(56).getCell(0).getStringCellValue());
            assertEquals("EXPORT TEST ONE", data.getRow(56).getCell(1).getStringCellValue());
            assertEquals("G3CRIFBRIEF'", data.getRow(103).getCell(0).getStringCellValue());
        }

        byte[] txt = excelExportService.exportSessionTxt(session, true);
        assertEquals((byte) 0xEF, txt[0]);
        assertEquals((byte) 0xBB, txt[1]);
        assertEquals((byte) 0xBF, txt[2]);
        String text = new String(txt, java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(text.contains("G1NAME'\tEXPORT TEST ONE\r\n"));
        assertTrue(text.contains("G1CIBILBRIEF'\tline one line two\r\n"));
        assertTrue(text.endsWith("\r\n"));
    }

    @Test
    void testExcelExportAppendsOnlyActiveGuarantorSlots() throws Exception {
        ProcessingSession session = newSessionWithFirmFields();
        service.ensureInitialized(session);
        session.getGuarantorFields(2).get("G2CIBIL'").setValue("751");

        byte[] xlsx = excelExportService.exportSessionWorkbook(session, true);
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            XSSFSheet data = wb.getSheet("DATA");
            assertEquals(72, data.getPhysicalNumberOfRows());
            assertEquals("G2NAME'", data.getRow(56).getCell(0).getStringCellValue());
            assertEquals("G2CRIFBRIEF'", data.getRow(71).getCell(0).getStringCellValue());
        }
    }

    private ProcessingSession newSessionWithFirmFields() {
        ProcessingSession session = new ProcessingSession("sess-g-test", "tok-test", "2026-12-19T00:00:00Z");
        for (FieldDefinitionDto def : firmRegistry.getAllFields()) {
            ExtractedField f = new ExtractedField(
                    def.rowNumber(), def.fieldCode(), def.description(), def.entityType(),
                    def.enabled(), def.processingPhase(), def.extractionStrategy()
            );
            session.getFields().put(def.fieldCode(), f);
        }
        return session;
    }

    private UploadedDocument uploadedDoc(String id, String filename) {
        return new UploadedDocument(
                id, "sess-g-test", filename, filename, "application/octet-stream",
                1024L, "sha-" + id, "2026-12-19T00:00:00Z"
        );
    }

    private SemanticCandidateDto cand(String sem, String val, String docType, int page, String evidence) {
        return new SemanticCandidateDto(
                sem, "PROPRIETOR", val, val, page, evidence,
                "RULE", 0.95, 0.90, "test", null, docType, "VALID"
        );
    }

    private void assertAssigned(Classification cls, int expectedNum, String expectedSubtype) {
        assertEquals(MatchState.ASSIGNED, cls.state(), "Failed for: " + cls.normalizedName());
        assertEquals(expectedNum, cls.guarantorNumber(), "Wrong guarantor number for: " + cls.normalizedName());
        assertEquals(expectedSubtype, cls.docSubtype(), "Wrong subtype for: " + cls.normalizedName());
    }
}

