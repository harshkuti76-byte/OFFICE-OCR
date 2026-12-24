"""Reusable table/label/multi-page credit report fact extraction helpers for Phase 6."""

from __future__ import annotations

import re
from decimal import Decimal, InvalidOperation
from app.extraction.label_matcher import match_label_or_next_line
from app.schemas.credit_report_facts import CreditReportFacts

_AMOUNT_VAL_RE = re.compile(
    r"(?:(?:Rs\.?|INR|₹)\s*)?([0-9][0-9,]*(?:\.[0-9]{1,2})?)\s*(?:(lakhs?|lacs?|crores?|cr|thousands?|'000))?",
    re.IGNORECASE,
)

_HEADER_NOISE_RE = re.compile(
    r"(?i)(?:days\s+past\s+due|upto\s+\d+\s+months|\(ac\)|\(dpd\)|\(opo\)|payment\s+history\s+grid|"
    r"data\s+not\s+reported\s+by\s+institution|asset\s+classification\s+x+x?|account\s+reported\s+as|"
    r"not\s+applicable|undisclosed\s+as\s+credit\s+grantor)"
)

_LEGEND_CUTOFF_RE = re.compile(
    r"(?is)(?:[\"“']?\s*end\s+of\s+(?:consumer\s+base|commercial\s+ace|credit\s+information|report)\b|"
    r"\bsection\s*,?\s*code\s+description\b|\bappendix\b[\s\S]{0,60}\bcode\s+description\b|"
    r"\bexplanation\s+of\s+codes\b|\bglossary\s+of\s+terms\b)"
)

_HIST_OVERDUE_POS_RE = re.compile(
    r"(?i)\b(?:overdue\s+(?:has\s+been\s+)?reported\s+in\s+(?:the\s+)?past|"
    r"(?:past|historical)\s+overdue\s*[:\-]\s*(?:yes|[1-9]\d*|rs\.?\s*[1-9])|"
    r"(?:asset\s+classification|account\s+status|reported\s+as)\s*[:\-]?\s*(?:sma[-\s]?[12]|sub[-\s]?standard|doubtful|loss\s+asset))\b"
)

_HIST_OVERDUE_ABSENT_RE = re.compile(
    r"(?i)(?:\bno\s+overdue\s+reported\s+at\s+present\s+and\s+in\s+the\s+past\b|"
    r"\bno\s+(?:past|historical)\s+overdue\b|"
    r"\bnil\s+overdue\s+history\b|"
    r"\b(?:past|historical)\s+overdue\s*[:\-]\s*(?:no|nil|none|0|0\.00)\b)"
)

_CLEAN_DPD_GRID_RE = re.compile(r"(?m)(?:\b(?:000|STD|0\s*DPD|000/xxx|xxx/STD)\b(?:\s+|\s*[|/]\s*)){3,}\b(?:000|STD|0\s*DPD|000/xxx|xxx/STD)\b", re.I)
_NONZERO_DPD_GRID_RE = re.compile(r"(?m)(?:(?<![,.\d])\b(?:00[1-9]|0[1-9]\d|[1-9]\d{2}\s*/\s*(?:xxx|STD|SMA|SUB|DBT|LOS)|[1-9]\d{2}\s+DPD|SMA[-\s]?[0-2]|SUB|DBT|LSS)\b(?![,.\d]))")

