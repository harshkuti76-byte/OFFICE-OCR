"""Commercial CIBIL report extractor using upper-section Report Order Date (including 2-column & dd-MMM-yyyy)."""

from __future__ import annotations

import re

from app.classification import document_types as dt
from app.extraction.candidate_builder import make_candidate
from app.extraction.label_matcher import match_label_or_next_line
from app.extraction.layout_matcher import find_value_by_position
from app.extraction.regex_patterns import CMR_RE, DATE_RE, GSTIN_RE, PAN_RE
from app.extractors.base_extractor import BaseExtractor, ExtractionContext, ExtractionOutput
from app.extractors.credit_facts_helper import enrich_credit_facts, filter_adverse_statuses
from app.schemas.credit_report_facts import CreditReportFacts

_EXCLUDED_DATE_CONTEXT = ("opening", "last payment", "reported", "sanction", "maturity", "closed")
_ORDER_DATE_LBL_RE = re.compile(r"(?i)\breport\s*order(?:ed)?\s*(?:date|dt)\b")


def _extract_int(text: str, labels: tuple[str, ...]) -> int | None:
    hit = match_label_or_next_line(text, labels)
    if hit:
        m = re.search(r"\b(\d+)\b", hit[0])
        if m:
            return int(m.group(1))
    return None


