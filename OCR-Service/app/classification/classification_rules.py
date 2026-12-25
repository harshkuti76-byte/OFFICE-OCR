"""Weighted content-based classification rules (never filename-only)."""

from __future__ import annotations

import re

from app.classification import document_types as dt

# (doc_type, strong_patterns, moderate_patterns, negative_patterns)
RULE_DEFINITIONS: list[tuple[str, tuple[str, ...], tuple[str, ...], tuple[str, ...]]] = [
    (
        dt.UDYAM_CERTIFICATE,
        (
            r"udyam registration certificate",
            r"udyam registration number",
            r"\budyam-[a-z]{2}-\d{2}-\d{7}\b",
            r"ministry of micro,\s*small\s*(?:and|&)\s*medium enterprises",
        ),
        (
            r"name of enterprise",
            r"major activity",
            r"national industry classification",
            r"date of udyam registration",
            r"official address of enterprise",
        ),
        (),
    ),
    (
        dt.GST_CERTIFICATE,
        (
            r"form gst reg-06",
            r"goods and services tax",
            r"certificate of registration",
            r"gst identification number",
            r"\b\d{2}[a-z]{5}\d{4}[a-z][1-9a-z]z[0-9a-z]\b",
        ),
        (
            r"principal place of business",
            r"additional place(?:s)? of business",
            r"legal name of business",
            r"trade name,\s*if any",
            r"constitution of business",
        ),
        (),
    ),
    (
        dt.COMMERCIAL_CIBIL,
        (
            r"cibil\s+commercial\s+credit\s+information",
            r"transunion\s+cibil.*commercial",
            r"cibil\s+msme\s+rank",
            r"\bcmr[-\s]?(?:10|[1-9])\b",
            r"commercial\s+credit\s+information\s+report",
        ),
        (
            r"borrower\s+profile",
            r"credit\s+facilities",
            r"credit\s+institution",
            r"cibil\s+rank",
        ),
        (r"crif\s+high\s+mark", r"perform\s+commercial"),
    ),
    (
        dt.PERSONAL_CIBIL,
        (
            r"consumer\s+credit\s+information\s+report",
            r"transunion\s+cibil\s+score",
            r"cibil\s+transunion\s+score",
            r"creditvision",
            r"personal\s+cibil",
        ),
        (
            r"cibil\s+score",
            r"control\s+number",
            r"member\s+id",
            r"account\s+information",
            r"enquiries",
        ),
        (r"commercial\s+credit\s+information", r"\bcmr[-\s]?(?:10|[1-9])\b", r"crif\s+high\s+mark"),
    ),
    (
        dt.COMMERCIAL_CRIF,
        (
            r"crif\s+high\s+mark.*commercial",
            r"perform\s+commercial",
            r"commercial\s+bureau\s+report",
            r"commercial\s+crif",
        ),
        (
            r"\bcommercial\b",
            r"current\s+account",
            r"proprietorship",
            r"date\s+of\s+incorporation",
            r"crif\s+hm\s+score",
            r"crif\s+score",
            r"business\s+credit\s+report",
            r"credit\s+facilities",
            r"\bborrower\b",
            r"enterprise",
        ),
        (
            r"transunion\s+cibil",
            r"consumer\s+credit\s+report",
            r"perform\s+consumer",
            r"dob/age",
            r"group\s+account\s+summary",
            r"gender\s*:\s*(?:male|female)",
        ),
    ),
    (
        dt.PERSONAL_CRIF,
        (
            r"crif\s+personal",
            r"perform\s+consumer\s+credit\s+report",
            r"consumer\s+credit\s+report",
            r"group\s+account\s+summary",
        ),
        (
            r"crif\s+high\s+mark",
            r"crif\s+hm\s+score",
            r"crif\s+score",
            r"gender\s*:\s*(?:male|female)",
            r"\bfather\b",
            r"account\s+summary",
            r"report\s+id",
            r"date\s+of\s+issue",
            r"repayment\s+history",
        ),
        (r"perform\s+commercial", r"commercial\s+bureau", r"transunion\s+cibil", r"\bcommercial\b", r"current\s+account", r"proprietorship", r"date\s+of\s+incorporation", r"\bgstin\b"),
    ),
    (
        dt.PAN_CARD,
        (
            r"income\s*tax\s*department",
            r"incometaxdepartment",
            r"permanent\s+account\s+number",
            r"parmanent\s+accoun",
            r"govt\.?\s+of\s+india.*permanent\s+account",
        ),
        (
            r"father'?s\s+name",
            r"date\s+of\s+birth",
            r"gov[to]\s+of\s+india",
            r"\b[a-z]{5}\d{4}[a-z]\b",
        ),
        (
            r"cibil\s+transunion\s+score",
            r"consumer\s+credit\s+information\s+report",
            r"\bconsumer\s+cir\b",
            r"crif\s+hm\s+score",
            r"perform\s+(?:commercial|consumer)",
            r"\bcibil\b",
            r"\btransunion\b",
            r"\bcrif\b",
            r"ration\s+card\s+number",
            r"universal\s+id\s+number",
            r"passport\s+number",
            r"driver'?s?\s+licen[cs]e",
            r"voter\s+id",
            r"identification\s+type",
            r"section,\s*code\s+description",
        ),
    ),
    (
        dt.AADHAAR_CARD,
        (
            r"unique\s+identification\s+authority\s+of\s+india",
            r"unique\s+identific[a-z]{2,6}\s+\??authority",
            r"\buidai\b",
            r"mera\s+aadhaar",
            r"aadhaar\s+number",
            r"gov[e]?m[m]?[ie]nt\s+of\s+india",
            r"આધાર",
            r"आधार",
            r"भारत सरकार",
            r"ભારત સરકાર",
        ),
        (
            r"\baadhaar\b",
            r"\bvid\s*:",
            r"enrolment\s+no",
            r"year\s+of\s+birth",
            r"your\s+aadhaar\s+no",
            r"\b[2-9]\d{3}\s+\d{4}\s+\d{4}\b",
            r"\b[x*]{4}\s+[x*]{4}\s+\d{4}\b",
        ),
        (
            r"cibil\s+transunion\s+score",
            r"consumer\s+credit\s+information\s+report",
            r"\bconsumer\s+cir\b",
            r"crif\s+hm\s+score",
            r"perform\s+(?:commercial|consumer)",
            r"\bcibil\b",
            r"\btransunion\b",
            r"\bcrif\b",
            r"ration\s+card\s+number",
            r"universal\s+id\s+number",
            r"passport\s+number",
            r"driver'?s?\s+licen[cs]e",
            r"voter\s+id",
            r"identification\s+type",
            r"section,\s*code\s+description",
        ),
    ),
    (
        dt.AUDIT_REPORT,
        (
            r"independent auditor'?s report",
            r"form no\.?\s*3cb",
            r"form no\.?\s*3cd",
            r"tax audit report",
            r"statutory audit report",
        ),
        (
            r"chartered accountant(?:s)?",
            r"membership no\.?",
            r"ud[i1]n\s*:",
            r"balance sheet",
            r"profit\s*(?:&|and)\s*loss",
        ),
        (),
    ),
    (
        dt.INCOME_TAX_RETURN,
        (
            r"indian income tax return",
            r"itr[-\s]?[1-7]",
            r"itr-v",
            r"acknowledgement number",
        ),
        (
            r"assessment year",
            r"gross total income",
            r"total taxable income",
            r"status of assessee",
            r"filing status",
        ),
        (),
    ),
    (
        dt.SALES_REGISTER,
        (
            r"sales\s+register",
            r"outward\s+supply\s+register",
            r"gstr-1\s+sales",
        ),
        (
            r"total\s+sales",
            r"taxable\s+value",
            r"invoice\s+no",
            r"gross\s+sales",
        ),
        (r"purchase\s+register",),
    ),
    (
        dt.PURCHASE_REGISTER,
        (
            r"purchase\s+register",
            r"inward\s+supply\s+register",
        ),
        (
            r"total\s+purchases",
            r"supplier\s+name",
            r"taxable\s+value",
        ),
        (r"sales\s+register",),
    ),
    (
        dt.FINANCIAL_STATEMENT,
        (
            r"provisional\s+balance\s+sheet",
            r"projected\s+balance\s+sheet",
            r"trading\s+and\s+profit\s*(?:&|and)\s*loss",
            r"statement\s+of\s+affairs",
        ),
        (
            r"capital\s+account",
            r"fixed\s+assets",
            r"current\s+liabilities",
            r"sundry\s+debtors",
        ),
        (r"independent auditor", r"form no\.?\s*3cb"),
    ),
]

COMPILED_RULES = [
    (
        doc_type,
        [re.compile(p, re.IGNORECASE | re.UNICODE) for p in strong],
        [re.compile(p, re.IGNORECASE | re.UNICODE) for p in moderate],
        [re.compile(p, re.IGNORECASE | re.UNICODE) for p in negative],
    )
    for doc_type, strong, moderate, negative in RULE_DEFINITIONS
]

