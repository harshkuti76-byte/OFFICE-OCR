package com.officeocr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import com.officeocr.client.OcrServiceClient;
import com.officeocr.conflict.CandidateMergeService;
import com.officeocr.conflict.ConflictResolutionService;
import com.officeocr.controller.HealthController;
import com.officeocr.dto.HealthResponse;
import com.officeocr.dto.InternalOcrDtos.InternalDocumentResultDto;
import com.officeocr.dto.InternalOcrDtos.InternalJobResultDto;
import com.officeocr.dto.InternalOcrDtos.SemanticCandidateDto;
import com.officeocr.excel.ExcelExportService;
import com.officeocr.extraction.FieldMappingService;
import com.officeocr.service.FieldRegistryService;
import com.officeocr.service.ProcessingCleanupService;
import com.officeocr.service.ProcessingSessionService;
import com.officeocr.summary.BackgroundSummaryService;
import com.officeocr.summary.CreditSummaryService;
import com.officeocr.validation.FieldValidationService;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;

@SpringBootTest
class OfficeOcrApplicationTests {

    @Autowired private FieldRegistryService fieldRegistryService;
    @Autowired private HealthController healthController;
    @Autowired private ProcessingSessionService sessionService;
    @Autowired private ProcessingCleanupService cleanupService;
    @Autowired private FieldMappingService fieldMappingService;
    @Autowired private CandidateMergeService candidateMergeService;
    @Autowired private ConflictResolutionService conflictResolutionService;
    @Autowired private CreditSummaryService creditSummaryService;
    @Autowired private BackgroundSummaryService backgroundSummaryService;
    @Autowired private FieldValidationService validationService;
    @Autowired private ExcelExportService excelExportService;

    @MockBean
    private OcrServiceClient ocrServiceClient;

    @Test
    void fieldRegistryLoadsExact56FieldsAnd23Disabled() {
        var fields = fieldRegistryService.getAllFields();
        assertEquals(56, fields.size());
        assertEquals(33, fieldRegistryService.getEnabledCount());
        assertEquals(23, fieldRegistryService.getDisabledCount());
        assertEquals("BRNAME'", fields.get(0).fieldCode());
        assertFalse(fields.get(0).enabled());
        assertEquals("FNAME'", fields.get(6).fieldCode());
        assertTrue(fields.get(6).enabled());
        assertEquals("PCRIFBRIEF'", fields.get(55).fieldCode());
        assertTrue(fields.get(55).enabled());
    }

    @Test
    void healthEndpointsRespondCleanly() {
        when(ocrServiceClient.checkHealth()).thenReturn(Map.of("status", "ok", "paddleocr_installed", true));
        HealthResponse res = healthController.health();
        assertEquals("ok", res.status());
        assertTrue(res.offlineOnly());
        assertEquals(56, res.totalFields());
        assertEquals("ok", healthController.ocrHealth().get("status"));
    }

    @Test
    void validationRulesCheckGstinPanAndMaskedAadhaar() {
        assertEquals("VALID", validationService.validate("FGST'", "24EKHPS4506Q1ZJ").status());
        assertEquals("INVALID", validationService.validate("FGST'", "24EKHPS4506Q1Z0").status());
        assertEquals("VALID", validationService.validate("PROPPAN'", "EKHPS4506Q").status());
        assertEquals("INVALID", validationService.validate("PROPADHAR'", "XXXX XXXX 1234").status());
    }

