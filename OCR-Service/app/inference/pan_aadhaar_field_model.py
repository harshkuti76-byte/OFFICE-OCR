"""Non-PII structural/layout/token-shape Multinomial Naive Bayes model for the 13 PAN/Aadhaar semantic fields."""

from __future__ import annotations

import json
import math
import re
from collections import Counter
from pathlib import Path

from app.extraction.regex_patterns import AADHAAR_RE, DATE_RE, MASKED_AADHAAR_RE, PAN_RE, YEAR_ONLY_RE

SEMANTIC_LABELS: tuple[str, ...] = (
    "PAN_CARDHOLDER_NAME",
    "PAN_FATHER_NAME",
    "PAN_DOB",
    "PAN_NUMBER",
    "AADHAAR_CARDHOLDER_NAME",
    "AADHAAR_DOB",
    "AADHAAR_YEAR_OF_BIRTH",
    "AADHAAR_NUMBER",
    "AADHAAR_ADDRESS",
    "ADDRESS_CITY",
    "ADDRESS_DISTRICT",
    "ADDRESS_STATE",
    "ADDRESS_PINCODE",
    "O",
)

_DEFAULT_MODEL_PATH = Path(__file__).resolve().parents[3] / "ML" / "models" / "pan_aadhaar_field_model.json"

_KNOWN_STATES_RE = re.compile(
    r"(?i)\b(?:gujarat|maharashtra|rajasthan|karnataka|tamil nadu|madhya pradesh|uttar pradesh|delhi|kerala|punjab|haryana|bihar|west bengal|andhra pradesh|telangana|odisha|assam|goa)\b"
)
_PIN_RE = re.compile(r"\b[1-9]\d{5}\b")
_REL_RE = re.compile(r"(?i)\b(?:s/o|w/o|d/o|c/o|so|wo|do|co)\b")
_VID_EID_RE = re.compile(r"(?i)\b(?:vid|enrol(?:l)?ment|eid|download date|issue date|print date|generation date|allotment date)\b|\b\d{4}/\d{5}/\d{5}\b")


def _line_cues(line: str, prefix: str) -> list[str]:
    low = (line or "").lower()
    feats: list[str] = []
    if any(k in low for k in ("income tax", "incometax", "govt. of india", "govt of india", "government of india")):
        feats.append(f"{prefix}:authority_hdr")
    if "permanent account" in low or "parmanent accoun" in low:
        feats.append(f"{prefix}:pan_hdr")
    if "father" in low or "पिता" in low:
        feats.append(f"{prefix}:father_lbl")
    elif re.search(r"(?i)\bname\b|નામ|नाम", line or ""):
        feats.append(f"{prefix}:name_lbl")
    if re.search(r"(?i)\b(?:dob|date of birth|birth date)\b|જન્મ તારીખ|जन्म तिथि", line or ""):
        feats.append(f"{prefix}:dob_lbl")
    if re.search(r"(?i)\b(?:year of birth|yob)\b|જન્મ વર્ષ|जन्म वर्ष", line or ""):
        feats.append(f"{prefix}:yob_lbl")
    if re.search(r"(?i)\b(?:address|residential)\b|સરનામું|पता", line or ""):
        feats.append(f"{prefix}:addr_lbl")
    if _REL_RE.search(line or ""):
        feats.append(f"{prefix}:rel_cue")
    if "unique identification" in low or "uidai" in low or "1947" in low or "help@" in low:
        feats.append(f"{prefix}:uidai_noise")
    if _VID_EID_RE.search(line or ""):
        feats.append(f"{prefix}:vid_or_issue_date")
    if "male" in low or "female" in low:
        feats.append(f"{prefix}:gender")
    return feats


