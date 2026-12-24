"""Train & evaluate filename + content document classifier across unseen synthetic clients."""

from __future__ import annotations

import json
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "OCR-Service"))

from app.classification.document_classifier import classify_page  # noqa: E402
from app.classification.model_classifier import FilenameContentNaiveBayes  # noqa: E402


def _make_client_samples(idx: int) -> list[tuple[str, str, str, str]]:
    """Return [(client_id, filename, text, true_label)] with NO hardcoded real customer PII."""
    cid = f"client-{idx:02d}"
    firm = f"SYNTHETIC ENTERPRISE {idx} PVT" if idx % 2 else f"TEST AGRO TRADERS {idx}"
    prop = f"RAJESH {idx} PATEL" if idx % 3 else f"KAVITA {idx} SHAH"
    pan = f"ABCDE{1000 + idx}F"
    gstin = f"24{pan}1Z5"
    udyam = f"UDYAM-GJ-05-{1000000 + idx}"

    # Include clean filenames, typo filenames (CIRF/ADHAR/UDHYAM), duplicate suffixes, and misleading filenames
    crif_tok = "CIRF" if idx % 4 == 0 else "CRIF"
    adhar_tok = "ADHAR" if idx % 2 == 0 else "AADHAAR"
    udyam_tok = "UDHYAM" if idx % 5 == 0 else "UDYAM"
    suffix = " (1)" if idx % 3 == 0 else ""

    rows = [
        (cid, f"PAN_CARD_{prop}{suffix}.pdf", f"INCOME TAX DEPARTMENT\nGOVT OF INDIA\nPermanent Account Number\n{pan}\nName: {prop}\nFather's Name: MOHAN {idx} PATEL\nDOB: 12/05/1980", "PAN_CARD"),
        (cid, f"E_PAN_{prop}.pdf", f"e-Permanent Account Number\nProtean e-Gov\nPermanent Account Number\n{pan}\nName: {prop}\nFather's Name: MOHAN {idx} PATEL\nDOB: 12/05/1980", "PAN_CARD"),
        (cid, f"{adhar_tok}_FRONT_{prop}.pdf", f"Government of India\nUnique Identification Authority of India\nName: {prop}\nDOB: 12/05/1980\nXXXX XXXX {4000 + idx}", "AADHAAR_FRONT"),
        (cid, f"{adhar_tok}_PVC_{prop}.pdf", f"Unique Identification Authority of India\nIssue Date: 05/01/2023\nPrint Date: 06/01/2023\nYear of Birth: 1980\nXXXX XXXX {4000 + idx}", "AADHAAR_FRONT"),
        (cid, f"{adhar_tok}_BACK_{prop}.pdf", f"Unique Identification Authority of India\nAddress: S/O MOHAN, Plot {idx}, Station Road, Anand, Gujarat, 388001\nXXXX XXXX {4000 + idx}", "AADHAAR_BACK"),
        (cid, f"E_{adhar_tok}_LETTER_{prop}.pdf", f"Download Date: 12/02/2025\nEnrolment No: 1234/56789/01234\nAddress: Plot {idx}, Anand, Gujarat, 388001\nYour Aadhaar No: XXXX XXXX {4000 + idx}", "AADHAAR_BACK"),
        (cid, f"PAN_{adhar_tok}_{prop}{suffix}.pdf", f"INCOME TAX DEPARTMENT\nPermanent Account Number\n{pan}\nUnique Identification Authority of India\nAadhaar\nAddress: Plot {idx}, Anand, Gujarat", "COMBINED_PAN_AADHAAR"),
        (cid, f"{udyam_tok}_{firm}{suffix}.pdf", f"UDYAM REGISTRATION CERTIFICATE\nMinistry of Micro, Small and Medium Enterprises\n{udyam}\nName of Enterprise: {firm}\nDate of Incorporation / Registration: 01/04/2018\nNATIONAL INDUSTRY CLASSIFICATION CODE(S)\nNIC 5 Digit: 52101 - Warehousing", "UDYAM_CERTIFICATE"),
        (cid, f"GST_{firm}.pdf", f"FORM GST REG-06\nGoods and Services Tax\nGSTIN: {gstin}\nTrade Name, if any: {firm}\nAddress of Principal Place of Business: Plot {idx}, Gujarat\nPeriod of Validity\nFrom 01/07/2017", "GST_CERTIFICATE"),
        (cid, f"CIBIL_{firm}.pdf", f"TransUnion CIBIL\nCOMMERCIAL CREDIT INFORMATION REPORT\nREPORT ORDER DATE: 10-FEB-2026\nNAME: {firm}\nCIBIL Rank: CMR-4", "COMMERCIAL_CIBIL"),
        (cid, f"CIBIL_{prop}.html", f"TransUnion CIBIL\nConsumer Credit Information Report\nConsumer Name: {prop}\nCIBIL TRANSUNION SCORE: 765\nReport Date: 12/01/2026", "PERSONAL_CIBIL"),
        (cid, f"{crif_tok}_{firm}.pdf", f"CRIF High Mark\nCommercial\nFor {firm}\nCURRENT ACCOUNT\nLegal Constitution: PROPRIETORSHIP\nDate of Issue: 10-02-2026\nCRIF HM Score: 716", "COMMERCIAL_CRIF"),
        (cid, f"{crif_tok}_{prop}.pdf", f"CRIF High Mark\nFor {prop}\nDOB/Age: 12-05-1980\nGender: MALE\nCRIF HM Score(S): NA\nAccount Summary\nGroup Account Summary", "PERSONAL_CRIF"),
        (cid, f"AUDIT_FY25_{firm}.pdf", f"Independent Auditor's Report\nForm No. 3CB\nBalance Sheet\nName of Assessee: {firm}\nFinancial Year: 2024-25", "AUDIT_REPORT"),
        (cid, f"ITR_25_26_{prop}.pdf", f"Indian Income Tax Return\nITR-3\nAssessment Year: 2025-26\nName of Assessee: {prop}", "ITR"),
        (cid, f"SALES_REG_{firm}.pdf", f"Sales Register\nFirm Name: {firm}\nTotal Sales: 1,50,000\nInvoice No", "SALES_REGISTER"),
        (cid, f"NOTES_{idx}.txt", f"General office correspondence memo number {idx} regarding scheduling and courier receipt.", "UNKNOWN"),
    ]

    # Inject renamed/misleading filename edge cases on held-out and training clients (every 4th client)
    if idx % 4 == 1:
        rows.append((cid, f"SCAN_00{idx}_MISC.pdf", f"FORM GST REG-06\nGoods and Services Tax\nGSTIN: {gstin}\nTrade Name: {firm}\nPeriod of Validity From 01/07/2017", "GST_CERTIFICATE"))
        rows.append((cid, f"WRONG_CIBIL_{prop}.pdf", f"CRIF High Mark\nPERFORM Consumer Credit Report\nName: {prop}\nGender: FEMALE\nCRIF Score: 730", "PERSONAL_CRIF"))
    return rows


