"""Non-PII layout/heading/position/table/filename Multinomial Naive Bayes model for the 9 document fields."""

from __future__ import annotations

import json
import math
import re
from pathlib import Path

from app.extraction.regex_patterns import DATE_RE, GSTIN_RE, PAN_RE

DOC_FIELD_LABELS: tuple[str, ...] = (
    "FIRM_REGISTERED_ADDRESS",
    "GST_VALIDITY_FROM_DATE",
    "COMMERCIAL_CRIF_ISSUE_DATE",
    "COMMERCIAL_CRIF_SCORE",
    "COMMERCIAL_CIBIL_SCORE",
    "PROPRIETOR_NAME",
    "PROPRIETOR_RESIDENTIAL_ADDRESS",
    "PERSONAL_CIBIL_SCORE",
    "PERSONAL_CIBIL_REPORT_DATE",
    "PERSONAL_CRIF_SCORE",
    "PERSONAL_CRIF_REPORT_DATE",
    "O",
)

_DEFAULT_DOC_MODEL_PATH = Path(__file__).resolve().parents[3] / "ML" / "models" / "document_field_model.json"


def _doc_line_cues(line: str, prefix: str) -> list[str]:
    low = (line or "").lower()
    feats: list[str] = []
    if "principal place of business" in low or "official address of enterprise" in low:
        feats.append(f"{prefix}:firm_addr_hdr")
    if "period of validity" in low or re.search(r"\bvalid\s+from\b|\bfrom\b", low):
        feats.append(f"{prefix}:gst_validity_from")
    if "issue date" in low or "date of issue" in low:
        feats.append(f"{prefix}:issue_date_lbl")
    if "crif hm score" in low or "perform commercial" in low or "perform consumer" in low or "cb score" in low:
        feats.append(f"{prefix}:crif_score_hdr")
    if "cibil transunion score" in low or "creditvision" in low or re.fullmatch(r"\s*score\s*", low):
        feats.append(f"{prefix}:cibil_score_hdr")
    if "cibil msme rank" in low or "cibil rank" in low or re.search(r"\bcmr[-\s]?(?:10|[1-9])\b", low):
        feats.append(f"{prefix}:cibil_rank_hdr")
    if "report date/time" in low or "report date" in low:
        feats.append(f"{prefix}:report_dt_hdr")
    if "consumer name" in low or re.match(r"^\s*name\s*[:\-]", low):
        feats.append(f"{prefix}:person_name_hdr")
    if re.search(r"\baddress\b|સરનામું|पता", low):
        feats.append(f"{prefix}:res_addr_hdr")
    if re.search(r"(?:high\s*risk|low\s*risk|ranges?\s*fro|300\s*[-–to]+\s*900.*900)", low) and "perform consumer" not in low:
        feats.append(f"{prefix}:range_legend")
    if any(ex in low for ex in ("account opening", "last payment", "sanction", "download date", "date of issue of certificate")):
        feats.append(f"{prefix}:excluded_date_cue")
    return feats


def extract_doc_field_features(
    lines: list[str],
    idx: int,
    doc_type: str,
    report_scope: str = "",
    filename_hint: str = "",
    norm_box: list[float] | None = None,
) -> list[str]:
    """Extract purely structural/non-PII features from line context, coordinates, table & report scope."""
    line = (lines[idx] if 0 <= idx < len(lines) else "").strip()
    total = max(1, len(lines))
    y_ratio = norm_box[1] if (norm_box and len(norm_box) == 4) else (idx / total)
    x_ratio = norm_box[0] if (norm_box and len(norm_box) == 4) else 0.1
    feats = [
        f"doc_type:{doc_type}",
        f"scope:{report_scope or 'NONE'}",
        f"y_bin:{min(4, int(y_ratio * 5))}",
        f"x_bin:{min(2, int(x_ratio * 3))}",
        f"fn:{filename_hint or 'none'}",
    ]
    feats.extend(_doc_line_cues(line, "self"))
    if idx > 0:
        feats.extend(_doc_line_cues(lines[idx - 1], "prev1"))
    if idx > 1:
        feats.extend(_doc_line_cues(lines[idx - 2], "prev2"))

    if DATE_RE.search(line):
        feats.append("shape:date")
    if (
        re.search(r"(?<![-/])\b(?:[3-8]\d{2}|900)\b(?![-/])", line)
        and not re.search(r"(?:high\s*risk|low\s*risk|ranges?\s*fro|300\s*[-–to]+\s*900.*900)", line, re.IGNORECASE)
    ):
        feats.append("shape:score3d")
    if re.search(r"(?i)\bcmr[-\s]?(?:10|[1-9])\b", line):
        feats.append("shape:cmr_rank")
    if re.match(r"^\s*[:\-]?\s*[A-Za-z][A-Za-z\s.]{5,50}$", line) and not re.search(r"\d", line):
        feats.append("shape:alpha_name")
    if re.search(r"\b[1-9]\d{5}\b", line):
        feats.append("shape:pin6")
    if re.search(r"(?i)\b(?:plot|road|street|survey|gidc|midc|nagar|village|dist|gujarat|maharashtra)\b", line):
        feats.append("cue:addr_tok")
    if line.count(",") >= 1:
        feats.append("shape:commas")
    if "|" in line or "\t" in line or ":" in line:
        feats.append("shape:table_or_kv")
    if GSTIN_RE.search(line.upper()) or PAN_RE.search(line.upper()):
        feats.append("shape:tax_id")
    return feats


