"""Consumer-only CIBIL header and gauge recognition. Coordinates are page-relative."""
from __future__ import annotations

import re
from statistics import median

from app.extraction.layout_matcher import OcrTokenBox
from app.extraction.regex_patterns import normalize_date_dd_mm_yyyy

HEADER = re.compile(r"r\s*e\s*p\s*[o0]\s*r\s*t[\s:.-]*d\s*a\s*t\s*e[\s:.-]*(?:&|/|and|\+)?\s*t\s*[i1l]\s*m\s*e", re.I)
DATE = re.compile(r"^[\s:;|.,=\-–—]*(\d(?:\s*\d)?\s*[/.-]\s*(?:\d(?:\s*\d)?|[a-z]{3})\s*[/.-]\s*\d\s*\d\s*\d\s*\d)(?!\d)", re.I)
TITLE = re.compile(r"\b(?:trans\s*union[ .]*)?c[i1l]b[i1l]l[ .]*(?:trans\s*union[ .]*)?score(?:\(s\)|s)?",re.I)
EXCLUDED = re.compile(r"\b(?:crif|high\s*mark|perform consumer|commercial (?:cir|credit information|cibil)|cibil commercial|company cibil|cibil company|company credit report|borrower profile|cmr[- ]?\d|msme rank)\b",re.I)
SPECIAL = re.compile(r"(?:NH|N/?A|NO[ -]?HIT|NO HISTORY|NOT APPLICABLE|NOT AVAILABLE|DOES NOT EXIST|000-1|-1)",re.I)
OTHER = re.compile(r"\b(?:account|control|reference|enquir\w*|telephone|amount|balance|member id|loan|pin code)\b",re.I)


def _lines(tokens):
    rows=[]
    for t in sorted(tokens,key=lambda t: (t.bbox[1]+t.bbox[3])/2):
        x,y,r,b=t.bbox
        if not rows or abs((y+b)/2-rows[-1][0])>max(b-y,rows[-1][1])*.55:
            rows.append(((y+b)/2,b-y,[]))
        rows[-1][2].append(t)
    for _,_,row in rows:
        row.sort(key=lambda t:t.bbox[0])
        yield " ".join(t.text for t in row),row


def report_date(ctx):
    w,h=ctx.page_dims or (0,0)
    tokens=[t for t in ctx.tokens if t.bbox[0]<w*.59 and t.bbox[1]<h*.24]
    rows=list(_lines(tokens)) if w and ctx.tokens else [(s,[]) for s in ctx.text.splitlines()[:20] if s.strip()]
    for i,(line,row) in enumerate(rows):
        label=HEADER.search(line)
        if not label or (row and row[0].bbox[0]>w*.4):
            continue
        rest=line[label.end():]
        if not rest.strip(" :;|.,=-–—") and i+1<len(rows):
            rest,below=rows[i+1]
            if row and (below[0].bbox[1]-max(t.bbox[3] for t in row)>h*.04 or
                        abs(below[0].bbox[0]-row[0].bbox[0])>w*.23):
                continue
            row=below
        found=DATE.match(rest)
        if found:
            date=normalize_date_dd_mm_yyyy(re.sub(r"\s+","",found[1]))
            if date:
                parts=[t for t in row if re.search(r"\d",t.text) and ":" not in t.text] or row
                box=[parts[0].bbox[0],min(t.bbox[1] for t in parts),parts[-1].bbox[2],max(t.bbox[3] for t in parts)] if parts else None
                return date,box,"Report Date & Time: "+found[1]
    return None


