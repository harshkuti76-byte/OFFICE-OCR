package com.officeocr.summary;

import com.officeocr.entity.ProcessingSession;
import org.springframework.stereotype.Service;

/** Backward-compatible facade delegating background summary generation to Phase 6 SummaryGenerationService. */
@Service
public class BackgroundSummaryService {

    private final SummaryGenerationService summaryGenerationService;

    public BackgroundSummaryService(SummaryGenerationService summaryGenerationService) {
        this.summaryGenerationService = summaryGenerationService;
    }

    public void populateBackgroundSummaries(ProcessingSession session) {
        summaryGenerationService.generateSingleSummary(session, "FBACKGROUND'", false);
        summaryGenerationService.generateSingleSummary(session, "PROPBACKGROUND'", false);
    }
}
