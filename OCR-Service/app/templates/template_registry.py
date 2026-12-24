"""Loader & layout-version detector for config/document_templates/*.json."""

from __future__ import annotations

import json
import re
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any


@dataclass(frozen=True)
class DocumentTemplate:
    template_id: str
    document_type: str
    card_type: str
    layout_version: str
    recognition_keywords: dict[str, list[str]] = field(default_factory=dict)
    semantic_field_labels: list[str] = field(default_factory=list)
    relative_field_regions: dict[str, list[float]] = field(default_factory=dict)
    field_extraction_rules: dict[str, str] = field(default_factory=dict)
    validation_rules: dict[str, str] = field(default_factory=dict)
    confidence_thresholds: dict[str, float] = field(default_factory=dict)
    alternative_label_patterns: dict[str, list[str]] = field(default_factory=dict)
    supported_languages: list[str] = field(default_factory=list)


class TemplateRegistry:
    """Loads permanent PAN & Aadhaar templates from config/document_templates/."""

    def __init__(self, template_dir: Path | None = None) -> None:
        if template_dir is None:
            template_dir = Path(__file__).resolve().parents[3] / "config" / "document_templates"
        self.template_dir = template_dir
        self._templates: dict[str, DocumentTemplate] = {}
        self._reload()

    def _reload(self) -> None:
        self._templates.clear()
        if not self.template_dir.exists():
            return
        for path in sorted(self.template_dir.glob("*.json")):
            raw: dict[str, Any] = json.loads(path.read_text(encoding="utf-8"))
            tpl = DocumentTemplate(
                template_id=raw["template_id"],
                document_type=raw["document_type"],
                card_type=raw["card_type"],
                layout_version=raw["layout_version"],
                recognition_keywords=raw.get("recognition_keywords", {}),
                semantic_field_labels=raw.get("semantic_field_labels", []),
                relative_field_regions=raw.get("relative_field_regions", {}),
                field_extraction_rules=raw.get("field_extraction_rules", {}),
                validation_rules=raw.get("validation_rules", {}),
                confidence_thresholds=raw.get("confidence_thresholds", {}),
                alternative_label_patterns=raw.get("alternative_label_patterns", {}),
                supported_languages=raw.get("supported_languages", []),
            )
            self._templates[tpl.template_id] = tpl

    def all_templates(self) -> list[DocumentTemplate]:
        return list(self._templates.values())

    def get(self, template_id: str) -> DocumentTemplate | None:
        return self._templates.get(template_id)

    def detect_pan_template(self, text: str) -> DocumentTemplate:
        low = (text or "").lower()
        # 1. Digital e-PAN letter / portal cues
        if any(k in low for k in ("e-pan", "electronic permanent account", "e-permanent account", "protean", "nsdl", "utiitsl")):
            tpl = self.get("epan_v1")
            if tpl:
                return tpl

        # 2. Newer labeled physical PAN card cues
        if re.search(r"(?im)(?:father'?s\s*name|fathers\s*name|date\s*of\s*birth|permanent\s*account\s*number\s*card|\bname\s*[:\n])", text or ""):
            # Note: distinguish PAN card explicitly containing labeled "Father's Name" or "Date of Birth" or "/Name"
            has_new_lbl = bool(re.search(r"(?i)(?:father'?s\s*name|date\s*of\s*birth|permanent\s*account\s*number\s*card)", text or ""))
            if has_new_lbl:
                tpl = self.get("pan_new_v1")
                if tpl:
                    return tpl

        # 3. Default / older physical unlabeled PAN card layout
        return self.get("pan_old_v1") or self.all_templates()[0]

    def detect_aadhaar_template(self, text: str, detected_types: list[str] | None = None) -> DocumentTemplate:
        low = (text or "").lower()
        det = set(detected_types or [])

        if any(k in low for k in ("download date", "e-aadhaar", "eaadhaar", "electronically generated")):
            tpl = self.get("eaadhaar_v1")
            if tpl:
                return tpl

        if any(k in low for k in ("issue date", "print date", "mera aadhaar meri pehchan")):
            tpl = self.get("aadhaar_pvc_v1")
            if tpl:
                return tpl

        if ("enrolment" in low or "enrollment" in low or "your aadhaar no" in low) and any(
            k in low for k in ("address", "s/o", "w/o", "d/o", "સરનામું", "पता")
        ):
            tpl = self.get("aadhaar_letter_v1")
            if tpl:
                return tpl

        if "AADHAAR_BACK" in det or (
            any(k in low for k in ("address", "સરનામું", "पता", "s/o", "w/o", "d/o", "c/o", "help@uidai", "1947"))
            and "dob" not in low
            and "year of birth" not in low
        ):
            tpl = self.get("aadhaar_back_v1")
            if tpl:
                return tpl

        return self.get("aadhaar_front_v1") or self.all_templates()[0]


_DEFAULT_REGISTRY = TemplateRegistry()


def get_template_registry() -> TemplateRegistry:
    return _DEFAULT_REGISTRY

