from app.extractors.credit_facts_helper import detect_amount_unit, enrich_credit_facts, merge_document_credit_facts
from app.extractors.extractor import extract_page_bundle
from app.schemas.credit_report_facts import CreditReportFacts


def test_unit_detection_and_missing_values_stay_none():
    assert detect_amount_unit("Credit Facility Summary (Amounts in Lakhs)") == "LAKHS"
    assert detect_amount_unit("Summary (Rs. in '000)") == "THOUSANDS"
    assert detect_amount_unit("Standard report without multiplier") == "INR"

    facts = CreditReportFacts(bureau="CIBIL", reportScope="COMMERCIAL", sourceDocument="COMM_CIBIL.pdf", pageNumbers=[1])
    enrich_credit_facts(facts, "Borrower Name: ACME EXPORTS\nCIBIL Rank: CMR-4", None, 1)
    assert facts.outstandingAmount is None
    assert facts.currentOverdue is None
    assert facts.activeAccounts is None


def test_multipage_credit_facts_merge_without_double_counting_and_preserve_adverse():
    p1 = CreditReportFacts(
        bureau="CIBIL",
        reportScope="PERSONAL",
        subjectName="ROHAN PATEL",
        reportDate="12-12-2026",
        scoreOrRank="745",
        sourceDocument="PERSONAL_CIBIL.pdf",
        pageNumbers=[1],
    )
    enrich_credit_facts(p1, "Consumer Name: ROHAN PATEL\nCIBIL TransUnion Score: 745\n(Amounts in Thousands)", None, 1)

    p2 = CreditReportFacts(
        bureau="CIBIL",
        reportScope="PERSONAL",
        sourceDocument="PERSONAL_CIBIL.pdf",
        pageNumbers=[2],
    )
    summary_text = (
        "Account Summary\n"
        "Total Accounts: 4\n"
        "Active Accounts: 2\n"
        "Closed Accounts: 2\n"
        "Total Sanctioned Amount: Rs. 15,00,000\n"
        "Total Outstanding Amount: Rs. 4,50,000\n"
        "Amount Overdue: Rs. 25,000\n"
        "Overdue Accounts: 1\n"
    )
    enrich_credit_facts(p2, summary_text, None, 2)

    p3 = CreditReportFacts(
        bureau="CIBIL",
        reportScope="PERSONAL",
        sourceDocument="PERSONAL_CIBIL.pdf",
        pageNumbers=[3],
    )
    adverse_text = (
        "Account Details\n"
        "Written-off Accounts: 1\n"
        "Suit Filed Status: Suit Filed\n"
        "Max DPD: 90\n"
    )
    enrich_credit_facts(p3, adverse_text, None, 3)

    merged = merge_document_credit_facts([p1, p2, p3])
    assert len(merged) == 1
    m = merged[0]
    assert m.scoreOrRank == "745"
    assert m.reportDate == "12-12-2026"
    assert m.amountUnit == "THOUSANDS"
    assert m.totalAccounts == 4
    assert m.activeAccounts == 2
    assert m.closedAccounts == 2
    assert m.overdueAccountsCount == 1
    assert m.sanctionedAmount == "15,00,000"
    assert m.outstandingAmount == "4,50,000"
    assert m.currentOverdue == "25,000"
    assert m.writtenOffAccounts == 1
    assert m.suitFiledStatus == "Suit Filed"
    assert m.maxDpd == 90
    assert m.pageNumbers == [1, 2, 3]
    assert any("Page 3" in ev for ev in m.rawEvidence)


def test_udyam_background_facts_capture_constitution_and_enterprise_type():
    udyam_text = (
        "UDYAM REGISTRATION CERTIFICATE\n"
        "Udyam Registration Number: UDYAM-GJ-05-0011223\n"
        "Name of Enterprise: SYNTHETIC FOODS\n"
        "Type of Enterprise: Micro\n"
        "Type of Organisation: Proprietary\n"
        "Date of Incorporation / Registration: 10/04/2020\n"
        "NATIONAL INDUSTRY CLASSIFICATION CODE(S)\n"
        "NIC 5 Digit: 10799 - Manufacture of other food products\n"
    )
    bundle = extract_page_bundle("UDYAM_CERTIFICATE", udyam_text, 1, 0.96, filename="UDYAM_SYNTHETIC_FOODS.pdf")
    assert len(bundle.background_facts) == 1
    bf = bundle.background_facts[0]
    assert bf.constitution == "Proprietary"
    assert bf.establishmentInfo == "Micro"
    assert "Manufacture of other food products" in (bf.businessActivity or "")


