package com.officeocr;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.officeocr.guarantor.GuarantorFieldRegistryService;
import com.officeocr.service.FieldRegistryService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class ReportedFieldAliasTests {
    @ParameterizedTest
    @ValueSource(strings = {"FEMAILID", "FRADD", "FFADD", "FGSTDATE", "FUDYAMDATE",
            "PROPFANAME", "PCIBIL", "PCRIF", "PCRIFDATE", "PCRIFBRIEF", "G1EMAILID",
            "G1MOBNO", "G1QUALIFICATION", "G1BACKGROUND", "G1CIBIL", "G2ADD", "G2ADHAR",
            "G2MOBNO", "G2QUALIFICATION", "G2BACKGROUND", "G2CIBIL", "G2FANAME"})
    void resolvesImportedAliasToOriginalExportKey(String key) {
        var mapper = new ObjectMapper();
        String alias = " " + key.substring(0, 2) + "\u200b\n" + key.substring(2).toLowerCase(java.util.Locale.ROOT) + "’ ";
        var definition = key.startsWith("G") ? new GuarantorFieldRegistryService(mapper).getDefinition(alias)
                : new FieldRegistryService(mapper).getDefinition(alias);
        assertNotNull(definition);
        assertEquals(key + "'", definition.fieldCode());
    }
}
