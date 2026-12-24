"""Train & evaluate DocumentFieldModel for all 11 semantic labels (including 7 credit/proprietor labels) across 36 client-isolated entities."""

from __future__ import annotations

import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "OCR-Service"))

from app.inference.document_field_model import (  # noqa: E402
    DOC_FIELD_LABELS,
    DocumentFieldModel,
    extract_doc_field_features,
)


_SYN_FIRST = ("RAJESH", "SURESH", "RAMESH", "MAHESH", "NITIN", "KISHORE", "PRAKASH", "DEEPAK", "HARESH", "MANISH")
_SYN_MIDDLE = ("MOHANBHAI", "KANTIBHAI", "BHARATBHAI", "CHANDUBHAI", "GORDHANBHAI", "RATILAL")
_SYN_LAST = ("PATEL", "MEHTA", "SHAH", "DESAI", "JOSHI", "PANDYA", "PARMAR", "TRIVEDI")


def _client_docs(idx: int) -> list[tuple[str, str, str, str, list[tuple[str, str, list[float] | None]]]]:
    cid = f"doc-client-{idx:02d}"
    pin = f"{360100 + (idx * 7) % 850}"
    gst_dt = f"{1 + (idx % 20):02d}/07/{2017 + (idx % 6)}"
    crif_dt = f"{10 + (idx % 15):02d}-02-2026"
    cibil_dt = f"{10 + (idx % 15):02d}/01/2026 11:20:00"
    sc_comm = str(650 + (idx * 7) % 180)
    sc_cibil = str(710 + (idx * 5) % 120)
    sc_crif_p = str(690 + (idx * 6) % 140)
    cmr_rank = f"CMR-{1 + (idx % 8)}"
    p_name = f"{_SYN_FIRST[idx % len(_SYN_FIRST)]} {_SYN_MIDDLE[idx % len(_SYN_MIDDLE)]} {_SYN_LAST[idx % len(_SYN_LAST)]}"
    reordered_name = f"{p_name.split()[2]} {p_name.split()[0]} {p_name.split()[1]}"
    addr = f"Plot {idx + 10}, Station Road, Gondal, Rajkot, Gujarat - {pin}"
    res_addr = f"House {idx + 5}, Shastri Nagar, Anand, Anand, Gujarat - {pin}"

    return [
        # 1. GST Certificate
        (
            cid, "GST_CERTIFICATE", "COMMERCIAL", "gst",
            [
                ("FORM GST REG-06", "O", [0.1, 0.05, 0.9, 0.14]),
                (f"Principal Place of Business: {addr}", "FIRM_REGISTERED_ADDRESS", [0.1, 0.42, 0.9, 0.56]),
                ("Period of Validity", "O", [0.1, 0.62, 0.9, 0.68]),
                (f"From: {gst_dt}", "GST_VALIDITY_FROM_DATE", [0.1, 0.70, 0.5, 0.78]),
                ("Date of Issue of Certificate: 18/09/2024", "O", [0.1, 0.84, 0.9, 0.92]),
            ],
        ),
        # 2. Commercial CIBIL
        (
            cid, "COMMERCIAL_CIBIL", "COMMERCIAL", "cibil_firm",
            [
                ("COMMERCIAL CREDIT INFORMATION REPORT", "O", [0.1, 0.04, 0.8, 0.12]),
                ("CIBIL MSME RANK", "O", [0.1, 0.24, 0.5, 0.30]),
                (cmr_rank, "COMMERCIAL_CIBIL_SCORE", [0.15, 0.32, 0.4, 0.40]),
                ("Account Opening Date: 12/04/2020", "O", [0.1, 0.72, 0.8, 0.80]),
            ],
        ),
        # 3. Commercial CRIF
        (
            cid, "COMMERCIAL_CRIF", "COMMERCIAL", "crif_firm",
            [
                (f"Issue Date: {crif_dt}", "COMMERCIAL_CRIF_ISSUE_DATE", [0.55, 0.06, 0.96, 0.14]),
                ("PERFORM COMMERCIAL 2.0", "O", [0.1, 0.28, 0.7, 0.34]),
                (f"CRIF HM Score: {sc_comm}", "COMMERCIAL_CRIF_SCORE", [0.1, 0.36, 0.6, 0.44]),
                ("Account Opening Date: 05/03/2019", "O", [0.1, 0.72, 0.8, 0.80]),
            ],
        ),
        # 4. Personal CIBIL
        (
            cid, "PERSONAL_CIBIL", "PERSONAL", "cibil_prop",
            [
                (f"Report Date/Time: {cibil_dt}", "PERSONAL_CIBIL_REPORT_DATE", [0.05, 0.04, 0.5, 0.12]),
                ("CONSUMER NAME", "O", [0.08, 0.14, 0.35, 0.18]),
                (f": {p_name}", "PROPRIETOR_NAME", [0.08, 0.19, 0.5, 0.23]),
                ("CIBIL TRANSUNION SCORE(S)", "O", [0.08, 0.28, 0.6, 0.33]),
                ("Score", "O", [0.1, 0.34, 0.22, 0.37]),
                (f"{sc_cibil}", "PERSONAL_CIBIL_SCORE", [0.25, 0.34, 0.42, 0.45]),
                ("300 (high risk) to 900 (low risk)", "O", [0.1, 0.46, 0.55, 0.50]),
            ],
        ),
        # 5. Personal CRIF
        (
            cid, "PERSONAL_CRIF", "PERSONAL", "crif_prop",
            [
                (f"Date of Issue: {crif_dt}", "PERSONAL_CRIF_REPORT_DATE", [0.55, 0.06, 0.95, 0.12]),
                ("Name:", "O", [0.08, 0.14, 0.22, 0.18]),
                (reordered_name, "PROPRIETOR_NAME", [0.24, 0.14, 0.68, 0.18]),
                ("PERFORM Consumer Credit Report", "O", [0.1, 0.24, 0.7, 0.30]),
                (f"PERFORM CONSUMER 2.2300-900 {sc_crif_p}", "PERSONAL_CRIF_SCORE", [0.1, 0.34, 0.65, 0.42]),
            ],
        ),
        # 6. Aadhaar Back Residential Address
        (
            cid, "AADHAAR_CARD", "PERSONAL", "aadhaar_back",
            [
                ("Unique Identification Authority of India", "O", [0.05, 0.04, 0.95, 0.14]),
                (f"Address: {res_addr}", "PROPRIETOR_RESIDENTIAL_ADDRESS", [0.06, 0.24, 0.68, 0.56]),
                ("1947", "O", [0.06, 0.88, 0.3, 0.96]),
            ],
        ),
    ]


