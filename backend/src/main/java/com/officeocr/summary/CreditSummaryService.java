package com.officeocr.summary;

import com.officeocr.entity.ProcessingSession;
import org.springframework.stereotype.Service;

/** Backward-compatible facade delegating credit summary generation to Phase 6 SummaryGenerationService. */
@Service
public class CreditSummaryService {

    private final SummaryGenerationService summaryGenerationService;

    public CreditSummaryService(SummaryGenerationService summaryGenerationService) {
        this.summaryGenerationService = summaryGenerationService;
    }

    public void populateCreditSummaries(ProcessingSession session) {
        summaryGenerationService.generateSingleSummary(session, "FCBRIEF'", false);
        summaryGenerationService.generateSingleSummary(session, "FCRIFBRIEF'", false);
        summaryGenerationService.generateSingleSummary(session, "PCIBILBRIEF'", false);
        summaryGenerationService.generateSingleSummary(session, "PCRIFBRIEF'", false);
    }
}