_ADVERSE_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("Written-off", re.compile(r"(?:written[-\s]?off\s*(?:accounts?|amt|amount|status)?\s*[:\-]\s*(?:yes|[1-9]\d*|rs\.?\s*[1-9])|\baccount\s+status\s*[:\-]\s*written[-\s]?off\b)", re.I)),
    ("Settled", re.compile(r"(?:settled\s*(?:accounts?|amt|amount|status)?\s*[:\-]\s*(?:yes|[1-9]\d*)|\baccount\s+status\s*[:\-]\s*settled\b)", re.I)),
    ("Suit Filed", re.compile(r"(?:suit[-\s]?filed\s*(?:status|accounts?)?\s*[:\-]\s*(?:yes|filed|suit[-\s]?filed|[1-9]\d*)|\bsuit\s+filed\s+against\b)", re.I)),
    ("Wilful Default", re.compile(r"(?:wilful\s+default(?:er)?\s*(?:status)?\s*[:\-]\s*(?:yes|wilful\s+default(?:er)?|[1-9]\d*))", re.I)),
    ("Sub-standard / NPA", re.compile(r"(?:(?:asset\s+classification|irac\s+status|account\s+status)\s*[:\-]\s*(?:sub[-\s]?standard|doubtful|loss\s+asset|\bnpa\b))", re.I)),
)


def is_header_noise(val: str | None) -> bool:
    if not val:
        return False
    return bool(_HEADER_NOISE_RE.search(val))


def filter_adverse_statuses(statuses: list[str] | None) -> list[str]:
    if not statuses:
        return []
    out: list[str] = []
    for item in statuses:
        if not item:
            continue
        trimmed = item.strip()
        low = trimmed.lower()
        if not trimmed or low in {"-", "--", "na", "n/a", "nil", "none", "standard", "std", "regular", "no"}:
            continue
        if is_header_noise(trimmed):
            continue
        if trimmed not in out:
            out.append(trimmed)
    return out


def detect_amount_unit(text: str) -> str | None:
    if not text:
        return None
    low = text.lower()
    if re.search(r"\(\s*(?:amount|amt|rs\.?|inr)?\s*(?:in|\/)?\s*(?:lakhs?|lacs?)\s*\)|\b(?:all\s+)?amounts?\s+(?:are\s+)?in\s+(?:lakhs?|lacs?)\b", low):
        return "LAKHS"
    if re.search(r"\(\s*(?:amount|amt|rs\.?|inr)?\s*(?:in|\/)?\s*(?:crores?|cr\.?)\s*\)|\b(?:all\s+)?amounts?\s+(?:are\s+)?in\s+(?:crores?)\b", low):
        return "CRORES"
    if re.search(r"\(\s*(?:amount|amt|rs\.?|inr)?\s*(?:in|\/)?\s*(?:thousands?|'000)\s*\)|\b(?:all\s+)?amounts?\s+(?:are\s+)?in\s+(?:thousands?|'000)\b", low):
        return "THOUSANDS"
    return "INR"


def _html_or_label(text: str, html_tables: dict[str, tuple[str, str]] | None, labels: tuple[str, ...]) -> tuple[str, str] | None:
    hit = match_label_or_next_line(text, labels)
    if hit:
        return hit
    if html_tables:
        for lbl in labels:
            found = html_tables.get(lbl.lower())
            if found:
                return found
    return None


def _extract_int_labeled(text: str, html_tables: dict[str, tuple[str, str]] | None, labels: tuple[str, ...]) -> tuple[int | None, str | None]:
    hit = _html_or_label(text, html_tables, labels)
    if not hit:
        return None, None
    val_str = hit[0].strip()
    if re.fullmatch(r"(?i)(?:-|na|n/a|nil|none|--)", val_str):
        return None, None
    m = re.search(r"\b(\d{1,5})\b", val_str)
    if not m:
        return None, None
    num = int(m.group(1))
    # Guard against accidental year or 5-digit PIN matching as account counts
    if num >= 1900 and num <= 2100:
        return None, None
    return num, hit[1]


def _extract_amount_labeled(text: str, html_tables: dict[str, tuple[str, str]] | None, labels: tuple[str, ...]) -> tuple[str | None, str | None]:
    hit = _html_or_label(text, html_tables, labels)
    if not hit:
        return None, None
    val_str = hit[0].strip()
    if re.fullmatch(r"(?i)(?:-|na|n/a|none|--)", val_str):
        return None, None
    m = _AMOUNT_VAL_RE.search(val_str)
    if not m:
        return None, None
    num_part = m.group(1)
    unit_part = f" {m.group(2)}" if m.group(2) else ""
    return f"{num_part}{unit_part}".strip(), hit[1]


