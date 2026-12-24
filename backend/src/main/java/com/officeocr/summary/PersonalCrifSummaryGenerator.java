package com.officeocr.summary;

import com.officeocr.entity.ProcessingSession;
import com.officeocr.summary.CreditSummaryGenerationHelper.Outcome;
import com.officeocr.summary.CreditSummaryGenerationHelper.Spec;
import org.springframework.stereotype.Component;

/** Generates Row 56 PCRIFBRIEF' (Proprietor Personal CRIF summary). */
@Component
public class PersonalCrifSummaryGenerator {

    private static final Spec SPEC = new Spec(
            "PCRIFBRIEF'", "CRIF", "PERSONAL",
            "PROPNAME'", "PCRIF'", "PCRIFDATE'",
            "personal CRIF Report",
            "credit facility", "credit facilities",
            false, true
    );

    private final CreditSummaryGenerationHelper helper;

    public PersonalCrifSummaryGenerator(CreditSummaryGenerationHelper helper) {
        this.helper = helper;
    }

    public Outcome generate(ProcessingSession session) {
        return helper.generate(session, SPEC);
    }
}