class CommercialCibilExtractor(BaseExtractor):
    document_type = dt.COMMERCIAL_CIBIL

    def extract(self, ctx: ExtractionContext) -> ExtractionOutput:
        out = ExtractionOutput()
        text = ctx.text
        p = ctx.page_number
        conf = ctx.ocr_confidence
        doc_t = dt.COMMERCIAL_CIBIL
        pw, ph = ctx.page_dims if ctx.page_dims else (None, None)

        mc = CMR_RE.search(text)
        rank_val = None
        if mc:
            rank_val = re.sub(r"\s+", "", mc.group(1).upper())
            if not rank_val.startswith("CMR-"):
                rank_val = rank_val.replace("CMR", "CMR-")
            out.candidates.append(
                make_candidate(
                    "COMM_CIBIL_RANK", "FIRM", rank_val, p, mc.group(0), "REGEX_VALIDATED", doc_t, conf,
                    source_label="CIBIL Rank", page_width=pw, page_height=ph,
                )
            )

        # FCDATE': Upper section Report Order Date ONLY (supports multi-column header where value appears 1-3 lines below)
        date_val = None
        date_method = "EXACT_LABEL"
        date_bbox = None
        date_ev = ""

        if ctx.tokens:
            pos_dt = find_value_by_position(ctx.tokens, ("Report Order Date", "Report Order Dt", "Report Ordered Date"), ctx.page_dims, region="UPPER")
            if pos_dt:
                md = DATE_RE.search(pos_dt[0])
                if md:
                    date_val = md.group(1)
                    date_bbox = pos_dt[1]
                    date_ev = pos_dt[3]
                    date_method = "POSITION_BASED"

        if not date_val:
            # Inline header e.g. "REPORT ORDER NO : W-666556219 REPORT ORDER DATE : — 23-MAR-2026"
            m_ord_inline = re.search(
                r"(?i)\breport\s*order(?:ed)?\s*(?:date|dt)\s*[:\-–—|\s]+\s*(\d{1,2}[-/.]\d{1,2}[-/.]\d{4}|\d{1,2}[-/\s]+(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*[-/\s]+\d{4})",
                text,
            )
            if m_ord_inline:
                date_val = m_ord_inline.group(1).strip()
                date_ev = m_ord_inline.group(0).strip()
                date_method = "EXACT_LABEL"

        if not date_val:
            lines = text.splitlines()
            upper_lines = lines[: max(30, len(lines) // 2)]
            upper_text = "\n".join(upper_lines)
            dt_hit = match_label_or_next_line(upper_text, ("Report Order Date", "Report Order Dt", "Report Ordered Date"))
            if dt_hit:
                md = DATE_RE.search(dt_hit[0])
                if md:
                    date_val = md.group(1)
                    date_ev = dt_hit[1]
            if not date_val:
                # Check up to 3 lines below REPORT ORDER DATE header (e.g. 2-col table header)
                for idx, ln in enumerate(upper_lines):
                    if _ORDER_DATE_LBL_RE.search(ln):
                        for offset in range(1, 4):
                            if idx + offset < len(upper_lines):
                                cand_ln = upper_lines[idx + offset].strip()
                                if any(ex in cand_ln.lower() for ex in _EXCLUDED_DATE_CONTEXT):
                                    continue
                                md = DATE_RE.search(cand_ln)
                                if md:
                                    date_val = md.group(1)
                                    date_ev = f"{ln.strip()} -> {cand_ln}"
                                    date_method = "POSITION_BASED"
                                    break
                        if date_val:
                            break
            if not date_val:
                dt_hit = match_label_or_next_line(upper_text, ("Order Date", "Report Date", "Date of Report"))
                if dt_hit and not any(k in dt_hit[1].lower() for k in _EXCLUDED_DATE_CONTEXT):
                    md = DATE_RE.search(dt_hit[0])
                    if md:
                        date_val = md.group(1)
                        date_ev = dt_hit[1]

        # Only emit COMM_CIBIL_DATE from page 1 (or when page 1 had no date); later pages are rendered at lower DPI and prone to date OCR typos
        if date_val and p == 1:
            out.candidates.append(
                make_candidate(
                    "COMM_CIBIL_DATE", "FIRM", date_val, p, date_ev, date_method, doc_t, conf,
                    bounding_box=date_bbox, source_label="Report Order Date", page_width=pw, page_height=ph,
                )
            )

        subj = match_label_or_next_line(text, ("Borrower Name", "Company Name", "Entity Name", "Firm Name", "Name of Borrower", "NAME"))
        subj_clean = None
        if subj and subj[0] and not re.search(r"(?i)^(?:business\s+category|member|credit\s+lender|relationship)\b", subj[0].strip()):
            subj_clean = subj[0].strip()
            if "BORROWER PROFILE" in text.upper() or "BORROWER DETAILS" in text.upper():
                out.candidates.append(
                    make_candidate(
                        "FIRM_NAME", "FIRM", subj_clean, p, f"Borrower Details Name: {subj_clean}",
                        "EXACT_LABEL", doc_t, conf, source_label="Borrower Name",
                        source_table="Borrower Details", page_width=pw, page_height=ph,
                        template_id="COMMERCIAL_CIBIL_V1",
                    )
                )

        pan_m = None
        if "IDENTIFICATION DETAILS" in text.upper() or "BORROWER PROFILE" in text.upper():
            m_id_pan = re.search(r"(?is)\bIDENTIFICATION\s+DETAILS\b.*?\bPAN\s*[:\n]+\s*([A-Z]{5}[0-9]{4}[A-Z])\b", text)
            if m_id_pan:
                pan_m = m_id_pan
                out.candidates.append(
                    make_candidate(
                        "FIRM_PAN", "FIRM", m_id_pan.group(1), p,
                        f"Identification Details PAN: {m_id_pan.group(1)[:2]}******{m_id_pan.group(1)[-2:]}",
                        "EXACT_LABEL", doc_t, conf, source_label="PAN",
                        source_table="Identification Details", page_width=pw, page_height=ph,
                        template_id="COMMERCIAL_CIBIL_V1",
                    )
                )
        if not pan_m:
            pan_m = PAN_RE.search(text.upper())
        gst_m = GSTIN_RE.search(text.upper())

        # FMOBNO': Extract borrower mobile from Borrower Profile -> Address & Contact Details
        if "BORROWER PROFILE" in text.upper() or "ADDRESS & CONTACT DETAILS" in text.upper():
            m_mob = re.search(r"(?is)\bMOBILE\s+NO\.?\s*[:\n]+\s*([+\d\-\s]{10,18})", text)
            if m_mob:
                digits = re.sub(r"\D", "", m_mob.group(1))
                # Handle "+91-919825674508" (double 91 prefix) or "+91-9825674508"
                while len(digits) > 10 and digits.startswith("91"):
                    digits = digits[2:]
                if len(digits) == 10 and digits[0] in "6789":
                    out.candidates.append(
                        make_candidate(
                            "FIRM_MOBILE", "FIRM", digits, p, f"Mobile No: {digits}",
                            "EXACT_LABEL", doc_t, conf, source_label="Mobile No",
                            source_table="Address & Contact Details", page_width=pw, page_height=ph,
                            template_id="COMMERCIAL_CIBIL_V1",
                        )
                    )

        # FEMAILID': Extract firm email from Address & Contact Details (same line or next line; reject bureau/bank/noise)
        _email_lines = [ln.strip() for ln in text.splitlines() if ln.strip()]
        for _idx, _ln in enumerate(_email_lines):
            if re.search(r"(?i)\be-?mail(?:id|\s*(?:id|address))?\b", _ln):
                _search_block = _ln + ("\n" + _email_lines[_idx + 1] if _idx + 1 < len(_email_lines) else "")
                _em = re.search(r"(?i)\b([a-z0-9._%+\-]+@[a-z0-9.\-]+\.[a-z]{2,})\b", _search_block)
                if _em:
                    _ev_email = _em.group(1).lower()
                    if not any(b in _ev_email for b in ("cibil.com", "transunion", "crif", "bankofbaroda", "hdfcbank", "icicibank", "sbi.co.in", "noreply", "support@", "customercare@")):
                        out.candidates.append(
                            make_candidate(
                                "FIRM_EMAIL", "FIRM", _ev_email, p, f"Address & Contact Details Email: {_ev_email[:2]}***",
                                "EXACT_LABEL", doc_t, conf, source_label="Email ID", source_table="Address & Contact Details",
                                page_width=pw, page_height=ph,
                            )
                        )
                        break

        # FRADD': Extract Registered Office Address from Address & Contact Details (same line or next line)
        for _idx, _ln in enumerate(_email_lines):
            if re.search(r"(?i)\bregistered\s+office\s+address\b", _ln):
                _cand_addr = ""
                if _idx + 1 < len(_email_lines):
                    _nxt = _email_lines[_idx + 1]
                    if not re.search(r"(?i)^(?:email|telephone|phone|mobile|identification|pan|gstin|cin|borrower)\b", _nxt):
                        _cand_addr = _nxt
                if _cand_addr and len(_cand_addr) >= 12 and re.search(r"\b[1-9]\d{5}\b", _cand_addr):
                    out.candidates.append(
                        make_candidate(
                            "FIRM_REG_ADDRESS", "FIRM", _cand_addr, p, f"Registered Office Address: {_cand_addr[:120]}",
                            "EXACT_LABEL", doc_t, conf, source_label="Registered Office Address",
                            source_table="Address & Contact Details", page_width=pw, page_height=ph,
                        )
                    )
                    break

        ref = match_label_or_next_line(text, ("Report Order No", "Report Order Number", "Report No", "Report Number", "Report Control Number", "Control Number", "Reference Number", "Report Reference"))
        clean_ref = None
        if ref and ref[0]:
            clean_ref = re.split(
                r"(?i)(?:\s+|(?<=[A-Z0-9]))(?:[|1]\s+report|report\s*order\s*date|order\s+date|report\s*ordered|date|member|application)\b",
                re.sub(r"^[\s:\-#]+|[\s:]+$", "", ref[0]).strip(),
            )[0].strip(" :-\t,;|")
            clean_ref = re.sub(r"\s+[1|]\s*$", "", clean_ref).strip()
            if len(clean_ref) < 3 or not re.search(r"\d", clean_ref):
                clean_ref = None

        # Section 11: Detailed Credit Facility Details - As Borrower (exact balances, status, deduplicated by ACCOUNT NO)
        cibil_acct_recs: list[dict] = []
        if "CREDIT FACILITY DETAILS - AS BORROWER" in text.upper() or re.search(r"(?i)\bCredit\s+Facility\s+\d+\b", text):
            m_ac = re.search(r"(?i)\bACCOUNT\s+NO\s*[:\-]\s*([A-Z0-9*/_-]{4,40})", text)
            if m_ac and m_ac.group(1).strip().upper() not in {"NOT", "DISCLOSED", "NONE", "NA", "NULL", "000", "0000"}:
                ac_key = m_ac.group(1).strip().upper()
                # Status block (e.g. "Not a Suit Filed Case Open Not Wilful Defaulter")
                ac_status = None
                if re.search(r"(?is)\bSTATUS\b.{0,120}\bOpen\b", text):
                    ac_status = "OPEN"
                elif re.search(r"(?is)\bSTATUS\b.{0,120}\bClosed\b", text):
                    ac_status = "CLOSED"
                # 2-column amounts: "OUTSTANDING BALANCE SUIT FILED\n₹ 14,13,839 -"
                ac_out = None
                m_out2 = re.search(r"(?is)\bOUTSTANDING\s+BALANCE\b[^\n]*\n\s*(?:₹|Rs\.?|INR)?\s*([0-9][0-9,]*(?:\.\d{1,2})?)", text)
                if m_out2:
                    ac_out = m_out2.group(1).replace(",", "")
                # 2-column overdue: "OVERDUE WRITTEN OFF:\n₹ 0 ₹ 0"
                ac_ov = None
                m_ov2 = re.search(r"(?is)\bOVERDUE\b[^\n]*\n\s*(?:₹|Rs\.?|INR)?\s*([0-9][0-9,]*(?:\.\d{1,2})?)", text)
                if m_ov2:
                    ac_ov = m_ov2.group(1).replace(",", "")
                cibil_acct_recs.append({
                    "accountKey": ac_key,
                    "status": ac_status,
                    "outstanding": ac_out,
                    "overdue": ac_ov,
                })

        # Section 8: Outstanding Balances Summary by Credit Facility Type (handles scanned Commercial CIBIL p.5)
        sec8_total_accts = None
        sec8_active_accts = None
        sec8_outstanding = None
        sec8_overdue = None
        if "OUTSTANDING BALANCES SUMMARY" in text.upper():
            # Match OUTSIDE section rows: "WoRKING —=14,99,311" (CAPITAL may wrap to next line) and "TeRMLoAN —%217.49.501 ... 317.49,501"
            outside_part = re.split(r"(?i)\bou[t1]side\b", text, maxsplit=1)[-1]
            wc_m = re.search(r"(?i)working[^\n]{0,40}?([0-9]{1,2}[,.][0-9]{2}[,.][0-9]{3})\b", outside_part)
            tl_m = re.search(r"(?i)term\s*loan[^\n]{0,60}?([0-9]{1,2}[,.][0-9]{2}[,.][0-9]{3})\b", outside_part)
            if wc_m or tl_m:
                s_sum = 0
                cnt = 0
                for fm in (wc_m, tl_m):
                    if fm:
                        digits_only = re.sub(r"\D", "", fm.group(1))
                        if len(digits_only) >= 5:
                            s_sum += int(digits_only)
                            cnt += 1
                if s_sum > 0:
                    sec8_outstanding = str(s_sum)
                    sec8_total_accts = cnt
                    sec8_active_accts = cnt
            if re.search(r"(?i)no\s+delinquent\s+information\s+reported", text):
                sec8_overdue = "0"

        sanctioned = match_label_or_next_line(text, ("Total Sanctioned", "Sanctioned Amount", "Total Credit Limit"))
        outstanding = match_label_or_next_line(text, ("Total Outstanding", "Current Balance", "Outstanding Amount"))
        overdue = match_label_or_next_line(text, ("Current Overdue", "Overdue Amount"))
        hist_overdue = match_label_or_next_line(text, ("Historical Overdue", "Max Overdue"))
        adverse = match_label_or_next_line(text, ("Account Status", "Adverse Status", "Asset Classification"))

        subj_pan_masked = (pan_m.group(1)[:2] + "******" + pan_m.group(1)[-2:]) if pan_m else None
        facts = CreditReportFacts(
            bureau="CIBIL",
            reportScope="COMMERCIAL",
            subjectName=subj_clean or (subj[0] if subj else None),
            subjectPan=subj_pan_masked,
            reportDate=date_val,
            reportReference=clean_ref,
            scoreOrRank=rank_val,
            totalAccounts=sec8_total_accts or _extract_int(text, ("Total Credit Facilities", "Total Accounts")),
            activeAccounts=sec8_active_accts or _extract_int(text, ("Active Accounts", "Open Credit Facilities")),
            closedAccounts=_extract_int(text, ("Closed Accounts", "Closed Credit Facilities")),
            sanctionedAmount=sanctioned[0] if sanctioned else None,
            outstandingAmount=sec8_outstanding or (outstanding[0] if (outstanding and re.search(r"\d", outstanding[0])) else None),
            currentOverdue=sec8_overdue or (overdue[0] if (overdue and re.search(r"\d", overdue[0])) else None),
            historicalOverdue=hist_overdue[0] if (hist_overdue and re.search(r"\d", hist_overdue[0])) else None,
            adverseStatuses=filter_adverse_statuses([adverse[0]] if adverse else []),
            accountRecords=cibil_acct_recs,
            sourceDocument=ctx.filename + (f" [GST:{gst_m.group(1)}]" if gst_m else ""),
            pageNumbers=[p],
        )
        enrich_credit_facts(facts, text, ctx.html_tables, p)
        if re.search(r"(?i)no\s+(?:amount\s+overdue|delinquent)\s+information\s+reported", text) and not facts.historicalOverdueDetected:
            facts.historicalOverdueDetected = False
            facts.historicalOverdueVerifiedAbsent = True
        out.credit_facts.append(facts)
        return out
