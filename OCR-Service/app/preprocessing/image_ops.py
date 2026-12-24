"""OpenCV image preprocessing: orientation, deskew, perspective, card segmentation, CLAHE & DOB variants."""

from __future__ import annotations

from dataclasses import dataclass
import os
import re
from typing import Any


@dataclass(frozen=True)
class CardRegion:
    bbox: tuple[int, int, int, int]
    norm_bbox: list[float]
    image: Any


def normalize_orientation_and_resize(pil_img: Any, max_width: int = 1100, max_height: int = 1500) -> Any:
    from PIL import Image, ImageOps

    img = Image.open(pil_img) if not hasattr(pil_img, "size") else pil_img
    img = ImageOps.exif_transpose(img).convert("RGB")
    if img.width > max_width or img.height > max_height:
        copy = img.copy()
        copy.thumbnail((max_width, max_height))
        return copy
    return img


def detect_and_fix_orientation(pil_img: Any, tesseract_cmd: str | None = None) -> tuple[Any, int]:
    """Detect 90/180/270 rotation using EXIF + Tesseract OSD (only rotates when confidence >= 3.0)."""
    from PIL import ImageOps

    img = ImageOps.exif_transpose(pil_img).convert("RGB")
    try:
        import pytesseract

        if tesseract_cmd:
            pytesseract.pytesseract.tesseract_cmd = tesseract_cmd
        elif os.path.exists(r"C:\Program Files\Tesseract-OCR\tesseract.exe"):
            pytesseract.pytesseract.tesseract_cmd = r"C:\Program Files\Tesseract-OCR\tesseract.exe"

        osd = pytesseract.image_to_osd(img, config="--psm 0")
        rot_m = re.search(r"Rotate:\s*(\d+)", osd)
        conf_m = re.search(r"Orientation confidence:\s*([0-9.]+)", osd)
        angle = int(rot_m.group(1)) if rot_m else 0
        conf = float(conf_m.group(1)) if conf_m else 0.0
        if conf >= 3.0 and angle in {90, 180, 270}:
            return img.rotate(-angle, expand=True), angle
    except Exception:
        pass
    return img, 0