def main() -> int:
    all_clients = [f"client-{i:02d}" for i in range(1, 25)]
    train_clients = set(all_clients[:15])
    val_clients = set(all_clients[15:19])
    test_clients = set(all_clients[19:])  # Strictly unseen held-out clients

    dataset = []
    for i in range(1, 25):
        dataset.extend(_make_client_samples(i))

    train_set = [(fn, txt, lbl) for cid, fn, txt, lbl in dataset if cid in train_clients]
    val_set = [(fn, txt, lbl) for cid, fn, txt, lbl in dataset if cid in val_clients]
    test_set = [(fn, txt, lbl) for cid, fn, txt, lbl in dataset if cid in test_clients]

    model = FilenameContentNaiveBayes()
    model.fit(train_set, alpha=0.5)

    def eval_split(rows: list[tuple[str, str, str]]):
        correct_nb = 0
        correct_rules = 0
        per_class: dict[str, dict[str, int]] = {}
        for fn, txt, true_lbl in rows:
            pred_nb, _ = model.predict(fn, txt)
            cls = classify_page(txt, 1, filename=fn)
            pred_rule = cls.documentType
            # Normalize legacy aliases when comparing rules baseline
            if true_lbl in ("AADHAAR_FRONT", "AADHAAR_BACK") and pred_rule == "AADHAAR_CARD":
                correct_rules += 1
            elif true_lbl == "ITR" and pred_rule == "INCOME_TAX_RETURN":
                correct_rules += 1
            elif pred_rule == true_lbl:
                correct_rules += 1
            if pred_nb == true_lbl:
                correct_nb += 1
            st = per_class.setdefault(true_lbl, {"total": 0, "correct": 0})
            st["total"] += 1
            if pred_nb == true_lbl:
                st["correct"] += 1
        n = len(rows)
        return {
            "total": n,
            "model_correct": correct_nb,
            "model_accuracy": round(correct_nb / n, 4),
            "baseline_rules_accuracy": round(correct_rules / n, 4),
            "per_class": per_class,
        }

    val_metrics = eval_split(val_set)
    test_metrics = eval_split(test_set)

    model_path = ROOT / "ML" / "models" / "filename_doc_classifier.json"
    saved = False
    if test_metrics["model_accuracy"] >= test_metrics["baseline_rules_accuracy"]:
        model.save(model_path)
        saved = True

    report = {
        "model_type": "FilenameContentMultinomialNaiveBayes",
        "split_strategy": "strict_client_id_holdout (zero client leakage)",
        "train_clients": len(train_clients),
        "val_clients": len(val_clients),
        "unseen_test_clients": len(test_clients),
        "train_samples": len(train_set),
        "val_metrics": val_metrics,
        "unseen_test_metrics": test_metrics,
        "model_saved": saved,
        "model_path": str(model_path.relative_to(ROOT)) if saved else None,
        "synthetic_corpus_note": "Trained strictly on generalized synthetic multi-client fixtures; zero customer PII included.",
    }
    out_path = ROOT / "ML" / "registry" / "classifier_eval_report.json"
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(json.dumps(report, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

