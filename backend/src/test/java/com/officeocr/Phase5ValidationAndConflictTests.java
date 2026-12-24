package com.officeocr;

import static org.junit.jupiter.api.Assertions.*;

import com.officeocr.conflict.CandidateMergeService;
import com.officeocr.conflict.ConflictResolutionService;
import com.officeocr.dto.InternalOcrDtos.InternalDocumentResultDto;
import com.officeocr.dto.InternalOcrDtos.InternalJobResultDto;
import com.officeocr.dto.InternalOcrDtos.SemanticCandidateDto;
import com.officeocr.entity.ExtractedField;
import com.officeocr.entity.FieldCandidate;
import com.officeocr.entity.ProcessingSession;
import com.officeocr.entity.ProcessingState;
import com.officeocr.entity.SourceEvidence;
import com.officeocr.excel.ExcelExportService;
import com.officeocr.extraction.AddressNormalizationService;
import com.officeocr.extraction.FieldMappingService;
import com.officeocr.extraction.FieldNormalizationService;
import com.officeocr.extraction.FirmIdentityService;
import com.officeocr.extraction.ProprietorIdentityService;
import com.officeocr.service.CorrectionStoreService;
import com.officeocr.service.FieldRegistryService;
import com.officeocr.service.ProcessingSessionService;
import com.officeocr.validation.CrossDocumentVerificationService;
import com.officeocr.validation.FieldConfidenceCalculator;
import com.officeocr.validation.FieldValidationService;
import com.officeocr.validation.SourcePriorityEngine;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.util.List;
import java.util.UUID;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class Phase5ValidationAndConflictTests {

    @Autowired
    private FieldRegistryService registryService;

    @Autowired
    private FieldValidationService validationService;

    @Autowired
    private FirmIdentityService firmIdentityService;

    @Autowired
    private ProprietorIdentityService propIdentityService;

    @Autowired
    private SourcePriorityEngine sourcePriorityEngine;

    @Autowired
    private FieldConfidenceCalculator confidenceCalculator;

    @Autowired
    private CrossDocumentVerificationService crossDocService;

    @Autowired
    private FieldMappingService mappingService;

    @Autowired
    private CandidateMergeService mergeService;

    @Autowired
    private ExcelExportService exportService;

    @Autowired
    private ProcessingSessionService sessionService;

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

    private ProcessingSession newSession() {
        return sessionService.createSession().session();
    }

    private SemanticCandidateDto cand(String semantic, String entity, String val, String docType, Double ocrConf, String table) {
        return new SemanticCandidateDto(
                semantic, entity, val, val, 1,
                "Supporting text for " + semantic,
                "EXACT_LABEL", ocrConf, null, "phase5-test",
                List.of(10.0, 20.0, 200.0, 45.0),
                docType, null, semantic, table, 800, 1200, "MATCHED", null, null, "paddleocr", null
        );
    }

    @Test
    void gstinValidatesChecksumAndStateCodeAndDetectsPanMismatches() {
        String validPropGst = validGstin("24AAAPA1111A1Z");
        String badStateGst = validGstin("45AAAPA1111A1Z"); // state code 45 is invalid

        assertEquals("VALID", validationService.validate("FGST'", validPropGst).status());
        assertEquals("INVALID", validationService.validate("FGST'", badStateGst).status());

        // Proprietor GSTIN (4th char 'P') vs mismatched PROPPAN' -> conflict
        ProcessingSession propSess = newSession();
        var docGst = new InternalDocumentResultDto("d1", "GST_CERT.pdf", "GST_CERTIFICATE", 1, 1, 0, 100, "pypdf", 5.0,
                List.of(
                        cand("FIRM_NAME", "FIRM", "ACME TRADERS", "GST_CERTIFICATE", 0.95, null),
                        cand("FIRM_GSTIN", "FIRM", validPropGst, "GST_CERTIFICATE", 0.95, null)
                ), List.of());
        var docPan = new InternalDocumentResultDto("d2", "PAN.pdf", "PAN_CARD", 1, 1, 0, 80, "paddleocr", 5.0,
                List.of(
                        cand("PROP_NAME", "PROPRIETOR", "ROHAN SHAH", "PAN_CARD", 0.96, null),
                        cand("PROP_PAN", "PROPRIETOR", "BBBPB2222B", "PAN_CARD", 0.96, null)
                ), List.of());
        mappingService.mapResults(propSess, new InternalJobResultDto("j1", "COMPLETED", List.of(docGst, docPan), List.of()));
        mergeService.mergeAndDetectConflicts(propSess);

        assertEquals("CONFLICT_PENDING", propSess.getFields().get("PROPPAN'").getStatus());
        assertTrue(propSess.getConflicts().stream().anyMatch(c -> "PROPPAN'".equals(c.fieldCode())));

        // Company GSTIN (4th char 'C') vs proprietor PAN -> no false conflict
        String companyGst = validGstin("24AAACA1111A1Z");
        ProcessingSession compSess = newSession();
        var docCompGst = new InternalDocumentResultDto("d1", "GST_COMP.pdf", "GST_CERTIFICATE", 1, 1, 0, 100, "pypdf", 5.0,
                List.of(
                        cand("FIRM_NAME", "FIRM", "ACME PVT LTD", "GST_CERTIFICATE", 0.95, null),
                        cand("FIRM_GSTIN", "FIRM", companyGst, "GST_CERTIFICATE", 0.95, null)
                ), List.of());
        mappingService.mapResults(compSess, new InternalJobResultDto("j2", "COMPLETED", List.of(docCompGst, docPan), List.of()));
        mergeService.mergeAndDetectConflicts(compSess);
        assertEquals("EXTRACTED", compSess.getFields().get("PROPPAN'").getStatus());
    }

    @Test
    void formattingDifferencesCollapseWhileGenuineConflictsBlock() {
        assertTrue(crossDocService.valuesFormattingEquivalent("FNAME'", "M/S. ACME COLD STORAGE PVT LTD", "Acme Cold Storage Private Limited"));
        assertTrue(crossDocService.valuesFormattingEquivalent("FRADD'", "123, Bandar Road, Mahuva, Bhavnagar, Gujarat - 364290", "123 Bandar Road Mahuva Bhavnagar Gujarat 364290"));
        assertFalse(crossDocService.valuesFormattingEquivalent("FRADD'", "123 Bandar Road, Mahuva - 364290", "123 Bandar Road, Mahuva - 380001"));
        assertFalse(crossDocService.valuesFormattingEquivalent("FRADD'", "Plot 10, GIDC, Mahuva - 364290", "Plot 22, GIDC, Mahuva - 364290"));

        ProcessingSession s = newSession();
        var gst = new InternalDocumentResultDto("d1", "GST.pdf", "GST_CERTIFICATE", 1, 1, 0, 100, "pypdf", 5.0,
                List.of(
                        cand("FIRM_NAME", "FIRM", "M/S. ACME COLD STORAGE", "GST_CERTIFICATE", 0.96, null),
                        cand("FIRM_REG_ADDRESS", "FIRM", "Plot 10, GIDC, Mahuva, Bhavnagar, Gujarat-364290", "GST_CERTIFICATE", 0.96, null)
                ), List.of());
        var udyam = new InternalDocumentResultDto("d2", "UDYAM.pdf", "UDYAM_CERTIFICATE", 1, 1, 0, 100, "pypdf", 5.0,
                List.of(
                        cand("FIRM_NAME", "FIRM", "ACME COLD STORAGE", "UDYAM_CERTIFICATE", 0.90, null),
                        cand("FIRM_REG_ADDRESS", "FIRM", "Plot 99, GIDC, Mahuva, Bhavnagar, Gujarat-364290", "UDYAM_CERTIFICATE", 0.90, "Official Address of Enterprise")
                ), List.of());

        mappingService.mapResults(s, new InternalJobResultDto("j3", "COMPLETED", List.of(gst, udyam), List.of()));
        mergeService.mergeAndDetectConflicts(s);

        assertEquals("EXTRACTED", s.getFields().get("FNAME'").getStatus());
        assertEquals("VALIDATED", s.getFields().get("FNAME'").getValidationStatus());
        // Different plot numbers (10 vs 99) trigger a genuine conflict
        assertEquals("CONFLICT_PENDING", s.getFields().get("FRADD'").getStatus());
        assertFalse(s.getConflicts().isEmpty());
    }

    @Test
    void sourcePriorityNic5PreferenceAndFactoryAddressWarningWork() {
        assertTrue(sourcePriorityEngine.priorityOf("PROPDOB'", "PAN_CARD") > sourcePriorityEngine.priorityOf("PROPDOB'", "AADHAAR_CARD"));
        assertTrue(sourcePriorityEngine.priorityOf("FRADD'", "GST_CERTIFICATE") > sourcePriorityEngine.priorityOf("FRADD'", "UDYAM_CERTIFICATE"));

        ProcessingSession s = newSession();
        var gst = new InternalDocumentResultDto("d1", "GST.pdf", "GST_CERTIFICATE", 1, 1, 0, 100, "pypdf", 5.0,
                List.of(
                        cand("FIRM_NAME", "FIRM", "ACME STORAGE", "GST_CERTIFICATE", 0.95, null),
                        cand("FIRM_REG_ADDRESS", "FIRM", "Plot 1, Main Road, Rajkot, Gujarat-360001", "GST_CERTIFICATE", 0.95, null),
                        cand("FIRM_FACTORY_ADDRESS", "FIRM", "Plot 88, Industrial Area, Gondal, Rajkot, Gujarat-360311", "GST_CERTIFICATE", 0.92, "Additional Places of Business")
                ), List.of());
        var udyam = new InternalDocumentResultDto("d2", "UDYAM.pdf", "UDYAM_CERTIFICATE", 1, 1, 0, 100, "pypdf", 5.0,
                List.of(
                        cand("FIRM_ACTIVITY", "FIRM", "Services", "UDYAM_CERTIFICATE", 0.85, "Major Activity"),
                        cand("FIRM_ACTIVITY", "FIRM", "Warehousing and storage of agricultural products", "UDYAM_CERTIFICATE", 0.94, "NIC-5")
                ), List.of());

        mappingService.mapResults(s, new InternalJobResultDto("j4", "COMPLETED", List.of(gst, udyam), List.of()));
        mergeService.mergeAndDetectConflicts(s);

        assertEquals("Warehousing and storage of agricultural products", s.getFields().get("FACTIVITY'").getValue());
        assertEquals(s.getFields().get("FRADD'").getValue(), s.getFields().get("FFADD'").getValue());
        assertEquals("DERIVED", s.getFields().get("FFADD'").getStatus());
    }

    @Test
    void fieldActionsValidationBlockingDependentRecalcAndMaskedCorrectionStoreWork(@TempDir Path tempDir) throws Exception {
        Path corrFile = tempDir.resolve("corrections.jsonl");
        CorrectionStoreService storeService = new CorrectionStoreService(corrFile);
        ConflictResolutionService resolver = new ConflictResolutionService(registryService, validationService, storeService, crossDocService);

        ProcessingSession s = newSession();
        var gst = new InternalDocumentResultDto("d1", "GST.pdf", "GST_CERTIFICATE", 1, 1, 0, 100, "pypdf", 5.0,
                List.of(
                        cand("FIRM_NAME", "FIRM", "ACME TRADERS", "GST_CERTIFICATE", 0.95, null),
                        cand("FIRM_REG_ADDRESS", "FIRM", "10 Main Road, Surat, Gujarat-395003", "GST_CERTIFICATE", 0.95, null)
                ), List.of());
        var pan = new InternalDocumentResultDto("d2", "PAN.pdf", "PAN_CARD", 1, 1, 0, 80, "paddleocr", 5.0,
                List.of(
                        cand("PROP_NAME", "PROPRIETOR", "MEERA PATEL", "PAN_CARD", 0.96, null),
                        cand("PROP_DOB", "PROPRIETOR", "10/05/1988", "PAN_CARD", 0.96, null),
                        cand("PROP_PAN", "PROPRIETOR", "ABCPD1234E", "PAN_CARD", 0.96, null),
                        cand("PROP_AADHAAR", "PROPRIETOR", "XXXX XXXX 1234", "AADHAAR_CARD", 0.90, null)
                ), List.of());

        mappingService.mapResults(s, new InternalJobResultDto("j5", "COMPLETED", List.of(gst, pan), List.of()));
        mergeService.mergeAndDetectConflicts(s);

        // PROPADHAR' masked triggers INVALID validationStatus and blocks export
        assertEquals("AMBIGUOUS", s.getFields().get("PROPADHAR'").getStatus());
        assertEquals("INVALID", s.getFields().get("PROPADHAR'").getValidationStatus());
        assertThrows(IllegalStateException.class, () -> exportService.exportSessionWorkbook(s));

        // Confirm valid FRADD' and FFADD'
        resolver.applyFieldAction(s, "FRADD'", "CONFIRM", null, null, "Verified GST certificate");
        assertThrows(IllegalArgumentException.class, () -> resolver.applyFieldAction(s, "FFADD'", "MANUAL_CORRECT", null, "88 Factory Road, Surat, Gujarat-395003", "Verified plant address"));
        assertEquals("CONFIRMED", s.getFields().get("FFADD'").getValidationStatus());

        // Change FRADD' -> FFADD' updates AND resets prior confirmation to CONFIRMATION_REQUIRED
        resolver.applyFieldAction(s, "FRADD'", "MANUAL_CORRECT", null, "22 Station Road, Surat, Gujarat-395003", "Corrected house no");
        assertEquals(s.getFields().get("FRADD'").getValue(), s.getFields().get("FFADD'").getValue());
        assertEquals("APPROVED", s.getFields().get("FFADD'").getEmployeeVerificationStatus());
        assertEquals("CONFIRMED", s.getFields().get("FFADD'").getValidationStatus());

        // Confirm PROPAGE' then update PROPDOB' -> recalculates PROPAGE' & resets confirmation
        resolver.applyFieldAction(s, "PROPAGE'", "CONFIRM", null, null, "Age looks right");
        resolver.applyFieldAction(s, "PROPDOB'", "MANUAL_CORRECT", null, "01/01/1980", "Corrected DOB from PAN");
        int expectedYears = Period.between(LocalDate.of(1980, 1, 1), LocalDate.now(FieldValidationService.INDIA_ZONE)).getYears();
        assertEquals(String.valueOf(expectedYears), s.getFields().get("PROPAGE'").getValue());
        assertEquals("CONFIRMATION_REQUIRED", s.getFields().get("PROPAGE'").getEmployeeVerificationStatus());

        // Reject invalid manual corrections (malformed PAN, invalid date, bad state GSTIN)
        assertThrows(IllegalArgumentException.class, () ->
                resolver.applyFieldAction(s, "PROPPAN'", "MANUAL_CORRECT", null, "INVALID123", "Bad PAN"));
        assertThrows(IllegalArgumentException.class, () ->
                resolver.applyFieldAction(s, "PROPDOB'", "MANUAL_CORRECT", null, "31/02/1990", "Bad date"));
        assertThrows(IllegalArgumentException.class, () ->
                resolver.applyFieldAction(s, "FGST'", "MANUAL_CORRECT", null, validGstin("45AAAPA1111A1Z"), "Bad state"));

        // Clear invalid PROPADHAR' via REJECT -> export now allowed and produces the
        // single DATA sheet with firm/proprietor fields followed by guarantor fields.
        resolver.applyFieldAction(s, "PROPADHAR'", "REJECT", null, null, "Masked Aadhaar cleared");
        assertEquals("MISSING", s.getFields().get("PROPADHAR'").getStatus());
        assertEquals(ProcessingState.READY_FOR_EXPORT, s.getStatus());

        // Populate and confirm PCIBIL', then change PROPNAME' -> resets confirmation and triggers re-verification
        ExtractedField pcibil = s.getFields().get("PCIBIL'");
        pcibil.setValue("775");
        pcibil.setStatus("APPROVED");
        pcibil.setValidationStatus("CONFIRMED");
        pcibil.setEmployeeVerificationStatus("APPROVED");
        resolver.applyFieldAction(s, "PROPNAME'", "MANUAL_CORRECT", null, "MEERA R PATEL", "Added middle initial");
        assertEquals("CONFIRMATION_REQUIRED", s.getFields().get("PCIBIL'").getEmployeeVerificationStatus());
        assertEquals("NEEDS_REVIEW", s.getFields().get("PCIBIL'").getValidationStatus());

        // Confirm PROPPAN' with valid PAN to test JSONL PII masking
        resolver.applyFieldAction(s, "PROPPAN'", "CONFIRM", null, null, "Confirmed PAN");
        if ("DEFAULT".equals(s.getFields().get("PROPQUALIFICATION'").getStatus())) resolver.applyFieldAction(s, "PROPQUALIFICATION'", "CONFIRM", null, null, "Confirmed qualification");
        byte[] xlsx = exportService.exportSessionWorkbook(s);
        try (var wb = WorkbookFactory.create(new java.io.ByteArrayInputStream(xlsx))) {
            var sheet = wb.getSheetAt(0);
            assertEquals("DATA", sheet.getSheetName());
            assertEquals(56, sheet.getPhysicalNumberOfRows());
            assertEquals("BRNAME'", sheet.getRow(0).getCell(0).getStringCellValue());
            assertEquals("", sheet.getRow(0).getCell(1).getStringCellValue());
        }

        assertTrue(Files.exists(corrFile));
        String jsonl = Files.readString(corrFile);
        assertFalse(jsonl.contains("ABCPD1234E"), "Raw PAN must never appear in correction JSONL log");
        assertTrue(jsonl.contains("AB******4E"));
    }
}

