"""Preserved offline OCR engine with PaddleOCR, Tesseract fallback, EXIF orientation & token bounding boxes."""

from __future__ import annotations

import os
from importlib.util import find_spec
from pathlib import Path
from typing import Any

from app.extraction.layout_matcher import OcrTokenBox


def _prep_image(image_or_path: Any):
    from PIL import Image, ImageOps

    img = Image.open(image_or_path) if not hasattr(image_or_path, "size") else image_or_path
    img = ImageOps.exif_transpose(img)
    return img.convert("RGB")


class InternalOCREngine:
    """Initializes PaddleOCR once per worker and falls back to Tesseract (eng/guj/hin)."""

    def __init__(
        self,
        tesseract_cmd: str | None = None,
    ) -> None:
        self.tesseract_cmd = tesseract_cmd or os.environ.get(
            "TESSERACT_CMD", r"C:\Program Files\Tesseract-OCR\tesseract.exe"
        )
        self._paddle: Any = None
        self._paddle_checked = False
        os.environ.setdefault("FLAGS_use_mkldnn", "0")

    def is_paddle_available(self) -> bool:
        # The health endpoint asks whether the package is installed. Loading
        # the inference runtime belongs to the first recognition request.
        return find_spec("paddleocr") is not None

    def is_tesseract_available(self) -> bool:
        return os.path.exists(self.tesseract_cmd)

    def _get_paddle(self) -> Any | None:
        if self._paddle_checked:
            return self._paddle
        self._paddle_checked = True
        try:
            cache = Path(os.environ.get("PADDLE_PDX_CACHE_HOME", Path.home() / ".paddlex")) / "official_models"
            detector = cache / "PP-OCRv5_server_det"
            recognizer = cache / "en_PP-OCRv5_mobile_rec"
            if not all((model / "inference.pdiparams").is_file() for model in (detector, recognizer)):
                return None
            os.environ.setdefault("PADDLE_PDX_DISABLE_MODEL_SOURCE_CHECK", "True")
            from paddleocr import PaddleOCR  # type: ignore

            self._paddle = PaddleOCR(
                text_detection_model_name=detector.name,
                text_detection_model_dir=str(detector),
                text_recognition_model_name=recognizer.name,
                text_recognition_model_dir=str(recognizer),
                enable_mkldnn=False,
                use_doc_orientation_classify=False,
                use_doc_unwarping=False,
                use_textline_orientation=False,
            )
        except Exception:
            self._paddle = None
        return self._paddle

    def recognize_image(
        self,
        image_or_path: Any,
        lang: str = "eng",
        prefer_tesseract: bool = False,
    ) -> tuple[str, float | None, str, str | None]:
        txt, mean_conf, method, err, _tokens, _dims = self.recognize_image_with_boxes(
            image_or_path, lang=lang, prefer_tesseract=prefer_tesseract
        )
        return txt, mean_conf, method, err

    def recognize_image_with_boxes(
        self,
        image_or_path: Any,
        lang: str = "eng",
        prefer_tesseract: bool = False,
        sparse: bool = False,
        single_line: bool = False,
    ) -> tuple[str, float | None, str, str | None, list[OcrTokenBox], tuple[int, int] | None]:
        """Return (text, mean_confidence, method, error, token_boxes, (width, height))."""
        if lang == "eng" and not prefer_tesseract:
            paddle = self._get_paddle()
            if paddle is not None:
                try:
                    import numpy as np

                    img = _prep_image(image_or_path)
                    w, h = img.size
                    arr = np.array(img)
                    lines: list[str] = []
                    confs: list[float] = []
                    tokens: list[OcrTokenBox] = []
                    for page_res in paddle.predict(arr) or []:
                        texts = page_res.get("rec_texts", []) if hasattr(page_res, "get") else []
                        scores = page_res.get("rec_scores", []) if hasattr(page_res, "get") else []
                        boxes = page_res.get("rec_boxes", []) if hasattr(page_res, "get") else []
                        items: list[tuple[float, float, str, float | None, list[float] | None]] = []
                        for idx, t in enumerate(texts):
                            s = str(t).strip()
                            if not s:
                                continue
                            sc = float(scores[idx]) if idx < len(scores) else None
                            b = [float(v) for v in boxes[idx][:4]] if (idx < len(boxes) and len(boxes[idx]) >= 4) else None
                            y_key = b[1] if b else float(idx * 20)
                            x_key = b[0] if b else 0.0
                            items.append((y_key, x_key, s, sc, b))
                        # Enforce strict top-to-bottom, left-to-right reading order so labels always precede their values
                        items.sort(key=lambda it: (round(it[0] / 16.0), it[1]))
                        for _, _, s, sc, b in items:
                            lines.append(s)
                            if sc is not None:
                                confs.append(sc)
                            if b is not None:
                                tokens.append(OcrTokenBox(text=s, bbox=b, confidence=sc))
                    mean_conf = sum(confs) / len(confs) if confs else None
                    return "\n".join(lines), mean_conf, "paddleocr", None, tokens, (w, h)
                except Exception:
                    pass

        try:
            import pytesseract
            from pytesseract import Output

            if os.path.exists(self.tesseract_cmd):
                pytesseract.pytesseract.tesseract_cmd = self.tesseract_cmd
            img = _prep_image(image_or_path)
            w, h = img.size
            data = pytesseract.image_to_data(img, lang=lang, config="--psm 7" if single_line else "--psm 11" if sparse else "", output_type=Output.DICT)
            tokens = []
            confs: list[float] = []
            lines_map: dict[tuple[int, int, int], list[str]] = {}
            n = len(data.get("text", []))
            for i in range(n):
                word = str(data["text"][i] or "").strip()
                if not word:
                    continue
                conf_raw = float(data["conf"][i]) if str(data["conf"][i]).lstrip("-").isdigit() else -1.0
                conf_val = round(conf_raw / 100.0, 3) if conf_raw >= 0 else None
                if conf_val is not None:
                    confs.append(conf_val)
                x = float(data["left"][i])
                y = float(data["top"][i])
                bw = float(data["width"][i])
                bh = float(data["height"][i])
                tokens.append(OcrTokenBox(text=word, bbox=[x, y, x + bw, y + bh], confidence=conf_val))
                key = (int(data["block_num"][i]), int(data["par_num"][i]), int(data["line_num"][i]))
                lines_map.setdefault(key, []).append(word)

            txt = "\n".join(" ".join(ws) for ws in lines_map.values() if ws)
            if not txt.strip():
                txt = pytesseract.image_to_string(img, lang=lang)
            mean_conf = round(sum(confs) / len(confs), 3) if confs else None
            return txt, mean_conf, f"tesseract:{lang}", None, tokens, (w, h)
        except Exception as exc:
            return "", None, "ocr_unavailable", str(exc), [], None

    def recognize_crop_paddle(
        self,
        pil_img: Any,
        max_width: int = 900,
    ) -> tuple[str, float | None, str, str | None, list[OcrTokenBox], tuple[int, int] | None]:
        """Run fast targeted PaddleOCR on an already-cropped/resized region."""
        from app.preprocessing.image_ops import normalize_orientation_and_resize

        resized = normalize_orientation_and_resize(pil_img, max_width=max_width, max_height=1200)
        return self.recognize_image_with_boxes(resized, lang="eng", prefer_tesseract=False)
