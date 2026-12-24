"""Resolution-independent OCR bounding-box proximity & regional positional matchers."""

from __future__ import annotations

from dataclasses import dataclass


@dataclass(frozen=True)
class OcrTokenBox:
    text: str
    bbox: list[float]  # [x1, y1, x2, y2]
    confidence: float | None = None


def _center(bbox: list[float]) -> tuple[float, float]:
    return ((bbox[0] + bbox[2]) / 2.0, (bbox[1] + bbox[3]) / 2.0)


def _in_region(bbox: list[float], page_dims: tuple[int, int] | None, region: str | None) -> bool:
    if not region or not page_dims or page_dims[0] <= 0 or page_dims[1] <= 0:
        return True
    w, h = page_dims
    cx, cy = _center(bbox)
    nx, ny = cx / w, cy / h
    if region == "UPPER":
        return ny <= 0.45
    if region == "UPPER_RIGHT":
        return ny <= 0.45 and nx >= 0.45
    if region == "LOWER":
        return ny >= 0.55
    return True


def reconstruct_lines_from_tokens(tokens: list[OcrTokenBox], y_tolerance: float = 12.0) -> list[list[OcrTokenBox]]:
    """Group OCR tokens into visual reading-order lines sorted top-to-bottom, left-to-right."""
    if not tokens:
        return []
    ordered = sorted(tokens, key=lambda t: (_center(t.bbox)[1], t.bbox[0]))
    lines: list[list[OcrTokenBox]] = []
    for tok in ordered:
        _, cy = _center(tok.bbox)
        placed = False
        for ln in reversed(lines[-5:]):
            _, lcy = _center(ln[0].bbox)
            if abs(cy - lcy) <= y_tolerance:
                ln.append(tok)
                placed = True
                break
        if not placed:
            lines.append([tok])
    for ln in lines:
        ln.sort(key=lambda t: t.bbox[0])
    return lines


def find_value_near_label(
    tokens: list[OcrTokenBox],
    label_keywords: tuple[str, ...],
    max_dx: float = 420.0,
    max_dy: float = 35.0,
) -> tuple[str, list[float], float | None, str] | None:
    """Find nearest right/below value token box for a matching single-token label."""
    for tok in tokens:
        low = tok.text.strip().lower()
        if not any(kw.lower() in low for kw in label_keywords):
            continue
        lx1, ly1, lx2, ly2 = tok.bbox
        _, lcy = _center(tok.bbox)
        best_tok: OcrTokenBox | None = None
        best_dist = float("inf")
        for cand in tokens:
            if cand is tok or not cand.text.strip():
                continue
            cx1, cy1, cx2, cy2 = cand.bbox
            _, ccy = _center(cand.bbox)
            same_row_right = abs(ccy - lcy) <= max_dy and cx1 >= lx2 - 5
            directly_below = (0 < cy1 - ly2 <= max_dy * 1.6) and abs(cx1 - lx1) <= 120.0
            if same_row_right or directly_below:
                dist = abs(cx1 - lx2) + abs(ccy - lcy) * 2.0
                if dist <= max_dx and dist < best_dist:
                    best_dist = dist
                    best_tok = cand
        if best_tok is not None:
            return (
                best_tok.text.strip(),
                best_tok.bbox,
                best_tok.confidence,
                f"{tok.text.strip()} -> {best_tok.text.strip()}",
            )
    return None


def find_value_by_position(
    tokens: list[OcrTokenBox],
    label_phrases: tuple[str, ...],
    page_dims: tuple[int, int] | None = None,
    region: str | None = None,
) -> tuple[str, list[float], float | None, str] | None:
    """Multi-word phrase label matcher using bounding-box lines and relative page region."""
    if not tokens:
        return None
    lines = reconstruct_lines_from_tokens(tokens)
    w = float(page_dims[0]) if page_dims and page_dims[0] > 0 else 1000.0
    h = float(page_dims[1]) if page_dims and page_dims[1] > 0 else 1400.0

    for row_idx, ln in enumerate(lines):
        row_text = " ".join(t.text for t in ln)
        low_row = row_text.lower()
        for phrase in label_phrases:
            p_low = phrase.lower()
            pos = low_row.find(p_low)
            if pos < 0:
                continue
            # Check bounding box region on first token belonging to the phrase
            phrase_words = p_low.split()
            matched_tokens: list[OcrTokenBox] = []
            for idx in range(len(ln)):
                window = " ".join(t.text.lower().rstrip(":-") for t in ln[idx:idx + len(phrase_words)])
                if p_low in window:
                    matched_tokens = ln[idx:idx + len(phrase_words)]
                    break
            anchor = matched_tokens[-1] if matched_tokens else ln[0]
            if not _in_region(anchor.bbox, page_dims, region):
                continue

            # 1. Tokens on the SAME line strictly to the right of anchor
            right_tokens = [t for t in ln if t.bbox[0] > anchor.bbox[2] + 4 and t.text.strip() not in {":", "-"}]
            if right_tokens:
                val = " ".join(t.text for t in right_tokens).strip(" :-")
                if val:
                    bx1 = min(t.bbox[0] for t in right_tokens)
                    by1 = min(t.bbox[1] for t in right_tokens)
                    bx2 = max(t.bbox[2] for t in right_tokens)
                    by2 = max(t.bbox[3] for t in right_tokens)
                    confs = [t.confidence for t in right_tokens if t.confidence is not None]
                    mc = round(sum(confs) / len(confs), 3) if confs else None
                    return val, [bx1, by1, bx2, by2], mc, f"{phrase}: {val}"

            # 2. Look at token cluster directly below on next line within horizontal overlap
            if row_idx + 1 < len(lines):
                nxt = lines[row_idx + 1]
                below_tokens = [
                    t for t in nxt
                    if t.bbox[1] - anchor.bbox[3] <= h * 0.06
                    and abs(_center(t.bbox)[0] - _center(anchor.bbox)[0]) <= w * 0.25
                    and t.text.strip() not in {":", "-"}
                ]
                if below_tokens:
                    val = " ".join(t.text for t in below_tokens).strip(" :-")
                    if val:
                        bx1 = min(t.bbox[0] for t in below_tokens)
                        by1 = min(t.bbox[1] for t in below_tokens)
                        bx2 = max(t.bbox[2] for t in below_tokens)
                        by2 = max(t.bbox[3] for t in below_tokens)
                        confs = [t.confidence for t in below_tokens if t.confidence is not None]
                        mc = round(sum(confs) / len(confs), 3) if confs else None
                        return val, [bx1, by1, bx2, by2], mc, f"{phrase} (below): {val}"
    return None
