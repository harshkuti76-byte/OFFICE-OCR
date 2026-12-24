package com.officeocr;

import static org.junit.jupiter.api.Assertions.*;

import com.officeocr.conflict.CandidateMergeService;
import com.officeocr.conflict.ConflictResolutionService;
import com.officeocr.dto.InternalOcrDtos.BackgroundFactsDto;
import com.officeocr.dto.InternalOcrDtos.CreditReportFactsDto;
import com.officeocr.dto.InternalOcrDtos.InternalDocumentResultDto;
import com.officeocr.dto.InternalOcrDtos.InternalJobResultDto;
import com.officeocr.dto.InternalOcrDtos.SemanticCandidateDto;
import com.officeocr.entity.ExtractedField;
import com.officeocr.entity.ProcessingSession;
import com.officeocr.entity.SummaryEvidence;
import com.officeocr.extraction.FieldMappingService;
import com.officeocr.extraction.FieldNormalizationService;
import com.officeocr.extraction.ProprietorIdentityService;
import com.officeocr.service.CorrectionStoreService;
import com.officeocr.service.FieldRegistryService;
import com.officeocr.service.ProcessingSessionService;
import com.officeocr.summary.CommercialCibilSummaryGenerator;
import com.officeocr.summary.CommercialCrifSummaryGenerator;
import com.officeocr.summary.FirmBackgroundGenerator;
import com.officeocr.summary.IndianCurrencyFormatter;
import com.officeocr.summary.OverdueSummaryGenerator;
import com.officeocr.summary.PersonalCibilSummaryGenerator;
import com.officeocr.summary.PersonalCrifSummaryGenerator;
import com.officeocr.summary.ProprietorBackgroundGenerator;
import com.officeocr.summary.SummaryDependencyResolver;
import com.officeocr.summary.SummaryEvidenceValidator;
import com.officeocr.summary.SummaryGenerationService;
import com.officeocr.summary.SummaryTemplateRegistry;
import com.officeocr.validation.CrossDocumentVerificationService;
import com.officeocr.validation.FieldValidationService;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class Phase6SummaryGenerationTests {

    @Autowired private ProcessingSessionService sessionService;
    @Autowired private FieldRegistryService registryService;
    @Autowired private FieldValidationService validationService;
    @Autowired private CrossDocumentVerificationService crossDocService;
    @Autowired private ProprietorIdentityService propIdentityService;
    @Autowired private FieldMappingService mappingService;
    @Autowired private CandidateMergeService mergeService;
    @Autowired private SummaryGenerationService summaryGenerationService;
    @Autowired private IndianCurrencyFormatter currencyFormatter;
    @Autowired private OverdueSummaryGenerator overdueSummaryGenerator;
    @Autowired private SummaryTemplateRegistry templateRegistry;
    @Autowired private SummaryEvidenceValidator summaryValidator;
    @Autowired private CommercialCibilSummaryGenerator commCibilGen;
    @Autowired private CommercialCrifSummaryGenerator commCrifGen;
    @Autowired private FirmBackgroundGenerator firmBgGen;
    @Autowired private ProprietorBackgroundGenerator propBgGen;
    @Autowired private PersonalCibilSummaryGenerator persCibilGen;
    @Autowired private PersonalCrifSummaryGenerator persCrifGen;
    @Autowired private SummaryDependencyResolver depResolver;

    private static final String GST_CHARSET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";

    private static String validGstin(String prefix14) {
        int total = 0;
        for (int i = 0; i < 14; i++) {
            int val = GST_CHARSET.indexOf(prefix14.charAt(i));
            int factor = (i % 2 == 0) ? 1 : 2;
            int prod = val * factor;
            total += (prod / 36) + (prod % 36);
        }
        int check = (36 - (total % 36)) % 36;
        return prefix14 + GST_CHARSET.charAt(check);
    }

    private SemanticCandidateDto cand(String semantic, String entity, String val, String docType, String docName, String table) {
        return new SemanticCandidateDto(
                semantic, entity, val, val, 1,
                "Supporting text for " + semantic + " in " + docName,
                "EXACT_LABEL", 0.94, null, "phase6-test",
                List.of(12.0, 24.0, 240.0, 48.0),
                docType, null, semantic, table, 900, 1200, "MATCHED", null, null, "pypdf", null
        );
    }

    @Test
    void currencyFormatterAndProposalFormattingHelpersWorkCorrectly() {
        assertNull(currencyFormatter.parseAmount(null, "INR"));
        assertNull(currencyFormatter.parseAmount("N/A", "INR"));
        assertEquals("Rs.23,07,818/-", currencyFormatter.formatProposalRupees("23,07,818", "INR"));
        assertEquals("Rs.71,86,379/-", currencyFormatter.formatProposalRupees("7186379", "INR"));
        assertEquals("Rs.1,50,000.50/-", currencyFormatter.formatProposalRupees("₹1,50,000.50", "INR"));
        assertEquals(new BigDecimal("1250000.00"), currencyFormatter.parseAmount("12.50 Lakhs", "INR"));
        assertEquals("Rs.2,50,000/-", currencyFormatter.formatProposalRupees("250", "THOUSANDS"));
        assertEquals("-01-", templateRegistry.formatAccountCount(1));
        assertEquals("-06-", templateRegistry.formatAccountCount(6));
        assertEquals("-10-", templateRegistry.formatAccountCount(10));
        assertEquals("1st April 2010", templateRegistry.formatOrdinalLongDate(LocalDate.of(2010, 4, 1)));
        assertEquals("22nd June 2020", templateRegistry.formatOrdinalLongDate(LocalDate.of(2020, 6, 22)));
        assertEquals("01/04/2010", templateRegistry.formatProposalDate(LocalDate.of(2010, 4, 1)));
    }

    @Test
    void overdueSummaryGeneratorCoversAllMandatoryBranchesAndAdverseFacts() {
        // 1. Current zero + verified absent historical
        var clean = new CreditReportFactsDto("CIBIL", "COMMERCIAL", "FIRM", null, null, "10/02/2026", "R1", "CMR-3",
                2, 1, 1, 0, null, null, null, "10,00,000", "5,00,000", "0", null, true, false,
                0, 0, 0, 0, null, null, null, "INR", "REPORT_SUMMARY_TABLE",
                List.of(), List.of(), List.of(), "CC.pdf", List.of(1));
        assertEquals("No overdue reported at present and in the past.", overdueSummaryGenerator.generate(clean));

        // 2. Positive current overdue (plus historical)
        var posCur = new CreditReportFactsDto("CIBIL", "COMMERCIAL", "FIRM", null, null, "10/02/2026", "R1", "CMR-5",
                2, 2, 0, null, null, null, null, null, "10,00,000", "55,000", null, false, true,
                0, 60, 0, 0, null, null, null, "INR", "REPORT_SUMMARY_TABLE",
                List.of(), List.of(), List.of(), "CC.pdf", List.of(1));
        String posText = overdueSummaryGenerator.generate(posCur);
        assertTrue(posText.contains("Current overdue amount of Rs.55,000/- is reported."));
        assertTrue(posText.contains("Overdue has been reported in the past."));

        // 3. Explicit zero current + historical exists
        var zeroCurPast = new CreditReportFactsDto("CRIF", "COMMERCIAL", "FIRM", null, null, "10/02/2026", "R2", "720",
                2, 1, 1, 0, null, null, null, null, "4,00,000", "0", null, false, true,
                0, 30, 0, 0, null, null, null, "INR", "REPORT_SUMMARY_TABLE",
                List.of(), List.of(), List.of(), "CR.pdf", List.of(1));
        String zeroPastText = overdueSummaryGenerator.generate(zeroCurPast);
        assertTrue(zeroPastText.contains("No current overdue reported. Overdue has been reported in the past."));

        // 4. Explicit zero current + historical unavailable
        var zeroCurUnavail = new CreditReportFactsDto("CRIF", "PERSONAL", "PROP", null, null, "10/02/2026", "R3", "760",
                1, 1, 0, 0, null, null, null, null, "2,00,000", "0", null, null, null,
                0, 0, 0, 0, null, null, null, "INR", "REPORT_SUMMARY_TABLE",
                List.of(), List.of(), List.of(), "PCR.pdf", List.of(1));
        assertEquals("No current overdue reported. Historical overdue details are unavailable.",
                overdueSummaryGenerator.generate(zeroCurUnavail));

        // 5. Overdue cannot be verified + table header noise ignored
        var unverifiable = new CreditReportFactsDto("CIBIL", "COMMERCIAL", "FIRM", null, null, "10/02/2026", "R4", "CMR-6",
                null, null, null, null, null, null, null, null, null, null, null, null, null,
                0, 0, 0, 0, null, null, null, "INR", null,
                List.of("(AC)/ DAYS PAST DUE (DPD) - UPTO 36 MONTHS"), List.of(), List.of(), "CC2.pdf", List.of(1));
        assertEquals("Overdue details could not be verified from the available report.",
                overdueSummaryGenerator.generate(unverifiable));
    }

    @Test
    void generatesAllSixBankingProposalSummariesCleanlyAndHandlesSingularPluralAndConstitution() {
        String gstin = validGstin("24AAAPA1234A1Z");
        ProcessingSession s = sessionService.createSession().session();

        var docGst = new InternalDocumentResultDto(
                "d1", "GST_SYNTHETIC.pdf", "GST_CERTIFICATE", 2, 2, 0, 400, "pypdf", 5.0,
                List.of(
                        cand("FIRM_NAME", "FIRM", "SYNTHETIC COLD FOODS", "GST_CERTIFICATE", "GST_SYNTHETIC.pdf", null),
                        cand("FIRM_GSTIN", "FIRM", gstin, "GST_CERTIFICATE", "GST_SYNTHETIC.pdf", null),
                        cand("FIRM_GST_DATE", "FIRM", "01/07/2020", "GST_CERTIFICATE", "GST_SYNTHETIC.pdf", "Period of Validity"),
                        cand("FIRM_REG_ADDRESS", "FIRM", "Plot 12, GIDC, Mahuva, Bhavnagar, Gujarat-364290", "GST_CERTIFICATE", "GST_SYNTHETIC.pdf", null)
                ),
                List.of(), List.of(),
                List.of(new BackgroundFactsDto("GST_CERTIFICATE", "SYNTHETIC COLD FOODS", null, null, "AAAPA1234A", gstin,
                        "Plot 12, GIDC", List.of(), null, "Proprietorship", null, null, null, null, null, null, null, null, null, List.of(), "GST_SYNTHETIC.pdf", List.of(1))),
                List.of(), List.of()
        );

        var docUdyam = new InternalDocumentResultDto(
                "d2", "UDYAM_SYNTHETIC.pdf", "UDYAM_CERTIFICATE", 2, 2, 0, 350, "pypdf", 5.0,
                List.of(
                        cand("FIRM_UDYAM", "FIRM", "UDYAM-GJ-05-0012345", "UDYAM_CERTIFICATE", "UDYAM_SYNTHETIC.pdf", null),
                        cand("FIRM_UDYAM_DATE", "FIRM", "01/04/2010", "UDYAM_CERTIFICATE", "UDYAM_SYNTHETIC.pdf", null),
                        cand("FIRM_ACTIVITY", "FIRM", "Warehousing of refrigerated (cold storage)", "UDYAM_CERTIFICATE", "UDYAM_SYNTHETIC.pdf", "NIC-5")
                ),
                List.of(), List.of(),
                List.of(new BackgroundFactsDto("UDYAM_CERTIFICATE", "SYNTHETIC COLD FOODS", null, "ROHAN KUMAR SHAH", null, null,
                        null, List.of(), "Warehousing of refrigerated (cold storage)", "Proprietary", "2024-25", null, "01/04/2010", "Micro",
                        null, "working capital expansion for cold chain", "45,00,000", null, null, null, null, List.of(), "UDYAM_SYNTHETIC.pdf", List.of(1))),
                List.of(), List.of()
        );

        var docPanAadhaar = new InternalDocumentResultDto(
                "d3", "PAN_AADHAR_ROHAN.pdf", "COMBINED_PAN_AADHAAR", 2, 2, 0, 300, "pypdf", 5.0,
                List.of(
                        cand("PROP_NAME", "PROPRIETOR", "ROHAN KUMAR SHAH", "PAN_CARD", "PAN_AADHAR_ROHAN.pdf", null),
                        cand("PROP_FATHER_NAME", "PROPRIETOR", "MOHANLAL SHAH", "PAN_CARD", "PAN_AADHAR_ROHAN.pdf", null),
                        cand("PROP_DOB", "PROPRIETOR", "10/05/1984", "PAN_CARD", "PAN_AADHAR_ROHAN.pdf", null),
                        cand("PROP_PAN", "PROPRIETOR", "AAAPA1234A", "PAN_CARD", "PAN_AADHAR_ROHAN.pdf", null),
                        cand("PROP_ADDRESS", "PROPRIETOR", "24, Station Road, Mahuva, Gujarat-364290", "AADHAAR_CARD", "PAN_AADHAR_ROHAN.pdf", null),
                        cand("PROP_AADHAAR", "PROPRIETOR", "234123412341", "AADHAAR_CARD", "PAN_AADHAR_ROHAN.pdf", null)
                ),
                List.of(), List.of(), List.of(), List.of(), List.of()
        );

        var commCibilFacts = new CreditReportFactsDto(
                "CIBIL", "COMMERCIAL", "SYNTHETIC COLD FOODS", "AA******4A", null, "10/02/2026", "CC-100", "CMR-5",
                4, 2, 2, 1, 2, 0, null, "25,00,000", "23,07,818", "55,000", null, false, true,
                1, 60, 0, 0, null, null, null, "INR", "REPORT_SUMMARY_TABLE",
                List.of(), List.of("Max DPD 60 days observed"), List.of("Page 2 [outstandingAmount]: Total Outstanding 23,07,818"),
                "COMM_CIBIL.pdf", List.of(1, 2)
        );
        var docCommCibil = new InternalDocumentResultDto(
                "d4", "COMM_CIBIL.pdf", "COMMERCIAL_CIBIL", 2, 2, 0, 500, "pypdf", 5.0,
                List.of(
                        cand("COMM_CIBIL_RANK", "FIRM", "CMR-5", "COMMERCIAL_CIBIL", "COMM_CIBIL.pdf", null),
                        cand("COMM_CIBIL_DATE", "FIRM", "10/02/2026", "COMMERCIAL_CIBIL", "COMM_CIBIL.pdf", null)
                ),
                List.of(), List.of(commCibilFacts), List.of(), List.of(), List.of()
        );

        var commCrifFacts = new CreditReportFactsDto(
                "CRIF", "COMMERCIAL", "SYNTHETIC COLD FOODS", null, null, "11/02/2026", "CR-200", "720",
                3, 1, 2, 0, null, null, null, null, "71,86,379", "0", null, true, false,
                0, 0, 1, 0, "Suit Filed", null, null, "INR", "REPORT_SUMMARY_TABLE",
                List.of("Written-off"), List.of(), List.of("Page 1 [writtenOffAccounts]: Written-off Accounts: 1"),
                "COMM_CRIF.pdf", List.of(1)
        );
        var docCommCrif = new InternalDocumentResultDto(
                "d5", "COMM_CRIF.pdf", "COMMERCIAL_CRIF", 1, 1, 0, 300, "pypdf", 5.0,
                List.of(
                        cand("COMM_CRIF_SCORE", "FIRM", "720", "COMMERCIAL_CRIF", "COMM_CRIF.pdf", null),
                        cand("COMM_CRIF_DATE", "FIRM", "11/02/2026", "COMMERCIAL_CRIF", "COMM_CRIF.pdf", null)
                ),
                List.of(), List.of(commCrifFacts), List.of(), List.of(), List.of()
        );

        // Personal CIBIL has reordered name "SHAH ROHAN KUMAR" & 0 active accounts
        var persCibilFacts = new CreditReportFactsDto(
                "CIBIL", "PERSONAL", "SHAH ROHAN KUMAR", "AAAPA1234A", "10/05/1984", "12-12-2026", "PC-300", "785",
                1, 0, 1, 0, null, null, null, "10,00,000", "0", "0", null, true, false,
                1, 0, 0, 0, null, null, null, "INR", "REPORT_SUMMARY_TABLE",
                List.of(), List.of(), List.of("Page 1 [score]: 785"), "PERS_CIBIL.pdf", List.of(1)
        );
        var docPersCibil = new InternalDocumentResultDto(
                "d6", "PERS_CIBIL.pdf", "PERSONAL_CIBIL", 1, 1, 0, 300, "pypdf", 5.0,
                List.of(
                        cand("PERS_CIBIL_SCORE", "PROPRIETOR", "785", "PERSONAL_CIBIL", "PERS_CIBIL.pdf", null),
                        cand("PERS_CIBIL_DATE", "PROPRIETOR", "12/12/2026", "PERSONAL_CIBIL", "PERS_CIBIL.pdf", null)
                ),
                List.of(), List.of(persCibilFacts), List.of(), List.of(), List.of()
        );

        // Personal CRIF has proprietor report + unrelated family member ("SEEMA SHAH") + duplicate snapshot
        var persCrifFacts = new CreditReportFactsDto(
                "CRIF", "PERSONAL", "ROHAN KUMAR SHAH", "AAAPA1234A", "10/05/1984", "13-12-2026", "PCR-400", "742",
                2, 1, 1, 0, null, null, null, null, "1,25,000", null, null, null, null,
                0, 0, 0, 0, null, null, null, "INR", "REPORT_SUMMARY_TABLE",
                List.of(), List.of(), List.of("Page 1 [score]: 742"), "PERS_CRIF.pdf", List.of(1)
        );
        var spouseCrifFacts = new CreditReportFactsDto(
                "CRIF", "PERSONAL", "SEEMA SHAH", "ZZZZZ9999Z", null, "14-12-2026", "PCR-999", "810",
                1, 1, 0, 0, null, null, null, null, "90,000", null, null, null, null,
                0, 0, 0, 0, null, null, null, "INR", "REPORT_SUMMARY_TABLE",
                List.of(), List.of(), List.of(), "CRIF_SEEMA.pdf", List.of(1)
        );
        var docPersCrif = new InternalDocumentResultDto(
                "d7", "PERS_CRIF.pdf", "PERSONAL_CRIF", 1, 1, 0, 300, "pypdf", 5.0,
                List.of(
                        cand("PERS_CRIF_SCORE", "PROPRIETOR", "742", "PERSONAL_CRIF", "PERS_CRIF.pdf", null),
                        cand("PERS_CRIF_DATE", "PROPRIETOR", "13-12-2026", "PERSONAL_CRIF", "PERS_CRIF.pdf", null)
                ),
                List.of(), List.of(persCrifFacts, persCrifFacts, spouseCrifFacts), List.of(), List.of(), List.of()
        );

        mappingService.mapResults(s, new InternalJobResultDto("j-p6", "COMPLETED",
                List.of(docGst, docUdyam, docPanAadhaar, docCommCibil, docCommCrif, docPersCibil, docPersCrif), List.of()));
        mergeService.mergeAndDetectConflicts(s);
        summaryGenerationService.generateAllSummaries(s);

        assertEquals(56, s.getFields().size());
        assertEquals("DISABLED", s.getFields().get("BRNAME'").getStatus());
        assertNull(s.getFields().get("BRNAME'").getValue());

        // 1. FCBRIEF'
        String fcbrief = s.getFields().get("FCBRIEF'").getValue();
        assertNotNull(fcbrief);
        assertTrue(fcbrief.contains("Having CIBIL MSME Rank of CMR 5 as per CIBIL Report dated 10/02/2026 vide report no. CC-100."));
        assertTrue(fcbrief.contains("There is a total of -04- accounts reported in the CIBIL out of which -02- accounts are in open status, total current outstanding balance of Rs.23,07,818/-."));
        assertTrue(fcbrief.contains("Current overdue amount of Rs.55,000/- is reported across 1 overdue account."));
        assertTrue(fcbrief.contains("60 days"));
        assertFalse(fcbrief.contains("71,86,379"));

        // 2. FCRIFBRIEF' (singular "1 account is", zero copy from CIBIL)
        String fcrifbrief = s.getFields().get("FCRIFBRIEF'").getValue();
        assertNotNull(fcrifbrief);
        assertTrue(fcrifbrief.contains("Having CRIF score of 720 as per report dated 11/02/2026 vide ref no. CR-200."));
        assertTrue(fcrifbrief.contains("There is a total of -03- accounts reported out of which -01- account is in active status with total current outstanding of Rs.71,86,379/-."));
        assertTrue(fcrifbrief.contains("1 written-off account"));
        assertTrue(fcrifbrief.contains("suit-filed status: Suit Filed"));
        assertFalse(fcrifbrief.contains("23,07,818"));

        // 3. FBACKGROUND' (bullets, ordinal establishment date 1st April 2010 != GST 01/07/2020, business age, verified purpose)
        String resolvedFradd = s.getFields().get("FRADD'").getValue();
        assertNotNull(resolvedFradd);
        String fbg = s.getFields().get("FBACKGROUND'").getValue();
        assertNotNull(fbg);
        assertTrue(fbg.contains("• M/s SYNTHETIC COLD FOODS is a Proprietorship concern established on 1st April 2010, operating under the leadership of its proprietor, ROHAN KUMAR SHAH."));
        assertTrue(fbg.contains("• Located at " + resolvedFradd + ", the enterprise is engaged in Warehousing of refrigerated (cold storage)."));
        assertTrue(fbg.contains("years of business operations as per available registration records."));
        assertTrue(fbg.contains("• The proposed credit facility is intended to support working capital expansion for cold chain."));
        assertFalse(fbg.contains("AAAPA1234A"));

        // 4. PROPBACKGROUND' (bullets, firm address included, PAN/Aadhaar excluded, default qual flagged)
        ExtractedField propBgField = s.getFields().get("PROPBACKGROUND'");
        String pbg = propBgField.getValue();
        assertNotNull(pbg);
        assertTrue(pbg.contains("• ROHAN KUMAR SHAH, aged "));
        assertTrue(pbg.contains("is the proprietor of M/s SYNTHETIC COLD FOODS, operating from " + resolvedFradd + "."));
        assertTrue(pbg.contains("• The proprietor resides at " + s.getFields().get("PROPADD'").getValue() + "."));
        assertFalse(pbg.contains("AAAPA1234A"));
        assertFalse(pbg.contains("234123412341"));
        assertEquals("CONFIRMATION_REQUIRED", propBgField.getEmployeeVerificationStatus());

        // 5. PCIBILBRIEF' (1 total account, 0 open, explicit zero overdue + verified absent past overdue)
        String pcibil = s.getFields().get("PCIBILBRIEF'").getValue();
        assertNotNull(pcibil);
        assertTrue(pcibil.contains("Having CIBIL Score of 785 as per CIBIL Report dated 12/12/2026 vide order no. PC-300."));
        assertTrue(pcibil.contains("There is a total of -01- account reported in the CIBIL out of which -00- accounts are in open status, total current outstanding balance of Rs.0/-."));
        assertTrue(pcibil.contains("No overdue reported at present and in the past."));

        // 6. PCRIFBRIEF' (used proprietor CRIF 742, excluded spouse 810, deduplicated snapshot, missing overdue handled honestly)
        String pcrif = s.getFields().get("PCRIFBRIEF'").getValue();
        assertNotNull(pcrif);
        assertTrue(pcrif.contains("Having CRIF score of 742 as per report dated 13/12/2026 vide ref no.PCR-400."));
        assertTrue(pcrif.contains("There is a total -02- accounts reported out of which -01- accounts are in active status with total current outstanding of Rs.1,25,000/-."));
        assertTrue(pcrif.contains("Overdue details could not be verified from the available report."));
        assertFalse(pcrif.contains("810"));
    }

    @Test
    void nonProprietorshipConstitutionAdaptsWordingAndOmitsUnverifiedCreditPurpose() {
        ProcessingSession s = sessionService.createSession().session();
        var docGst = new InternalDocumentResultDto(
                "d1", "GST_PARTNER.pdf", "GST_CERTIFICATE", 1, 1, 0, 200, "pypdf", 3.0,
                List.of(
                        cand("FIRM_NAME", "FIRM", "PARTNER AGRO LLP", "GST_CERTIFICATE", "GST_PARTNER.pdf", null),
                        cand("FIRM_REG_ADDRESS", "FIRM", "55 Textile Market, Surat, Gujarat-395002", "GST_CERTIFICATE", "GST_PARTNER.pdf", null),
                        cand("FIRM_ACTIVITY", "FIRM", "Wholesale trading of grains", "UDYAM_CERTIFICATE", "UDYAM.pdf", null),
                        cand("PROP_NAME", "PROPRIETOR", "MEHUL PATEL", "PAN_CARD", "PAN.pdf", null)
                ),
                List.of(), List.of(),
                List.of(new BackgroundFactsDto("GST_CERTIFICATE", "PARTNER AGRO LLP", null, null, null, null,
                        null, List.of(), null, "Partnership", null, null, "15/06/2019", null, null, null, null, null, null, List.of(), "GST_PARTNER.pdf", List.of(1))),
                List.of(), List.of()
        );
        mappingService.mapResults(s, new InternalJobResultDto("j-part", "COMPLETED", List.of(docGst), List.of()));
        mergeService.mergeAndDetectConflicts(s);
        summaryGenerationService.generateAllSummaries(s);

        String fbg = s.getFields().get("FBACKGROUND'").getValue();
        assertNotNull(fbg);
        assertTrue(fbg.contains("• M/s PARTNER AGRO LLP is a Partnership concern established on 15th June 2019."));
        assertFalse(fbg.contains("leadership of its proprietor"));
        assertFalse(fbg.contains("proposed credit facility is intended to support"));

        String pbg = s.getFields().get("PROPBACKGROUND'").getValue();
        assertNotNull(pbg);
        assertTrue(pbg.contains("is a partner of M/s PARTNER AGRO LLP"));
    }

    @Test
    void manualEditValidationConfirmStaleTransitionAndRegenerateWork(@TempDir Path tempDir) throws Exception {
        Path corrFile = tempDir.resolve("corrections.jsonl");
        CorrectionStoreService store = new CorrectionStoreService(corrFile);
        SummaryGenerationService svc = new SummaryGenerationService(
                registryService, commCibilGen, commCrifGen, firmBgGen, propBgGen, persCibilGen, persCrifGen,
                depResolver, summaryValidator, store
        );
        ConflictResolutionService resolver = new ConflictResolutionService(
                registryService, validationService, store, crossDocService, propIdentityService, svc
        );

        ProcessingSession s = sessionService.createSession().session();
        var docGst = new InternalDocumentResultDto(
                "d1", "GST.pdf", "GST_CERTIFICATE", 1, 1, 0, 200, "pypdf", 3.0,
                List.of(
                        cand("FIRM_NAME", "FIRM", "ACME TRADERS", "GST_CERTIFICATE", "GST.pdf", null),
                        cand("FIRM_REG_ADDRESS", "FIRM", "10 Main Road, Surat, Gujarat-395003", "GST_CERTIFICATE", "GST.pdf", null)
                ),
                List.of(), List.of(), List.of(), List.of(), List.of()
        );
        var docCibil = new InternalDocumentResultDto(
                "d2", "COMM_CIBIL.pdf", "COMMERCIAL_CIBIL", 1, 1, 0, 200, "pypdf", 3.0,
                List.of(
                        cand("COMM_CIBIL_RANK", "FIRM", "CMR-3", "COMMERCIAL_CIBIL", "COMM_CIBIL.pdf", null),
                        cand("COMM_CIBIL_DATE", "FIRM", "01/02/2026", "COMMERCIAL_CIBIL", "COMM_CIBIL.pdf", null)
                ),
                List.of(), List.of(), List.of(), List.of(), List.of()
        );

        mappingService.mapResults(s, new InternalJobResultDto("j-edit", "COMPLETED", List.of(docGst, docCibil), List.of()));
        mergeService.mergeAndDetectConflicts(s);
        svc.generateAllSummaries(s);

        // Missing personal reports stay MISSING_DATA
        assertEquals("MISSING_DATA", s.getFields().get("PCIBILBRIEF'").getStatus());
        assertNull(s.getFields().get("PCIBILBRIEF'").getValue());

        // Word-boundary check + single-brace placeholder guard + prohibited claim guard
        assertTrue(summaryValidator.validateGeneratedText("FCBRIEF'", "As per report, M/s NANDIKA COLD STORAGE holds CMR 6.").isEmpty());
        assertFalse(summaryValidator.validateGeneratedText("FCBRIEF'", "Balance is Rs. NaN.").isEmpty());
        assertFalse(summaryValidator.validateGeneratedText("FCBRIEF'", "Rank CMR {rank} dated 01/02/2026.").isEmpty());
        assertThrows(IllegalArgumentException.class, () ->
                svc.applySummaryAction(s, "FCBRIEF'", "EDIT", "The borrower is financially sound and loan should be approved.", "bad wording"));
        assertThrows(IllegalArgumentException.class, () ->
                svc.applySummaryAction(s, "FCBRIEF'", "EDIT", "Having sound financial discipline and timely debt servicing.", "banned phrase"));

        // Valid manual edit sets REVIEW_REQUIRED + EMPLOYEE_ENTERED; explicit CONFIRM sets CONFIRMED
        String custom = "Having CIBIL MSME Rank of CMR 3 as per CIBIL Report dated 01/02/2026.";
        svc.applySummaryAction(s, "FCBRIEF'", "EDIT", custom, "Officer phrasing adjustment");
        assertEquals("REVIEW_REQUIRED", s.getFields().get("FCBRIEF'").getStatus());
        assertEquals("EMPLOYEE_ENTERED", s.getSummaryMetadata().get("FCBRIEF'").getDataOrigin());
        assertTrue(s.getSummaryMetadata().get("FCBRIEF'").isManuallyEdited());

        svc.applySummaryAction(s, "FCBRIEF'", "CONFIRM", null, "Officer confirmed");
        assertEquals("CONFIRMED", s.getFields().get("FCBRIEF'").getStatus());
        assertEquals("CONFIRMED", s.getFields().get("FCBRIEF'").getValidationStatus());

        // Upstream FRADD' change marks unedited FBACKGROUND' STALE rather than overwriting
        resolver.applyFieldAction(s, "FRADD'", "MANUAL_CORRECT", null, "99 Ring Road, Surat, Gujarat-395003", "Updated address");
        assertEquals("STALE", s.getFields().get("FBACKGROUND'").getStatus());
        assertTrue(s.getSummaryMetadata().get("FBACKGROUND'").isOutdated());

        // Upstream FNAME' change marks CONFIRMED FCBRIEF' STALE while preserving confirmed text
        resolver.applyFieldAction(s, "FNAME'", "MANUAL_CORRECT", null, "ACME EXPORTS", "Renamed firm");
        SummaryEvidence fcEv = s.getSummaryMetadata().get("FCBRIEF'");
        assertEquals("STALE", s.getFields().get("FCBRIEF'").getStatus());
        assertEquals(custom, s.getFields().get("FCBRIEF'").getValue());
        assertTrue(fcEv.isOutdated());

        // Explicit REGENERATE refreshes FBACKGROUND' & FCBRIEF' cleanly
        svc.applySummaryAction(s, "FBACKGROUND'", "REGENERATE", null, "Refresh firm background");
        assertTrue(s.getFields().get("FBACKGROUND'").getValue().contains("M/s ACME EXPORTS"));
        assertTrue(s.getFields().get("FBACKGROUND'").getValue().contains("99 Ring Road"));
        assertFalse(s.getSummaryMetadata().get("FBACKGROUND'").isOutdated());

        assertTrue(Files.exists(corrFile));
        assertTrue(Files.readString(corrFile).contains("FCBRIEF'"));
    }

    @Test
    void consecutiveAndConcurrentClientsRemainStrictlyIsolated() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<String[]> runClientA = () -> runIsolatedClient(
                    "CLIENT ALPHA MILLS", "ALPHA SHAH", "AAAPA1111A", "10/01/1980",
                    "CMR-2", "05/01/2026", "ALP-101", "11,11,111", "710", "CR-ALP-1", "22,22,222"
            );
            Callable<String[]> runClientB = () -> runIsolatedClient(
                    "CLIENT BETA TEXTILES", "BETA MEHTA", "BBBBM2222B", "20/02/1975",
                    "CMR-7", "09/02/2026", "BET-202", "88,88,888", "785", "CR-BET-2", "44,44,444"
            );

            Future<String[]> fA = pool.submit(runClientA);
            Future<String[]> fB = pool.submit(runClientB);
            String[] outA = fA.get();
            String[] outB = fB.get();

            // Client A outputs must NEVER mention Client B values
            for (String txt : outA) {
                assertFalse(txt.contains("BETA"));
                assertFalse(txt.contains("BET-202"));
                assertFalse(txt.contains("88,88,888"));
                assertFalse(txt.contains("CMR 7"));
            }
            // Client B outputs must NEVER mention Client A values
            for (String txt : outB) {
                assertFalse(txt.contains("ALPHA"));
                assertFalse(txt.contains("ALP-101"));
                assertFalse(txt.contains("11,11,111"));
                assertFalse(txt.contains("CMR 2"));
            }
            assertTrue(outA[0].contains("CMR 2") && outA[0].contains("ALP-101") && outA[0].contains("Rs.11,11,111/-"));
            assertTrue(outB[0].contains("CMR 7") && outB[0].contains("BET-202") && outB[0].contains("Rs.88,88,888/-"));
        } finally {
            pool.shutdownNow();
        }
    }

    private String[] runIsolatedClient(
            String firmName, String propName, String pan, String dob,
            String cmr, String cDate, String cRef, String cOut,
            String crifScore, String crifRef, String crifOut
    ) {
        ProcessingSession s = sessionService.createSession().session();
        var docs = List.of(
                new InternalDocumentResultDto("d1", "GST.pdf", "GST_CERTIFICATE", 1, 1, 0, 150, "pypdf", 2.0,
                        List.of(cand("FIRM_NAME", "FIRM", firmName, "GST_CERTIFICATE", "GST.pdf", null),
                                cand("PROP_NAME", "PROPRIETOR", propName, "PAN_CARD", "PAN.pdf", null),
                                cand("PROP_PAN", "PROPRIETOR", pan, "PAN_CARD", "PAN.pdf", null),
                                cand("PROP_DOB", "PROPRIETOR", dob, "PAN_CARD", "PAN.pdf", null)),
                        List.of(), List.of(), List.of(), List.of(), List.of()),
                new InternalDocumentResultDto("d2", "CC.pdf", "COMMERCIAL_CIBIL", 1, 1, 0, 150, "pypdf", 2.0,
                        List.of(cand("COMM_CIBIL_RANK", "FIRM", cmr, "COMMERCIAL_CIBIL", "CC.pdf", null),
                                cand("COMM_CIBIL_DATE", "FIRM", cDate, "COMMERCIAL_CIBIL", "CC.pdf", null)),
                        List.of(),
                        List.of(new CreditReportFactsDto("CIBIL", "COMMERCIAL", firmName, null, null, cDate, cRef, cmr,
                                2, 1, 1, 0, null, null, null, null, cOut, "0", null, true, false,
                                0, 0, 0, 0, null, null, null, "INR", "REPORT_SUMMARY_TABLE",
                                List.of(), List.of(), List.of(), "CC.pdf", List.of(1))),
                        List.of(), List.of(), List.of()),
                new InternalDocumentResultDto("d3", "CR.pdf", "COMMERCIAL_CRIF", 1, 1, 0, 150, "pypdf", 2.0,
                        List.of(cand("COMM_CRIF_SCORE", "FIRM", crifScore, "COMMERCIAL_CRIF", "CR.pdf", null),
                                cand("COMM_CRIF_DATE", "FIRM", cDate, "COMMERCIAL_CRIF", "CR.pdf", null)),
                        List.of(),
                        List.of(new CreditReportFactsDto("CRIF", "COMMERCIAL", firmName, null, null, cDate, crifRef, crifScore,
                                3, 2, 1, 0, null, null, null, null, crifOut, "0", null, true, false,
                                0, 0, 0, 0, null, null, null, "INR", "REPORT_SUMMARY_TABLE",
                                List.of(), List.of(), List.of(), "CR.pdf", List.of(1))),
                        List.of(), List.of(), List.of())
        );
        mappingService.mapResults(s, new InternalJobResultDto("j-iso-" + firmName, "COMPLETED", docs, List.of()));
        mergeService.mergeAndDetectConflicts(s);
        summaryGenerationService.generateAllSummaries(s);
        return new String[] {
                s.getFields().get("FCBRIEF'").getValue(),
                s.getFields().get("FCRIFBRIEF'").getValue(),
                s.getFields().get("FBACKGROUND'").getValue(),
                s.getFields().get("PROPBACKGROUND'").getValue()
        };
    }

    @Test
    void multipleDatedSnapshotsSelectLatestWithoutSummingAndExcludeUnrelatedFamilyMember() {
        ProcessingSession s = sessionService.createSession().session();
        s.getFields().get("PROPNAME'").setValue("ROHAN SHAH");
        s.getFields().get("PROPNAME'").setStatus("EXTRACTED");
        s.getFields().get("PROPPAN'").setValue("AAAPA1234A");
        s.getFields().get("PROPPAN'").setStatus("EXTRACTED");

        s.getCreditReportFacts().add(new CreditReportFactsDto(
                "CIBIL", "PERSONAL", "ROHAN SHAH", "AAAPA1234A", null, "01/01/2026", "R1", "710",
                2, 2, 0, null, "9,00,000", null, null, null, null, List.of(), "OLD_CIBIL.pdf", List.of(1)));
        s.getCreditReportFacts().add(new CreditReportFactsDto(
                "CIBIL", "PERSONAL", "ROHAN SHAH", "AAAPA1234A", null, "15/02/2026", "R2", "760",
                2, 1, 1, null, "4,00,000", null, null, null, null, List.of(), "NEW_CIBIL.pdf", List.of(1)));
        s.getCreditReportFacts().add(new CreditReportFactsDto(
                "CRIF", "PERSONAL", "USHABEN SHAH", "BBBBP5678C", null, "20/02/2026", "U1", "805",
                1, 1, 0, null, "2,00,000", null, null, null, null, List.of(), "CRIF_USHABEN.pdf", List.of(1)));

        summaryGenerationService.generateAllSummaries(s);

        String cibilText = s.getFields().get("PCIBILBRIEF'").getValue();
        assertNotNull(cibilText);
        assertTrue(cibilText.contains("Having CIBIL Score of 760 as per CIBIL Report dated 15/02/2026 vide order no. R2."));
        assertTrue(cibilText.contains("Rs.4,00,000/-"));
        assertFalse(cibilText.contains("13,00,000"), "Separate snapshots must not be summed");

        assertEquals("MISSING_DATA", s.getFields().get("PCRIFBRIEF'").getStatus());
        assertNull(s.getFields().get("PCRIFBRIEF'").getValue());
    }
}

