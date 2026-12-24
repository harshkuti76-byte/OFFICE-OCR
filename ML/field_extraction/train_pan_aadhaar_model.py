"""Train & evaluate PanAadhaarTokenFieldModel on 32 strictly client-isolated synthetic clients."""

from __future__ import annotations

import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "OCR-Service"))

from app.inference.pan_aadhaar_field_model import (  # noqa: E402
    PanAadhaarTokenFieldModel,
    SEMANTIC_LABELS,
    extract_line_features,
)


def _client_documents(idx: int) -> list[tuple[str, str, str, list[tuple[str, str, list[float] | None]]]]:
    """Return [(client_id, template_id, filename_hint, [(line, label, norm_box)])]."""
    cid = f"pan-aadhaar-client-{idx:02d}"
    pan = f"ABCDX{2000 + idx}K"
    dob = f"{10 + (idx % 18):02d}/0{(idx % 9) + 1}/{1965 + (idx % 30)}"
    pin = f"{360000 + idx * 111}"
    aad = f"{2345 + idx} {6789 + idx} {4100 + idx}"
    masked = f"XXXX XXXX {4100 + idx}"
    name_tok = f"OWNER{idx} PATEL" if idx % 2 else f"SYNTHETIC OWNER {idx} PATEL"
    father_tok = f"FATHER{idx} BHAI" if idx % 2 else f"SYNTHETIC FATHER {idx} BHAI"
    state = "GUJARAT" if idx % 2 else "MAHARASHTRA"
    city = "MAHUVA" if idx % 2 else "PUNE"
    dist = "BHAVNAGAR" if idx % 2 else "PUNE"

    docs: list[tuple[str, str, str, list[tuple[str, str, list[float] | None]]]] = [
        # 1. Old physical PAN
        (
            cid,
            "pan_old_v1",
            "pan",
            [
                ("INCOME TAX DEPARTMENT", "O", [0.05, 0.04, 0.90, 0.14]),
                ("GOVT. OF INDIA", "O", [0.55, 0.04, 0.95, 0.14]),
                (name_tok, "PAN_CARDHOLDER_NAME", [0.05, 0.24, 0.68, 0.34]),
                (father_tok, "PAN_FATHER_NAME", [0.05, 0.38, 0.68, 0.48]),
                (dob, "PAN_DOB", [0.05, 0.52, 0.45, 0.62]),
                ("Permanent Account Number", "O", [0.05, 0.64, 0.60, 0.72]),
                (pan, "PAN_NUMBER", [0.05, 0.72, 0.52, 0.80]),
            ],
        ),
        # 2. New QR PAN
        (
            cid,
            "pan_new_v1",
            "pan",
            [
                ("INCOME TAX DEPARTMENT", "O", [0.05, 0.04, 0.92, 0.14]),
                ("Permanent Account Number Card", "O", [0.22, 0.18, 0.64, 0.26]),
                (pan, "PAN_NUMBER", [0.24, 0.26, 0.60, 0.34]),
                ("Name", "O", [0.05, 0.36, 0.30, 0.42]),
                (name_tok, "PAN_CARDHOLDER_NAME", [0.05, 0.42, 0.60, 0.50]),
                ("Father's Name", "O", [0.05, 0.52, 0.35, 0.58]),
                (father_tok, "PAN_FATHER_NAME", [0.05, 0.58, 0.60, 0.66]),
                ("Date of Birth", "O", [0.05, 0.68, 0.35, 0.74]),
                (dob, "PAN_DOB", [0.05, 0.74, 0.44, 0.80]),
            ],
        ),
        # 3. Digital e-PAN
        (
            cid,
            "epan_v1",
            "pan",
            [
                ("e-Permanent Account Number", "O", [0.08, 0.06, 0.85, 0.15]),
                (pan, "PAN_NUMBER", [0.12, 0.28, 0.48, 0.36]),
                (f"Name: {name_tok}", "PAN_CARDHOLDER_NAME", [0.10, 0.44, 0.60, 0.52]),
                (f"Father's Name: {father_tok}", "PAN_FATHER_NAME", [0.10, 0.56, 0.60, 0.64]),
                (f"DOB: {dob}", "PAN_DOB", [0.10, 0.68, 0.46, 0.76]),
            ],
        ),
        # 4. Aadhaar Front (full DOB + unmasked)
        (
            cid,
            "aadhaar_front_v1",
            "aadhaar",
            [
                ("Government of India", "O", [0.10, 0.05, 0.90, 0.15]),
                (f"Name: {name_tok}", "AADHAAR_CARDHOLDER_NAME", [0.30, 0.24, 0.80, 0.36]),
                (f"DOB: {dob}", "AADHAAR_DOB", [0.30, 0.42, 0.76, 0.52]),
                ("MALE" if idx % 2 else "FEMALE", "O", [0.30, 0.56, 0.60, 0.64]),
                (aad, "AADHAAR_NUMBER", [0.20, 0.74, 0.80, 0.88]),
            ],
        ),
        # 5. Aadhaar Back (Address + City + District + State + PIN)
        (
            cid,
            "aadhaar_back_v1",
            "aadhaar",
            [
                ("Unique Identification Authority of India", "O", [0.05, 0.04, 0.95, 0.14]),
                ("Address:", "O", [0.06, 0.20, 0.40, 0.28]),
                (f"S/O {father_tok}, Plot {idx}, Station Road", "AADHAAR_ADDRESS", [0.06, 0.28, 0.64, 0.40]),
                (f"City: {city}", "ADDRESS_CITY", [0.06, 0.40, 0.60, 0.48]),
                (f"Dist: {dist}", "ADDRESS_DISTRICT", [0.06, 0.48, 0.60, 0.56]),
                (f"{state}", "ADDRESS_STATE", [0.06, 0.56, 0.48, 0.64]),
                (f"{pin}", "ADDRESS_PINCODE", [0.06, 0.64, 0.34, 0.72]),
                (masked if idx % 3 == 0 else aad, "AADHAAR_NUMBER", [0.18, 0.76, 0.80, 0.88]),
            ],
        ),
        # 6. Aadhaar PVC (Issue Date excluded!)
        (
            cid,
            "aadhaar_pvc_v1",
            "aadhaar",
            [
                ("Unique Identification Authority of India", "O", [0.05, 0.04, 0.95, 0.14]),
                ("Issue Date: 05/01/2023", "O", [0.04, 0.20, 0.22, 0.45]),
                ("Print Date: 07/01/2023", "O", [0.04, 0.46, 0.22, 0.65]),
                (f"Year of Birth: {1965 + (idx % 30)}", "AADHAAR_YEAR_OF_BIRTH", [0.30, 0.40, 0.76, 0.52]),
                ("VID: 9123 4567 8901 2345", "O", [0.22, 0.86, 0.82, 0.95]),
                (aad, "AADHAAR_NUMBER", [0.20, 0.72, 0.82, 0.84]),
            ],
        ),
        # 7. Aadhaar Letter (Gujarati/Hindi variants + EID excluded)
        (
            cid,
            "aadhaar_letter_v1",
            "aadhaar",
            [
                ("Enrolment No: 1234/56789/01234", "O", [0.06, 0.10, 0.72, 0.18]),
                ("નામ: રાજેશ પટેલ" if idx % 2 else "नाम: रमेश शर्मा", "AADHAAR_CARDHOLDER_NAME", [0.10, 0.26, 0.58, 0.34]),
                ("સરનામું: મહુવા, ભાવનગર, ગુજરાત, 364290" if idx % 2 else "पता: पुणे, महाराष्ट्र, 411001", "AADHAAR_ADDRESS", [0.08, 0.36, 0.60, 0.48]),
                (aad, "AADHAAR_NUMBER", [0.20, 0.66, 0.76, 0.76]),
            ],
        ),
        # 8. Digital e-Aadhaar (Download Date excluded)
        (
            cid,
            "eaadhaar_v1",
            "aadhaar",
            [
                ("Download Date: 15/02/2025", "O", [0.06, 0.08, 0.50, 0.14]),
                (f"Name: {name_tok}", "AADHAAR_CARDHOLDER_NAME", [0.10, 0.62, 0.48, 0.70]),
                (f"DOB: {dob}", "AADHAAR_DOB", [0.10, 0.70, 0.46, 0.78]),
                (masked, "AADHAAR_NUMBER", [0.12, 0.82, 0.88, 0.92]),
            ],
        ),
    ]
    return docs


