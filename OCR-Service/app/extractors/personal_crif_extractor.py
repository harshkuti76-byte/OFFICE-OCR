"""Personal CRIF report extractor with consumer identity metadata and explicit bureau code handling."""

from __future__ import annotations

import re

from app.classification import document_types as dt
from app.extraction.candidate_builder import make_candidate
from app.extraction.label_matcher import match_label_or_next_line
from app.extraction.layout_matcher import find_value_by_position
from app.extraction.regex_patterns import DATE_RE, PAN_RE, SCORE_RE, normalize_date_dd_mm_yyyy
from app.extractors.base_extractor import BaseExtractor, ExtractionContext, ExtractionOutput
from app.extractors.credit_facts_helper import enrich_credit_facts, filter_adverse_statuses
from app.schemas.credit_report_facts import CreditReportFacts


def _extract_int(text: str, labels: tuple[str, ...]) -> int | None:
    hit = match_label_or_next_line(text, labels)
    if hit:
        m = re.search(r"\b(\d+)\b", hit[0])
        if m:
            return int(m.group(1))
    return None


def _clean_crif_score_line(line: str) -> str:
    # Strip concatenated version numbers (e.g. "2.2300-900" -> " 300-900") and score range bounds
    s = re.sub(r"\b\d+\.\d+\s*", " ", line)
    s = re.sub(r"\b300\s*[-–to]+\s*900\b", " ", s, flags=re.IGNORECASE)
    return s


def _extract_crif_score_from_block(text: str) -> tuple[str | None, str]:
    if not text:
        return None, ""
    lines = text.splitlines()
    for idx, ln in enumerate(lines):
        if re.search(r"(?i)(?:crif\s+hm\s+score|crif\s+high\s+mark\s+score|perform\s+consumer|cb\s+score|personal\s+credit\s+score)", ln):
            for off in range(0, 6):
                if idx + off >= len(lines):
                    break
                cand = lines[idx + off].strip()
                low = cand.lower()
                if not cand or "does not exist in bureau" in low or "doesn't exist in bureau" in low:
                    continue
                if "scoring factor" in low and "upto" in low:
                    cand = re.sub(r"(?i)scoring\s+factors?\s*\([^)]*\)", " ", cand)
                mb = re.search(r"(?i)bureau\s*([3-8]\d{2}|900)\b", cand)
                if mb:
                    return mb.group(1), f"CRIF score block: {cand[:120]}"
                cleaned = _clean_crif_score_line(cand)
                ms = re.search(r"(?<![-/.])\b([3-8]\d{2}|900)\b(?![-/.])", cleaned)
                if ms:
                    return ms.group(1), f"CRIF score block: {cand[:120]}"
    return None, ""


