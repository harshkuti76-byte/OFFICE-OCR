package com.officeocr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.officeocr.conflict.CandidateMergeService;
import com.officeocr.conflict.ConflictResolutionService;
import com.officeocr.dto.InternalOcrDtos.CreditReportFactsDto;
import com.officeocr.dto.InternalOcrDtos.InternalDocumentResultDto;
import com.officeocr.dto.InternalOcrDtos.InternalJobResultDto;
import com.officeocr.dto.InternalOcrDtos.SemanticCandidateDto;
import com.officeocr.excel.ExcelExportService;
import com.officeocr.extraction.AddressNormalizationService;
import com.officeocr.extraction.FieldMappingService;
import com.officeocr.extraction.FirmIdentityService;
import com.officeocr.extraction.ProprietorIdentityService;
import com.officeocr.service.ProcessingCleanupService;
import com.officeocr.service.ProcessingSessionService;
import com.officeocr.validation.FieldValidationService;
import java.io.ByteArrayInputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class DocumentAccuracyTests {

    @Autowired private AddressNormalizationService addressService;
    @Autowired private FieldValidationService validationService;
    @Autowired private FieldMappingService mappingService;
    @Autowired private FirmIdentityService firmIdentityService;
    @Autowired private ProprietorIdentityService proprietorIdentityService;
    @Autowired private CandidateMergeService mergeService;
    @Autowired private ConflictResolutionService conflictService;
    @Autowired private ExcelExportService exportService;
    @Autowired private ProcessingSessionService sessionService;
    @Autowired private ProcessingCleanupService cleanupService;

    @Test
    void addressFormatterFormatsStreetFirstThenCityDistrictStateHyphenPinAndPreservesIndic() {
        String raw = "S/O ASHOKBHAI, Plot 2, Krishi Park, Station Road, Mahuva, Dist Bhavnagar, Mahuva, Gujarat - 364290";
        String fmt = addressService.formatStructuredAddress(raw);
        assertFalse(fmt.startsWith("Mahuva,"));
        assertTrue(fmt.startsWith("Plot 2"));
        assertTrue(fmt.endsWith("Mahuva,Bhavnagar,Gujarat-364290"));
        assertEquals(fmt.indexOf("Mahuva"), fmt.lastIndexOf("Mahuva")); // duplicate city removed

        String ref = addressService.formatStructuredAddress("1 2 3 Bandar Road, Mahuva, Dist Bhavnagar, Gujarat, 364290");
        assertTrue(ref.endsWith("Mahuva,Bhavnagar,Gujarat-364290"));

        String guj = addressService.formatStructuredAddress("પ્લોટ 5, મહુવા, Mahuva, Gujarat, 364290");
        assertTrue(guj.contains("મહુવા"));
        assertTrue(guj.contains("Gujarat-364290"));
    }

    @Test
    void verhoeffAadhaarAndNormalizedDatesDdMmYyyyWork() {
        assertEquals("INVALID", validationService.validate("PROPADHAR'", "123456789012").status());
        assertEquals("VALID", validationService.validate("PROPDOB'", "1980-08-15").status());
        assertEquals("15-08-1980", validationService.validate("PROPDOB'", "1980-08-15").normalizedValue());
        assertEquals("VALID", validationService.validate("FCDATE'", "10-FEB-2026").status());
        assertEquals("10-02-2026", validationService.validate("FCDATE'", "10-FEB-2026").normalizedValue());
        assertEquals("INVALID", validationService.validate("PROPDOB'", "01/01/2099").status());
    }

    @Test
    void ageCalculationBoundaryLeapYearAndRecalculationWork() throws Exception {
        // Birthday yesterday, today, tomorrow
        assertEquals(65, validationService.calculateAge("31/08/1961", LocalDate.of(2026, 12, 16)));
        assertEquals(65, validationService.calculateAge("16/12/1961", LocalDate.of(2026, 12, 16)));
        assertEquals(64, validationService.calculateAge("17/12/1961", LocalDate.of(2026, 12, 16)));
        // Leap year DOB 29/02/2000
        assertEquals(25, validationService.calculateAge("29/02/2000", LocalDate.of(2026, 2, 28)));
        assertEquals(26, validationService.calculateAge("29/02/2000", LocalDate.of(2026, 3, 1)));

        var detailed = validationService.calculateDetailedAge("31/08/1961", LocalDate.of(2026, 12, 16));
        assertEquals(65, detailed.years());
        assertEquals(3, detailed.months());
        assertEquals(16, detailed.days());

        // Correction recalculation updates PROPAGE' & stores months/days
        var created = sessionService.createSession();
        var s = created.session();
        try {
            s.setAgeReferenceDate(LocalDate.of(2026, 12, 16));
            conflictService.resolveConflicts(s, Map.of("PROPDOB'", "31/08/1961"));
            assertEquals("65", s.getFields().get("PROPAGE'").getValue());
            assertEquals(3, s.getAgeMonths());
            assertEquals(16, s.getAgeDays());
        } finally {
            cleanupService.deleteSession(s.getSessionId(), created.accessToken());
        }
    }

    @Test
    void sharedPersonalDateCasesFixedQualificationPropFaNameAndIdentityRejectionWork() throws Exception {
        var created = sessionService.createSession();
        var s = created.session();
        try {
            // Case A: Only personal CIBIL supplies a date.
            // Fixed qualification = 12th with CONFIRMATION_REQUIRED; PROPFANAME' = PAN holder name;
            // Wrong person's Personal CRIF rejected!
            var panDoc = new InternalDocumentResultDto(
                    "d1", "pan.pdf", "PAN_CARD", 1, 1, 0, 200, "pypdf", 5.0,
                    List.of(
                            new SemanticCandidateDto("PROP_PAN", "PROPRIETOR", "ABCDE1234F", "ABCDE1234F", 1, "PAN", "REGEX_VALIDATED", 0.99, null, null, null),
                            new SemanticCandidateDto("PROP_NAME", "PROPRIETOR", "USHABEN PATEL", "USHABEN PATEL", 1, "Name: USHABEN PATEL", "EXACT_LABEL", 0.99, null, null, null),
                            new SemanticCandidateDto("PROP_FATHER_NAME", "PROPRIETOR", "MOHANBHAI PATEL", "MOHANBHAI PATEL", 1, "Father's Name: MOHANBHAI PATEL", "EXACT_LABEL", 0.99, null, null, null),
                            new SemanticCandidateDto("PROP_DOB", "PROPRIETOR", "31/08/1961", "31/08/1961", 1, "DOB: 31/08/1961", "EXACT_LABEL", 0.99, null, null, null)
                    ),
                    List.of()
            );
            var gstDoc = new InternalDocumentResultDto(
                    "d2", "gst.pdf", "GST_CERTIFICATE", 3, 3, 0, 400, "pypdf", 8.0,
                    List.of(
                            new SemanticCandidateDto("FIRM_NAME", "FIRM", "SYNTHETIC ENTERPRISES", "SYNTHETIC ENTERPRISES", 1, "Trade Name", "EXACT_LABEL", 0.99, null, null, null),
                            new SemanticCandidateDto("FIRM_PAN", "FIRM", "ABCDE1234F", "ABCDE1234F", 1, "PAN", "REGEX_VALIDATED", 0.99, null, null, null),
                            new SemanticCandidateDto("FIRM_REG_ADDRESS", "FIRM", "Plot 10, Bandar Road, Mahuva, Bhavnagar, Gujarat - 364290", "Plot 10, Bandar Road, Mahuva, Bhavnagar, Gujarat - 364290", 1, "Principal Place", "EXACT_LABEL", 0.99, null, null, null)
                    ),
                    List.of()
            );
            var persCibil = new InternalDocumentResultDto(
                    "d3", "cibil_usha.html", "PERSONAL_CIBIL", 1, 1, 0, 300, "html_parser", 3.0,
                    List.of(
                            new SemanticCandidateDto("PERS_CIBIL_SCORE", "PROPRIETOR", "782", "782", 1, "CIBIL TRANSUNION SCORE: 782", "TABLE_CELL", null, null, null, null),
                            new SemanticCandidateDto("PERS_CIBIL_DATE", "PROPRIETOR", "2025-01-12", "2025-01-12", 1, "Report Date: 2025-01-12", "TABLE_CELL", null, null, null, null)
                    ),
                    List.of(),
                    List.of(new CreditReportFactsDto("CIBIL", "PERSONAL", "USHABEN PATEL", "ABCDE1234F", "12/01/2025", "R1", "782", 2, 1, 1, "100000", "50000", "0", "0", 0, List.of(), List.of(), "cibil_usha.html", List.of(1))),
                    List.of(), List.of(), List.of()
            );
            var wrongCrif = new InternalDocumentResultDto(
                    "d4", "crif_other_person.pdf", "PERSONAL_CRIF", 1, 1, 0, 300, "pypdf", 4.0,
                    List.of(
                            new SemanticCandidateDto("PROP_NAME", "PROPRIETOR", "WRONG PERSON NAME", "WRONG PERSON NAME", 1, "Name: WRONG PERSON NAME", "EXACT_LABEL", null, null, null, null),
                            new SemanticCandidateDto("PROP_DOB", "PROPRIETOR", "01/01/1995", "01/01/1995", 1, "DOB: 01/01/1995", "EXACT_LABEL", null, null, null, null),
                            new SemanticCandidateDto("PERS_CRIF_SCORE", "PROPRIETOR", "610", "610", 1, "CRIF Score: 610", "EXACT_LABEL", null, null, null, null),
                            new SemanticCandidateDto("PERS_CRIF_DATE", "PROPRIETOR", "05/01/2025", "05/01/2025", 1, "Issue Date: 05/01/2025", "EXACT_LABEL", null, null, null, null)
                    ),
                    List.of(),
                    List.of(new CreditReportFactsDto("CRIF", "PERSONAL", "COMPLETELY DIFFERENT PERSON", "ZZZZZ9999Z", "05/01/2025", "R2", "610", 1, 1, 0, null, null, null, null, 0, List.of(), List.of(), "crif_other_person.pdf", List.of(1))),
                    List.of(), List.of(), List.of()
            );

            var jobRes = new InternalJobResultDto("j1", "COMPLETED", List.of(panDoc, gstDoc, persCibil, wrongCrif), List.of());
            var firmId = firmIdentityService.resolveFromDocuments(jobRes);
            var propId = proprietorIdentityService.resolveFromDocuments(jobRes, firmId);
            assertEquals("SYNTHETIC ENTERPRISES", firmId.firmName());
            assertTrue(propId.verifiedAgainstFirm());
            assertEquals("MOHANBHAI PATEL", propId.fatherName());

            mappingService.mapResults(s, jobRes);
            mergeService.mergeAndDetectConflicts(s);

            assertEquals("USHABEN PATEL", s.getFields().get("PROPNAME'").getValue());
            assertEquals("MOHANBHAI PATEL", s.getFields().get("PROPFANAME'").getValue());
            assertEquals("31-08-1961", s.getFields().get("PROPDOB'").getValue());
            assertEquals("12th", s.getFields().get("PROPQUALIFICATION'").getValue());
            assertEquals("CONFIRMATION_REQUIRED", s.getFields().get("PROPQUALIFICATION'").getEmployeeVerificationStatus());
            assertEquals("USER_CONFIGURED_DEFAULT", s.getFields().get("PROPQUALIFICATION'").getCandidates().get(0).getEvidence().extractionMethod());

            assertEquals("782", s.getFields().get("PCIBIL'").getValue());
            assertEquals("MISSING", s.getFields().get("PCRIF'").getStatus()); // wrong person rejected!
            assertEquals("12/01/2025", s.getFields().get("PCIBILDATE'").getValue());
            // Strict document isolation: PCIBILDATE' must never be copied into PCRIFDATE'
            assertEquals("MISSING", s.getFields().get("PCRIFDATE'").getStatus());
            assertNull(s.getFields().get("PCRIFDATE'").getValue());

            // Rule 6: FFADD' = FRADD' (strictly identical, derived from FRADD')
        assertEquals(s.getFields().get("FRADD'").getValue(), s.getFields().get("FFADD'").getValue());
            assertTrue(s.getFields().get("FRADD'").getValue().endsWith("Mahuva,Bhavnagar,Gujarat-364290"));
        assertEquals("DERIVED", s.getFields().get("FFADD'").getStatus());

            // Correcting FRADD' automatically updates FFADD' identically & confirms 12th before export
            conflictService.resolveConflicts(s, Map.of(
                    "FRADD'", "Plot 22, Bandar Road, Mahuva, Bhavnagar, Gujarat - 364290",
                    "PROPQUALIFICATION'", "12th"
            ));
        assertEquals(s.getFields().get("FRADD'").getValue(), s.getFields().get("FFADD'").getValue());
        assertEquals("DERIVED", s.getFields().get("FFADD'").getStatus());
            assertEquals("APPROVED", s.getFields().get("PROPQUALIFICATION'").getEmployeeVerificationStatus());
            byte[] xlsx = exportService.exportSessionWorkbook(s);
            try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
                var ws = wb.getSheetAt(0);
                assertEquals("DATA", ws.getSheetName());
                assertEquals(56, ws.getPhysicalNumberOfRows());
                assertEquals("PROPNAME'", ws.getRow(40).getCell(0).getStringCellValue());
                assertEquals("USHABEN PATEL", ws.getRow(40).getCell(1).getStringCellValue());
                assertEquals("PROPFANAME'", ws.getRow(41).getCell(0).getStringCellValue());
                assertEquals("MOHANBHAI PATEL", ws.getRow(41).getCell(1).getStringCellValue());
                assertEquals("PROPQUALIFICATION'", ws.getRow(47).getCell(0).getStringCellValue());
                assertEquals("12th", ws.getRow(47).getCell(1).getStringCellValue());
            }
        } finally {
            cleanupService.deleteSession(s.getSessionId(), created.accessToken());
        }
    }

    @Test
    void differentPersonalCreditReportDatesMaintainStrictDocumentIsolation() {
        var created = sessionService.createSession();
        var s = created.session();
        try {
            var cibil = new InternalDocumentResultDto(
                    "d1", "cibil.pdf", "PERSONAL_CIBIL", 1, 1, 0, 100, "pypdf", 2.0,
                    List.of(new SemanticCandidateDto("PERS_CIBIL_DATE", "PROPRIETOR", "10/01/2025", "10/01/2025", 1, "Report Date: 10/01/2025", "EXACT_LABEL", null, null, null, null)),
                    List.of()
            );
            var crif = new InternalDocumentResultDto(
                    "d2", "crif.pdf", "PERSONAL_CRIF", 1, 1, 0, 100, "pypdf", 2.0,
                    List.of(new SemanticCandidateDto("PERS_CRIF_DATE", "PROPRIETOR", "15/01/2025", "15/01/2025", 1, "Date of Issue: 15/01/2025", "EXACT_LABEL", null, null, null, null)),
                    List.of()
            );
            mappingService.mapResults(s, new InternalJobResultDto("j2", "COMPLETED", List.of(cibil, crif), List.of()));
            mergeService.mergeAndDetectConflicts(s);

            assertEquals("10/01/2025", s.getOriginalPersonalCibilDate());
            assertEquals("15/01/2025", s.getOriginalPersonalCrifDate());
            assertEquals("EXTRACTED", s.getFields().get("PCIBILDATE'").getStatus());
            assertEquals("10/01/2025", s.getFields().get("PCIBILDATE'").getValue());
            assertEquals("EXTRACTED", s.getFields().get("PCRIFDATE'").getStatus());
            assertEquals("15/01/2025", s.getFields().get("PCRIFDATE'").getValue());
            assertTrue(s.getConflicts().isEmpty());

            // Updating PCIBILDATE' manually must NEVER overwrite PCRIFDATE'
            conflictService.resolveConflicts(s, Map.of("PCIBILDATE'", "18/01/2025"));
            assertEquals("18/01/2025", s.getFields().get("PCIBILDATE'").getValue());
            assertEquals("15/01/2025", s.getFields().get("PCRIFDATE'").getValue());
            assertEquals("EXTRACTED", s.getFields().get("PCRIFDATE'").getStatus());
        } finally {
            cleanupService.deleteSession(s.getSessionId(), created.accessToken());
        }
    }

    @Test
    void configurablePcrifPolicyKeepsUnderlyingScoresSeparate() {
        var created = sessionService.createSession();
        var s = created.session();
        try {
            var pan = new InternalDocumentResultDto(
                    "d1", "pan.pdf", "PAN_CARD", 1, 1, 0, 100, "pypdf", 2.0,
                    List.of(
                            new SemanticCandidateDto("PROP_PAN", "PROPRIETOR", "ABCDE1234F", "ABCDE1234F", 1, "PAN", "REGEX_VALIDATED", null, null, null, null),
                            new SemanticCandidateDto("PROP_NAME", "PROPRIETOR", "RAJESH PATEL", "RAJESH PATEL", 1, "Name", "EXACT_LABEL", null, null, null, null)
                    ),
                    List.of()
            );
            var commCrif = new InternalDocumentResultDto(
                    "d2", "CRIF_FIRM.pdf", "COMMERCIAL_CRIF", 1, 1, 0, 100, "pypdf", 2.0,
                    List.of(new SemanticCandidateDto("COMM_CRIF_SCORE", "FIRM", "716", "716", 1, "CRIF HM Score: 716", "EXACT_LABEL", null, null, null, null)),
                    List.of()
            );
            var persCrif = new InternalDocumentResultDto(
                    "d3", "CRIF_RAJESH.pdf", "PERSONAL_CRIF", 1, 1, 0, 100, "pypdf", 2.0,
                    List.of(new SemanticCandidateDto("PERS_CRIF_SCORE", "PROPRIETOR", "745", "745", 1, "Score: 745", "EXACT_LABEL", null, null, null, null)),
                    List.of(),
                    List.of(new CreditReportFactsDto("CRIF", "PERSONAL", "RAJESH PATEL", "ABCDE1234F", "10/02/2026", "R1", "745", 1, 1, 0, null, null, null, null, 0, List.of(), List.of(), "CRIF_RAJESH.pdf", List.of(1))),
                    List.of(), List.of(), List.of()
            );

            // 1. Default PERSONAL_CRIF uses proprietor personal score (745) while keeping commercial score (716) separate
            mappingService.mapResults(s, new InternalJobResultDto("j3", "COMPLETED", List.of(pan, commCrif, persCrif), List.of()));
            mergeService.mergeAndDetectConflicts(s);
            assertEquals("716", s.getFields().get("FCRIF'").getValue());
            assertEquals("745", s.getFields().get("PCRIF'").getValue());
            assertEquals("716", s.getOriginalCommercialCrifScore());
            assertEquals("745", s.getOriginalPersonalCrifScore());

            // 2. Confirmed COMMERCIAL_CRIF policy maps verified firm score (716) into PCRIF' without losing underlying personal score
            s.setPcrifSourcePolicy("COMMERCIAL_CRIF");
            s.setPcrifPolicyConfirmed(true);
            mappingService.mapResults(s, new InternalJobResultDto("j4", "COMPLETED", List.of(pan, commCrif, persCrif), List.of()));
            mergeService.mergeAndDetectConflicts(s);
            assertEquals("716", s.getFields().get("PCRIF'").getValue());
            assertEquals("745", s.getOriginalPersonalCrifScore());
        } finally {
            cleanupService.deleteSession(s.getSessionId(), created.accessToken());
        }
    }
}

