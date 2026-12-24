package com.officeocr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.officeocr.conflict.CandidateMergeService;
import com.officeocr.conflict.ConflictResolutionService;
import com.officeocr.controller.SessionController;
import com.officeocr.dto.InternalOcrDtos.BackgroundFactsDto;
import com.officeocr.dto.InternalOcrDtos.CreditReportFactsDto;
import com.officeocr.dto.InternalOcrDtos.InternalDocumentResultDto;
import com.officeocr.dto.InternalOcrDtos.InternalJobResultDto;
import com.officeocr.dto.InternalOcrDtos.PageClassificationDto;
import com.officeocr.dto.InternalOcrDtos.SemanticCandidateDto;
import com.officeocr.extraction.FieldMappingService;
import com.officeocr.extraction.FieldNormalizationService;
import com.officeocr.service.FieldRegistryService;
import com.officeocr.service.ProcessingCleanupService;
import com.officeocr.service.ProcessingSessionService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class Phase4MappingTests {

    @Autowired private FieldRegistryService registryService;
    @Autowired private FieldNormalizationService normalizationService;
    @Autowired private FieldMappingService mappingService;
    @Autowired private CandidateMergeService mergeService;
    @Autowired private ConflictResolutionService conflictResolutionService;
    @Autowired private ProcessingSessionService sessionService;
    @Autowired private ProcessingCleanupService cleanupService;
    @Autowired private SessionController sessionController;

    @Test
    void registryEnforces56OrderedFields23DisabledAnd33Enabled() {
        var all = registryService.getAllFields();
        assertEquals(56, all.size());
        assertEquals(33, registryService.getEnabledCount());
        assertEquals(23, registryService.getDisabledCount());
        assertEquals(26, registryService.getDirectCount());
        assertEquals(1, registryService.getCalculatedCount());
        assertEquals(6, registryService.getDeferredSummaryCount());
        assertTrue(all.stream().allMatch(f -> f.fieldCode().endsWith("'")));
        assertEquals("BRNAME'", all.get(0).fieldCode());
        assertEquals("PROPAGE'", all.get(45).fieldCode());
        assertEquals("CALCULATED", all.get(45).extractionStrategy());
        assertEquals("PCRIFBRIEF'", all.get(55).fieldCode());
        assertEquals("DEFERRED_SUMMARY", all.get(55).extractionStrategy());
    }

    @Test
    void normalizationHandlesIndianAmountsAddressesAndIncompleteDates() {
        assertEquals(new BigDecimal("125000"), normalizationService.parseIndianAmount("1,25,000"));
        assertEquals(new BigDecimal("11800.5"), normalizationService.parseIndianAmount("11,800.50"));
        assertEquals("Plot 12, GIDC Mahuva, Gujarat", normalizationService.normalizeAddress("Plot 12\nGIDC Mahuva\nGujarat"));
        assertNull(normalizationService.parseUnambiguousDate("1984"));
        assertNull(normalizationService.parseUnambiguousDate("31/02/2020"));
        assertEquals("1980-08-15", normalizationService.parseUnambiguousDate("15/08/1980").toString());
    }

    @Test
    void mappingCalculatesAgeBlocksScopeLeakageDefersSummariesAndExposesEvidence() {
        var created = sessionService.createSession();
        var s = created.session();
        String sid = s.getSessionId();
        String tok = created.accessToken();

        try {
            var docUdyam = new InternalDocumentResultDto(
                    "doc-1", "udyam.pdf", "UDYAM_CERTIFICATE", 1, 1, 0, 500, "pypdf", 12.0,
                    List.of(
                            new SemanticCandidateDto("FIRM_NAME", "FIRM", "SYNTHETIC MILLS", "SYNTHETIC MILLS", 1, "Name of Enterprise: SYNTHETIC MILLS", "LABEL_MATCH", 0.99, null, null, null, "UDYAM_CERTIFICATE", null),
                            new SemanticCandidateDto("FIRM_REG_ADDRESS", "FIRM", "Plot 10, Mahuva", "Plot 10, Mahuva", 1, "Official Address", "MULTILINE_LABEL", 0.96, null, null, null, "UDYAM_CERTIFICATE", null),
                            new SemanticCandidateDto("PROP_DOB", "PROPRIETOR", "15/08/1980", "15/08/1980", 1, "DOB: 15/08/1980", "LABEL_MATCH", 0.95, null, null, null, "PAN_CARD", null),
                            // Cross-scope guard test: commercial CIBIL rank must NEVER map into PCIBIL' even if mis-labeled
                            new SemanticCandidateDto("PERS_CIBIL_SCORE", "PROPRIETOR", "750", "750", 1, "Commercial leakage attempt", "LABEL_MATCH", 0.9, null, null, null, "COMMERCIAL_CIBIL", null)
                    ),
                    List.of(new PageClassificationDto(1, "UDYAM_CERTIFICATE", List.of("UDYAM_CERTIFICATE"), 0.9, List.of("udyam"))),
                    List.of(new CreditReportFactsDto("CIBIL", "COMMERCIAL", "SYNTHETIC MILLS", null, "10-01-2025", "REF1", "CMR-4", 3, 2, 1, "500000", "250000", "0", "0", 1, List.of(), List.of(), "cibil.pdf", List.of(1))),
                    List.of(new BackgroundFactsDto("UDYAM_CERTIFICATE", "SYNTHETIC MILLS", null, null, null, null, "Plot 10", List.of(), "Manufacturing", null, null, null, "01/04/2018", "Micro", null, null, null, null, null, List.of(), "udyam.pdf", List.of(1))),
                    List.of(),
                    List.of()
            );

            var docGst = new InternalDocumentResultDto(
                    "doc-2", "gst.pdf", "GST_CERTIFICATE", 1, 1, 0, 400, "pypdf", 10.0,
                    List.of(
                            new SemanticCandidateDto("FIRM_REG_ADDRESS", "FIRM", "Plot 20, Bhavnagar", "Plot 20, Bhavnagar", 1, "Principal Place", "MULTILINE_LABEL", 0.95, null, null, null, "GST_CERTIFICATE", null),
                            new SemanticCandidateDto("PROP_AADHAAR", "PROPRIETOR", "XXXX XXXX 4321", "XXXX XXXX 4321", 1, "Masked Aadhaar", "REGEX", 0.9, null, null, null, "AADHAAR_CARD", "INVALID")
                    ),
                    List.of(), List.of(), List.of(), List.of(), List.of()
            );

            mappingService.mapResults(s, new InternalJobResultDto("job-p4", "COMPLETED", List.of(docUdyam, docGst), List.of()));
            mergeService.mergeAndDetectConflicts(s);

            // 6 deferred summary fields stay DEFERRED_SUMMARY and blank
            for (String sumCode : List.of("FCBRIEF'", "FCRIFBRIEF'", "FBACKGROUND'", "PROPBACKGROUND'", "PCIBILBRIEF'", "PCRIFBRIEF'")) {
                assertEquals("DEFERRED_SUMMARY", s.getFields().get(sumCode).getStatus());
                assertNull(s.getFields().get(sumCode).getValue());
            }

            // Disabled fields stay DISABLED & protected
            assertEquals("DISABLED", s.getFields().get("BRNAME'").getStatus());
            assertNull(s.getFields().get("BRNAME'").getValue());
            assertThrows(IllegalArgumentException.class,
                    () -> conflictResolutionService.resolveConflicts(s, Map.of("BRNAME'", "SHOULD FAIL")));

            // Direct & calculated fields
            assertEquals("EXTRACTED", s.getFields().get("FNAME'").getStatus());
            assertEquals("SYNTHETIC MILLS", s.getFields().get("FNAME'").getValue());
            assertEquals("CALCULATED", s.getFields().get("PROPAGE'").getStatus());
            assertTrue(Integer.parseInt(s.getFields().get("PROPAGE'").getValue()) >= 40);

            // Commercial report did NOT leak into PCIBIL'
            assertEquals("MISSING", s.getFields().get("PCIBIL'").getStatus());
            assertNull(s.getFields().get("PCIBIL'").getValue());

            // Conflict & ambiguous statuses
            assertEquals("CONFLICT_PENDING", s.getFields().get("FRADD'").getStatus());
            assertNull(s.getFields().get("FRADD'").getValue());
            assertEquals("AMBIGUOUS", s.getFields().get("PROPADHAR'").getStatus());
            assertNull(s.getFields().get("PROPADHAR'").getValue());

            // Session API summary & evidence endpoints + isolation
            var summary = sessionController.extractionSummary(sid, tok);
            assertEquals(56, summary.get("total_fields"));
            assertEquals(33L, summary.get("enabled_fields"));
            assertEquals(23L, summary.get("disabled_fields"));
            assertEquals(6L, summary.get("deferred_summary_fields"));
            assertEquals(1, summary.get("credit_facts_count"));
            assertEquals(1, summary.get("background_facts_count"));

            var ev = sessionController.fieldEvidence(sid, "FNAME'", tok);
            assertEquals("SYNTHETIC MILLS", ev.get("value"));
            assertFalse(((List<?>) ev.get("candidates")).isEmpty());

            assertThrows(SecurityException.class, () -> sessionController.extractionSummary(sid, "invalid-token"));
        } finally {
            cleanupService.deleteSession(sid, tok);
        }
    }

    @Test
    void incompleteDobDoesNotCalculateAge() {
        var created = sessionService.createSession();
        var s = created.session();
        try {
            var doc = new InternalDocumentResultDto(
                    "doc-1", "aadhaar.pdf", "AADHAAR_CARD", 1, 1, 0, 100, "pypdf", 5.0,
                    List.of(new SemanticCandidateDto("PROP_DOB", "PROPRIETOR", "1984", "1984", 1, "YOB: 1984", "LABEL_MATCH", 0.9, null, null, null)),
                    List.of()
            );
            mappingService.mapResults(s, new InternalJobResultDto("job-yob", "COMPLETED", List.of(doc), List.of()));
            mergeService.mergeAndDetectConflicts(s);
            assertEquals("AMBIGUOUS", s.getFields().get("PROPDOB'").getStatus());
            assertEquals("MISSING", s.getFields().get("PROPAGE'").getStatus());
            assertNull(s.getFields().get("PROPAGE'").getValue());
        } finally {
            cleanupService.deleteSession(s.getSessionId(), created.accessToken());
        }
    }
}

