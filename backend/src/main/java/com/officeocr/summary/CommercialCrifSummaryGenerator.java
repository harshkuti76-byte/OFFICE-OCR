package com.officeocr.summary;

import com.officeocr.entity.ProcessingSession;
import com.officeocr.summary.CreditSummaryGenerationHelper.Outcome;
import com.officeocr.summary.CreditSummaryGenerationHelper.Spec;
import org.springframework.stereotype.Component;

/** Generates Row 26 FCRIFBRIEF' (Firm Commercial CRIF summary). */
@Component
public class CommercialCrifSummaryGenerator {

    private static final Spec SPEC = new Spec(
            "FCRIFBRIEF'", "CRIF", "COMMERCIAL",
            "FNAME'", "FCRIF'", "FCRIFDATE'",
            "Commercial CRIF Report",
            "credit facility", "credit facilities",
            true, false
    );

    private final CreditSummaryGenerationHelper helper;

    public CommercialCrifSummaryGenerator(CreditSummaryGenerationHelper helper) {
        this.helper = helper;
    }

    public Outcome generate(ProcessingSession session) {
        return helper.generate(session, SPEC);
    }
}