def _extract_status_labeled(text: str, html_tables: dict[str, tuple[str, str]] | None, labels: tuple[str, ...]) -> tuple[str | None, str | None]:
    hit = _html_or_label(text, html_tables, labels)
    if not hit:
        return None, None
    val = hit[0].strip()
    low_val = val.lower()
    if (
        not val
        or low_val in {"-", "--", "na", "n/a", "nil", "none", "not applicable", "not reported", "no", "details"}
        or low_val.startswith("not a suit filed")
        or low_val.startswith("not wilful defaulter")
        or low_val.startswith("no suit filed")
    ):
        return None, None
    return val[:120], hit[1]


def _extract_max_dpd(text: str) -> tuple[int | None, str | None]:
    if not text:
        return None, None
    dpd_vals: list[int] = []
    evidence: str | None = None
    for m in re.finditer(r"(?i)\b(?:max(?:imum)?\s*dpd|highest\s*dpd|dpd)\s*[:\-]\s*(\d{1,3})\b(?!\s*months?\b)", text):
        v = int(m.group(1))
        if 0 < v <= 999:
            dpd_vals.append(v)
            evidence = evidence or m.group(0).strip()
    return (max(dpd_vals), evidence) if dpd_vals else (None, None)


def _parse_decimal(raw: str | None) -> Decimal | None:
    if not raw:
        return None
    m = _AMOUNT_VAL_RE.search(raw.strip())
    if not m:
        return None
    digits = m.group(1).replace(",", "")
    try:
        val = Decimal(digits)
    except InvalidOperation:
        return None
    unit = (m.group(2) or "").lower()
    if "lakh" in unit or "lac" in unit:
        val *= Decimal("100000")
    elif "crore" in unit or unit == "cr":
        val *= Decimal("10000000")
    elif "thousand" in unit or "'000" in unit:
        val *= Decimal("1000")
    return val


def _is_valid_reference(val: str | None) -> bool:
    if not val:
        return False
    clean = re.sub(r"^[\s:\-#]+|[\s:]+$", "", val).strip()
    if len(clean) < 3:
        return False
    if clean.lower() in {"na", "n/a", "nil", "none", "date", "time"}:
        return False
    if is_header_noise(clean):
        return False
    if re.match(r"^(?:date|time|order\s+date|issue\s+date)\b", clean, re.I):
        return False
    return bool(re.search(r"\d", clean))


def _extract_reference_labeled(
    bureau: str,
    scope: str,
    text: str,
    html_tables: dict[str, tuple[str, str]] | None,
) -> tuple[str | None, str | None]:
    if bureau == "CIBIL" and scope == "COMMERCIAL":
        labels = ("Report No", "Report Number", "Report Order No", "Report Order Number", "Report Control Number", "Control Number", "Reference Number", "Report Reference")
    elif bureau == "CIBIL" and scope == "PERSONAL":
        labels = ("Order No", "Order Number", "Report Order No", "Control Number", "Report Control Number", "ECN", "Reference Number", "Report Reference")
    else:
        labels = ("Ref No", "Reference No", "Reference Number", "CHM Ref #", "Report ID", "Report Reference Number")
    hit = _html_or_label(text, html_tables, labels)
    if not hit:
        return None, None
    val = re.sub(r"^[\s:\-#]+|[\s:]+$", "", hit[0]).strip()
    # Strip trailing unrelated labels even when glued with no space (e.g. BANK260418CR007174787Prepared For:...)
    val = re.split(
        r"(?i)(?:\s+|(?<=[A-Z0-9]))(?:prepared\s+for|bank\s+name|bank|application\s+id|app\s+id|date\s*of\s*request|request\s+date|report\s+date|date\s*of\s*issue|issue\s+date|order\s+date|date|time|borrower|applicant|member|consumer|name)\b",
        val,
    )[0].strip(" :-\t,;|")
    if not _is_valid_reference(val):
        return None, None
    return val[:64], hit[1]


