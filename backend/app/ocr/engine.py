"""Offline OCR engine wrapper (PaddleOCR primary, Tesseract fallback, zero external APIs)."""

from __future__ import annotations

import os
from typing import Any

from backend.app.schemas.ocr import TextBlock


class OfflineOCREngine:
    """Lazy-loaded offline OCR engine supporting PaddleOCR (v3.x and v2.x) and Tesseract."""

    def __init__(self, ocr_lang: str = "eng") -> None:
        self.ocr_lang = ocr_lang or os.getenv("OCR_LANG", "eng")
        self._paddle: Any = None
        self._paddle_checked = False

    def _get_paddle(self) -> Any | None:
        if self._paddle_checked:
            return self._paddle
        self._paddle_checked = True
        try:
            from paddleocr import PaddleOCR  # type: ignore

            try:
                # PaddleOCR 3.x / PaddleX API
                self._paddle = PaddleOCR(lang="en")
            except TypeError:
                # Legacy PaddleOCR 2.x API
                self._paddle = PaddleOCR(use_angle_cls=True, lang="en", show_log=False)
        except Exception:
            self._paddle = None
        return self._paddle

    def recognize_image(self, image_or_path: Any) -> tuple[str, list[TextBlock], float | None, str, str | None]:
        """Return (text, blocks, mean_confidence, method, error) for an image path or PIL Image."""
        paddle = self._get_paddle()
        if paddle is not None:
            try:
                import numpy as np
                from PIL import Image

                img = Image.open(image_or_path) if not hasattr(image_or_path, "size") else image_or_path
                arr = np.array(img.convert("RGB"))
                blocks: list[TextBlock] = []
                lines: list[str] = []
                confs: list[float] = []

                if hasattr(paddle, "predict"):
                    # PaddleOCR 3.x returns OCRResult dict-like objects with rec_texts, rec_scores, rec_boxes
                    for page_res in paddle.predict(arr) or []:
                        texts = page_res.get("rec_texts", []) if hasattr(page_res, "get") else []
                        scores = page_res.get("rec_scores", []) if hasattr(page_res, "get") else []
                        boxes = page_res.get("rec_boxes", []) if hasattr(page_res, "get") else []
                        for idx, txt in enumerate(texts):
                            txt_str = str(txt).strip()
                            if not txt_str:
                                continue
                            conf = float(scores[idx]) if idx < len(scores) else None
                            bbox = [float(v) for v in boxes[idx]] if idx < len(boxes) else None
                            blocks.append(TextBlock(text=txt_str, bbox=bbox, confidence=conf))
                            lines.append(txt_str)
                            if conf is not None:
                                confs.append(conf)
                else:
                    raw = paddle.ocr(arr, cls=True)
                    for page_items in raw or []:
                        for item in page_items or []:
                            bbox_raw, (txt, conf) = item
                            flat_bbox = [float(coord) for pt in bbox_raw for coord in pt]
                            blocks.append(TextBlock(text=str(txt), bbox=flat_bbox, confidence=float(conf)))
                            lines.append(str(txt))
                            confs.append(float(conf))

                mean_conf = sum(confs) / len(confs) if confs else None
                return "\n".join(lines), blocks, mean_conf, "paddleocr", None
            except Exception:
                pass

        try:
            import pytesseract
            from PIL import Image

            img = Image.open(image_or_path) if not hasattr(image_or_path, "size") else image_or_path
            txt = pytesseract.image_to_string(img, lang=self.ocr_lang)
            blocks = [TextBlock(text=line.strip()) for line in txt.splitlines() if line.strip()]
            return txt, blocks, None, "tesseract", None
        except Exception as exc:
            return "", [], None, "ocr_unavailable", f"Offline OCR unavailable: {exc}"