def extract_line_features(
    lines: list[str],
    idx: int,
    template_id: str,
    filename_hint: str = "",
    norm_box: list[float] | None = None,
) -> list[str]:
    """Extract strictly anonymized non-PII layout, positional, neighbor-label & regex-shape features."""
    line = (lines[idx] if 0 <= idx < len(lines) else "").strip()
    total = max(1, len(lines))
    y_ratio = norm_box[1] if (norm_box and len(norm_box) == 4) else (idx / total)
    x_ratio = norm_box[0] if (norm_box and len(norm_box) == 4) else 0.1
    y_bin = min(4, int(y_ratio * 5))
    x_bin = min(2, int(x_ratio * 3))

    feats: list[str] = [
        f"tpl:{template_id}",
        f"y_bin:{y_bin}",
        f"x_bin:{x_bin}",
        f"rel_idx:{min(6, int((idx / total) * 7))}",
    ]
    if filename_hint:
        feats.append(f"fn_hint:{filename_hint}")

    feats.extend(_line_cues(line, "self"))
    if idx > 0:
        feats.extend(_line_cues(lines[idx - 1], "prev1"))
        if PAN_RE.search(lines[idx - 1].upper()):
            feats.append("prev1:shape_pan")
        if DATE_RE.search(lines[idx - 1]):
            feats.append("prev1:shape_date")
        prev_words = [w for w in re.split(r"\s+", lines[idx - 1].strip()) if w]
        if (not any(ch.isdigit() for ch in lines[idx - 1])) and 1 <= len(prev_words) <= 5 and "," not in lines[idx - 1]:
            if "authority_hdr" not in " ".join(_line_cues(lines[idx - 1], "p")) and "pan_hdr" not in " ".join(_line_cues(lines[idx - 1], "p")):
                feats.append("prev1:person_like_line")
    else:
        feats.append("prev1:START")

    if idx > 1:
        feats.extend(_line_cues(lines[idx - 2], "prev2"))
    if idx + 1 < len(lines):
        feats.extend(_line_cues(lines[idx + 1], "next1"))
        if DATE_RE.search(lines[idx + 1]):
            feats.append("next1:shape_date")
        if PAN_RE.search(lines[idx + 1].upper()):
            feats.append("next1:shape_pan")

    # Token shape & script (ZERO raw client text inserted into vocabulary!)
    if PAN_RE.search(line.upper()):
        feats.append("shape:pan")
    if DATE_RE.search(line):
        feats.append("shape:date")
    if YEAR_ONLY_RE.search(line):
        feats.append("shape:year4")
    if AADHAAR_RE.search(line) and not _VID_EID_RE.search(line):
        feats.append("shape:aadhaar12")
    if MASKED_AADHAAR_RE.search(line):
        feats.append("shape:masked_aadhaar")
    if _PIN_RE.search(line):
        feats.append("shape:pin6")
    if _KNOWN_STATES_RE.search(line):
        feats.append("cue:state_name")
    if "dist" in line.lower() or "district" in line.lower():
        feats.append("cue:district_word")
    if "city" in line.lower() or "town" in line.lower() or "village" in line.lower():
        feats.append("cue:city_word")
    if any("\u0a80" <= ch <= "\u0aff" for ch in line):
        feats.append("script:gujarati")
    if any("\u0900" <= ch <= "\u097f" for ch in line):
        feats.append("script:devanagari")

    has_digit = any(ch.isdigit() for ch in line)
    words = [w for w in re.split(r"\s+", line) if w]
    feats.append(f"has_digit:{int(has_digit)}")
    feats.append("wc:single" if len(words) == 1 else ("wc:name_len" if 2 <= len(words) <= 4 else "wc:long"))
    if not has_digit and 1 <= len(words) <= 5 and len(line) >= 5 and "," not in line:
        feats.append("shape:person_like_line")
    if line.count(",") >= 1:
        feats.append("shape:comma_separated")
    if re.search(r"(?i)\b(?:plot|house|flat|door|survey|road|street|lane|nagar|park|society|taluka|village)\b", line):
        feats.append("cue:address_keyword")

    return feats


