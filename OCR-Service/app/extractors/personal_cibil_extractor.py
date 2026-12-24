"""Personal CIBIL report extractor supporting PDF, HTML tables & scanned images."""

from __future__ import annotations

import re

from app.classification import document_types as dt
from app.extraction.candidate_builder import make_candidate
from app.extraction.label_matcher import match_label_or_next_line
from app.extractors.cibil_layout import EXCLUDED, report_date, score
from app.extraction.regex_patterns import DATE_RE, PAN_RE
from app.extractors.base_extractor import BaseExtractor, ExtractionContext, ExtractionOutput
from app.extractors.credit_facts_helper import enrich_credit_facts, filter_adverse_statuses
from app.schemas.credit_report_facts import CreditReportFacts


def _kv_or_label(ctx: ExtractionContext, labels: tuple[str, ...]) -> tuple[str, str] | None:
    hit = match_label_or_next_line(ctx.text, labels)
    if hit:
        return hit
    for lbl in labels:
        found = ctx.html_tables.get(lbl.lower())
        if found:
            return found
    return None


def _extract_int(ctx: ExtractionContext, labels: tuple[str, ...]) -> int | None:
    hit = _kv_or_label(ctx, labels)
    if hit:
        m = re.search(r"\b(\d+)\b", hit[0])
        if m:
            return int(m.group(1))
    return None


def _clean_consumer_name(raw: str) -> str:
    cand = re.sub(r"^[\s:\-'\u2018\u2019\"|]+|[\s|]+$", "", raw).strip()
    cand = re.split(r"(?i)\s+(?:pan|d\.?o\.?b|date\s+of\s+birth|gender|creditvision|score)\b", cand)[0].strip(" :-\t|'")
    return cand


def _extract_consumer_name(ctx: ExtractionContext) -> tuple[str, str] | None:
    hit = _kv_or_label(ctx, ("Consumer Name", "Applicant Name"))
    if hit:
        cand = _clean_consumer_name(hit[0])
        if cand and cand.upper() not in {"PAN", "DOB", "GENDER", "ADDRESS", "CONSUMER NAME"}:
            return cand, hit[1]
    if ctx.text:
        m_same = re.search(
            r"(?im)^[\W_]*consumer\s+name\s*[:\-]?\s*([A-Za-z][A-Za-z\s.]{3,65})$",
            ctx.text,
        )
        if m_same:
            val = _clean_consumer_name(m_same.group(1))
            if val and val.upper() not in {"PAN", "DOB", "GENDER", "ADDRESS"}:
                return val, m_same.group(0).strip()
        lines = ctx.text.splitlines()
        for i, ln in enumerate(lines):
            if re.search(r"(?i)^[\W_]*consumer\s+name\s*[:\-]?\s*$", ln.strip()) and i + 1 < len(lines):
                nxt = _clean_consumer_name(lines[i + 1])
                if re.fullmatch(r"[A-Za-z][A-Za-z\s.]{3,65}", nxt) and nxt.upper() not in {"PAN", "DOB", "GENDER", "ADDRESS"}:
                    return nxt, f"{ln.strip()} {nxt}"
    hit2 = _kv_or_label(ctx, ("Name",))
    if hit2:
        cand = _clean_consumer_name(hit2[0])
        if cand and "transunion" not in cand.lower() and not re.match(r"(?i)^(?:current|member|repayment|account|sanctioned|bob)\b", cand) and not re.search(r"\d", cand):
            return cand, hit2[1]
    return None


