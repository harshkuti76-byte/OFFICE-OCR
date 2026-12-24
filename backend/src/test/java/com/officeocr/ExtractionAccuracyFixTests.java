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
import com.officeocr.service.FieldRegistryService;
import com.officeocr.summary.IndianCurrencyFormatter;
import com.officeocr.summary.OverdueSummaryGenerator;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ExtractionAccuracyFixTests {

    private FieldNormalizationService normalizer;
    private PersonalInfoExtractionService personalInfoService;
    private GuarantorExtractionService guarantorService;
    private FieldRegistryService firmRegistry;
    private HtmlDocumentExtractor htmlExtractor;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper();
        normalizer = new FieldNormalizationService();
        personalInfoService = new PersonalInfoExtractionService(normalizer);
        IndianCurrencyFormatter currency = new IndianCurrencyFormatter();
        OverdueSummaryGenerator overdue = new OverdueSummaryGenerator(currency);
        guarantorService = new GuarantorExtractionService(
                new GuarantorFieldRegistryService(mapper),
                new GuarantorFilenameClassifier(),
                normalizer,
                currency,
                overdue,
                personalInfoService
        );
        firmRegistry = new FieldRegistryService(mapper);
        htmlExtractor = new HtmlDocumentExtractor(20 * 1024 * 1024L, normalizer, currency);
    }

    @Test
    void testHtmlCibilScoreLegend300IsNeverSelectedAsActualScore() {
        String html = """
                <html><head><title>CIBIL Consumer Report</title></head>
                <body>
                  <h1>TransUnion CIBIL Credit Information Report</h1>
                  <p>The CIBIL Score ranges from 300 to 900. Minimum Score: 300. Maximum Score: 900.</p>
                  <table>
                    <tr><td>Score Range</td><td>300 - 900</td></tr>
                    <tr><td>Minimum Score</td><td>300</td></tr>
                    <tr><td>CIBIL Score Description</td><td>A score closer to 300 indicates higher risk.</td></tr>
                  </table>
                </body></html>
                """;
        HtmlExtractionOutcome out = htmlExtractor.processHtmlDocument(
                "doc-legend", "GUARANTOR 1 CIBIL.html",
                html.getBytes(StandardCharsets.UTF_8), "sha-legend", null
        );
        assertTrue(out.resultDto().candidates().stream()
                .noneMatch(c -> "PERS_CIBIL_SCORE".equals(c.semanticField()) && "300".equals(c.value())));
    }

    @Test
    void testHtmlCibilExtractsActualScoreAndReportDateDespiteRangeLegend() {
        String html = """
                <html><head><title>CIBIL Consumer Report</title></head>
                <body>
                  <h1>TransUnion CIBIL Credit Information Report</h1>
                  <p>Report Date &amp; Time: 19/12/2026 03:45:10 PM</p>
                  <p>CIBIL Score ranges from 300 to 900.</p>
                  <table>
                    <tr><td>CIBIL TRANSUNION SCORE(S)</td><td>774</td></tr>
                    <tr><td>Consumer Name</td><td>D.O.B:22/10/1988</td></tr>
                    <tr><td>Applicant Name</td><td>PRIYA SHAH</td></tr>
                    <tr><td>Order Number</td><td>ECN987654 Prepared For: SAMPLE BANK</td></tr>
                  </table>
                </body></html>
                """;
        HtmlExtractionOutcome out = htmlExtractor.processHtmlDocument(
                "doc-real-score", "GUARANTOR 2 CIBIL.html",
                html.getBytes(StandardCharsets.UTF_8), "sha-real-score", null
        );
        var cands = out.resultDto().candidates();
        assertTrue(cands.stream().anyMatch(c -> "PERS_CIBIL_SCORE".equals(c.semanticField()) && "774".equals(c.value())));
        assertTrue(cands.stream().anyMatch(c -> "PERS_CIBIL_DATE".equals(c.semanticField()) && "19/12/2026".equals(c.value())));
        assertTrue(cands.stream().noneMatch(c -> "PROP_NAME".equals(c.semanticField()) && c.value().contains("D.O.B")));
        assertTrue(cands.stream().anyMatch(c -> "PROP_NAME".equals(c.semanticField()) && "PRIYA SHAH".equals(c.value())));
        assertEquals("ECN987654", out.resultDto().creditReportFacts().get(0).reportReference());
    }

    @Test
    void testRejectsDobAsNameAndOccupationCodesAsBackground() {
        assertFalse(PersonalInfoExtractionService.isPlausiblePersonName("D.O.B:22/10/1988"));
        assertFalse(PersonalInfoExtractionService.isPlausiblePersonName("Occupation Codes"));
        assertFalse(PersonalInfoExtractionService.isPlausiblePersonName("123456"));
        assertTrue(PersonalInfoExtractionService.isPlausiblePersonName("R. K. PATEL"));
        assertTrue(PersonalInfoExtractionService.isPlausiblePersonName("ASHOKBHAI KABABHAI SANKHAT"));

        assertFalse(PersonalInfoExtractionService.isPlausibleBackgroundOrQualification("Occupation Codes"));
        assertFalse(PersonalInfoExtractionService.isPlausibleBackgroundOrQualification("Employment Details"));
        assertTrue(PersonalInfoExtractionService.isPlausibleBackgroundOrQualification("Salaried engineer with 8 years experience"));
    }

    @Test
    void testTokenOrderNameVariationsResolveWithoutFalseConflict() {
        ProcessingSession s = newSession();
        GuarantorDocInput pan = new GuarantorDocInput(
                new InternalDocumentResultDto("d-pan", "G1 PAN.pdf", "PAN_CARD", 1, 1, 0, 100, "paddle", 5.0,
                        List.of(cand("PROP_NAME", "ALPHA BETA GAMMA", "PAN_CARD", 1)), List.of()),
                udoc("d-pan", "G1 PAN.pdf"), ""
        );
        GuarantorDocInput cibil = new GuarantorDocInput(
                new InternalDocumentResultDto("d-cibil", "G1 CIBIL.pdf", "PERSONAL_CIBIL", 1, 1, 0, 100, "pypdf", 5.0,
                        List.of(cand("PROP_NAME", "GAMMA ALPHA BETA", "PERSONAL_CIBIL", 1)), List.of()),
                udoc("d-cibil", "G1 CIBIL.pdf"), ""
        );
        guarantorService.extractAllGuarantors(s, List.of(pan, cibil));
        ExtractedField nameField = s.getGuarantorFields(1).get("G1NAME'");
        assertEquals("EXTRACTED", nameField.getStatus());
        assertEquals("ALPHA BETA GAMMA", nameField.getValue());
    }

    @Test
    void testApprovedBankingProposalCibilAndCrifBriefTemplates() {
        ProcessingSession s = newSession();
        GuarantorDocInput g1Cibil = new GuarantorDocInput(
                new InternalDocumentResultDto(
                        "d-c1", "G1 CIBIL.pdf", "PERSONAL_CIBIL", 2, 2, 0, 500, "pypdf", 8.0,
                        List.of(
                                cand("PERS_CIBIL_SCORE", "780", "PERSONAL_CIBIL", 1),
                                cand("PERS_CIBIL_DATE", "19/12/2026", "PERSONAL_CIBIL", 1)
                        ),
                        List.of(),
                        List.of(new CreditReportFactsDto(
                                "CIBIL", "PERSONAL", "TEST ONE", null, null, "19/12/2026", "ORD-111",
                                "780", 3, 2, 1, 0, null, null, null, "1500000", "450000", "0", "0",
                                true, false, 1, 0, 0, 0, null, null, "Standard", "INR", "REPORT_SUMMARY_TABLE",
                                List.of(), List.of(), List.of(), "G1 CIBIL.pdf", List.of(1)
                        )),
                        List.of(), List.of(), List.of()
                ),
                udoc("d-c1", "G1 CIBIL.pdf"), ""
        );
        GuarantorDocInput g1Crif = new GuarantorDocInput(
                new InternalDocumentResultDto(
                        "d-r1", "G1 CRIF.pdf", "PERSONAL_CRIF", 2, 2, 0, 500, "pypdf", 8.0,
                        List.of(
                                cand("PERS_CRIF_SCORE", "745", "PERSONAL_CRIF", 1),
                                cand("PERS_CRIF_DATE", "18/12/2026", "PERSONAL_CRIF", 1)
                        ),
                        List.of(),
                        List.of(new CreditReportFactsDto(
                                "CRIF", "PERSONAL", "TEST ONE", null, null, "18/12/2026", "REF-222",
                                "745", 1, 1, 0, 0, null, null, null, "500000", "200000", "0", "0",
                                true, false, 0, 0, 0, 0, null, null, "Standard", "INR", "REPORT_SUMMARY_TABLE",
                                List.of(), List.of(), List.of(), "G1 CRIF.pdf", List.of(1)
                        )),
                        List.of(), List.of(), List.of()
                ),
                udoc("d-r1", "G1 CRIF.pdf"), ""
        );
        guarantorService.extractAllGuarantors(s, List.of(g1Cibil, g1Crif));

        ExtractedField cb = s.getGuarantorFields(1).get("G1CIBILBRIEF'");
        assertEquals("GENERATED", cb.getStatus());
        assertTrue(cb.getValue().contains("Having CIBIL Score of 780 as per CIBIL Report dated 19/12/2026 vide order no. ORD-111."));
        assertTrue(cb.getValue().contains("There is a total of -03- accounts reported in the CIBIL out of which -02- accounts are in open status"));

        ExtractedField crb = s.getGuarantorFields(1).get("G1CRIFBRIEF'");
        assertEquals("GENERATED", crb.getStatus());
        assertTrue(crb.getValue().contains("Having CRIF score of 745 as per report dated 18/12/2026 vide ref no.REF-222."));
        assertTrue(crb.getValue().contains("There is a total -01- account reported out of which -01- account is in active status"));
    }

    @Test
    void testHtmlPersonalCrifUsesDateOfRequestOnlyAndNeverSubstitutesDateOfIssue() {
        String htmlWithBoth = """
                <html><head><title>CRIF High Mark Consumer Credit Report</title></head>
                <body>
                  <h1>CRIF High Mark Consumer Credit Report</h1>
                  <table>
                    <tr><td>Date of Request</td><td>15/12/2026</td></tr>
                    <tr><td>Date of Issue</td><td>18/12/2026</td></tr>
                    <tr><td>CRIF Score</td><td>765</td></tr>
                  </table>
                </body></html>
                """;
        HtmlExtractionOutcome outBoth = htmlExtractor.processHtmlDocument(
                "d-crif-both", "CRIF SAMPLE PERSON.html",
                htmlWithBoth.getBytes(StandardCharsets.UTF_8), "sha-cboth", null
        );
        assertTrue(outBoth.resultDto().candidates().stream()
                .anyMatch(c -> "PERS_CRIF_DATE".equals(c.semanticField()) && "15/12/2026".equals(c.value())));

        String htmlIssueOnly = """
                <html><head><title>CRIF High Mark Consumer Credit Report</title></head>
                <body>
                  <h1>CRIF High Mark Consumer Credit Report</h1>
                  <table>
                    <tr><td>Date of Issue</td><td>18/12/2026</td></tr>
                    <tr><td>CRIF Score</td><td>765</td></tr>
                  </table>
                </body></html>
                """;
        HtmlExtractionOutcome outIssueOnly = htmlExtractor.processHtmlDocument(
                "d-crif-iss", "CRIF SAMPLE PERSON 2.html",
                htmlIssueOnly.getBytes(StandardCharsets.UTF_8), "sha-ciss", null
        );
        assertTrue(outIssueOnly.resultDto().candidates().stream()
                .noneMatch(c -> "PERS_CRIF_DATE".equals(c.semanticField())));
    }

    private ProcessingSession newSession() {
        ProcessingSession s = new ProcessingSession("sess-acc", "tok-acc", "2026-12-21T00:00:00Z");
        for (FieldDefinitionDto def : firmRegistry.getAllFields()) {
            s.getFields().put(def.fieldCode(), new ExtractedField(
                    def.rowNumber(), def.fieldCode(), def.description(), def.entityType(),
                    def.enabled(), def.processingPhase(), def.extractionStrategy()
            ));
        }
        return s;
    }

    private UploadedDocument udoc(String id, String name) {
        return new UploadedDocument(id, "sess-acc", name, name, "application/octet-stream", 512L, "sha-" + id, "2026-12-21T00:00:00Z");
    }

    private SemanticCandidateDto cand(String sem, String val, String docType, int page) {
        return new SemanticCandidateDto(sem, "PROPRIETOR", val, val, page, sem + ": " + val, "RULE", 0.95, 0.90, "test", null, docType, "VALID");
    }
}

