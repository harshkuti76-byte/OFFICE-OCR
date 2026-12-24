"""Authoritative 114-field alias table and extraction strategy definitions."""

from __future__ import annotations

from typing import Literal

StrategyKind = Literal["default", "extractable", "summary_pending", "manual_required"]

DEFAULT_FIELD_CODES: set[str] = {
    "BRNAME'",
    "REG'",
    "ZON'",
    "CROFFICER'",
    "BMANAGER'",
}

# Fields with no deterministic OCR document source in Phase 3 (explicitly marked MANUAL_REQUIRED)
MANUAL_FIELD_CODES: set[str] = {
    "DUE DATE REVIEW'",
    "BOBRAT'",
    "BOBRATDATE'",
    "YEILD",
    "PROPQUALIFICATION'",
    "PROPEXPERIENCE'",
    "G1QUALIFICATION'",
    "G2QUALIFICATION'",
    "G3QUALIFICATION'",
    "ASSOCDOE'",
}

# Summary / brief fields reserved for Phase 5 local AI summary generation
SUMMARY_FIELD_CODES: set[str] = {
    "FCBRIEF'",
    "FCRIFBRIEF'",
    "FBACKGROUND'",
    "PROPBACKGROUND'",
    "PCIBILBRIEF'",
    "PCRIFBRIEF'",
    "G1BACKGROUND'",
    "G1CIBILBRIEF'",
    "G1CRIFBRIEF'",
    "G2BACKGROUND'",
    "G2CIBILBRIEF'",
    "G2CRIFBRIEF'",
    "G3BACKGROUND'",
    "G3CIBILBRIEF'",
    "G3CRIFBRIEF'",
    "ASSOCBACKGROUND'",
    "ASSOCCIBILBRIEF'",
    "ASSOCCRIFBRIEF'",
}

# Known document-level aliases mapped to exact original Excel field codes
FIELD_ALIASES: dict[str, tuple[str, ...]] = {
    "FNAME'": ("firm name", "trade name", "legal name", "name of enterprise", "borrower name", "company name"),
    "FMOBNO'": ("firm mobile number", "firm mobile", "mobile no", "mobile number", "contact no", "phone"),
    "FEMAILID'": ("firm email id", "firm email", "email id", "e-mail", "email"),
    "FRADD'": (
        "firm registered address",
        "firm register address",
        "registered address",
        "registered office address",
        "principal place of business",
        "official address",
        "firm address",
    ),
    "FFADD'": (
        "firm factory address",
        "factory address",
        "plant address",
        "unit address",
        "works address",
    ),
    "FACTIVITY'": ("firm activity", "business activity", "major activity", "nature of business", "nature of activity", "activity"),
    "FGST'": ("gstin", "gst registration number", "gst identification number", "gst no"),
    "FGSTDATE'": ("gst date", "date of registration", "gst registration date"),
    "FPAN'": ("firm pan", "pan of firm", "pan card no", "permanent account number"),
    "FUDYAM'": ("udyam registration number", "udyam number", "udyam no", "udyam"),
    "FUDYAMDATE'": ("udyam registration date", "udyam date", "date of udyam registration"),
    "LIGHTBILL'": ("consumer number", "consumer no", "service number", "electricity consumer no", "lightbill"),
    "GPCB'": ("gpcb consent", "gpcb", "consent order no", "cca number"),
    "FSSAI'": ("fssai", "fssai license", "fssai licence", "license no"),
    "FCCIBIL'": ("commercial cibil", "cmr", "cibil rank"),
    "FCDATE'": ("cibil report date", "commercial cibil date"),
    "FCRIF'": ("commercial crif", "crif rank"),
    "FCRIFDATE'": ("crif report date", "commercial crif date"),
    "C.C.EXIS'": ("existing cash credit", "cash credit existing", "existing cc", "cc existing"),
    "C.C.PROP'": ("proposed cash credit", "cash credit proposed", "proposed cc", "cc proposed"),
    "T.L.EXIS'": ("existing term loan", "term loan existing", "existing tl", "tl existing"),
    "T.L.PROP'": ("proposed term loan", "term loan proposed", "proposed tl", "tl proposed"),
    "LIMIT'": ("sanctioned limit", "overall limit", "limit"),
    "TOTALLIM'": ("total limit", "aggregate limit", "total credit limit"),
    "FEXISITNGLIM'": ("firm existing limit", "existing limit"),
    "FPROPLIM'": ("firm proposed limit", "proposed limit"),
    "GEXISTINGLIM'": ("group existing limit",),
    "GPROPLIM'": ("group proposed limit",),
    "ROI'": ("rate of interest", "interest rate", "roi"),
    "SANCDATE'": ("sanction date", "date of sanction"),
    "AGREDATE'": ("agreement date", "date of agreement"),
    "INSPDATE'": ("inspection date", "date of inspection"),
    "INSPOFFICER'": ("inspecting officer", "inspected by"),
    "PROPNAME'": ("proprietor name", "name of proprietor"),
    "PROPFANAME'": ("proprietor father name", "father name", "father's name"),
    "PROPADD'": ("proprietor address", "residential address"),
    "PROPPAN'": ("proprietor pan",),
    "PROPDOB'": ("proprietor dob", "date of birth"),
    "PROPAGE'": ("proprietor age",),
    "PROPADHAR'": ("proprietor aadhaar", "proprietor aadhar", "aadhaar no", "aadhar no"),
    "PROPQUALIFICATION'": ("proprietor qualification",),
    "PROPEXPERIENCE'": ("proprietor experience",),
    "PCIBIL'": ("proprietor cibil", "cibil score"),
    "PCIBILDATE'": ("proprietor cibil date",),
    "PCRIF'": ("proprietor crif", "crif score"),
    "PCRIFDATE'": ("proprietor crif date",),
}


def get_field_strategy(field_code: str) -> StrategyKind:
    if field_code in DEFAULT_FIELD_CODES:
        return "default"
    if field_code in SUMMARY_FIELD_CODES:
        return "summary_pending"
    if field_code in MANUAL_FIELD_CODES:
        return "manual_required"
    return "extractable"