class DocumentFieldModel:
    """Multinomial Naive Bayes over non-PII layout/table/filename/scope features for the 9 Section 18 fields."""

    def __init__(self) -> None:
        self.class_counts: dict[str, int] = {}
        self.feature_counts: dict[str, dict[str, int]] = {}
        self.vocab: set[str] = set()
        self.alpha: float = 0.5
        self.version: str = "doc_fields_nb_v2"

    def fit(self, samples: list[tuple[list[str], str]], alpha: float = 0.5) -> None:
        self.alpha = alpha
        self.class_counts.clear()
        self.feature_counts.clear()
        self.vocab.clear()
        for feats, lbl in samples:
            self.class_counts[lbl] = self.class_counts.get(lbl, 0) + 1
            fc = self.feature_counts.setdefault(lbl, {})
            for f in feats:
                fc[f] = fc.get(f, 0) + 1
                self.vocab.add(f)

    def predict(self, feats: list[str]) -> tuple[str, float]:
        if not self.class_counts:
            return "O", 0.0
        if "self:range_legend" in feats:
            return "O", 0.95
        total = sum(self.class_counts.values())
        vsz = max(1, len(self.vocab))
        lps: dict[str, float] = {}
        for cls, cnt in self.class_counts.items():
            lp = math.log(cnt / total)
            fc = self.feature_counts.get(cls, {})
            denom = sum(fc.values()) + self.alpha * vsz
            for f in feats:
                lp += math.log((fc.get(f, 0) + self.alpha) / denom)
            lps[cls] = lp
        mx = max(lps.values())
        ex = {c: math.exp(v - mx) for c, v in lps.items()}
        z = sum(ex.values()) or 1.0
        best = max(ex.items(), key=lambda kv: kv[1])
        return best[0], round(best[1] / z, 4)

    def predict_lines(
        self,
        lines: list[str],
        doc_type: str,
        report_scope: str = "",
        filename_hint: str = "",
        line_boxes: list[list[float] | None] | None = None,
    ) -> list[tuple[str, float]]:
        out: list[tuple[str, float]] = []
        for idx in range(len(lines)):
            box = line_boxes[idx] if (line_boxes and idx < len(line_boxes)) else None
            out.append(self.predict(extract_doc_field_features(lines, idx, doc_type, report_scope, filename_hint, box)))
        return out

    def save(self, path: Path | None = None) -> Path:
        target = path or _DEFAULT_DOC_MODEL_PATH
        target.parent.mkdir(parents=True, exist_ok=True)
        payload = {
            "version": self.version,
            "alpha": self.alpha,
            "labels": list(DOC_FIELD_LABELS),
            "class_counts": self.class_counts,
            "feature_counts": self.feature_counts,
            "vocab": sorted(self.vocab),
        }
        target.write_text(json.dumps(payload, indent=2), encoding="utf-8")
        return target

    @classmethod
    def load(cls, path: Path | None = None) -> "DocumentFieldModel | None":
        target = path or _DEFAULT_DOC_MODEL_PATH
        if not target.exists():
            return None
        try:
            raw = json.loads(target.read_text(encoding="utf-8"))
            inst = cls()
            inst.version = str(raw.get("version", "doc_fields_nb_v1"))
            inst.alpha = float(raw.get("alpha", 0.5))
            inst.class_counts = {str(k): int(v) for k, v in raw.get("class_counts", {}).items()}
            inst.feature_counts = {
                str(ck): {str(fk): int(fv) for fk, fv in fd.items()}
                for ck, fd in raw.get("feature_counts", {}).items()
            }
            inst.vocab = set(raw.get("vocab", []))
            return inst
        except Exception:
            return None