class PanAadhaarTokenFieldModel:
    """Multinomial Naive Bayes over non-PII line/box/template features for the 13 PAN/Aadhaar fields."""

    def __init__(self) -> None:
        self.class_counts: dict[str, int] = {}
        self.feature_counts: dict[str, dict[str, int]] = {}
        self.vocab: set[str] = set()
        self.alpha: float = 0.5
        self.version: str = "pan_aadhaar_nb_v1"

    def fit(self, samples: list[tuple[list[str], str]], alpha: float = 0.5) -> None:
        self.alpha = alpha
        self.class_counts.clear()
        self.feature_counts.clear()
        self.vocab.clear()

        for feats, label in samples:
            self.class_counts[label] = self.class_counts.get(label, 0) + 1
            fc = self.feature_counts.setdefault(label, {})
            for f in feats:
                fc[f] = fc.get(f, 0) + 1
                self.vocab.add(f)

    def predict(self, feats: list[str], allowed_labels: set[str] | None = None) -> tuple[str, float]:
        if not self.class_counts:
            return "O", 0.0
        total_docs = sum(self.class_counts.values())
        vocab_sz = max(1, len(self.vocab))
        log_probs: dict[str, float] = {}

        for cls, cnt in self.class_counts.items():
            if allowed_labels is not None and cls not in allowed_labels:
                continue
            lp = math.log(cnt / total_docs)
            fc = self.feature_counts.get(cls, {})
            cls_tot = sum(fc.values())
            denom = cls_tot + self.alpha * vocab_sz
            for f in feats:
                lp += math.log((fc.get(f, 0) + self.alpha) / denom)
            log_probs[cls] = lp

        max_lp = max(log_probs.values())
        exp_scores = {c: math.exp(v - max_lp) for c, v in log_probs.items()}
        z = sum(exp_scores.values()) or 1.0
        best = max(exp_scores.items(), key=lambda kv: kv[1])
        return best[0], round(best[1] / z, 4)

    def predict_lines(
        self,
        lines: list[str],
        template_id: str,
        filename_hint: str = "",
        line_boxes: list[list[float] | None] | None = None,
    ) -> list[tuple[str, float]]:
        allowed: set[str] | None = None
        if "pan" in (template_id or "").lower():
            allowed = {"PAN_CARDHOLDER_NAME", "PAN_FATHER_NAME", "PAN_DOB", "PAN_NUMBER", "O"}
        elif "aadhaar" in (template_id or "").lower():
            allowed = {
                "AADHAAR_CARDHOLDER_NAME", "AADHAAR_DOB", "AADHAAR_YEAR_OF_BIRTH",
                "AADHAAR_NUMBER", "AADHAAR_ADDRESS", "ADDRESS_CITY", "ADDRESS_DISTRICT",
                "ADDRESS_STATE", "ADDRESS_PINCODE", "O",
            }
        out: list[tuple[str, float]] = []
        for idx in range(len(lines)):
            box = line_boxes[idx] if (line_boxes and idx < len(line_boxes)) else None
            feats = extract_line_features(lines, idx, template_id=template_id, filename_hint=filename_hint, norm_box=box)
            out.append(self.predict(feats, allowed_labels=allowed))
        return out

    def save(self, path: Path | None = None) -> Path:
        target = path or _DEFAULT_MODEL_PATH
        target.parent.mkdir(parents=True, exist_ok=True)
        payload = {
            "version": self.version,
            "alpha": self.alpha,
            "labels": list(SEMANTIC_LABELS),
            "class_counts": self.class_counts,
            "feature_counts": self.feature_counts,
            "vocab": sorted(self.vocab),
        }
        target.write_text(json.dumps(payload, indent=2), encoding="utf-8")
        return target

    @classmethod
    def load(cls, path: Path | None = None) -> "PanAadhaarTokenFieldModel | None":
        target = path or _DEFAULT_MODEL_PATH
        if not target.exists():
            return None
        try:
            raw = json.loads(target.read_text(encoding="utf-8"))
            inst = cls()
            inst.version = str(raw.get("version", "pan_aadhaar_nb_v1"))
            inst.alpha = float(raw.get("alpha", 0.5))
            inst.class_counts = {str(k): int(v) for k, v in raw.get("class_counts", {}).items()}
            inst.feature_counts = {
                str(cls_k): {str(fk): int(fv) for fk, fv in fdict.items()}
                for cls_k, fdict in raw.get("feature_counts", {}).items()
            }
            inst.vocab = set(raw.get("vocab", []))
            return inst
        except Exception:
            return None