def _extract_account_records(text: str) -> list[dict[str, str | None]]:
    """Parse structured account-level records for fallback aggregation only when summary totals are missing."""
    if not text:
        return []
    blocks = re.split(r"(?im)(?=^\s*(?:account\s*(?:no\.?|number|#)|facility\s*(?:no\.?|number|#))\s*[:\-])", text)
    records: list[dict[str, str | None]] = []
    for blk in blocks:
        m_id = re.search(r"(?im)^\s*(?:account|facility)\s*(?:no\.?|number|#)\s*[:\-]\s*([A-Za-z0-9*/_-]{2,40})", blk)
        if not m_id:
            continue
        acct_id = m_id.group(1).strip()
        m_st = re.search(r"(?im)^\s*(?:account\s+)?status\s*[:\-]\s*([A-Za-z][A-Za-z\s/-]{2,30})", blk)
        status_raw = m_st.group(1).strip().lower() if m_st else ""
        if any(k in status_raw for k in ("open", "active", "live", "current")):
            norm_status = "OPEN"
        elif "closed" in status_raw:
            norm_status = "CLOSED"
        else:
            norm_status = status_raw.upper() if status_raw else None
        out_amt, _ = _extract_amount_labeled(blk, None, ("Current Balance", "Outstanding Balance", "Outstanding Amount", "Total Outstanding"))
        ov_amt, _ = _extract_amount_labeled(blk, None, ("Overdue Amount", "Amount Overdue", "Current Overdue"))
        records.append({
            "accountKey": acct_id.upper(),
            "status": norm_status,
            "outstanding": out_amt,
            "overdue": ov_amt,
        })
    return records