def deskew_image(pil_img: Any) -> Any:
    """Deskew mild angular tilt (0.8°..12°) without cropping or distorting straight pages."""
    try:
        import cv2
        import numpy as np
        from PIL import Image

        rgb = np.array(pil_img.convert("RGB"))
        gray = cv2.cvtColor(rgb, cv2.COLOR_RGB2GRAY)
        inv = cv2.threshold(gray, 0, 255, cv2.THRESH_BINARY_INV + cv2.THRESH_OTSU)[1]
        coords = np.column_stack(np.where(inv > 0))
        if len(coords) < 200:
            return pil_img
        rect = cv2.minAreaRect(coords)
        angle = rect[-1]
        if angle < -45:
            angle = -(90 + angle)
        else:
            angle = -angle
        if abs(angle) < 0.8 or abs(angle) > 12.0:
            return pil_img
        h, w = rgb.shape[:2]
        mat = cv2.getRotationMatrix2D((w // 2, h // 2), angle, 1.0)
        rotated = cv2.warpAffine(rgb, mat, (w, h), flags=cv2.INTER_CUBIC, borderMode=cv2.BORDER_REPLICATE)
        return Image.fromarray(rotated)
    except Exception:
        return pil_img


def _order_quad_points(pts: Any) -> Any:
    import numpy as np

    rect = np.zeros((4, 2), dtype="float32")
    s = pts.sum(axis=1)
    rect[0] = pts[np.argmin(s)]
    rect[2] = pts[np.argmax(s)]
    diff = np.diff(pts, axis=1)
    rect[1] = pts[np.argmin(diff)]
    rect[3] = pts[np.argmax(diff)]
    return rect


def perspective_correct_card(pil_img: Any) -> Any:
    """Warp clean 4-corner card contour (15%..92% area); preserves original when no clean quad exists."""
    try:
        import cv2
        import numpy as np
        from PIL import Image

        rgb = np.array(pil_img.convert("RGB"))
        h, w = rgb.shape[:2]
        page_area = float(h * w)
        gray = cv2.cvtColor(rgb, cv2.COLOR_RGB2GRAY)
        blurred = cv2.GaussianBlur(gray, (5, 5), 0)
        edges = cv2.Canny(blurred, 50, 150)
        edges = cv2.dilate(edges, np.ones((3, 3), np.uint8), iterations=1)
        contours, _ = cv2.findContours(edges, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
        contours = sorted(contours, key=cv2.contourArea, reverse=True)[:8]

        for cnt in contours:
            area = cv2.contourArea(cnt)
            if area < 0.15 * page_area or area > 0.92 * page_area:
                continue
            peri = cv2.arcLength(cnt, True)
            approx = cv2.approxPolyDP(cnt, 0.02 * peri, True)
            if len(approx) == 4:
                rect = _order_quad_points(approx.reshape(4, 2).astype("float32"))
                (tl, tr, br, bl) = rect
                max_w = int(max(np.linalg.norm(br - bl), np.linalg.norm(tr - tl)))
                max_h = int(max(np.linalg.norm(tr - br), np.linalg.norm(tl - bl)))
                if max_w < 100 or max_h < 60:
                    continue
                ratio = max(max_w / max_h, max_h / max_w)
                if not (1.1 <= ratio <= 2.4):
                    continue
                dst = np.array([[0, 0], [max_w - 1, 0], [max_w - 1, max_h - 1], [0, max_h - 1]], dtype="float32")
                m = cv2.getPerspectiveTransform(rect, dst)
                warped = cv2.warpPerspective(rgb, m, (max_w, max_h))
                return Image.fromarray(warped)
    except Exception:
        pass
    return pil_img


def _box_overlap_ratio(a: tuple[int, int, int, int], b: tuple[int, int, int, int]) -> float:
    ix1, iy1 = max(a[0], b[0]), max(a[1], b[1])
    ix2, iy2 = min(a[2], b[2]), min(a[3], b[3])
    if ix2 <= ix1 or iy2 <= iy1:
        return 0.0
    inter = float((ix2 - ix1) * (iy2 - iy1))
    area_a = float((a[2] - a[0]) * (a[3] - a[1]))
    area_b = float((b[2] - b[0]) * (b[3] - b[1]))
    return inter / max(1.0, min(area_a, area_b))


def detect_card_regions(pil_img: Any, min_area_ratio: float = 0.08, max_cards: int = 4) -> list[CardRegion]:
    """Detect separate card boundaries on multi-card pages; falls back safely to 1 full-page region."""
    w, h = pil_img.size
    full_region = CardRegion(bbox=(0, 0, w, h), norm_bbox=[0.0, 0.0, 1.0, 1.0], image=pil_img)
    try:
        import cv2
        import numpy as np

        rgb = np.array(pil_img.convert("RGB"))
        gray = cv2.cvtColor(rgb, cv2.COLOR_RGB2GRAY)
        blurred = cv2.GaussianBlur(gray, (5, 5), 0)
        edges = cv2.Canny(blurred, 40, 140)
        kernel = cv2.getStructuringElement(cv2.MORPH_RECT, (15, 15))
        closed = cv2.morphologyEx(edges, cv2.MORPH_CLOSE, kernel, iterations=2)
        contours, _ = cv2.findContours(closed, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)

        page_area = float(w * h)
        raw_boxes: list[tuple[int, int, int, int]] = []
        for cnt in contours:
            x, y, cw, ch = cv2.boundingRect(cnt)
            c_area = float(cw * ch)
            if c_area < min_area_ratio * page_area or c_area > 0.85 * page_area:
                continue
            aspect = max(cw / max(1, ch), ch / max(1, cw))
            if not (1.05 <= aspect <= 2.6):
                continue
            pad_x, pad_y = int(0.015 * w), int(0.015 * h)
            box = (max(0, x - pad_x), max(0, y - pad_y), min(w, x + cw + pad_x), min(h, y + ch + pad_y))
            raw_boxes.append(box)

        # Keep largest non-overlapping boxes
        raw_boxes.sort(key=lambda b: (b[2] - b[0]) * (b[3] - b[1]), reverse=True)
        selected: list[tuple[int, int, int, int]] = []
        for box in raw_boxes:
            if any(_box_overlap_ratio(box, prev) > 0.35 for prev in selected):
                continue
            selected.append(box)
            if len(selected) >= max_cards:
                break

        if len(selected) >= 2:
            selected.sort(key=lambda b: (b[1] // max(1, h // 8), b[0]))
            return [
                CardRegion(
                    bbox=b,
                    norm_bbox=[round(b[0] / w, 4), round(b[1] / h, 4), round(b[2] / w, 4), round(b[3] / h, 4)],
                    image=pil_img.crop(b),
                )
                for b in selected
            ]
    except Exception:
        pass
    return [full_region]


def enhance_for_ocr(pil_img: Any, adaptive: bool = False) -> Any:
    """Apply OpenCV grayscale + CLAHE contrast enhancement + noise removal for noisy scans."""
    import cv2
    import numpy as np
    from PIL import Image

    rgb = np.array(pil_img.convert("RGB"))
    gray = cv2.cvtColor(rgb, cv2.COLOR_RGB2GRAY)
    denoised = cv2.fastNlMeansDenoising(gray, None, h=6, templateWindowSize=7, searchWindowSize=21)
    clahe = cv2.createCLAHE(clipLimit=2.0, tileGridSize=(8, 8)).apply(denoised)
    if adaptive:
        clahe = cv2.adaptiveThreshold(clahe, 255, cv2.ADAPTIVE_THRESH_GAUSSIAN_C, cv2.THRESH_BINARY, 25, 11)
    return Image.fromarray(clahe).convert("RGB")


def generate_ocr_variants(pil_img: Any) -> dict[str, Any]:
    """Generate the 6 targeted image variants required for DOB & low-confidence OCR consensus."""
    import cv2
    import numpy as np
    from PIL import Image

    base = pil_img.convert("RGB")
    rgb = np.array(base)
    gray = cv2.cvtColor(rgb, cv2.COLOR_RGB2GRAY)
    clahe = cv2.createCLAHE(clipLimit=2.5, tileGridSize=(8, 8)).apply(gray)
    denoised = cv2.fastNlMeansDenoising(gray, None, h=7, templateWindowSize=7, searchWindowSize=21)
    adaptive = cv2.adaptiveThreshold(denoised, 255, cv2.ADAPTIVE_THRESH_GAUSSIAN_C, cv2.THRESH_BINARY, 25, 11)
    enlarged = base.resize((max(1, base.width * 2), max(1, base.height * 2)), Image.Resampling.BICUBIC)

    return {
        "original": base,
        "grayscale": Image.fromarray(gray).convert("RGB"),
        "contrast_enhanced": Image.fromarray(clahe).convert("RGB"),
        "adaptive_threshold": Image.fromarray(adaptive).convert("RGB"),
        "noise_reduced": Image.fromarray(denoised).convert("RGB"),
        "enlarged_2x": enlarged,
    }


def crop_normalized_band(
    pil_img: Any,
    y_start_ratio: float,
    y_end_ratio: float,
    x_start_ratio: float = 0.0,
    x_end_ratio: float = 1.0,
) -> Any:
    """Crop a resolution-independent normalized box [x1, y1, x2, y2] in [0..1]."""
    w, h = pil_img.size
    box = (
        max(0, int(w * x_start_ratio)),
        max(0, int(h * y_start_ratio)),
        min(w, int(w * x_end_ratio)),
        min(h, int(h * y_end_ratio)),
    )
    return pil_img.crop(box)
