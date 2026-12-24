package com.officeocr.summary;

import com.officeocr.entity.ProcessingSession;
import com.officeocr.summary.CreditSummaryGenerationHelper.Outcome;
import com.officeocr.summary.CreditSummaryGenerationHelper.Spec;
import org.springframework.stereotype.Component;

/** Generates Row 23 FCBRIEF' (Firm Commercial CIBIL summary). */
@Component
public class CommercialCibilSummaryGenerator {

    private static final Spec SPEC = new Spec(
            "FCBRIEF'", "CIBIL", "COMMERCIAL",
            "FNAME'", "FCCIBIL'", "FCDATE'",
            "Commercial CIBIL Report",
            "credit facility", "credit facilities",
            true, false
    );

    private final CreditSummaryGenerationHelper helper;

    public CommercialCibilSummaryGenerator(CreditSummaryGenerationHelper helper) {
        this.helper = helper;
    }

    public Outcome generate(ProcessingSession session) {
        return helper.generate(session, SPEC);
    }
}