def enrich_credit_facts(
    facts: CreditReportFacts,
    text: str,
    html_tables: dict[str, tuple[str, str]] | None,
    page_num: int,
) -> CreditReportFacts:
    """Populate Phase 6 credit facility counts, normalized financial candidates, adverse statuses, and page evidence."""
    facts.adverseStatuses = filter_adverse_statuses(facts.adverseStatuses)
    if not text and not html_tables:
        return facts

    detected_unit = detect_amount_unit(text)
    if detected_unit and (not facts.amountUnit or (facts.amountUnit == "INR" and detected_unit != "INR")):
        facts.amountUnit = detected_unit

    ev_list = list(facts.rawEvidence)

    def _add_ev(tag: str, ev: str | None) -> None:
        if ev:
            item = f"Page {page_num} [{tag}]: {ev.strip()[:140]}"
            if item not in ev_list:
                ev_list.append(item)

    if not _is_valid_reference(facts.reportReference):
        facts.reportReference = None
    if not facts.reportReference:
        ref_val, ref_ev = _extract_reference_labeled(facts.bureau, facts.reportScope, text, html_tables)
        if ref_val:
            facts.reportReference = ref_val
            _add_ev("reportReference", ref_ev)

    if facts.totalAccounts is None:
        v, ev = _extract_int_labeled(text, html_tables, ("Total Credit Facilities", "Total Accounts", "Total Facilities", "Number of Accounts", "Accounts Total"))
        if v is not None:
            facts.totalAccounts = v
            _add_ev("totalAccounts", ev)

    if facts.activeAccounts is None:
        v, ev = _extract_int_labeled(text, html_tables, ("Active Accounts", "Active Credit Facilities", "Open Credit Facilities", "Live Accounts", "Open Accounts"))
        if v is not None:
            facts.activeAccounts = v
            _add_ev("activeAccounts", ev)

    if facts.closedAccounts is None:
        v, ev = _extract_int_labeled(text, html_tables, ("Closed Accounts", "Closed Credit Facilities", "Closed Facilities"))
        if v is not None:
            facts.closedAccounts = v
            _add_ev("closedAccounts", ev)

    if facts.overdueAccountsCount is None:
        v, ev = _extract_int_labeled(text, html_tables, ("Overdue Accounts", "No. of Overdue Accounts", "Number of Overdue Accounts", "Accounts with Overdue"))
        if v is not None:
            facts.overdueAccountsCount = v
            _add_ev("overdueAccounts", ev)

    if facts.securedAccounts is None:
        v, ev = _extract_int_labeled(text, html_tables, ("Secured Accounts", "Secured Credit Facilities", "Secured Facilities"))
        if v is not None:
            facts.securedAccounts = v
            _add_ev("securedAccounts", ev)

    if facts.unsecuredAccounts is None:
        v, ev = _extract_int_labeled(text, html_tables, ("Unsecured Accounts", "Unsecured Credit Facilities", "Unsecured Facilities"))
        if v is not None:
            facts.unsecuredAccounts = v
            _add_ev("unsecuredAccounts", ev)

    if facts.enquiriesCount is None:
        v, ev = _extract_int_labeled(text, html_tables, ("Total Enquiries", "Number of Enquiries", "Credit Enquiries", "Enquiries Count"))
        if v is not None:
            facts.enquiriesCount = v
            _add_ev("enquiries", ev)

    if facts.writtenOffAccounts is None:
        v, ev = _extract_int_labeled(text, html_tables, ("Written-off Accounts", "Written Off Accounts", "Write-off Accounts"))
        if v is not None:
            facts.writtenOffAccounts = v
            _add_ev("writtenOffAccounts", ev)

    if facts.settledAccounts is None:
        v, ev = _extract_int_labeled(text, html_tables, ("Settled Accounts", "Restructured / Settled Accounts"))
        if v is not None:
            facts.settledAccounts = v
            _add_ev("settledAccounts", ev)

    acct_recs = _extract_account_records(text)
    if acct_recs:
        by_key = {r.get("accountKey"): r for r in facts.accountRecords if r.get("accountKey")}
        for rec in acct_recs:
            ak = rec.get("accountKey")
            if not ak:
                continue
            existing = by_key.get(ak)
            if existing is None:
                facts.accountRecords.append(rec)
                by_key[ak] = rec
            else:
                for k in ("status", "outstanding", "overdue"):
                    if not existing.get(k) and rec.get(k):
                        existing[k] = rec[k]

    # Financial amounts: if page contains >= 2 account-level blocks, require explicit "Total..." summary labels
    # so per-account "Current Balance" / "Sanctioned Amount" lines are never mistaken for report totals.
    multi_account_block = len(acct_recs) >= 2
    sanctioned_labels = (
        ("Total Sanctioned Amount", "Total Sanctioned")
        if multi_account_block
        else ("Total Sanctioned Amount", "Total Sanctioned", "Sanctioned Amount", "High Credit / Sanctioned Amt", "Sanctioned Amt")
    )
    limit_labels = (
        ("Total Credit Limit", "Total Sanctioned Limit")
        if multi_account_block
        else ("Total Credit Limit", "Credit Limit", "Sanctioned Limit")
    )
    outstanding_labels = (
        ("Total Outstanding Amount", "Total Outstanding", "Total Current Balance", "Total Balance", "Aggregate Outstanding")
        if multi_account_block
        else ("Total Outstanding Amount", "Total Outstanding", "Total Current Balance", "Current Balance", "Outstanding Balance", "Outstanding Amount", "Total Balance")
    )
    overdue_labels = (
        ("Total Overdue Amount", "Total Overdue", "Total Current Overdue")
        if multi_account_block
        else ("Total Overdue Amount", "Total Overdue", "Current Overdue", "Overdue Amount", "Amount Overdue", "Overdue Balance")
    )

    v_san, ev_san = _extract_amount_labeled(text, html_tables, sanctioned_labels)
    if v_san and not facts.sanctionedAmount:
        facts.sanctionedAmount = v_san
        _add_ev("sanctionedAmount", ev_san)

    v_lim, ev_lim = _extract_amount_labeled(text, html_tables, limit_labels)
    if v_lim and not facts.creditLimit:
        facts.creditLimit = v_lim
        _add_ev("creditLimit", ev_lim)

    v_out, ev_out = _extract_amount_labeled(text, html_tables, outstanding_labels)
    if v_out and not facts.outstandingAmount:
        facts.outstandingAmount = v_out
        _add_ev("outstandingAmount", ev_out)

    v_ov, ev_ov = _extract_amount_labeled(text, html_tables, overdue_labels)
    if v_ov and not facts.currentOverdue:
        facts.currentOverdue = v_ov
        _add_ev("currentOverdue", ev_ov)

    v_hov, ev_hov = _extract_amount_labeled(text, html_tables, ("Historical Overdue", "Max Overdue", "Highest Overdue"))
    if v_hov and not facts.historicalOverdue:
        facts.historicalOverdue = v_hov
        _add_ev("historicalOverdue", ev_hov)

    if any(x is not None for x in (facts.totalAccounts, facts.activeAccounts, facts.outstandingAmount)):
        facts.totalsSource = facts.totalsSource or "REPORT_SUMMARY_TABLE"

    if facts.suitFiledStatus is None:
        sv, ev = _extract_status_labeled(text, html_tables, ("Suit Filed Status", "Suit Filed / Wilful Default", "Suit Filed"))
        if sv:
            facts.suitFiledStatus = sv
            _add_ev("suitFiled", ev)

    if facts.wilfulDefaultStatus is None:
        wv, ev = _extract_status_labeled(text, html_tables, ("Wilful Default Status", "Wilful Defaulter", "Wilful Default"))
        if wv:
            facts.wilfulDefaultStatus = wv
            _add_ev("wilfulDefault", ev)

    if facts.assetClassification is None:
        av, ev = _extract_status_labeled(text, html_tables, ("Asset Classification", "IRAC Status"))
        if av and not is_header_noise(av):
            facts.assetClassification = av
            _add_ev("assetClassification", ev)

    dpd, dpd_ev = _extract_max_dpd(text)
    if dpd is not None:
        facts.maxDpd = max(facts.maxDpd or 0, dpd)
        _add_ev("maxDpd", dpd_ev)
        note = f"Max DPD {dpd} days observed (Page {page_num})"
        if note not in facts.paymentHistoryNotes:
            facts.paymentHistoryNotes.append(note)

    # Strip trailing report legend / glossary / appendix so legend code definitions (SUB/DBT/LOS/SMA/xX) never trigger false overdue/adverse!
    body_text = _LEGEND_CUTOFF_RE.split(text or "", maxsplit=1)[0]

    adverse_list = filter_adverse_statuses(facts.adverseStatuses)
    for label, pat in _ADVERSE_PATTERNS:
        m = pat.search(body_text)
        if m:
            if label not in adverse_list:
                adverse_list.append(label)
            _add_ev(label, m.group(0))
    if facts.assetClassification and facts.assetClassification.lower() not in {"standard", "std", "regular"} and not is_header_noise(facts.assetClassification):
        if facts.assetClassification not in adverse_list:
            adverse_list.append(facts.assetClassification)

    facts.adverseStatuses = filter_adverse_statuses(adverse_list)

    # Explicit historical overdue verification on non-legend body text only
    hist_dec = _parse_decimal(facts.historicalOverdue)
    has_pos_hist = (
        (facts.maxDpd is not None and facts.maxDpd > 0)
        or (hist_dec is not None and hist_dec > Decimal("0"))
        or bool(_HIST_OVERDUE_POS_RE.search(body_text))
        or bool(facts.writtenOffAccounts and facts.writtenOffAccounts > 0)
        or bool(facts.settledAccounts and facts.settledAccounts > 0)
    )
    if has_pos_hist:
        facts.historicalOverdueDetected = True
        facts.historicalOverdueVerifiedAbsent = False
    elif not facts.historicalOverdueDetected:
        m_abs = _HIST_OVERDUE_ABSENT_RE.search(body_text)
        clean_grid = _CLEAN_DPD_GRID_RE.search(body_text) and not _NONZERO_DPD_GRID_RE.search(body_text)
        if m_abs or clean_grid:
            facts.historicalOverdueVerifiedAbsent = True
            facts.historicalOverdueDetected = False
            _add_ev("historicalOverdueAbsent", (m_abs.group(0) if m_abs else "Clean DPD history (000/STD only)"))

    # Extract structured account records already captured above; deduplicate across pages
    facts.rawEvidence = ev_list[:25]
    return _finalize_single_report_consistency(facts)