class PersonalCibilExtractor(BaseExtractor):
    document_type = dt.PERSONAL_CIBIL

    def extract(self, ctx: ExtractionContext) -> ExtractionOutput:
        out = ExtractionOutput()
        p = ctx.page_number
        conf = ctx.ocr_confidence
        doc_t = dt.PERSONAL_CIBIL
        pw, ph = ctx.page_dims if ctx.page_dims else (None, None)
        method = "TABLE_CELL" if ctx.html_tables else "EXACT_LABEL"

        if ctx.doc_type != doc_t or EXCLUDED.search(ctx.text[:1800]):
            return out
        score_val = date_val = None
        hit = score(ctx)
        if hit:
            score_val, box, evidence, confidence = hit
            special = not score_val.isdigit()
            if special:
                out.warnings.append(f"Special personal CIBIL score status preserved for review: {score_val}")
            out.candidates.append(make_candidate(
                "PERS_CIBIL_SCORE", "PROPRIETOR", score_val, p, evidence,
                "POSITION_BASED" if box else method, doc_t, confidence if confidence is not None else conf,
                bounding_box=box, validation_status="REVIEW_REQUIRED" if special else None,
                source_label="CIBIL Score", page_width=pw, page_height=ph))
        header = report_date(ctx)
        if header:
            date_val, box, evidence = header
            out.candidates.append(make_candidate(
                "PERS_CIBIL_DATE", "PROPRIETOR", date_val.replace("-", "/"), p, evidence,
                "POSITION_BASED" if box else method, doc_t, conf, raw_value=date_val,
                bounding_box=box, source_label="Report Date & Time", page_width=pw, page_height=ph))

        subj = _extract_consumer_name(ctx)
        if subj:
            out.candidates.append(
                make_candidate("PROP_NAME", "PROPRIETOR", subj[0], p, subj[1], method, doc_t, conf, source_label="Consumer Name", page_width=pw, page_height=ph)
            )

        pan_hit = _kv_or_label(ctx, ("PAN", "Income Tax ID", "PAN Number"))
        pan_val = None
        if pan_hit:
            mp = PAN_RE.search(pan_hit[0].upper())
            if mp:
                pan_val = mp.group(1)
                out.candidates.append(
                    make_candidate(
                        "PROP_PAN", "PROPRIETOR", pan_val, p, f"PAN: {pan_val[:2]}******{pan_val[-2:]}", method, doc_t, conf,
                        source_label="PAN", page_width=pw, page_height=ph,
                    )
                )
        if not pan_val and ctx.text:
            mp = PAN_RE.search(ctx.text.upper())
            if mp:
                pan_val = mp.group(1)
                out.candidates.append(
                    make_candidate(
                        "PROP_PAN", "PROPRIETOR", pan_val, p, f"PAN: {pan_val[:2]}******{pan_val[-2:]}", "REGEX_VALIDATED", doc_t, conf,
                        source_label="PAN", page_width=pw, page_height=ph,
                    )
                )

        dob_hit = _kv_or_label(ctx, ("Date of Birth", "DOB", "Birth Date"))
        dob_val = DATE_RE.search(dob_hit[0]).group(1) if dob_hit and DATE_RE.search(dob_hit[0]) else None
        if not dob_val and ctx.text:
            m_dob = re.search(r"(?im)^[\W_]*(?:date\s+of\s+birth|dob)\s*[:\-]?\s*(\d{1,2}[-/.]\d{1,2}[-/.]\d{4})", ctx.text)
            if m_dob:
                dob_val = m_dob.group(1)

        ref = _kv_or_label(ctx, ("Order No", "Order Number", "Report Order No", "Control Number", "ECN", "Report Reference", "Reference Number"))
        ref_val = ref[0] if ref else None
        if not ref_val and ctx.text:
            m_ctrl = re.search(r"(?i)\bcontrol\s*num[a-z]{1,4}\s*[:\-]\s*(\d{7,15})\b", ctx.text)
            if m_ctrl:
                ref_val = m_ctrl.group(1)
        sanctioned = _kv_or_label(ctx, ("Sanctioned Amount", "High Credit / Sanctioned Amt"))
        outstanding = _kv_or_label(ctx, ("Total Balance", "Current Balance", "Total Outstanding"))
        out_val = outstanding[0] if (outstanding and re.search(r"\d", outstanding[0])) else None
        if not out_val and ctx.text:
            m_cur = re.search(r"(?i)\bcurrent\s*[=:;°₹Rs.\s]{1,5}([0-9][0-9,]{2,12})\b", ctx.text)
            if m_cur:
                out_val = m_cur.group(1)
        overdue = _kv_or_label(ctx, ("Amount Overdue", "Current Overdue", "Overdue"))
        ov_val = overdue[0] if (overdue and re.search(r"\d", overdue[0])) else None
        if ov_val:
            m_ov_num = re.search(r"([0-9][0-9,]*(?:\.\d{1,2})?)", ov_val)
            ov_val = m_ov_num.group(1) if m_ov_num else ov_val
        adverse = _kv_or_label(ctx, ("Account Status", "Suit Filed / Wilful Default", "Written-off Status"))

        tot_accts = _extract_int(ctx, ("Total Accounts", "Accounts Total"))
        act_accts = _extract_int(ctx, ("Active Accounts",))
        cls_accts = _extract_int(ctx, ("Closed Accounts",))
        cibil_acct_recs: list[dict] = []
        if ctx.text and re.search(r"(?i)\bconsumer\s+account\s+details\b", ctx.text):
            m_ac_num = re.search(r"(?is)\baccount\s*\n?\s*number\s*[:\-]?\s*([A-Z0-9]{6,25})", ctx.text)
            if not m_ac_num:
                m_ac_num = re.search(r"(?i)\baccount\s*[:\-]+\s*(\d{8,20})\b", ctx.text)
            if m_ac_num:
                is_closed = bool(re.search(r"(?i)date\s+closed\s*:\s*\d", ctx.text))
                cibil_acct_recs.append({
                    "accountKey": m_ac_num.group(1).strip().upper(),
                    "status": "CLOSED" if is_closed else "OPEN",
                    "outstanding": out_val.replace(",", "") if out_val else None,
                    "overdue": ov_val.replace(",", "") if ov_val else "0",
                })

        facts = CreditReportFacts(
            bureau="CIBIL",
            reportScope="PERSONAL",
            subjectName=subj[0] if subj else None,
            subjectPan=pan_val,
            subjectDob=dob_val,
            reportDate=date_val,
            reportReference=ref_val,
            scoreOrRank=score_val,
            totalAccounts=tot_accts,
            activeAccounts=act_accts,
            closedAccounts=cls_accts,
            sanctionedAmount=sanctioned[0] if sanctioned else None,
            outstandingAmount=out_val,
            currentOverdue=ov_val,
            enquiriesCount=_extract_int(ctx, ("Total Enquiries", "Enquiries")),
            adverseStatuses=filter_adverse_statuses([adverse[0]] if adverse else []),
            accountRecords=cibil_acct_recs,
            sourceDocument=ctx.filename,
            pageNumbers=[p],
        )
        enrich_credit_facts(facts, ctx.text, ctx.html_tables, p)
        out.credit_facts.append(facts)
        return out
