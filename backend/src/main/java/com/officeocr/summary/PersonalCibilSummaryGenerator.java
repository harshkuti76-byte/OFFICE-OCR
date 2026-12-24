package com.officeocr.summary;

import com.officeocr.entity.ProcessingSession;
import com.officeocr.summary.CreditSummaryGenerationHelper.Outcome;
import com.officeocr.summary.CreditSummaryGenerationHelper.Spec;
import org.springframework.stereotype.Component;

/** Generates Row 53 PCIBILBRIEF' (Proprietor Personal CIBIL summary). */
@Component
public class PersonalCibilSummaryGenerator {

    private static final Spec SPEC = new Spec(
            "PCIBILBRIEF'", "CIBIL", "PERSONAL",
            "PROPNAME'", "PCIBIL'", "PCIBILDATE'",
            "personal CIBIL Report",
            "credit account", "credit accounts",
            false, false
    );

    private final CreditSummaryGenerationHelper helper;

    public PersonalCibilSummaryGenerator(CreditSummaryGenerationHelper helper) {
        this.helper = helper;
    }

    public Outcome generate(ProcessingSession session) {
        return helper.generate(session, SPEC);
    }
}