def _finalize_single_report_consistency(facts: CreditReportFacts) -> CreditReportFacts:
    # Derive totals from deduplicated account records ONLY when explicit report summary totals are unavailable
    if facts.accountRecords and (
        facts.totalAccounts is None
        or facts.activeAccounts is None
        or not facts.outstandingAmount
        or facts.totalsSource == "ACCOUNT_RECORDS_AGGREGATED"
    ):
        if facts.totalAccounts is None or facts.totalsSource == "ACCOUNT_RECORDS_AGGREGATED":
            facts.totalAccounts = len(facts.accountRecords)
            facts.totalsSource = "ACCOUNT_RECORDS_AGGREGATED"
        if facts.activeAccounts is None or facts.totalsSource == "ACCOUNT_RECORDS_AGGREGATED":
            facts.activeAccounts = sum(1 for r in facts.accountRecords if r.get("status") == "OPEN")
            facts.totalsSource = "ACCOUNT_RECORDS_AGGREGATED"
        if facts.closedAccounts is None or facts.totalsSource == "ACCOUNT_RECORDS_AGGREGATED":
            closed_cnt = sum(1 for r in facts.accountRecords if r.get("status") == "CLOSED")
            if closed_cnt > 0 or (facts.activeAccounts is not None and facts.activeAccounts == len(facts.accountRecords)):
                facts.closedAccounts = closed_cnt
        if not facts.outstandingAmount or facts.totalsSource == "ACCOUNT_RECORDS_AGGREGATED":
            total_out = Decimal("0")
            any_out = False
            for r in facts.accountRecords:
                d = _parse_decimal(r.get("outstanding"))
                if d is not None:
                    total_out += d
                    any_out = True
            if any_out:
                facts.outstandingAmount = f"{total_out:.2f}".rstrip("0").rstrip(".")
                facts.totalsSource = "ACCOUNT_RECORDS_AGGREGATED"
        if facts.currentOverdue is None or facts.totalsSource == "ACCOUNT_RECORDS_AGGREGATED":
            total_ov = Decimal("0")
            any_ov = False
            for r in facts.accountRecords:
                d = _parse_decimal(r.get("overdue"))
                if d is not None:
                    total_ov += d
                    any_ov = True
            if any_ov:
                facts.currentOverdue = f"{total_ov:.2f}".rstrip("0").rstrip(".")

    if facts.totalAccounts is None and facts.activeAccounts is not None and facts.closedAccounts is not None:
        facts.totalAccounts = facts.activeAccounts + facts.closedAccounts
    if facts.totalAccounts is not None and facts.activeAccounts is not None and facts.activeAccounts > facts.totalAccounts:
        note = f"Inconsistent active ({facts.activeAccounts}) > total ({facts.totalAccounts}); active count cleared"
        if note not in facts.rawEvidence:
            facts.rawEvidence.append(note)
        facts.activeAccounts = None
    return facts


