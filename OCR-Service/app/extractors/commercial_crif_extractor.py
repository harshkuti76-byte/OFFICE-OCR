"""Commercial CRIF report extractor with CRIF HM Score table scan & upper-right Issue Date."""

from __future__ import annotations

import re

from app.classification import document_types as dt
from app.extraction.candidate_builder import make_candidate
from app.extraction.label_matcher import match_label_or_next_line
from app.extraction.layout_matcher import find_value_by_position
from app.extraction.regex_patterns import DATE_RE, GSTIN_RE, PAN_RE, SCORE_RE
from app.extractors.base_extractor import BaseExtractor, ExtractionContext, ExtractionOutput
from app.extractors.credit_facts_helper import enrich_credit_facts, filter_adverse_statuses
from app.schemas.background_facts import BackgroundFacts
from app.schemas.credit_report_facts import CreditReportFacts

_SPECIAL_SCORE_RE = re.compile(r"\b(CMR[-\s]?(?:10|[1-9])|NH|N/?A|NO[-\s]?HIT)\b", re.IGNORECASE)
_EXCLUDED_DATE_CONTEXT = ("history", "opening", "last payment", "sanction", "overdue", "account", "incorporation")


def _extract_int(text: str, labels: tuple[str, ...]) -> int | None:
    hit = match_label_or_next_line(text, labels)
    if hit:
        m = re.search(r"\b(\d+)\b", hit[0])
        if m:
            return int(m.group(1))
    return None


