package com.officeocr.summary;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Tracks upstream direct/calculated field dependencies for all six Phase 6 summaries.
 */
@Component
public class SummaryDependencyResolver {

    private static final Map<String, List<String>> FIELD_TO_SUMMARIES = Map.ofEntries(
            Map.entry("FNAME'", List.of("FCBRIEF'", "FCRIFBRIEF'", "FBACKGROUND'", "PROPBACKGROUND'")),
            Map.entry("FRADD'", List.of("FBACKGROUND'", "PROPBACKGROUND'")),
            Map.entry("FFADD'", List.of("FBACKGROUND'")),
            Map.entry("FACTIVITY'", List.of("FBACKGROUND'")),
            Map.entry("FGST'", List.of("FBACKGROUND'")),
            Map.entry("FGSTDATE'", List.of("FBACKGROUND'")),
            Map.entry("FPAN'", List.of("FBACKGROUND'")),
            Map.entry("FUDYAM'", List.of("FBACKGROUND'")),
            Map.entry("FUDYAMDATE'", List.of("FBACKGROUND'")),
            Map.entry("FCCIBIL'", List.of("FCBRIEF'")),
            Map.entry("FCDATE'", List.of("FCBRIEF'")),
            Map.entry("FCRIF'", List.of("FCRIFBRIEF'")),
            Map.entry("FCRIFDATE'", List.of("FCRIFBRIEF'")),
            Map.entry("PROPNAME'", List.of("FBACKGROUND'", "PROPBACKGROUND'", "PCIBILBRIEF'", "PCRIFBRIEF'")),
            Map.entry("PROPFANAME'", List.of("PROPBACKGROUND'")),
            Map.entry("PROPADD'", List.of("PROPBACKGROUND'")),
            Map.entry("PROPPAN'", List.of("PROPBACKGROUND'", "PCIBILBRIEF'", "PCRIFBRIEF'")),
            Map.entry("PROPDOB'", List.of("PROPBACKGROUND'", "PCIBILBRIEF'", "PCRIFBRIEF'")),
            Map.entry("PROPAGE'", List.of("PROPBACKGROUND'")),
            Map.entry("PROPQUALIFICATION'", List.of("PROPBACKGROUND'")),
            Map.entry("PCIBIL'", List.of("PCIBILBRIEF'")),
            Map.entry("PCIBILDATE'", List.of("PCIBILBRIEF'")),
            Map.entry("PCRIF'", List.of("PCRIFBRIEF'")),
            Map.entry("PCRIFDATE'", List.of("PCRIFBRIEF'"))
    );

    public List<String> affectedSummariesFor(String upstreamFieldCode) {
        if (upstreamFieldCode == null) return List.of();
        Set<String> out = new LinkedHashSet<>(FIELD_TO_SUMMARIES.getOrDefault(upstreamFieldCode, List.of()));
        return List.copyOf(out);
    }
}