class PersonalCrifExtractor(BaseExtractor):
    document_type = dt.PERSONAL_CRIF

    def extract(self, ctx: ExtractionContext) -> ExtractionOutput:
        out = ExtractionOutput()
        text = ctx.text
        p = ctx.page_number
        conf = ctx.ocr_confidence
        doc_t = dt.PERSONAL_CRIF
        pw, ph = ctx.page_dims if ctx.page_dims else (None, None)

        sc_hit = match_label_or_next_line(text, ("CRIF HM Score", "CRIF High Mark Score", "CRIF Score", "PERFORM Consumer Score", "CB SCORE", "Score"))
        score_val = None
        score_ev = ""
        score_method = "EXACT_LABEL"
        score_bbox = None
        unavailable_code = None

        if sc_hit and "reason" not in sc_hit[1].lower() and "range" not in sc_hit[0].lower():
            cleaned_hit = _clean_crif_score_line(sc_hit[0])
            ms = SCORE_RE.search(cleaned_hit)
            if ms:
                score_val = ms.group(1)
                score_ev = sc_hit[1]
            elif re.search(r"\b(?:NA|NH|N/A)\b", sc_hit[0], re.IGNORECASE):
                unavailable_code = re.search(r"\b(NA|NH|N/A)\b", sc_hit[0], re.IGNORECASE).group(1).upper()
                out.warnings.append(f"Personal CRIF score explicitly unavailable ({unavailable_code}): {sc_hit[1]}")

        if not score_val and not unavailable_code:
            blk_val, blk_ev = _extract_crif_score_from_block(text)
            if blk_val:
                score_val = blk_val
                score_ev = blk_ev
                score_method = "TABLE_CELL"

        if not score_val and not unavailable_code and ctx.tokens:
            pos_sc = find_value_by_position(ctx.tokens, ("CRIF HM Score", "CRIF Score", "CB SCORE"), ctx.page_dims)
            if pos_sc:
                ms = SCORE_RE.search(_clean_crif_score_line(pos_sc[0]))
                if ms:
                    score_val = ms.group(1)
                    score_ev, score_bbox, score_method = pos_sc[3], pos_sc[1], "POSITION_BASED"

        # Preserve explicit bureau unavailable status in warnings + CreditReportFacts (without fabricating numeric score)
        if not score_val and ("does not exist in bureau" in text.lower() or "doesn't exist in bureau" in text.lower()):
            unavailable_code = unavailable_code or "NA"
            out.warnings.append("CRIF bureau message: Enquired entity does not exist in bureau (NA)")

        if score_val:
            out.candidates.append(
                make_candidate(
                    "PERS_CRIF_SCORE", "PROPRIETOR", score_val, p, score_ev, score_method, doc_t, conf,
                    bounding_box=score_bbox, source_label="CRIF Score", page_width=pw, page_height=ph,
                )
            )

        # PCRIFDATE': Prioritize upper-right header "Date of Issue" (fallback to "Date of Request"), normalized to DD-MM-YYYY.
        date_val = None
        issue_date_meta = None
        issue_labels = ("Date of Issue", "Date ofIssue", "Date of sue", "Date of lssue", "Issue Date")
        req_labels = ("Date of Request", "Date ofRequest", "Request Date")
        for lbl_group, src_lbl in ((issue_labels, "Date of Issue:"), (req_labels, "Date of Request:")):
            if date_val:
                break
            if ctx.tokens and ctx.page_dims:
                pos_dt = find_value_by_position(ctx.tokens, lbl_group, ctx.page_dims, region="UPPER_RIGHT")
                if not pos_dt:
                    pos_dt = find_value_by_position(ctx.tokens, lbl_group, ctx.page_dims, region="UPPER")
                if pos_dt:
                    norm_d = normalize_date_dd_mm_yyyy(pos_dt[0])
                    if norm_d:
                        date_val = norm_d
                        if "Issue" in src_lbl:
                            issue_date_meta = norm_d
                        out.candidates.append(
                            make_candidate(
                                "PERS_CRIF_DATE", "PROPRIETOR", date_val, p, pos_dt[3], "POSITION_BASED", doc_t, pos_dt[2] or conf,
                                bounding_box=pos_dt[1], source_label=src_lbl, page_width=pw, page_height=ph,
                            )
                        )
                        break

        if not date_val:
            m_iss_inline = re.search(
                r"(?i)date\s*of\s*(?:issue|lssue|sue)\s*[:\-]?\s*(\d{1,2}[-/.]\d{1,2}[-/.]\d{4})",
                text,
            )
            if m_iss_inline:
                norm_d = normalize_date_dd_mm_yyyy(m_iss_inline.group(1))
                if norm_d:
                    date_val = norm_d
                    issue_date_meta = norm_d
                    out.candidates.append(
                        make_candidate(
                            "PERS_CRIF_DATE", "PROPRIETOR", date_val, p, m_iss_inline.group(0).strip(), "EXACT_LABEL", doc_t, conf,
                            source_label="Date of Issue:", page_width=pw, page_height=ph,
                        )
                    )

        if not date_val:
            # Handle pypdf-glued header lines e.g. "Application ID:Date ofRequest:18-04-2026"
            m_req_inline = re.search(
                r"(?i)date\s*of\s*request\s*[:\-]?\s*(\d{1,2}[-/.]\d{1,2}[-/.]\d{4})",
                text,
            )
            if m_req_inline:
                norm_d = normalize_date_dd_mm_yyyy(m_req_inline.group(1))
                if norm_d:
                    date_val = norm_d
                    out.candidates.append(
                        make_candidate(
                            "PERS_CRIF_DATE", "PROPRIETOR", date_val, p, m_req_inline.group(0).strip(), "EXACT_LABEL", doc_t, conf,
                            source_label="Date of Request:", page_width=pw, page_height=ph,
                        )
                    )

        if not date_val:
            for lbl_group, src_lbl in ((issue_labels, "Date of Issue:"), (req_labels, "Date of Request:")):
                dt_hit = match_label_or_next_line(text, lbl_group)
                if dt_hit and not any(
                    bad in dt_hit[1].lower()
                    for bad in ("last reported", "dob", "birth", "opened", "sanctioned", "closed", "disbursed", "print date")
                ):
                    norm_d = normalize_date_dd_mm_yyyy(dt_hit[0])
                    if norm_d:
                        date_val = norm_d
                        if "Issue" in src_lbl:
                            issue_date_meta = norm_d
                        out.candidates.append(
                            make_candidate(
                                "PERS_CRIF_DATE", "PROPRIETOR", date_val, p, dt_hit[1], "EXACT_LABEL", doc_t, conf,
                                source_label=src_lbl, page_width=pw, page_height=ph,
                            )
                        )
                        break

        # Preserve Date of Issue separately as internal metadata as well
        if not issue_date_meta:
            iss_hit = match_label_or_next_line(text, issue_labels)
            if iss_hit:
                issue_date_meta = normalize_date_dd_mm_yyyy(iss_hit[0])

        subj = match_label_or_next_line(text, ("Name", "Consumer Name", "Applicant Name", "For"))
        subj_name = None
        if subj:
            # Strip trailing inline DOB/Age or Gender tokens even without space before DOB/Age (e.g. "...KABABHAIDOB/Age:31-08-1961")
            subj_name = re.split(
                r"(?i)(?:\s+|(?<=[A-Za-z]))(?:dob/?age|dob|dowage|gender|application\s+id|father|husband|spouse)\b\s*[:\-]?",
                subj[0],
            )[0].strip(" :-\t")
            if subj_name:
                out.candidates.append(
                    make_candidate("PROP_NAME", "PROPRIETOR", subj_name, p, subj[1], "EXACT_LABEL", doc_t, conf, source_label="Consumer Name", page_width=pw, page_height=ph)
                )

        # Extract Inquiry Input DOB/Age explicitly; never fall back to Last Reported / Issue Date rows
        dob_val = None
        dob_ev = ""
        m_dob_inline = re.search(
            r"(?i)(?:dob/age|(?:^|[\s:|])(?:dob|date\s+of\s+birth|birth\s+date))\s*[:\-]?\s*(\d{1,2}[-/.]\d{1,2}[-/.]\d{4})",
            text,
        )
        if m_dob_inline:
            dob_val = m_dob_inline.group(1)
            dob_ev = f"Inquiry DOB/Age: {dob_val}"
        else:
            dob_hit = match_label_or_next_line(text, ("DOB/Age", "DOB", "Date of Birth", "Birth Date"))
            if dob_hit and not any(
                bad in dob_hit[1].lower()
                for bad in ("last reported", "date of issue", "issue date", "report date", "opened", "sanctioned", "closed")
            ):
                md = DATE_RE.search(dob_hit[0])
                if md:
                    dob_val = md.group(1)
                    dob_ev = dob_hit[1]
            elif subj:
                md = DATE_RE.search(subj[0])
                if md:
                    dob_val = md.group(1)
                    dob_ev = subj[1]

        if dob_val:
            out.candidates.append(
                make_candidate("PROP_DOB", "PROPRIETOR", dob_val, p, dob_ev, "EXACT_LABEL", doc_t, conf, source_label="DOB", page_width=pw, page_height=ph)
            )

        pan_hit = match_label_or_next_line(text, ("PAN", "PAN Number", "ID Type PAN", "ID(s)"))
        pan_val = None
        if pan_hit:
            mp = PAN_RE.search(pan_hit[0].upper())
            if mp:
                pan_val = mp.group(1)
                out.candidates.append(
                    make_candidate(
                        "PROP_PAN", "PROPRIETOR", pan_val, p, f"PAN: {pan_val[:2]}******{pan_val[-2:]}", "EXACT_LABEL", doc_t, conf,
                        source_label="PAN", page_width=pw, page_height=ph,
                    )
                )
        else:
            mp = PAN_RE.search(text.upper())
            if mp:
                pan_val = mp.group(1)

        ref = match_label_or_next_line(text, ("Ref No", "Reference No", "Report ID", "CHM Ref #", "Reference Number", "Report Reference Number"))
        clean_ref = None
        if ref and ref[0]:
            clean_ref = re.split(
                r"(?i)(?:\s+|(?<=[A-Z0-9]))(?:prepared\s+for|bank\s+name|bank|application\s+id|app\s+id|date\s*of\s*request|request\s+date|report\s+date|date\s*of\s*issue|issue\s+date|order\s+date|date|time|borrower|applicant|member|consumer|name)\b",
                re.sub(r"^[\s:\-#]+|[\s:]+$", "", ref[0]).strip(),
            )[0].strip(" :-\t,;|")
            if len(clean_ref) < 3 or not re.search(r"\d", clean_ref):
                clean_ref = None
        if not clean_ref:
            m_chm = re.search(r"\b(BANK\d{6}CR\d{8,14})\b", text.upper())
            if m_chm:
                clean_ref = m_chm.group(1)
        outstanding = match_label_or_next_line(text, ("Total Current Balance", "Total Outstanding", "Current Balance"))
        out_amt_val = None
        if outstanding and outstanding[0] and re.search(r"\d", outstanding[0]) and "history" not in outstanding[1].lower():
            out_amt_val = outstanding[0]
        overdue = match_label_or_next_line(text, ("Total Amount Overdue", "Overdue Amount", "Overdue Amt", "Current Overdue"))
        ov_amt_val = overdue[0] if (overdue and overdue[0] and re.search(r"\d", overdue[0])) else None
        adverse = match_label_or_next_line(text, ("Account Status",))

        tot_accts = _extract_int(text, ("Total Accounts",))
        act_accts = _extract_int(text, ("Active Accounts",))
        cls_accts = _extract_int(text, ("Closed Accounts",))

        # Parse CRIF PROV2 horizontal Account Summary row (pypdf may or may not put a newline after "TotalAmountOverdue"):
        # e.g. "TotalAmountOverdue22 4 0 5 17 0 79,74,47319,78,822..." or "Total AmountOverdue\n5 2 0 2 3 0 25,90,3820 ..."
        m_acct_row = re.search(
            r"(?is)total\s*amount\s*overdue\s*(\d{1,3})\s+(\d{1,3})\s+(\d{1,3})\s+\d{1,3}\s+\d{1,3}\s+\d{1,3}\s+([0-9][0-9,]*(?:\.\d{1,2})?)",
            text,
        )
        if m_acct_row:
            if tot_accts is None:
                tot_accts = int(m_acct_row.group(1))
            if act_accts is None:
                act_accts = int(m_acct_row.group(2))
            if ov_amt_val is None and int(m_acct_row.group(3)) == 0:
                ov_amt_val = "0"
            if out_amt_val is None:
                # Strip glued trailing columns if pypdf concatenated next column onto Indian-comma amount (e.g. "79,74,47319,78,822" -> "79,74,473")
                raw_bal = m_acct_row.group(4)
                m_ind = re.match(r"^(\d{1,2}(?:,\d{2})*,\d{3})", raw_bal)
                out_amt_val = m_ind.group(1) if m_ind else raw_bal

        # Parse scanned CRIF Consumer Base+ Account Summary row (e.g. "Number of Accounts ... \n 1 1 71,401 78,000")
        if tot_accts is None and "account summary" in text.lower():
            m_scan_sum = re.search(
                r"(?is)account\s+summary[\s\S]{0,220}?\n\s*(\d{1,3})\s+(\d{1,3})\s+([A-Za-z0-9,]{2,14})\s+([0-9][0-9,]{2,14})\b",
                text,
            )
            if m_scan_sum:
                tot_accts = int(m_scan_sum.group(1))
                act_accts = int(m_scan_sum.group(2))
                raw_b = m_scan_sum.group(3)
                if out_amt_val is None and re.fullmatch(r"[0-9][0-9,]*(?:\.\d{1,2})?", raw_b):
                    out_amt_val = raw_b

        if ov_amt_val is None:
            m_ov_inline = re.search(r"(?i)\boverdue\s+amt\s*[:\-]\s*([0-9][0-9,]*(?:\.\d{1,2})?)\b", text)
            if m_ov_inline:
                ov_amt_val = m_ov_inline.group(1)

        # Also extract Current Address, Phone, Email for personal/guarantor enrichment
        cur_addr = match_label_or_next_line(text, ("Current Address",))
        if cur_addr and len(cur_addr[0].strip()) >= 12 and re.search(r"\b[1-9]\d{5}\b", cur_addr[0]):
            out.candidates.append(
                make_candidate("PROP_ADDRESS", "PROPRIETOR", cur_addr[0].strip(), p, cur_addr[1], "EXACT_LABEL", doc_t, conf, source_label="Current Address", page_width=pw, page_height=ph)
            )

        raw_ev = []
        if issue_date_meta:
            raw_ev.append(f"Date of Issue (meta): {issue_date_meta}")

        facts = CreditReportFacts(
            bureau="CRIF",
            reportScope="PERSONAL",
            subjectName=subj_name,
            subjectPan=pan_val,
            subjectDob=dob_val,
            reportDate=date_val,
            reportReference=clean_ref,
            scoreOrRank=score_val or unavailable_code,
            totalAccounts=tot_accts,
            activeAccounts=act_accts,
            closedAccounts=cls_accts,
            outstandingAmount=out_amt_val,
            currentOverdue=ov_amt_val,
            adverseStatuses=filter_adverse_statuses([adverse[0]] if adverse else []),
            rawEvidence=raw_ev,
            sourceDocument=ctx.filename,
            pageNumbers=[p],
        )
        enrich_credit_facts(facts, text, ctx.html_tables, p)
        out.credit_facts.append(facts)
        return out
