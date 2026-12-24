"""Read local PDF samples once per content hash. Output counts only, never document values."""
from __future__ import annotations

import argparse
from collections import Counter
from contextlib import closing
import hashlib
import json
import logging
from pathlib import Path
import sys
import warnings

import pypdfium2 as pdfium
import pytesseract

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from app.classification.document_classifier import classify_page_text
from app.extractors.extractor import extract_page_bundle


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("directory", type=Path)
    parser.add_argument("--name-contains", default="")
    args = parser.parse_args()
    logging.disable(logging.CRITICAL)
    warnings.filterwarnings("ignore")
    files, pages, present = set(), Counter(), Counter()
    for path in sorted(args.directory.rglob("*.pdf")):
        if args.name_contains.casefold() not in path.name.casefold():
            continue
        digest = hashlib.sha256(path.read_bytes()).digest()
        if digest in files:
            continue
        files.add(digest)
        fields = set()
        try:
            with pdfium.PdfDocument(path) as doc:
                for n in range(len(doc)):
                    with closing(doc[n]) as page, closing(page.get_textpage()) as textpage:
                        text = textpage.get_text_bounded()
                        if len(text.strip()) < 50:
                            image = page.render(scale=300 / 72).to_pil()
                            text = pytesseract.image_to_string(image, lang="eng", timeout=60)
                            pages["ocr"] += 1
                        else:
                            pages["native"] += 1
                        kind = classify_page_text(text, path.name)
                        bundle = extract_page_bundle(kind, text, n + 1, filename=path.name)
                        fields.update(c.semanticField for c in bundle.candidates if c.value)
        except Exception as exc:
            pages["failed_" + type(exc).__name__] += 1
        present.update(fields)
    print(json.dumps({"unique_pdfs": len(files), "pages": pages, "files_with_candidate": present}, sort_keys=True))


if __name__ == "__main__":
    main()

