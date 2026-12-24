package com.officeocr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.officeocr.conflict.CandidateMergeService;
import com.officeocr.dto.InternalOcrDtos.CreditReportFactsDto;
import com.officeocr.dto.InternalOcrDtos.InternalDocumentResultDto;
import com.officeocr.dto.InternalOcrDtos.InternalJobResultDto;
import com.officeocr.dto.InternalOcrDtos.SemanticCandidateDto;
import com.officeocr.extraction.FieldMappingService;
import com.officeocr.extraction.ProprietorIdentityService;
import com.officeocr.service.ProcessingCleanupService;
import com.officeocr.service.ProcessingSessionService;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class PanAadhaarIdentityTests {

    @Autowired private FieldMappingService mappingService;
    @Autowired private CandidateMergeService mergeService;
    @Autowired private ProprietorIdentityService identityService;
    @Autowired private ProcessingSessionService sessionService;
    @Autowired private ProcessingCleanupService cleanupService;

    @Test
    void rejectsDifferentPersonAadhaarFromPanProprietor() {
        var created = sessionService.createSession();
        var s = created.session();
        try {
            var panDoc = new InternalDocumentResultDto(
                    "d1", "PAN_RAJESH.pdf", "PAN_CARD", 1, 1, 0, 220, "paddleocr", 10.0,
                    List.of(
                            new SemanticCandidateDto("PROP_PAN", "PROPRIETOR", "ABCDE1234F", "ABCDE1234F", 1, "PAN", "REGEX_VALIDATED", 0.99, null, null, null, "PAN_CARD", "VALID", "PAN", null, 800, 500, null, "pan_old_v1", "PAN_OLD", "paddleocr", "PAN_NUMBER"),
                            new SemanticCandidateDto("PROP_NAME", "PROPRIETOR", "RAJESH KUMAR PATEL", "RAJESH KUMAR PATEL", 1, "Line 1", "POSITION_BASED", 0.96, null, null, null, "PAN_CARD", null, "Cardholder Name", null, 800, 500, null, "pan_old_v1", "PAN_OLD", "paddleocr", "PAN_CARDHOLDER_NAME"),
                            new SemanticCandidateDto("PROP_FATHER_NAME", "PROPRIETOR", "MOHANBHAI PATEL", "MOHANBHAI PATEL", 1, "Line 2", "POSITION_BASED", 0.96, null, null, null, "PAN_CARD", null, "Father's Name", null, 800, 500, null, "pan_old_v1", "PAN_OLD", "paddleocr", "PAN_FATHER_NAME"),
                            new SemanticCandidateDto("PROP_DOB", "PROPRIETOR", "15/06/1975", "15/06/1975", 1, "DOB", "MULTI_VARIANT_VERIFIED", 0.95, null, null, null, "PAN_CARD", null, "Date of Birth", null, 800, 500, null, "pan_old_v1", "PAN_OLD", "tesseract,paddleocr", "PAN_DOB")
                    ),
                    List.of()
            );
            var unrelatedAadhaar = new InternalDocumentResultDto(
                    "d2", "AADHAAR_UNRELATED.pdf", "AADHAAR_CARD", 2, 2, 0, 300, "tesseract", 12.0,
                    List.of(
                            new SemanticCandidateDto("PROP_NAME", "PROPRIETOR", "SUNITA VERMA", "SUNITA VERMA", 1, "Name", "EXACT_LABEL", 0.92, null, null, null, "AADHAAR_CARD", null, "Name", null, 800, 500, null, "aadhaar_front_v1", "AADHAAR_FRONT", "tesseract", "AADHAAR_CARDHOLDER_NAME"),
                            new SemanticCandidateDto("PROP_AADHAAR", "PROPRIETOR", "XXXX XXXX 4321", "XXXX XXXX 4321", 1, "Masked", "REGEX_VALIDATED", 0.92, null, null, null, "AADHAAR_CARD", "INVALID", "Masked Aadhaar", null, 800, 500, null, "aadhaar_front_v1", "AADHAAR_FRONT", "tesseract", "AADHAAR_NUMBER"),
                            new SemanticCandidateDto("PROP_ADDRESS", "PROPRIETOR", "Plot 12, Surat, Gujarat - 395002", "Plot 12, Surat, Gujarat - 395002", 2, "Address", "POSITION_BASED", 0.90, null, null, null, "AADHAAR_CARD", null, "Address", null, 800, 500, null, "aadhaar_back_v1", "AADHAAR_BACK", "tesseract", "AADHAAR_ADDRESS")
                    ),
                    List.of()
            );

            var jobRes = new InternalJobResultDto("j-diff", "COMPLETED", List.of(panDoc, unrelatedAadhaar), List.of());
            var pid = identityService.resolveFromDocuments(jobRes);
            assertFalse(pid.aadhaarMatchesPan());
            assertNull(pid.aadhaar());
            assertNull(pid.residentialAddress());

            mappingService.mapResults(s, jobRes);
            mergeService.mergeAndDetectConflicts(s);

            assertEquals("RAJESH KUMAR PATEL", s.getFields().get("PROPNAME'").getValue());
            assertEquals("MOHANBHAI PATEL", s.getFields().get("PROPFANAME'").getValue());
            assertEquals("MISSING", s.getFields().get("PROPADHAR'").getStatus());
            assertEquals("MISSING", s.getFields().get("PROPADD'").getStatus());
            assertTrue(s.getErrors().stream().anyMatch(e -> e.contains("Withheld mismatched Aadhaar identity")));

            // Verify templateId & cardType propagated onto SourceEvidence
            var propEv = s.getFields().get("PROPNAME'").getCandidates().get(0).getEvidence();
            assertEquals("pan_old_v1", propEv.templateId());
            assertEquals("PAN_OLD", propEv.cardType());
            assertEquals("paddleocr", propEv.ocrEngine());
        } finally {
            cleanupService.deleteSession(s.getSessionId(), created.accessToken());
        }
    }

    @Test
    void fatherNameNeverUsedToMatchPersonalBureauAndDobConflictLeavesAgeBlank() {
        var created = sessionService.createSession();
        var s = created.session();
        try {
            var panDoc = new InternalDocumentResultDto(
                    "d1", "pan.pdf", "PAN_CARD", 1, 1, 0, 200, "pypdf", 5.0,
                    List.of(
                            new SemanticCandidateDto("PROP_PAN", "PROPRIETOR", "ABCDE1234F", "ABCDE1234F", 1, "PAN", "REGEX_VALIDATED", 0.99, null, null, null),
                            new SemanticCandidateDto("PROP_NAME", "PROPRIETOR", "ASHOKBHAI PATEL", "ASHOKBHAI PATEL", 1, "Name", "EXACT_LABEL", 0.99, null, null, null),
                            new SemanticCandidateDto("PROP_FATHER_NAME", "PROPRIETOR", "KAGABHAI PATEL", "KAGABHAI PATEL", 1, "Father", "EXACT_LABEL", 0.99, null, null, null),
                            new SemanticCandidateDto("PROP_DOB", "PROPRIETOR", "31/08/1961", "31/08/1961", 1, "PAN DOB", "EXACT_LABEL", 0.99, null, null, null)
                    ),
                    List.of()
            );
            // Aadhaar has same name but conflicting DOB -> leaves PROPAGE' blank!
            var aadDoc = new InternalDocumentResultDto(
                    "d2", "aadhaar.pdf", "AADHAAR_CARD", 1, 1, 0, 200, "pypdf", 5.0,
                    List.of(
                            new SemanticCandidateDto("PROP_NAME", "PROPRIETOR", "ASHOKBHAI PATEL", "ASHOKBHAI PATEL", 1, "Name", "EXACT_LABEL", 0.99, null, null, null),
                            new SemanticCandidateDto("PROP_DOB", "PROPRIETOR", "31/08/1962", "31/08/1962", 1, "Aadhaar DOB", "EXACT_LABEL", 0.99, null, null, null)
                    ),
                    List.of()
            );
            // Personal CRIF carrying FATHER'S name instead of proprietor's name must NOT match
            var fatherNamedCrif = new InternalDocumentResultDto(
                    "d3", "crif_father.pdf", "PERSONAL_CRIF", 1, 1, 0, 200, "pypdf", 5.0,
                    List.of(
                            new SemanticCandidateDto("PERS_CRIF_SCORE", "PROPRIETOR", "710", "710", 1, "Score: 710", "EXACT_LABEL", null, null, null, null)
                    ),
                    List.of(),
                    List.of(new CreditReportFactsDto("CRIF", "PERSONAL", "KAGABHAI PATEL", null, "01/01/1940", "10/02/2026", "R1", "710", 1, 1, 0, null, null, null, null, 0, List.of(), List.of(), "crif_father.pdf", List.of(1))),
                    List.of(), List.of(), List.of()
            );

            s.setReviewDate(LocalDate.of(2026, 12, 16));
            mappingService.mapResults(s, new InternalJobResultDto("j-dob-conflict", "COMPLETED", List.of(panDoc, aadDoc, fatherNamedCrif), List.of()));
            mergeService.mergeAndDetectConflicts(s);

            assertEquals("MISSING", s.getFields().get("PCRIF'").getStatus());
            assertEquals("CONFLICT_PENDING", s.getFields().get("PROPDOB'").getStatus());
            assertEquals("MISSING", s.getFields().get("PROPAGE'").getStatus());
            assertNull(s.getFields().get("PROPAGE'").getValue());
        } finally {
            cleanupService.deleteSession(s.getSessionId(), created.accessToken());
        }
    }
}