def main() -> int:
    clients = list(range(1, 33))
    train_ids = {f"pan-aadhaar-client-{i:02d}" for i in clients[:20]}
    val_ids = {f"pan-aadhaar-client-{i:02d}" for i in clients[20:25]}
    test_ids = {f"pan-aadhaar-client-{i:02d}" for i in clients[25:]}  # Strictly unseen 7 held-out clients

    train_samples: list[tuple[list[str], str]] = []
    val_samples: list[tuple[list[str], str]] = []
    test_samples: list[tuple[list[str], str]] = []

    for i in clients:
        for cid, tpl_id, fn_hint, rows in _client_documents(i):
            lines = [r[0] for r in rows]
            boxes = [r[2] for r in rows]
            for line_idx, (_, label, box) in enumerate(rows):
                feats = extract_line_features(lines, line_idx, template_id=tpl_id, filename_hint=fn_hint, norm_box=box)
                item = (feats, label)
                if cid in train_ids:
                    train_samples.append(item)
                elif cid in val_ids:
                    val_samples.append(item)
                else:
                    test_samples.append(item)

    model = PanAadhaarTokenFieldModel()
    model.fit(train_samples, alpha=0.5)
    model_path = model.save()

    def eval_split(split_rows: list[tuple[list[str], str]]) -> dict:
        correct = 0
        per_label: dict[str, dict[str, int]] = {}
        for feats, true_lbl in split_rows:
            pred, _ = model.predict(feats)
            st = per_label.setdefault(true_lbl, {"total": 0, "correct": 0})
            st["total"] += 1
            if pred == true_lbl:
                correct += 1
                st["correct"] += 1
        non_o = [k for k in SEMANTIC_LABELS if k != "O" and k in per_label]
        field_tot = sum(per_label[k]["total"] for k in non_o)
        field_cor = sum(per_label[k]["correct"] for k in non_o)
        return {
            "total_tokens": len(split_rows),
            "overall_correct": correct,
            "overall_accuracy": round(correct / max(1, len(split_rows)), 4),
            "semantic_field_total": field_tot,
            "semantic_field_correct": field_cor,
            "semantic_field_accuracy": round(field_cor / max(1, field_tot), 4),
            "per_label": per_label,
        }

    report = {
        "model_version": model.version,
        "split_strategy": "strict_client_id_holdout (zero client leakage)",
        "train_clients": len(train_ids),
        "val_clients": len(val_ids),
        "unseen_test_clients": len(test_ids),
        "train_tokens": len(train_samples),
        "vocab_size": len(model.vocab),
        "val_metrics": eval_split(val_samples),
        "unseen_test_metrics": eval_split(test_samples),
    }

    report_path = ROOT / "ML" / "registry" / "pan_aadhaar_eval_report.json"
    report_path.parent.mkdir(parents=True, exist_ok=True)
    report_path.write_text(json.dumps(report, indent=2), encoding="utf-8")
    print("Saved PAN/Aadhaar semantic model:", model_path)
    print("Saved evaluation report:", report_path)
    print("Val accuracy:", report["val_metrics"]["overall_accuracy"], "Field accuracy:", report["val_metrics"]["semantic_field_accuracy"])
    print("Unseen test accuracy:", report["unseen_test_metrics"]["overall_accuracy"], "Field accuracy:", report["unseen_test_metrics"]["semantic_field_accuracy"])
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

