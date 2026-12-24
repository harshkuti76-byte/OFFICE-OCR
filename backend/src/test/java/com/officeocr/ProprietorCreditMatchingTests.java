package com.officeocr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.officeocr.conflict.CandidateMergeService;
import com.officeocr.conflict.ConflictResolutionService;
import com.officeocr.dto.InternalOcrDtos.CreditReportFactsDto;
import com.officeocr.dto.InternalOcrDtos.InternalDocumentResultDto;
import com.officeocr.dto.InternalOcrDtos.InternalJobResultDto;
import com.officeocr.dto.InternalOcrDtos.SemanticCandidateDto;
import com.officeocr.extraction.FieldMappingService;
import com.officeocr.extraction.FieldNormalizationService;
import com.officeocr.extraction.ProprietorIdentityService;
import com.officeocr.extraction.ProprietorIdentityService.MatchStatus;
import com.officeocr.service.ProcessingCleanupService;
import com.officeocr.service.ProcessingSessionService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class ProprietorCreditMatchingTests {

    @Autowired private FieldNormalizationService normalizationService;
    @Autowired private ProprietorIdentityService identityService;
    @Autowired private ProcessingSessionService sessionService;
    @Autowired private FieldMappingService mappingService;
    @Autowired private CandidateMergeService mergeService;
    @Autowired private ConflictResolutionService conflictService;
    @Autowired private ProcessingCleanupService cleanupService;

    @Test
    void namesMatchSupportsConcatenatedAndReorderedAndRejectsSpouseOrSurnameOnly() {
        var prop = "RAMESHBHAI CHANDUBHAI PATEL";
        assertTrue(identityService.namesMatch(prop, "PATEL RAMESHBHAI CHANDUBHAI"));
        assertTrue(identityService.namesMatch("RAMEXHBHAICHANDUBHAIPATEL", "PATEL RAMESHBHAI CHANDUBHAI"));
        assertTrue(identityService.namesMatch(prop, "Rameshbhaik Chandubhai Patel"));
        assertTrue(identityService.namesMatch(prop, "RAMESHBHAI PATEL"));

        // Spouse sharing husband's given name + surname must NOT match!
        assertFalse(identityService.namesMatch(prop, "GEETABEN RAMESHBHAI PATEL"));
        assertFalse(identityService.namesMatch("RAMEXHBHAICHANDUBHAIPATEL", "GEETABEN RAMESHBHAI PATEL"));
        // Surname-only / Father name must NOT match!
        assertFalse(identityService.namesMatch(prop, "GEETABEN PATEL"));
        assertFalse(identityService.namesMatch(prop, "KANTIBHAI PATEL"));
    }

    @Test
    void verifyPersonalCreditReportToleratesSingleOcrPanTypoWhenNameMatchesAndRejectsSpouse() {
        var prop = new ProprietorIdentityService.ProprietorIdentity(
                "RAMEXHBHAICHANDUBHAIPATEL", "CHANDUBHAI PATEL", "ABCDE1234F",
                java.time.LocalDate.of(1975, 5, 10), null, null, true, List.of("pan.pdf")
        );

        // 1-char OCR PAN typo + matching name -> MATCHED
        var cibilNearPan = new InternalDocumentResultDto(
                "d1", "cibil_prop.pdf", "PERSONAL_CIBIL", 1, 1, 0, 300, "tesseract", 2.0,
                List.of(
                        new SemanticCandidateDto("PROP_NAME", "PROPRIETOR", "Rameshbhai Chandubhai Patel", "Rameshbhai Chandubhai Patel", 1, "Consumer Name", "EXACT_LABEL", 0.90, null, null, List.of(10.0, 20.0, 100.0, 35.0)),
                        new SemanticCandidateDto("PROP_PAN", "PROPRIETOR", "ABCDE1230F", "ABCDE1230F", 1, "PAN", "EXACT_LABEL", 0.90, null, null, null),
                        new SemanticCandidateDto("PERS_CIBIL_SCORE", "PROPRIETOR", "751", "751", 1, "Score: 751", "POSITION_BASED", 0.99, null, null, List.of(280.0, 360.0, 340.0, 395.0)),
                        new SemanticCandidateDto("PERS_CIBIL_DATE", "PROPRIETOR", "10/02/2026", "10/02/2026", 1, "Report Date: 10/02/2026", "POSITION_BASED", 0.98, null, null, null)
                ),
                List.of()
        );
        var resProp = identityService.verifyPersonalCreditReport(prop, cibilNearPan, null);
        assertEquals(MatchStatus.MATCHED, resProp.status());

        // Spouse report with different PAN + spouse name -> MISMATCH
        var spouseCrif = new InternalDocumentResultDto(
                "d2", "crif_spouse.pdf", "PERSONAL_CRIF", 1, 1, 0, 300, "pypdf", 2.0,
                List.of(
                        new SemanticCandidateDto("PROP_NAME", "PROPRIETOR", "GEETABEN RAMESHBHAI PATEL", "GEETABEN RAMESHBHAI PATEL", 1, "Name", "EXACT_LABEL", 0.99, null, null, null),
                        new SemanticCandidateDto("PERS_CRIF_SCORE", "PROPRIETOR", "790", "790", 1, "Score: 790", "EXACT_LABEL", 0.99, null, null, null)
                ),
                List.of(),
                List.of(new CreditReportFactsDto("CRIF", "PERSONAL", "GEETABEN RAMESHBHAI PATEL", "ZZZZZ9999Z", "01/01/1978", "24/02/2026", "R1", "790", 1, 1, 0, null, null, null, null, 0, List.of(), List.of(), "crif_spouse.pdf", List.of(1))),
                List.of(), List.of(), List.of()
        );
        var resSpouse = identityService.verifyPersonalCreditReport(prop, spouseCrif, spouseCrif.creditReportFacts().get(0));
        assertEquals(MatchStatus.MISMATCH, resSpouse.status());
    }

    @Test
    void personalAndCommercialReportsMaintainStrictIsolationAndDdMmYyyyFormat() {
        var created = sessionService.createSession();
        var s = created.session();
        try {
            var panDoc = new InternalDocumentResultDto(
                    "d0", "pan.pdf", "PAN_CARD", 1, 1, 0, 200, "pypdf", 1.0,
                    List.of(
                            new SemanticCandidateDto("PROP_PAN", "PROPRIETOR", "ABCDE1234F", "ABCDE1234F", 1, "PAN", "REGEX_VALIDATED", 0.99, null, null, null),
                            new SemanticCandidateDto("PROP_NAME", "PROPRIETOR", "RAMEXHBHAICHANDUBHAIPATEL", "RAMEXHBHAICHANDUBHAIPATEL", 1, "Name", "EXACT_LABEL", 0.99, null, null, null)
                    ),
                    List.of()
            );
            var commCibil = new InternalDocumentResultDto(
                    "d1", "cibil_firm.pdf", "COMMERCIAL_CIBIL", 4, 4, 0, 900, "pypdf", 3.0,
                    List.of(
                            new SemanticCandidateDto("COMM_CIBIL_RANK", "FIRM", "CMR-4", "CMR-4", 1, "CIBIL Rank: CMR-4", "EXACT_LABEL", 0.98, null, null, null),
                            new SemanticCandidateDto("COMM_CIBIL_DATE", "FIRM", "08-02-2026", "08-02-2026", 1, "Report Order Date: 08-02-2026", "EXACT_LABEL", 0.98, null, null, null)
                    ),
                    List.of()
            );
            var commCrif = new InternalDocumentResultDto(
                    "d2", "crif_firm.pdf", "COMMERCIAL_CRIF", 2, 2, 0, 600, "pypdf", 2.0,
                    List.of(
                            new SemanticCandidateDto("COMM_CRIF_SCORE", "FIRM", "710", "710", 1, "CRIF HM Score: 710", "EXACT_LABEL", 0.96, null, null, null),
                            new SemanticCandidateDto("COMM_CRIF_DATE", "FIRM", "09-02-2026", "09-02-2026", 1, "Issue Date: 09-02-2026", "EXACT_LABEL", 0.96, null, null, null)
                    ),
                    List.of()
            );
            var propCibil = new InternalDocumentResultDto(
                    "d3", "cibil rameshbhai zenith agro cold.pdf", "PERSONAL_CIBIL", 6, 6, 0, 1200, "paddleocr", 5.0,
                    List.of(
                            new SemanticCandidateDto("PROP_NAME", "PROPRIETOR", "Rameshbhai Chandubhai Patel", "Rameshbhai Chandubhai Patel", 1, "Consumer Name", "EXACT_LABEL", 0.93, null, null, null),
                            new SemanticCandidateDto("PROP_PAN", "PROPRIETOR", "ABCDE1234F", "ABCDE1234F", 1, "PAN", "EXACT_LABEL", 0.98, null, null, null),
                            new SemanticCandidateDto("PERS_CIBIL_SCORE", "PROPRIETOR", "751", "751", 1, "Prominent score: 751", "POSITION_BASED", 0.99, null, null, List.of(282.0, 362.0, 339.0, 397.0), "PERSONAL_CIBIL", null, "CIBIL TRANSUNION SCORE(S)", null, 750, 604, null, "personal_cibil_v1", "PERSONAL_CIBIL", "paddleocr", "PERSONAL_CIBIL_SCORE"),
                            new SemanticCandidateDto("PERS_CIBIL_DATE", "PROPRIETOR", "10/02/2026 11:33:41 AM IST", "10/02/2026 11:33:41 AM IST", 1, "Report Date & Time - 10/02/2026", "POSITION_BASED", 0.98, null, null, List.of(72.0, 3.0, 222.0, 13.0), "PERSONAL_CIBIL", null, "Report Date & Time", null, 750, 604, null, "personal_cibil_v1", "PERSONAL_CIBIL", "paddleocr", "PERSONAL_CIBIL_REPORT_DATE")
                    ),
                    List.of()
            );
            var propCrif = new InternalDocumentResultDto(
                    "d4", "CRIF PATEL RAMESHBHAI CHANDUBHAI.pdf", "PERSONAL_CRIF", 5, 5, 0, 1000, "pypdf", 2.0,
                    List.of(
                            new SemanticCandidateDto("PROP_NAME", "PROPRIETOR", "PATEL RAMESHBHAI CHANDUBHAI", "PATEL RAMESHBHAI CHANDUBHAI", 1, "Name", "EXACT_LABEL", 0.95, null, null, null),
                            new SemanticCandidateDto("PERS_CRIF_SCORE", "PROPRIETOR", "721", "721", 1, "PERFORM CONSUMER 2.2300-900 721", "TABLE_CELL", 0.95, null, null, null, "PERSONAL_CRIF", null, "CRIF Score", null, null, null, null, "personal_crif_v1", "PERSONAL_CRIF", "pypdf", "PERSONAL_CRIF_SCORE"),
                            new SemanticCandidateDto("PERS_CRIF_DATE", "PROPRIETOR", "24-02-2026", "24-02-2026", 1, "Date of Issue:24-02-2026", "EXACT_LABEL", 0.95, null, null, null, "PERSONAL_CRIF", null, "Date of Issue:", null, null, null, null, "personal_crif_v1", "PERSONAL_CRIF", "pypdf", "PERSONAL_CRIF_REPORT_DATE")
                    ),
                    List.of()
            );

            mappingService.mapResults(s, new InternalJobResultDto("j-credit-4", "COMPLETED", List.of(panDoc, commCibil, commCrif, propCibil, propCrif), List.of()));
            mergeService.mergeAndDetectConflicts(s);

            assertEquals("751", s.getFields().get("PCIBIL'").getValue());
            assertEquals("10-02-2026", s.getFields().get("PCIBILDATE'").getValue());
            assertEquals("EXTRACTED", s.getFields().get("PCIBILDATE'").getStatus());
            assertEquals("721", s.getFields().get("PCRIF'").getValue());
            assertEquals("24/02/2026", s.getFields().get("PCRIFDATE'").getValue());
            assertEquals("EXTRACTED", s.getFields().get("PCRIFDATE'").getStatus());
            assertEquals("CMR-4", s.getFields().get("FCCIBIL'").getValue());
            assertEquals("08-02-2026", s.getFields().get("FCDATE'").getValue());
            assertEquals("710", s.getFields().get("FCRIF'").getValue());
            assertEquals("09-02-2026", s.getFields().get("FCRIFDATE'").getValue());
            assertNotNull(s.getFields().get("PCIBIL'").getCandidates().get(0).getEvidence().boundingBox());
        } finally {
            cleanupService.deleteSession(s.getSessionId(), created.accessToken());
        }
    }

    @Test
    void crifOnlyLeavesCibilMissingAndSpecialScorePreservedForReview() {
        var created = sessionService.createSession();
        var s = created.session();
        try {
            var propCrifOnly = new InternalDocumentResultDto(
                    "d1", "CRIF SURESH MEHTA.pdf", "PERSONAL_CRIF", 1, 1, 0, 400, "pypdf", 1.0,
                    List.of(
                            new SemanticCandidateDto("PROP_NAME", "PROPRIETOR", "SURESH MEHTA", "SURESH MEHTA", 1, "Name", "EXACT_LABEL", 0.99, null, null, null),
                            new SemanticCandidateDto("PERS_CRIF_DATE", "PROPRIETOR", "12-12-2026", "12-12-2026", 1, "Date of Issue: 12-12-2026", "EXACT_LABEL", 0.99, null, null, null)
                    ),
                    List.of()
            );
            mappingService.mapResults(s, new InternalJobResultDto("j-crif-only", "COMPLETED", List.of(propCrifOnly), List.of()));
            mergeService.mergeAndDetectConflicts(s);

            assertEquals("12/12/2026", s.getFields().get("PCRIFDATE'").getValue());
            assertEquals("EXTRACTED", s.getFields().get("PCRIFDATE'").getStatus());
            assertEquals("MISSING", s.getFields().get("PCIBILDATE'").getStatus());
            assertEquals("MISSING", s.getFields().get("PCIBIL'").getStatus());

            // Now test special personal CIBIL score ("NH") preserved separately for review without numeric invention
            var specialCibil = new InternalDocumentResultDto(
                    "d2", "CIBIL SURESH MEHTA.pdf", "PERSONAL_CIBIL", 1, 1, 0, 400, "pypdf", 1.0,
                    List.of(
                            new SemanticCandidateDto("PROP_NAME", "PROPRIETOR", "SURESH MEHTA", "SURESH MEHTA", 1, "Consumer Name", "EXACT_LABEL", 0.99, null, null, null),
                            new SemanticCandidateDto("PERS_CIBIL_SCORE", "PROPRIETOR", "NH", "NH", 1, "CIBIL Score: NH", "EXACT_LABEL", 0.98, null, null, null),
                            new SemanticCandidateDto("PERS_CIBIL_DATE", "PROPRIETOR", "10/12/2026 09:00:00", "10/12/2026 09:00:00", 1, "Report Date & Time: 10/12/2026", "EXACT_LABEL", 0.98, null, null, null)
                    ),
                    List.of()
            );
            mappingService.mapResults(s, new InternalJobResultDto("j-special", "COMPLETED", List.of(specialCibil), List.of()));
            mergeService.mergeAndDetectConflicts(s);

            assertEquals("AMBIGUOUS", s.getFields().get("PCIBIL'").getStatus());
            assertEquals("CONFIRMATION_REQUIRED", s.getFields().get("PCIBIL'").getEmployeeVerificationStatus());
            assertEquals("NH", s.getFields().get("PCIBIL'").getCandidates().get(0).getNormalizedValue());
            assertEquals("10-12-2026", s.getFields().get("PCIBILDATE'").getValue());
            assertEquals("MISSING", s.getFields().get("PCRIFDATE'").getStatus());
        } finally {
            cleanupService.deleteSession(s.getSessionId(), created.accessToken());
        }
    }
}