def test_cibil_table_headers_and_36_months_legend_do_not_trigger_false_dpd_or_adverse():
    header_noise = (
        "COMMERCIAL CREDIT INFORMATION REPORT\n"
        "Asset Classification (AC) / DAYS PAST DUE (DPD) - UPTO 36 MONTHS\n"
        "Suit Filed & Wilful Default Legend: Written-off: 0 | Settled: Nil | Suit Filed: Not Filed\n"
        "Standard (STD) | Sub-standard | Doubtful | Loss | NPA\n"
    )
    facts = CreditReportFacts(
        bureau="CIBIL",
        reportScope="COMMERCIAL",
        sourceDocument="COMM.pdf",
        pageNumbers=[2],
        adverseStatuses=["(AC)/ DAYS PAST DUE (DPD) - UPTO 36 MONTHS", "Standard"],
    )
    enrich_credit_facts(facts, header_noise, None, 2)
    assert facts.maxDpd is None
    assert facts.assetClassification is None
    assert facts.adverseStatuses == []


def test_report_reference_numbers_and_historical_overdue_flags():
    cibil_comm = CreditReportFacts(bureau="CIBIL", reportScope="COMMERCIAL", sourceDocument="CC.pdf", pageNumbers=[1])
    enrich_credit_facts(cibil_comm, "Report No: WCR-9091\nCurrent Overdue: 0\nPayment History: 000 000 000 000", None, 1)
    assert cibil_comm.reportReference == "WCR-9091"
    assert cibil_comm.historicalOverdueVerifiedAbsent is True
    assert cibil_comm.historicalOverdueDetected is False

    cibil_pers = CreditReportFacts(bureau="CIBIL", reportScope="PERSONAL", sourceDocument="PC.pdf", pageNumbers=[1])
    enrich_credit_facts(cibil_pers, "Order No: ORD-7712\nAmount Overdue: 0\nOverdue has been reported in the past", None, 1)
    assert cibil_pers.reportReference == "ORD-7712"
    assert cibil_pers.historicalOverdueDetected is True
    assert cibil_pers.historicalOverdueVerifiedAbsent is False

    crif_pers = CreditReportFacts(bureau="CRIF", reportScope="PERSONAL", sourceDocument="PCR.pdf", pageNumbers=[1])
    enrich_credit_facts(crif_pers, "Ref No: CHM-4455\nCurrent Overdue: 0", None, 1)
    assert crif_pers.reportReference == "CHM-4455"
    assert crif_pers.historicalOverdueDetected is None
    assert crif_pers.historicalOverdueVerifiedAbsent is None

    noisy_ref = CreditReportFacts(bureau="CIBIL", reportScope="COMMERCIAL", sourceDocument="COMM.pdf", reportReference="MenoeR:", pageNumbers=[1])
    enrich_credit_facts(noisy_ref, "Reference Number: MenoeR:\nCIBIL Rank: CMR-6", None, 1)
    assert noisy_ref.reportReference is None


def test_account_record_deduplicated_fallback_aggregation_ignores_sanctioned_limit():
    p1 = CreditReportFacts(bureau="CIBIL", reportScope="COMMERCIAL", sourceDocument="CC_ACCT.pdf", pageNumbers=[1])
    p1_text = (
        "Account No: LN001\nStatus: Open\nSanctioned Amount: Rs. 50,00,000\nCurrent Balance: Rs. 12,00,000\n"
        "Account No: LN002\nStatus: Closed\nSanctioned Amount: Rs. 10,00,000\nCurrent Balance: Rs. 0\n"
    )
    enrich_credit_facts(p1, p1_text, None, 1)

    # Page 2 repeats LN001 identically and adds LN003
    p2 = CreditReportFacts(bureau="CIBIL", reportScope="COMMERCIAL", sourceDocument="CC_ACCT.pdf", pageNumbers=[2])
    p2_text = (
        "Account No: LN001\nStatus: Open\nSanctioned Amount: Rs. 50,00,000\nCurrent Balance: Rs. 12,00,000\n"
        "Account No: LN003\nStatus: Active\nCurrent Balance: Rs. 11,07,818\n"
    )
    enrich_credit_facts(p2, p2_text, None, 2)

    merged = merge_document_credit_facts([p1, p2])[0]
    assert merged.totalsSource == "ACCOUNT_RECORDS_AGGREGATED"
    assert merged.totalAccounts == 3
    assert merged.activeAccounts == 2
    assert merged.outstandingAmount == "2307818"