    @Test
    void fullJavaMappingConflictSummariesAndPoiExport() throws Exception {
        var created = sessionService.createSession();
        var session = created.session();
        String sid = session.getSessionId();
        String tok = created.accessToken();

        try {
            var doc1 = new InternalDocumentResultDto(
                    "doc-1", "gst.pdf", "GST_CERTIFICATE", 1, 1, 0, 200, "pypdf", 12.5,
                    List.of(
                            new SemanticCandidateDto("FIRM_NAME", "FIRM", "NANDIKA COLD STORAGE", "NANDIKA COLD STORAGE", 1, "Trade Name: NANDIKA COLD STORAGE", "LABEL_MATCH", 0.95, null, null, null),
                            new SemanticCandidateDto("FIRM_GSTIN", "FIRM", "24EKHPS4506Q1ZJ", "24EKHPS4506Q1ZJ", 1, "GSTIN: 24EKHPS4506Q1ZJ", "REGEX", 0.98, null, null, null),
                            new SemanticCandidateDto("FIRM_REG_ADDRESS", "FIRM", "Plot 2, Hanumant School, Mahuva", "Plot 2, Hanumant School, Mahuva", 1, "Principal Place", "LABEL_MATCH", 0.90, null, null, null),
                            new SemanticCandidateDto("PROP_DOB", "PROPRIETOR", "31/08/1961", "31/08/1961", 1, "DOB: 31/08/1961", "LABEL_MATCH", 0.91, null, null, null),
                            new SemanticCandidateDto("COMM_CIBIL_RANK", "FIRM", "CMR-6", "CMR-6", 1, "CIBIL Rank: CMR-6", "REGEX", 0.92, null, null, null)
                    ),
                    List.of()
            );
            var doc2 = new InternalDocumentResultDto(
                    "doc-2", "udyam.pdf", "UDYAM_CERTIFICATE", 1, 1, 0, 200, "pypdf", 10.2,
                    List.of(
                            new SemanticCandidateDto("FIRM_REG_ADDRESS", "FIRM", "R.S.No. 192P2, Mahuva, Bhavnagar", "R.S.No. 192P2, Mahuva, Bhavnagar", 1, "Official Address", "LABEL_MATCH", 0.90, null, null, null)
                    ),
                    List.of()
            );
            var jobResult = new InternalJobResultDto("job-1", "COMPLETED", List.of(doc1, doc2), List.of());

            fieldMappingService.mapResults(session, jobResult);
            candidateMergeService.mergeAndDetectConflicts(session);
            creditSummaryService.populateCreditSummaries(session);
            backgroundSummaryService.populateBackgroundSummaries(session);

            // Disabled field must remain null
            assertNull(session.getFields().get("BRNAME'").getValue());
            assertEquals("DISABLED", session.getFields().get("BRNAME'").getStatus());

            // Enabled fields mapped + age calculated + summaries generated
            assertEquals("NANDIKA COLD STORAGE", session.getFields().get("FNAME'").getValue());
            assertEquals("24EKHPS4506Q1ZJ", session.getFields().get("FGST'").getValue());
            assertTrue(session.getFields().get("PROPAGE'").getValue() != null);
            assertTrue(session.getFields().get("FCBRIEF'").getValue().contains("CMR 6"));
            assertTrue(session.getFields().get("FBACKGROUND'").getValue().contains("NANDIKA COLD STORAGE"));

            // Conflict detected on FRADD' (GST vs Udyam registered address)
            assertEquals(1, session.getConflicts().size());
            assertEquals("FRADD'", session.getConflicts().get(0).fieldCode());
            assertThrows(IllegalStateException.class, () -> excelExportService.exportSessionWorkbook(session));

            // Resolve conflict & export Apache POI workbook
            conflictResolutionService.resolveConflicts(session, Map.of("FRADD'", "Plot 2, Hanumant School, Mahuva"));
            assertEquals(0, session.getConflicts().size());

            byte[] xlsx = excelExportService.exportSessionWorkbook(session);
            try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
                assertEquals(1, wb.getNumberOfSheets());
                var ws = wb.getSheetAt(0);
                assertEquals("DATA", ws.getSheetName());
                assertEquals(56, ws.getPhysicalNumberOfRows());
                assertEquals("BRNAME'", ws.getRow(0).getCell(0).getStringCellValue());
                assertEquals("", ws.getRow(0).getCell(1).getStringCellValue()); // disabled blank
                assertEquals("FNAME'", ws.getRow(6).getCell(0).getStringCellValue());
                assertEquals("NANDIKA COLD STORAGE", ws.getRow(6).getCell(1).getStringCellValue());
                assertEquals("PCRIFBRIEF'", ws.getRow(55).getCell(0).getStringCellValue());
            }

            // Cross-session unauthorized token rejected
            assertThrows(SecurityException.class, () -> sessionService.authorize(sid, "wrong-token"));
        } finally {
            cleanupService.deleteSession(sid, tok);
        }
    }
}