def merge_document_credit_facts(facts_list: list[CreditReportFacts]) -> list[CreditReportFacts]:
    """Consolidate per-page CreditReportFacts for the same document without double-counting totals."""
    if len(facts_list) <= 1:
        return [_finalize_single_report_consistency(f) for f in facts_list]

    grouped: dict[tuple[str, str], CreditReportFacts] = {}
    for item in facts_list:
        key = (item.bureau, item.reportScope)
        base = grouped.get(key)
        if base is None:
            # Clear page-level aggregated totals temporarily so merge computes across ALL unique accountRecords
            copy_item = item.model_copy(deep=True)
            if copy_item.totalsSource == "ACCOUNT_RECORDS_AGGREGATED":
                copy_item.totalAccounts = None
                copy_item.activeAccounts = None
                copy_item.outstandingAmount = None
            grouped[key] = copy_item
            continue

        # Merge earlier/later page metadata conservatively: fill missing scalar fields only (never sum duplicate totals)
        item_agg = item.totalsSource == "ACCOUNT_RECORDS_AGGREGATED"
        for field_name in (
            "subjectName", "subjectPan", "subjectDob", "reportDate", "reportReference", "scoreOrRank",
            "totalAccounts", "activeAccounts", "closedAccounts", "overdueAccountsCount",
            "securedAccounts", "unsecuredAccounts", "creditLimit", "sanctionedAmount",
            "outstandingAmount", "currentOverdue", "historicalOverdue", "enquiriesCount",
            "writtenOffAccounts", "settledAccounts", "suitFiledStatus", "wilfulDefaultStatus",
            "assetClassification", "totalsSource",
        ):
            if item_agg and field_name in ("totalAccounts", "activeAccounts", "outstandingAmount"):
                continue
            if getattr(base, field_name) is None and getattr(item, field_name) is not None:
                setattr(base, field_name, getattr(item, field_name))

        if item.historicalOverdueDetected:
            base.historicalOverdueDetected = True
            base.historicalOverdueVerifiedAbsent = False
        elif not base.historicalOverdueDetected and item.historicalOverdueVerifiedAbsent:
            base.historicalOverdueVerifiedAbsent = True

        if item.amountUnit and (not base.amountUnit or (base.amountUnit == "INR" and item.amountUnit != "INR" and not base.accountRecords)):
            base.amountUnit = item.amountUnit
        if item.accountRecords and item.amountUnit == "INR":
            base.amountUnit = "INR"
        if item.maxDpd is not None:
            base.maxDpd = max(base.maxDpd or 0, item.maxDpd)
        if len(item.sourceDocument or "") > len(base.sourceDocument or ""):
            base.sourceDocument = item.sourceDocument

        by_key = {r.get("accountKey"): r for r in base.accountRecords if r.get("accountKey")}
        for rec in item.accountRecords:
            ak = rec.get("accountKey")
            if not ak:
                continue
            existing = by_key.get(ak)
            if existing is None:
                base.accountRecords.append(rec)
                by_key[ak] = rec
            else:
                for k in ("status", "outstanding", "overdue"):
                    if not existing.get(k) and rec.get(k):
                        existing[k] = rec[k]

        for p in item.pageNumbers:
            if p not in base.pageNumbers:
                base.pageNumbers.append(p)
        for adv in filter_adverse_statuses(item.adverseStatuses):
            if adv not in base.adverseStatuses:
                base.adverseStatuses.append(adv)
        for note in item.paymentHistoryNotes:
            if note not in base.paymentHistoryNotes:
                base.paymentHistoryNotes.append(note)
        for ev in item.rawEvidence:
            if ev not in base.rawEvidence and len(base.rawEvidence) < 25:
                base.rawEvidence.append(ev)

    return [_finalize_single_report_consistency(v) for v in grouped.values()]

