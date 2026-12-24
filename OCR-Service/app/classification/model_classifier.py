"""Lightweight generalizable TF-IDF + Multinomial Naive Bayes classifier (filename + content features)."""

from __future__ import annotations

import json
import math
import re
from collections import Counter, defaultdict
from pathlib import Path

from app.classification.filename_normalizer import normalize_filename
from app.extraction.regex_patterns import AADHAAR_RE, GSTIN_RE, MASKED_AADHAAR_RE, PAN_RE, UDYAM_RE

_TEXT_TOKEN_RE = re.compile(r"[a-z0-9]{2,}")
_DEFAULT_MODEL_PATH = Path(__file__).resolve().parents[3] / "ML" / "models" / "filename_doc_classifier.json"

# Domain-relevant structural vocabulary filter (prevents memorizing client names/addresses/numbers)
_ALLOWED_CONTENT_TOKENS = {
    "income", "tax", "department", "permanent", "account", "number", "govt", "india", "father", "dob", "birth",
    "unique", "identification", "authority", "uidai", "aadhaar", "mera", "vid", "enrolment", "address", "year",
    "udyam", "registration", "certificate", "micro", "small", "medium", "enterprises", "enterprise", "national",
    "industry", "classification", "nic", "incorporation", "commencement", "major", "activity", "manufacturing",
    "services", "trading", "warehousing", "cold", "storage", "plant", "unit", "official",
    "gst", "gstin", "goods", "tax", "form", "reg", "06", "principal", "place", "business", "additional", "annexure",
    "validity", "from", "constitution", "proprietorship", "legal", "trade",
    "cibil", "transunion", "commercial", "cmr", "report", "order", "date", "borrower", "profile", "credit",
    "consumer", "creditvision", "control", "enquiries", "score",
    "crif", "high", "mark", "perform", "hm", "issue", "current", "gender", "female", "male", "group", "summary",
    "independent", "auditor", "balance", "sheet", "profit", "loss", "chartered", "accountant", "3cb", "3cd",
    "itr", "assessee", "assessment", "acknowledgement", "gross", "total", "taxable",
    "sales", "register", "purchase", "outward", "inward", "invoice", "turnover",
}


def extract_generalizable_features(filename: str, text: str) -> Counter[str]:
    """Build non-identifying feature vector from normalized filename + domain content + layout signals."""
    feats: Counter[str] = Counter()
    hint = normalize_filename(filename)

    if hint.extension:
        feats[f"ext:{hint.extension}"] = 1
    for t in hint.tokens:
        if t in _ALLOWED_CONTENT_TOKENS or t in {"cirf", "adhar", "aadhar", "udhyam"}:
            feats[f"fn:{t}"] += 1
    for h in hint.doc_type_hints:
        feats[f"fnhint:{h}"] = 1

    low = (text or "").lower()
    if hint.candidate_entity_name and len(hint.candidate_entity_name) >= 4:
        ent_tokens = [w for w in hint.candidate_entity_name.lower().split() if len(w) >= 3]
        if ent_tokens and sum(1 for w in ent_tokens if w in low) >= max(1, len(ent_tokens) // 2):
            feats["struct:entity_overlap"] = 2

    if PAN_RE.search((text or "").upper()):
        feats["regex:pan"] = 1
    if GSTIN_RE.search((text or "").upper()):
        feats["regex:gstin"] = 1
    if UDYAM_RE.search(text or ""):
        feats["regex:udyam"] = 1
    if AADHAAR_RE.search(text or "") or MASKED_AADHAAR_RE.search(text or ""):
        feats["regex:aadhaar"] = 1

    for tok in _TEXT_TOKEN_RE.findall(low):
        if tok in _ALLOWED_CONTENT_TOKENS:
            feats[f"txt:{tok}"] += 1

    # Structural hints (combined vs single, front vs back)
    if "income tax" in low and ("aadhaar" in low or "unique identification" in low):
        feats["struct:both_pan_aadhaar"] = 2
    if "address" in low and ("aadhaar" in low or "unique identification" in low):
        feats["struct:aadhaar_back_addr"] = 2
    if ("dob" in low or "year of birth" in low) and ("aadhaar" in low or "government of india" in low):
        feats["struct:aadhaar_front_dob"] = 2

    return feats


class FilenameContentNaiveBayes:
    def __init__(self) -> None:
        self.classes: list[str] = []
        self.class_log_priors: dict[str, float] = {}
        self.feature_log_probs: dict[str, dict[str, float]] = {}
        self.default_log_probs: dict[str, float] = {}
        self.vocab: set[str] = set()

    def fit(self, samples: list[tuple[str, str, str]], alpha: float = 0.5) -> None:
        """Train on [(filename, text, label)]."""
        class_counts: Counter[str] = Counter()
        feat_counts: dict[str, Counter[str]] = defaultdict(Counter)
        class_total_feats: Counter[str] = Counter()
        vocab: set[str] = set()

        for fn, txt, lbl in samples:
            class_counts[lbl] += 1
            feats = extract_generalizable_features(fn, txt)
            for f, c in feats.items():
                feat_counts[lbl][f] += c
                class_total_feats[lbl] += c
                vocab.add(f)

        total_docs = sum(class_counts.values())
        v_size = max(1, len(vocab))
        self.classes = sorted(class_counts.keys())
        self.vocab = vocab
        self.class_log_priors = {}
        self.feature_log_probs = {}
        self.default_log_probs = {}

        for c in self.classes:
            self.class_log_priors[c] = math.log(class_counts[c] / total_docs)
            denom = class_total_feats[c] + alpha * v_size
            self.default_log_probs[c] = math.log(alpha / denom)
            self.feature_log_probs[c] = {
                f: math.log((feat_counts[c][f] + alpha) / denom)
                for f in vocab
                if feat_counts[c][f] > 0
            }

    def predict(self, filename: str, text: str) -> tuple[str, float]:
        if not self.classes:
            return "UNKNOWN", 0.0
        feats = extract_generalizable_features(filename, text)
        scores: dict[str, float] = {}
        for c in self.classes:
            sc = self.class_log_priors[c]
            probs = self.feature_log_probs[c]
            dft = self.default_log_probs[c]
            for f, cnt in feats.items():
                if f in self.vocab:
                    sc += cnt * probs.get(f, dft)
            scores[c] = sc
        best_c = max(scores, key=lambda k: scores[k])
        max_sc = scores[best_c]
        exps = {c: math.exp(max(-50.0, s - max_sc)) for c, s in scores.items()}
        tot = sum(exps.values()) or 1.0
        return best_c, round(exps[best_c] / tot, 4)

    def save(self, path: Path) -> None:
        path.parent.mkdir(parents=True, exist_ok=True)
        payload = {
            "classes": self.classes,
            "class_log_priors": self.class_log_priors,
            "feature_log_probs": self.feature_log_probs,
            "default_log_probs": self.default_log_probs,
            "vocab": sorted(self.vocab),
        }
        path.write_text(json.dumps(payload, indent=2), encoding="utf-8")

    @classmethod
    def load(cls, path: Path = _DEFAULT_MODEL_PATH) -> FilenameContentNaiveBayes | None:
        if not path.exists():
            return None
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
            inst = cls()
            inst.classes = data["classes"]
            inst.class_log_priors = data["class_log_priors"]
            inst.feature_log_probs = data["feature_log_probs"]
            inst.default_log_probs = data["default_log_probs"]
            inst.vocab = set(data["vocab"])
            return inst
        except Exception:
            return None