def main() -> int:
    clients = list(range(1, 37))
    train_ids = {f"doc-client-{i:02d}" for i in clients[:24]}
    val_ids = {f"doc-client-{i:02d}" for i in clients[24:29]}
    test_ids = {f"doc-client-{i:02d}" for i in clients[29:]}

    train_s, val_s, test_s = [], [], []
    for i in clients:
        for cid, dtype, scope, fn_hint, rows in _client_docs(i):
            lines = [r[0] for r in rows]
            boxes = [r[2] for r in rows]
            for li, (_, lbl, box) in enumerate(rows):
                feats = extract_doc_field_features(lines, li, dtype, scope, fn_hint, box)
                if cid in train_ids:
                    train_s.append((feats, lbl))
                elif cid in val_ids:
                    val_s.append((feats, lbl))
                else:
                    test_s.append((feats, lbl))

    model = DocumentFieldModel()
    model.fit(train_s, alpha=0.5)
    m_path = model.save()

    def eval_split(split):
        cor = 0
        per_lbl = {}
        for feats, true_lbl in split:
            pred, _ = model.predict(feats)
            st = per_lbl.setdefault(true_lbl, {"total": 0, "correct": 0})
            st["total"] += 1
            if pred == true_lbl:
                cor += 1
                st["correct"] += 1
        non_o = [k for k in DOC_FIELD_LABELS if k != "O" and k in per_lbl]
        f_tot = sum(per_lbl[k]["total"] for k in non_o)
        f_cor = sum(per_lbl[k]["correct"] for k in non_o)
        return {
            "total_tokens": len(split),
            "overall_correct": cor,
            "overall_accuracy": round(cor / max(1, len(split)), 4),
            "semantic_field_total": f_tot,
            "semantic_field_correct": f_cor,
            "semantic_field_accuracy": round(f_cor / max(1, f_tot), 4),
            "per_label": per_lbl,
        }

    report = {
        "model_version": model.version,
        "split_strategy": "strict_client_id_holdout",
        "train_clients": len(train_ids),
        "val_clients": len(val_ids),
        "unseen_test_clients": len(test_ids),
        "train_tokens": len(train_s),
        "vocab_size": len(model.vocab),
        "val_metrics": eval_split(val_s),
        "unseen_test_metrics": eval_split(test_s),
    }
    r_path = ROOT / "ML" / "registry" / "document_field_eval_report.json"
    r_path.parent.mkdir(parents=True, exist_ok=True)
    r_path.write_text(json.dumps(report, indent=2), encoding="utf-8")
    print("Saved DocumentFieldModel:", m_path)
    print("Val overall/field:", report["val_metrics"]["overall_accuracy"], report["val_metrics"]["semantic_field_accuracy"])
    print("Unseen test overall/field:", report["unseen_test_metrics"]["overall_accuracy"], report["unseen_test_metrics"]["semantic_field_accuracy"])
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

