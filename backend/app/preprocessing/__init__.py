"""Phase 2 interface: image preprocessing (OpenCV deskew, denoise, contrast)."""

from typing import Protocol


class ImagePreprocessor(Protocol):
    def preprocess(self, image_path: str) -> str: ...

