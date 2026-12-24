package com.officeocr.excel;

import com.officeocr.entity.ExtractedField;
import com.officeocr.entity.ProcessingSession;
import com.officeocr.entity.ProcessingState;
import com.officeocr.guarantor.GuarantorFieldRegistryService;
import com.officeocr.service.FieldRegistryService;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

@Service
public class ExcelExportService {

    private final FieldRegistryService registryService;
    private final GuarantorFieldRegistryService guarantorRegistryService;

    @org.springframework.beans.factory.annotation.Autowired
    public ExcelExportService(
            FieldRegistryService registryService,
            GuarantorFieldRegistryService guarantorRegistryService
    ) {
        this.registryService = registryService;
        this.guarantorRegistryService = guarantorRegistryService;
    }

    public ExcelExportService(FieldRegistryService registryService) {
        this(registryService, null);
    }

    public byte[] exportSessionWorkbook(ProcessingSession session) {
        return exportSessionWorkbook(session, false);
    }

    public byte[] exportSessionWorkbook(ProcessingSession session, boolean draft) {
        com.officeocr.conflict.CandidateMergeService.syncFactoryFromRegisteredAddress(session);
        validateExport(session, draft);

        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            Sheet sheet = workbook.createSheet("DATA");
            DataFormat df = workbook.createDataFormat();
            CellStyle textStyle = workbook.createCellStyle();
            textStyle.setDataFormat(df.getFormat("@"));
            textStyle.setWrapText(true);
            textStyle.setVerticalAlignment(VerticalAlignment.TOP);

            int rowIndex = 0;
            for (var def : registryService.getAllFields()) {
                rowIndex = writeRow(sheet, rowIndex, def.fieldCode(), def.enabled(),
                        "FFADD'".equals(def.fieldCode())
                                ? session.getFields().get("FRADD'")
                                : session.getFields().get(def.fieldCode()), textStyle);
            }

            if (guarantorRegistryService != null) {
                for (int guarantor : activeGuarantorNumbers(session)) {
                    var fields = session.getGuarantorFields(guarantor);
                    for (var def : guarantorRegistryService.getFieldsForGuarantor(guarantor)) {
                        rowIndex = writeRow(sheet, rowIndex, def.fieldCode(), def.enabled(),
                                fields.get(def.fieldCode()), textStyle);
                    }
                }
            }

            sheet.setColumnWidth(0, 24 * 256);
            sheet.setColumnWidth(1, 52 * 256);

            workbook.write(out);
            if (!draft) session.setStatus(ProcessingState.COMPLETED);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to generate Excel export", ex);
        }
    }

    public byte[] exportSessionTxt(ProcessingSession session, boolean draft) {
        com.officeocr.conflict.CandidateMergeService.syncFactoryFromRegisteredAddress(session);
        validateExport(session, draft);
        List<String> rows = new ArrayList<>();
        for (var def : registryService.getAllFields()) {
            ExtractedField field = "FFADD'".equals(def.fieldCode())
                    ? session.getFields().get("FRADD'") : session.getFields().get(def.fieldCode());
            rows.add(def.fieldCode() + "\t" + (def.enabled() ? sanitizeTxtValue(field == null ? null : field.getValue()) : ""));
        }
        if (guarantorRegistryService != null) {
            for (int guarantor : activeGuarantorNumbers(session)) {
                var fields = session.getGuarantorFields(guarantor);
                for (var def : guarantorRegistryService.getFieldsForGuarantor(guarantor)) {
                    ExtractedField field = fields.get(def.fieldCode());
                    rows.add(def.fieldCode() + "\t" + (def.enabled() ? sanitizeTxtValue(field == null ? null : field.getValue()) : ""));
                }
            }
        }
        String content = String.join("\r\n", rows) + "\r\n";
        byte[] body = content.getBytes(StandardCharsets.UTF_8);
        byte[] result = new byte[body.length + 3];
        result[0] = (byte) 0xEF;
        result[1] = (byte) 0xBB;
        result[2] = (byte) 0xBF;
        System.arraycopy(body, 0, result, 3, body.length);
        return result;
    }

    private void validateExport(ProcessingSession session, boolean draft) {
        if (draft) return;
        if (!session.getConflicts().isEmpty()) {
            String codes = session.getConflicts().stream().map(c -> c.fieldCode()).distinct().sorted().reduce((a, b) -> a + ", " + b).orElse("unknown");
            throw new IllegalStateException("Resolve conflicts before exporting: " + codes);
        }
        var allFields = new ArrayList<ExtractedField>(session.getFields().values());
        if (guarantorRegistryService != null) {
            for (int guarantor : activeGuarantorNumbers(session)) {
                allFields.addAll(session.getGuarantorFields(guarantor).values());
            }
        }
        String defaults = allFields.stream().filter(f -> "DEFAULT".equals(f.getStatus())).map(ExtractedField::getFieldCode).distinct().sorted().reduce((a, b) -> a + ", " + b).orElse("");
        if (!defaults.isBlank()) {
            throw new IllegalStateException("Confirm default qualifications before exporting.");
        }
        String invalid = allFields.stream()
                .filter(f -> "CONFLICT_PENDING".equals(f.getStatus()) || "INVALID".equals(f.getValidationStatus()))
                .map(ExtractedField::getFieldCode).distinct().sorted()
                .reduce((a, b) -> a + ", " + b).orElse("");
        if (!invalid.isBlank()) {
            throw new IllegalStateException("Resolve conflicting or invalid fields before exporting: " + invalid);
        }
    }

    private int writeRow(Sheet sheet, int index, String fieldCode, boolean enabled, ExtractedField field, CellStyle style) {
        Row row = sheet.createRow(index);
        Cell code = row.createCell(0);
        code.setCellStyle(style);
        code.setCellValue(fieldCode);
        Cell value = row.createCell(1);
        value.setCellStyle(style);
        value.setCellValue(enabled ? sanitizeCellValue(field == null ? null : field.getValue()) : "");
        row.setHeightInPoints(30);
        return index + 1;
    }

    private boolean hasAnyGuarantorData(ProcessingSession session) {
        if (!session.getUnassignedGuarantorDocuments().isEmpty() || !session.getDocumentGuarantorOverrides().isEmpty()) {
            return true;
        }
        if (guarantorRegistryService != null) for (int g : activeGuarantorNumbers(session)) {
            for (ExtractedField ef : session.getGuarantorFields(g).values()) {
                if (ef.getValue() != null && !ef.getValue().isBlank()) return true;
            }
        }
        return false;
    }

    private List<Integer> activeGuarantorNumbers(ProcessingSession session) {
        if (guarantorRegistryService == null) return List.of();
        return guarantorRegistryService.getGuarantorNumbers().stream()
                .filter(number -> session.getDocumentGuarantorOverrides().containsValue(number)
                        || session.getGuarantorFields(number).values().stream().anyMatch(field ->
                        field.getValue() != null && !field.getValue().isBlank()
                                && !"DEFAULT".equals(field.getStatus())))
                .toList();
    }

    public String sanitizeCellValue(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String cleaned = raw.replace("\u0000", "").trim();
        if (!cleaned.isEmpty()) {
            char first = cleaned.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@') {
                return "'" + cleaned;
            }
        }
        return cleaned;
    }

    private String sanitizeTxtValue(String raw) {
        return sanitizeCellValue(raw).replaceAll("[\\t\\r\\n]+", " ").trim();
    }
}

