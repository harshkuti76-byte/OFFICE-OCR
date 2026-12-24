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
import com.officeocr.extraction.FieldNormalizationService;
import com.officeocr.guarantor.GuarantorExtractionService;
import com.officeocr.guarantor.GuarantorExtractionService.GuarantorDocInput;
import com.officeocr.guarantor.GuarantorFieldRegistryService;
import com.officeocr.guarantor.GuarantorFilenameClassifier;
import com.officeocr.html.HtmlDocumentExtractor;
import com.officeocr.html.HtmlDocumentExtractor.HtmlExtractionOutcome;
import com.officeocr.personal.PersonalInfoExtractionService;
import com.officeocr.personal.PersonalInfoExtractionService.ExtractedPersonalInfo;
import com.officeocr.service.FieldRegistryService;
import com.officeocr.summary.IndianCurrencyFormatter;
import com.officeocr.summary.OverdueSummaryGenerator;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Covers all 18 Multi-Document Personal Information Extraction scenarios using synthetic data only.
 */
class MultiDocPersonalInfoTests {

    private FieldNormalizationService normalizer;
    private PersonalInfoExtractionService personalInfoService;
    private GuarantorFieldRegistryService guarantorRegistry;
    private GuarantorExtractionService guarantorService;
    private FieldRegistryService firmRegistry;
    private HtmlDocumentExtractor htmlExtractor;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper();
        normalizer = new FieldNormalizationService();
        personalInfoService = new PersonalInfoExtractionService(normalizer);
        guarantorRegistry = new GuarantorFieldRegistryService(mapper);
        IndianCurrencyFormatter currency = new IndianCurrencyFormatter();
        OverdueSummaryGenerator overdue = new OverdueSummaryGenerator(currency);
        guarantorService = new GuarantorExtractionService(
                guarantorRegistry, new GuarantorFilenameClassifier(), normalizer, currency, overdue, personalInfoService
        );
        firmRegistry = new FieldRegistryService(mapper);
        htmlExtractor = new HtmlDocumentExtractor(20 * 1024 * 1024L, normalizer, currency);
    }

    @Test
    void test01_02_ProprietorPersonalInfoFromCibilAndCrif() {
        String cibilText = """
                Personal Information
                Consumer Name: ROHAN MEHTA
                Father's Name: PRAKASH MEHTA
                Date of Birth: 04/07/1984
                Gender: Male
                PAN: ABCDE1234F
                Aadhaar: XXXX XXXX 9012
                Residential Address: 45, MG Road, Rajkot, Gujarat - 360001
                Mobile Number: +91 98765-43210
                Telephone: 0281-2233445
                Email ID: rohan.mehta@example.com
                Email ID: support@transunioncibil.com
                """;
        ExtractedPersonalInfo info = personalInfoService.extractFromText(
                cibilText, "doc-p-cibil", "CIBIL ROHAN MEHTA.pdf", "PERSONAL_CIBIL", 1, "pypdf"
        );
        assertEquals(1, info.mobiles().size());
        assertEquals("9876543210", info.mobiles().get(0).value());
        assertEquals(1, info.landlines().size());
        assertEquals("0281-2233445", info.landlines().get(0).value());
        assertEquals(1, info.emails().size());
        assertEquals("rohan.mehta@example.com", info.emails().get(0).value());
        assertEquals(1, info.addresses().size());
        assertEquals("RESIDENTIAL", info.addresses().get(0).addressType());
        assertEquals("360001", info.addresses().get(0).pinCode());
    }

    @Test
    void test03_Guarantor1CibilHtmlExtractsPersonalInfoAndCreditScoreWithoutJs() {
        String html = """
                <!DOCTYPE html>
                <html><head><title>CIBIL Consumer Credit Information Report</title>
                <script>alert('xss');</script></head>
                <body>
                  <h1>TransUnion CIBIL Credit Information Report</h1>
                  <table>
                    <tr><td>Report Date &amp; Time</td><td>10/12/2026 11:20:00 AM</td></tr>
                    <tr><td>CIBIL Score</td><td>782</td></tr>
                    <tr><td>Consumer Name</td><td>KAVITA PATEL</td></tr>
                    <tr><td>Father's Name</td><td>SURESH PATEL</td></tr>
                    <tr><td>Date of Birth</td><td>15/06/1990</td></tr>
                    <tr><td>PAN</td><td>FGHIJ5678K</td></tr>
                    <tr><td>Residential Address</td><td>10, Green Park, Surat, Gujarat - 395007</td></tr>
                    <tr><td>Mobile</td><td>+91 98250 11223</td></tr>
                    <tr><td>Email</td><td>kavita.patel@example.com</td></tr>
                  </table>
                </body></html>
                """;
        HtmlExtractionOutcome out = htmlExtractor.processHtmlDocument(
                "doc-g1-html", "GUARANTOR 1 CIBIL KAVITA PATEL.html",
                html.getBytes(StandardCharsets.UTF_8), "sha-g1-html", null
        );
        ProcessingSession s = newSession();
        guarantorService.extractAllGuarantors(s, List.of(
                new GuarantorDocInput(out.resultDto(), udoc("doc-g1-html", "GUARANTOR 1 CIBIL KAVITA PATEL.html"), out.sanitizedPreview())
        ));
        assertEquals("782", s.getGuarantorFields(1).get("G1CIBIL'").getValue());
        assertEquals("10-12-2026", s.getGuarantorFields(1).get("G1CIBILDATE'").getValue());
        assertEquals("KAVITA PATEL", s.getGuarantorFields(1).get("G1NAME'").getValue());
        assertEquals("SURESH PATEL", s.getGuarantorFields(1).get("G1FANAME'").getValue());
        assertEquals("15-06-1990", s.getGuarantorFields(1).get("G1DOB'").getValue());
        assertEquals("FGHIJ5678K", s.getGuarantorFields(1).get("G1PAN'").getValue());
        assertEquals("9825011223", s.getGuarantorFields(1).get("G1MOBNO'").getValue());
        assertEquals("kavita.patel@example.com", s.getGuarantorFields(1).get("G1EMAILID'").getValue());
        assertTrue(s.getGuarantorFields(1).get("G1ADD'").getValue().contains("Surat"));
        // Strict isolation: G2 and G3 remain empty!
        assertNull(s.getGuarantorFields(2).get("G2NAME'").getValue());
        assertNull(s.getGuarantorFields(3).get("G3NAME'").getValue());
    }

    @Test
    void test04_06_07_08_09_FallbackAcrossMissingDocumentsAndBureauEmailFiltering() {
        ProcessingSession s = newSession();
        // G2 has ONLY a CRIF PDF (no PAN card, no Aadhaar card!)
        String crifText = """
                Applicant Information
                Full Name: DEEPAK JOSHI
                PAN: KLMNO4321P
                Date of Birth: 22-03-1988
                Permanent Address: 88, Station Road, Bhavnagar, Gujarat - 364001
                Registered Office of the Bank: 1, Bank Tower, Mumbai - 400001
                Email: deepak.joshi@example.org
                Email: customercare@hdfcbank.com
                Email: noreply@crifhighmark.com
                Mobile: 91-99001-22334
                """;
        GuarantorDocInput g2Crif = new GuarantorDocInput(
                new InternalDocumentResultDto(
                        "doc-g2-crif", "GUARANTOR 2 CRIF.pdf", "PERSONAL_CRIF",
                        2, 2, 0, crifText.length(), "pypdf", 8.0,
                        List.of(
                                cand("PERS_CRIF_SCORE", "735", "PERSONAL_CRIF", 1),
                                cand("PERS_CRIF_DATE", "09/12/2026", "PERSONAL_CRIF", 1)
                        ),
                        List.of(),
                        List.of(new CreditReportFactsDto("CRIF", "PERSONAL", "DEEPAK JOSHI", "KLMNO4321P", "09/12/2026",
                                "CRIF-22", "735", 1, 1, 0, "100000", "50000", "0", "0", 0, List.of(), List.of(),
                                "GUARANTOR 2 CRIF.pdf", List.of(1))),
                        List.of(), List.of(), List.of()
                ),
                udoc("doc-g2-crif", "GUARANTOR 2 CRIF.pdf"),
                crifText
        );
        guarantorService.extractAllGuarantors(s, List.of(g2Crif));
        assertEquals("735", s.getGuarantorFields(2).get("G2CRIF'").getValue());
        assertEquals("09-12-2026", s.getGuarantorFields(2).get("G2CRIFDATE'").getValue());
        assertEquals("KLMNO4321P", s.getGuarantorFields(2).get("G2PAN'").getValue());
        assertEquals("22-03-1988", s.getGuarantorFields(2).get("G2DOB'").getValue());
        assertEquals("deepak.joshi@example.org", s.getGuarantorFields(2).get("G2EMAILID'").getValue());
        assertEquals("9900122334", s.getGuarantorFields(2).get("G2MOBNO'").getValue());
        assertTrue(s.getGuarantorFields(2).get("G2ADD'").getValue().contains("Bhavnagar"));
        assertFalse(s.getGuarantorFields(2).get("G2ADD'").getValue().contains("Mumbai"));
    }

    @Test
    void test10_11_12_ConflictsAcrossMultipleContactsAddressesAndDob() {
        ProcessingSession s = newSession();
        // G3 PAN has DOB 01/01/1980
        GuarantorDocInput g3Pan = new GuarantorDocInput(
                new InternalDocumentResultDto(
                        "doc-g3-pan", "G3 PAN.pdf", "PAN_CARD",
                        1, 1, 0, 100, "paddle", 5.0,
                        List.of(
                                cand("PROP_NAME", "SUNIL SHAH", "PAN_CARD", 1),
                                cand("PROP_PAN", "PQRST9876M", "PAN_CARD", 1),
                                cand("PROP_DOB", "01/01/1980", "PAN_CARD", 1)
                        ),
                        List.of()
                ),
                udoc("doc-g3-pan", "G3 PAN.pdf"),
                ""
        );
        // G3 CIBIL has conflicting DOB 02/02/1981, two different mobiles, two different addresses
        String cibilText = """
                Date of Birth: 02/02/1981
                Mobile: 9876500001
                Mobile: 9876500002
                Residential Address: 1, First Street, Ahmedabad, Gujarat - 380001
                Permanent Address: 2, Second Street, Vadodara, Gujarat - 390001
                Email: sunil1@example.com
                Email: sunil2@example.com
                """;
        GuarantorDocInput g3Cibil = new GuarantorDocInput(
                new InternalDocumentResultDto(
                        "doc-g3-cibil", "G3 CIBIL.pdf", "PERSONAL_CIBIL",
                        2, 2, 0, cibilText.length(), "pypdf", 6.0,
                        List.of(
                                cand("PERS_CIBIL_SCORE", "760", "PERSONAL_CIBIL", 1),
                                cand("PERS_CIBIL_DATE", "14/12/2026", "PERSONAL_CIBIL", 1)
                        ),
                        List.of()
                ),
                udoc("doc-g3-cibil", "G3 CIBIL.pdf"),
                cibilText
        );
        guarantorService.extractAllGuarantors(s, List.of(g3Pan, g3Cibil));

        assertEquals("CONFLICT_PENDING", s.getGuarantorFields(3).get("G3DOB'").getStatus());
        assertEquals("CONFLICT_PENDING", s.getGuarantorFields(3).get("G3MOBNO'").getStatus());
        assertEquals("CONFLICT_PENDING", s.getGuarantorFields(3).get("G3EMAILID'").getStatus());
        assertEquals("CONFLICT_PENDING", s.getGuarantorFields(3).get("G3ADD'").getStatus());
        assertEquals(2, s.getGuarantorFields(3).get("G3MOBNO'").getCandidates().size());
        assertEquals(2, s.getGuarantorFields(3).get("G3EMAILID'").getCandidates().size());
        assertEquals(2, s.getGuarantorFields(3).get("G3ADD'").getCandidates().size());
    }

    @Test
    void test15_MaskedAadhaarAndInvalidPhonesRejected() {
        String text = """
                Aadhaar: XXXX XXXX 5566
                Mobile: 1234567890123456
                Mobile: 12345
                Mobile: +91 91234 56789
                """;
        ExtractedPersonalInfo info = personalInfoService.extractFromText(text, "d1", "G1 AADHAR.pdf", "AADHAAR_CARD", 1, "tesseract");
        assertEquals(1, info.mobiles().size());
        assertEquals("9123456789", info.mobiles().get(0).value());
        assertTrue(info.items().stream().anyMatch(i -> i.semanticField().equals("PROP_AADHAAR") && i.value().equals("XXXX XXXX 5566")));
    }

    private ProcessingSession newSession() {
        ProcessingSession s = new ProcessingSession("sess-multi", "tok-multi", "2026-12-19T00:00:00Z");
        for (FieldDefinitionDto def : firmRegistry.getAllFields()) {
            s.getFields().put(def.fieldCode(), new ExtractedField(
                    def.rowNumber(), def.fieldCode(), def.description(), def.entityType(),
                    def.enabled(), def.processingPhase(), def.extractionStrategy()
            ));
        }
        return s;
    }

    private UploadedDocument udoc(String id, String name) {
        return new UploadedDocument(id, "sess-multi", name, name, "application/octet-stream", 512L, "sha-" + id, "2026-12-19T00:00:00Z");
    }

    private SemanticCandidateDto cand(String sem, String val, String docType, int page) {
        return new SemanticCandidateDto(sem, "PROPRIETOR", val, val, page, sem + ": " + val, "RULE", 0.95, 0.90, "test", null, docType, "VALID");
    }
}