def score(ctx):
    w,h=ctx.page_dims or (0,0)
    rows=list(_lines(ctx.tokens)) if w else []
    headings=[row[0].bbox[1] for line,row in rows if TITLE.search(line)]
    if rows and not headings and TITLE.search(ctx.text):
        headings=[t.bbox[1] for t in ctx.tokens if re.fullmatch(r"score(?:\(s\))?[:.]?",t.text,re.I)]
    sizes=[t.bbox[3]-t.bbox[1] for t in ctx.tokens if len(t.text)>2]
    normal=median(sizes) if sizes else 0
    ranked=[]
    for line,row in rows:
        for t in row:
            v=t.text.strip(" .,:|")
            if not re.fullmatch(r"[3-8]\d\d|900",v):
                continue
            x,y,r,b=t.bbox
            height=b-y
            if not any(-height<=y-top<=h*.24 for top in headings):
                continue
            if OTHER.search(line) or height<max(1.25*normal,h*.011):
                continue
            # 300 and 900 are valid real scores, but never accept them when they
            # are merely the two printed range bounds beside the score gauge.
            if v in ("300", "900") and re.search(r"(?i)300\s*[-–to]+\s*900|300\s+900", line):
                continue
            if any(q!=t and q.text.strip().isdigit() and abs(q.bbox[1]-y)<height*.4 and
                   min(abs(q.bbox[2]-x),abs(q.bbox[0]-r))<height*.45 for q in row):
                continue
            ranked.append((height,v,t))
    if ranked:
        # Sort by largest height first; when two stacked CIBIL gauges have similar height (e.g. primary CreditVision
        # score at top and secondary Personal Loan score below), pick the topmost gauge closest to the score heading!
        ranked.sort(key=lambda a: (-a[0], a[2].bbox[1]))
        max_h = ranked[0][0]
        top_tier = [item for item in ranked if item[0] >= max_h * 0.85]
        # Distinct values stacked vertically (different y by > 0.6 * height) -> primary score is the topmost gauge
        top_tier.sort(key=lambda a: a[2].bbox[1])
        height, v, t = top_tier[0]
        # Only reject as ambiguous if two DIFFERENT values sit on the SAME horizontal band with equal height
        same_band_conflict = any(
            val != v and abs(tok.bbox[1] - t.bbox[1]) <= max_h * 0.6
            for _, val, tok in top_tier[1:]
        )
        if same_band_conflict:
            return None
        return v, t.bbox, f"CIBIL score gauge, height {height:.1f}: {v}", t.confidence
    # Plain digital text / visible HTML cells. Never search arbitrary three-digit substrings.
    # Handle explicit "CREDITVISION® Score:745" (standard CIBIL HTML format)
    m_cv = re.search(r"(?i)\bcreditvision\s*®?\s*score\s*[:\-]\s*(3\d\d|[4-8]\d\d|900)\b", ctx.text)
    if m_cv:
        return m_cv.group(1), None, f"CREDITVISION Score: {m_cv.group(1)}", None
    lines=[s.strip() for s in ctx.text.splitlines() if s.strip()]
    for i,line in enumerate(lines):
        match=TITLE.search(line)
        if not match or OTHER.search(line[:match.start()]):
            continue
        for j,part in enumerate([line[match.end():],*lines[i+1:i+6]]):
            v=part.strip(" :;|.\t").upper()
            if v.startswith("SCORE:"):
                v=v[6:].strip()
            if not v or v in ("SCORE","CREDITVISION","CREDITVISION®","CREDITVISION SCORE","RANGES FROM:"):
                continue
            # SVG gauge concatenated min+max+score e.g. "300900745"
            m_gauge = re.fullmatch(r"300900([3-8]\d\d|900)", v)
            if m_gauge:
                return m_gauge.group(1), None, f"CIBIL score gauge: {m_gauge.group(1)}", None
            if SPECIAL.fullmatch(v):
                return v.replace("N/A","NA"),None,"CIBIL score: "+v,None
            explicit_score = bool(re.search(r"(?i)(?:cibil|transunion|creditvision)?\s*score\s*[:=-]\s*" + re.escape(v) + r"\b", part))
            range_bounds = bool(re.search(r"(?i)300\s*[-–to]+\s*900|300\s+900", part))
            if re.fullmatch(r"[3-8]\d\d|900",v) and (v not in ("300","900") or explicit_score or (j == 0 and ":" in part) or (j <= 2 and not range_bounds)) and not (v in ("300", "900") and range_bounds):
                return v,None,"CIBIL score: "+v,None
            if "300" in v and "900" in v:
                continue
            break
    return None