class CommercialCrifExtractor(BaseExtractor):
    document_type = dt.COMMERCIAL_CRIF

    def extract(self, ctx: ExtractionContext) -> ExtractionOutput:
        out = ExtractionOutput()
        text = ctx.text
        p = ctx.page_number
        conf = ctx.ocr_confidence
        doc_t = dt.COMMERCIAL_CRIF
        pw, ph = ctx.page_dims if ctx.page_dims else (None, None)

        score_labels = ("CRIF HM Score", "CRIF High Mark Score", "Commercial Credit Score", "CRIF Commercial Score", "CRIF Score", "PERFORM COMMERCIAL 2.0", "PERFORM COMMERCIAL")
        score_val = None
        score_ev = ""
        score_method = "EXACT_LABEL"
        score_bbox = None

        if ctx.tokens:
            pos_sc = find_value_by_position(ctx.tokens, ("CRIF HM Score", "CRIF High Mark Score", "Commercial Credit Score", "PERFORM COMMERCIAL"), ctx.page_dims)
            if pos_sc and "reason" not in pos_sc[3].lower() and "range" not in pos_sc[0].lower():
                ms = SCORE_RE.search(pos_sc[0])
                if ms:
                    score_val = ms.group(1)
                    score_ev, score_bbox, score_method = pos_sc[3], pos_sc[1], "POSITION_BASED"

        if not score_val:
            lines = text.splitlines()
            for idx, ln in enumerate(lines):
                low = ln.lower()
                if any(k in low for k in ("crif hm score", "crif high mark score", "score name", "perform commercial", "commercial credit score")):
                    # Scan next up to 6 lines for explicit 3-digit score 300..900 (allowing leading score before inline range legend)
                    for off in range(0, 7):
                        if idx + off >= len(lines):
                            break
                        cand_l = lines[idx + off].strip()
                        clow = cand_l.lower()
                        if any(ex in clow for ex in ("reason", "account #", "amt", "outstanding")):
                            continue
                        # Handle "PERFORM COMMERCIAL 2.0  772 Score Range : 300-900  A" cleanly
                        cleaned_l = re.sub(r"(?i)\bscore\s*range\s*[:\-]?\s*300\s*[-–:to]+\s*\d{3}\b", " ", cand_l)
                        cleaned_l = re.sub(r"\b\d+\.\d+\b", " ", cleaned_l)
                        m_perf = re.search(r"(?i)perform\s+commercial\s+([3-8]\d{2}|900)\b", cleaned_l)
                        if m_perf and m_perf.group(1) not in ("300", "900"):
                            score_val = m_perf.group(1)
                            score_ev = f"CRIF PERFORM COMMERCIAL score: {cand_l[:100]}"
                            score_method = "TABLE_CELL"
                            break
                        # Leading standalone 3-digit score (e.g. "716 scororange:300:500 very Low")
                        m_lead = re.match(r"^\s*([3-8]\d{2}|900)\b(?![-/]\d{3})", cleaned_l)
                        if m_lead and m_lead.group(1) not in ("300", "900"):
                            score_val = m_lead.group(1)
                            score_ev = f"CRIF High Mark Score section: {cand_l[:100]}"
                            score_method = "TABLE_CELL"
                            break
                        if any(ex in clow for ex in ("range", "300-900", "300 - 900", "300:900", "300:500")):
                            continue
                        # Exact standalone score token or score on same line
                        ms = re.search(r"(?<![-/])\b([3-8]\d{2}|900)\b(?![-/])", cleaned_l)
                        if ms:
                            score_val = ms.group(1)
                            score_ev = f"CRIF HM Score section: {cand_l}"
                            score_method = "TABLE_CELL"
                            break
                        msp = _SPECIAL_SCORE_RE.search(cand_l)
                        if msp and not score_val:
                            score_val = msp.group(1).upper()
                            score_ev = f"CRIF HM Score code: {cand_l}"
                            score_method = "TABLE_CELL"
                    if score_val:
                        break

        if not score_val:
            sc_hit = match_label_or_next_line(text, score_labels)
            if sc_hit and "reason" not in sc_hit[1].lower() and "account" not in sc_hit[1].lower() and "range" not in sc_hit[0].lower():
                ms = SCORE_RE.search(sc_hit[0])
                msp = _SPECIAL_SCORE_RE.search(sc_hit[0]) if not ms else None
                if ms:
                    score_val = ms.group(1)
                    score_ev = sc_hit[1]
                elif msp:
                    score_val = msp.group(1).upper()
                    score_ev = sc_hit[1]

        if score_val:
            out.candidates.append(
                make_candidate(
                    "COMM_CRIF_SCORE", "FIRM", score_val, p, score_ev, score_method, doc_t, conf,
                    bounding_box=score_bbox, source_label="CRIF HM Score", source_table="CRIF HM Score(s)",
                    page_width=pw, page_height=ph,
                )
            )

        # FRADD', FNAME', FMOBNO', FPAN', FEMAILID' from Commercial CRIF Borrower Details section
        _clines = [ln.strip() for ln in text.splitlines() if ln.strip()]
        for _i, _ln in enumerate(_clines):
            _m_reg = re.search(r"(?i)\bregistered(?:\s+office\s+address)?\s*[:\-]\s*(.+)$", _ln)
            if _m_reg:
                _addr = _m_reg.group(1).strip()
                if _i + 1 < len(_clines) and not re.search(r"(?i)^(?:other\s+address|date\s+of|crif|phone|email|pan|gstin)\b", _clines[_i + 1]):
                    _addr = (_addr + " " + _clines[_i + 1]).strip()
                # Strip glued trailing labels (e.g. "Other Address 1: GSTIN:")
                _addr = re.split(r"(?i)(?:\s+|(?<=[A-Z0-9]))(?:other\s+address|gstin|date\s+of\s+incorporation)\b", _addr)[0].strip(" :,-")
                if len(_addr) >= 12 and re.search(r"\b[1-9]\d{5}\b", _addr):
                    out.candidates.append(
                        make_candidate(
                            "FIRM_REG_ADDRESS", "FIRM", _addr, p, f"CRIF Registered Address: {_addr[:120]}",
                            "EXACT_LABEL", doc_t, conf, source_label="Registered Office Address",
                            source_table="Address & Contact Details", page_width=pw, page_height=ph,
                            template_id="COMMERCIAL_CRIF_ACE_V1",
                        )
                    )
                    break
        if "BORROWER DETAILS" in text.upper() or "INQUIRY DETAILS" in text.upper():
            _m_ph = re.search(r"(?i)\bphone\s*#?\s*[:\-]\s*([+\d\-\s]{10,16})", text)
            if _m_ph:
                _dig = re.sub(r"\D", "", _m_ph.group(1))
                while len(_dig) > 10 and _dig.startswith("91"):
                    _dig = _dig[2:]
                if len(_dig) == 10 and _dig[0] in "6789":
                    out.candidates.append(
                        make_candidate(
                            "FIRM_MOBILE", "FIRM", _dig, p, f"CRIF Phone #: {_dig}",
                            "EXACT_LABEL", doc_t, conf, source_label="Phone #",
                            source_table="Borrower Details", page_width=pw, page_height=ph,
                            template_id="COMMERCIAL_CRIF_ACE_V1",
                        )
                    )
            _m_bpan = re.search(r"(?i)\bPAN\s*[:\-]\s*([A-Z]{5}[0-9]{4}[A-Z])\b", text)
            if _m_bpan:
                out.candidates.append(
                    make_candidate(
                        "FIRM_PAN", "FIRM", _m_bpan.group(1), p,
                        f"CRIF Borrower PAN: {_m_bpan.group(1)[:2]}******{_m_bpan.group(1)[-2:]}",
                        "EXACT_LABEL", doc_t, conf, source_label="PAN",
                        source_table="Borrower Details", page_width=pw, page_height=ph,
                        template_id="COMMERCIAL_CRIF_ACE_V1",
                    )
                )
        for _i, _ln in enumerate(_clines):
            if re.search(r"(?i)\be-?mail\s*(?:id|address)?\b", _ln):
                _em = re.search(r"(?i)\b([a-z0-9._%+\-]+@[a-z0-9.\-]+\.[a-z]{2,})\b", _ln)
                if _em:
                    _ev_em = _em.group(1).lower()
                    if not any(b in _ev_em for b in ("crif", "cibil", "transunion", "bankofbaroda", "hdfcbank", "icicibank", "sbi.co.in", "noreply", "support@", "customercare@")):
                        out.candidates.append(
                            make_candidate(
                                "FIRM_EMAIL", "FIRM", _ev_em, p, f"CRIF Firm Email: {_ev_em[:2]}***",
                                "EXACT_LABEL", doc_t, conf, source_label="Email ID",
                                source_table="Address & Contact Details", page_width=pw, page_height=ph,
                            )
                        )
                        break

        # FCRIFDATE': Upper-right Issue Date ONLY (never account history dates)
        date_val = None
        date_ev = ""
        date_method = "EXACT_LABEL"
        date_bbox = None

        if ctx.tokens:
            pos_dt = find_value_by_position(ctx.tokens, ("Issue Date", "lssue Date", "Date of Issue", "Issue Dt"), ctx.page_dims, region="UPPER_RIGHT")
            if not pos_dt:
                pos_dt = find_value_by_position(ctx.tokens, ("Issue Date", "lssue Date", "Date of Issue"), ctx.page_dims, region="UPPER")
            if pos_dt:
                md = DATE_RE.search(pos_dt[0])
                if md:
                    date_val = md.group(1)
                    date_ev = pos_dt[3]
                    date_bbox = pos_dt[1]
                    date_method = "POSITION_BASED"

        if not date_val:
            # pypdf often extracts CRIF header metadata at the bottom of page 1, so scan full page text for Date of Issue
            m_iss_inline = re.search(
                r"(?i)(?:date\s+of\s+issue|issue\s+date|report\s+issue\s+date)[\s\xa0]*[:\-][\s\xa0]*(\d{1,2}[-/.]\d{1,2}[-/.]\d{4})",
                text,
            )
            if m_iss_inline:
                date_val = m_iss_inline.group(1).strip()
                date_ev = m_iss_inline.group(0).strip()
                date_method = "EXACT_LABEL"

        if not date_val:
            lines = text.splitlines()
            upper_text = "\n".join(lines[: max(25, len(lines) // 2)])
            dt_hit = match_label_or_next_line(upper_text, ("Issue Date", "lssue Date", "Date of Issue", "Report Issue Date", "Report Date"))
            if dt_hit and not any(k in dt_hit[1].lower() for k in _EXCLUDED_DATE_CONTEXT):
                md = DATE_RE.search(dt_hit[0])
                if md:
                    date_val = md.group(1)
                    date_ev = dt_hit[1]

        if not date_val and "--- CRIF_HEADER_CROP ---" in text:
            hdr_sec = text.split("--- CRIF_HEADER_CROP ---", 1)[1]
            dt_hit = match_label_or_next_line(hdr_sec, ("Issue Date", "lssue Date", "Date of Issue"))
            if dt_hit and DATE_RE.search(dt_hit[0]):
                date_val = DATE_RE.search(dt_hit[0]).group(1)
                date_ev = f"Upper-right CRIF header -> {dt_hit[1]}"
                date_method = "POSITION_BASED"
            else:
                for hln in hdr_sec.splitlines():
                    if any(ex in hln.lower() for ex in _EXCLUDED_DATE_CONTEXT):
                        continue
                    md = DATE_RE.search(hln)
                    if md:
                        date_val = md.group(1)
                        date_ev = f"Upper-right CRIF header corner: {hln.strip()}"
                        date_method = "POSITION_BASED"
                        break

        if date_val:
            out.candidates.append(
                make_candidate(
                    "COMM_CRIF_DATE", "FIRM", date_val, p, date_ev, date_method, doc_t, conf,
                    bounding_box=date_bbox, source_label="Issue Date", page_width=pw, page_height=ph,
                )
            )

        subj = match_label_or_next_line(text, ("Borrower Name", "Company Name", "Entity Name", "Firm Name", "Name"))
        subj_clean = None
        if subj and subj[0]:
            subj_clean = re.split(r"(?i)[\s'‘’\"`]+(?:short\s+name|legal\s+constitution|applied\s+amount)\b", subj[0])[0].strip(" :-\t'‘’\"")
            if subj_clean and ("BORROWER DETAILS" in text.upper() or "INQUIRY DETAILS" in text.upper()):
                out.candidates.append(
                    make_candidate(
                        "FIRM_NAME", "FIRM", subj_clean, p, f"CRIF Borrower Name: {subj_clean}",
                        "EXACT_LABEL", doc_t, conf, source_label="Borrower Name",
                        source_table="Borrower Details", page_width=pw, page_height=ph,
                        template_id="COMMERCIAL_CRIF_ACE_V1",
                    )
                )
        prop_name = match_label_or_next_line(text, ("Proprietor Name",))
        pan_m = PAN_RE.search(text.upper())
        gst_m = GSTIN_RE.search(text.upper())
        m_chm_ref = re.search(r"(?i)\bCHM\s+Ref\s*#\s*[:\-]\s*([A-Z0-9\-_/]{5,40})", text)
        if not m_chm_ref:
            m_chm_ref = re.search(r"\b(BANK\d{6}CR\d{8,14})\b", text.upper())
        ref = match_label_or_next_line(text, ("CHM Ref #", "Ref No", "Reference No", "Report ID", "Report Reference Number", "Reference Number"))
        clean_ref = m_chm_ref.group(1).strip() if m_chm_ref else (ref[0].strip() if ref else None)

        # Parse Commercial CRIF ACE Loan Terms For account blocks (exact INR Current Balance + ACTIVE/CLOSED status)
        crif_acct_recs: list[dict] = []
        if re.search(r"(?i)\b(?:loan|bean)\s*terms\s+for\s*:", text):
            loan_blocks = re.split(r"(?i)(?=\b\d*\s*(?:loan|bean)\s*terms\s+for\s*:)", text)
            blk_idx = 0
            for blk in loan_blocks:
                if not re.search(r"(?i)\b(?:loan|bean)\s*terms\s+for\s*:", blk):
                    continue
                blk_idx += 1
                m_ac = re.search(r"(?i)\bAccount\s*#?\s*[:\-]?\s*([A-Z0-9*/_-]{3,40})", blk)
                raw_key = m_ac.group(1).strip().upper() if m_ac else ""
                if not raw_key or raw_key in {"000", "0000", "000%", "XXXX", "XXX", "NA", "NONE"}:
                    ac_key = f"CRIF_P{p}_FACILITY_{blk_idx}"
                else:
                    ac_key = raw_key
                first_ln = blk.splitlines()[0] if blk.splitlines() else ""
                if re.search(r"(?i)\bACTIVE\b", first_ln):
                    ac_status = "OPEN"
                elif re.search(r"(?i)\bCLOSED\b", first_ln):
                    ac_status = "CLOSED"
                else:
                    ac_status = "CLOSED" if re.search(r"(?i)\bClosed\s+Date\s*:\s*\d", blk) else "OPEN"
                m_bal = re.search(r"(?i)\bCurrent\s+Balance\s*:\s*([0-9][0-9,]*(?:\.\d{1,2})?)", blk)
                m_ov = re.search(r"(?i)\bAmount\s+Overdue\s*:\s*([0-9oO][0-9,]*(?:\.\d{1,2})?)", blk)
                ov_clean = None
                if m_ov:
                    ov_clean = "0" if m_ov.group(1).lower() == "o" else m_ov.group(1).replace(",", "")
                crif_acct_recs.append({
                    "accountKey": ac_key,
                    "status": ac_status,
                    "outstanding": m_bal.group(1).replace(",", "") if m_bal else None,
                    "overdue": ov_clean,
                })

        outstanding = match_label_or_next_line(text, ("Total Outstanding", "Outstanding Balance"))
        overdue = match_label_or_next_line(text, ("Current Overdue", "Overdue Amount"))
        hist_overdue = match_label_or_next_line(text, ("Historical Overdue",))
        adverse = match_label_or_next_line(text, ("Account Status",))

        facts = CreditReportFacts(
            bureau="CRIF",
            reportScope="COMMERCIAL",
            subjectName=subj_clean or (subj[0] if subj else None),
            subjectPan=(pan_m.group(1)[:2] + "******" + pan_m.group(1)[-2:]) if pan_m else None,
            reportDate=date_val,
            reportReference=clean_ref,
            scoreOrRank=score_val,
            totalAccounts=_extract_int(text, ("Total Accounts", "Total Facilities")),
            activeAccounts=_extract_int(text, ("Active Accounts",)),
            closedAccounts=_extract_int(text, ("Closed Accounts",)),
            outstandingAmount=outstanding[0] if (outstanding and re.search(r"\d", outstanding[0])) else None,
            currentOverdue=overdue[0] if (overdue and re.search(r"\d", overdue[0])) else None,
            historicalOverdue=hist_overdue[0] if (hist_overdue and re.search(r"\d", hist_overdue[0])) else None,
            adverseStatuses=filter_adverse_statuses([adverse[0]] if adverse else []),
            accountRecords=crif_acct_recs,
            amountUnit="INR",
            sourceDocument=ctx.filename + (f" [GST:{gst_m.group(1)}]" if gst_m else ""),
            pageNumbers=[p],
        )
        enrich_credit_facts(facts, text, ctx.html_tables, p)
        # Keep INR unit when exact account-level Current Balance records were parsed (do not let Crores/Lakhs tip overwrite!)
        if crif_acct_recs:
            facts.amountUnit = "INR"
        out.credit_facts.append(facts)
        if subj_clean or prop_name:
            out.background_facts.append(
                BackgroundFacts(
                    sourceDocumentType=doc_t,
                    firmName=subj_clean,
                    proprietorName=prop_name[0] if prop_name else None,
                    sourceDocument=ctx.filename,
                    pageNumbers=[p],
                )
            )
        return out
