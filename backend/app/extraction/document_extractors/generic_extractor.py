"""Generic, table-aware, and exact-field-code extractor for office documents."""

from __future__ import annotations

from backend.app.extraction.candidate_builder import build_candidate
from backend.app.extraction.label_extractor import extract_labeled_value
from backend.app.extraction.regex_extractor import (
    EMAIL_PATTERN,
    GSTIN_PATTERN,
    MOBILE_PATTERN,
    UDYAM_PATTERN,
)
from backend.app.extraction.table_extractor import extract_table_key_values
from backend.app.field_mapping.field_aliases import FIELD_ALIASES
from backend.app.schemas.entity import EntityRole
from backend.app.schemas.field_candidate import FieldCandidate
from backend.app.schemas.ocr import DocumentOCRResult
from backend.app.schemas.template import FieldDefinition

_ENTITY_MAP: dict[str, EntityRole] = {
    "bank": "BANK",
    "firm": "FIRM",
    "proprietor": "PROPRIETOR",
    "guarantor_1": "GUARANTOR_1",
    "guarantor_2": "GUARANTOR_2",
    "guarantor_3": "GUARANTOR_3",
    "associates": "ASSOCIATE",
    "financial_limits": "FIRM",
    "cibil": "ENTITY_UNRESOLVED",
    "crif": "ENTITY_UNRESOLVED",
    "sanction_inspection": "FIRM",
    "background_summary": "ENTITY_UNRESOLVED",
}


def extract_generic(doc: DocumentOCRResult, registry_fields: list[FieldDefinition]) -> list[FieldCandidate]:
    """Run exact field-code, description, alias, table-cell, and regex matching."""
    candidates: list[FieldCandidate] = []
    seen_keys: set[tuple[str, int, str]] = set()

    def _add(cand: FieldCandidate) -> None:
        key = (cand.field_code, cand.page_number or 1, cand.normalized_value)
        if key not in seen_keys:
            seen_keys.add(key)
            candidates.append(cand)

    label_to_field: dict[str, FieldDefinition] = {}
    for f in registry_fields:
        label_to_field[f.field_code.lower()] = f
        label_to_field[f.field_code.rstrip("'").lower()] = f
        if f.description.strip():
            label_to_field[f.description.strip().lower()] = f
        for alias in FIELD_ALIASES.get(f.field_code, ()):
            label_to_field[alias.lower()] = f

    for page in doc.pages:
        txt = page.text or ""

        # 1. Table-aware key-value extraction (Word tables, PDF tables, Excel cells)
        for k_text, v_text, cell in extract_table_key_values(page):
            matched_field = label_to_field.get(k_text.lower())
            if matched_field is not None:
                _add(
                    build_candidate(
                        doc=doc,
                        page=page,
                        field_code=matched_field.field_code,
                        original_value=v_text,
                        supporting_text=f"{k_text}: {v_text}",
                        extraction_method="table_cell",
                        entity_role=_ENTITY_MAP.get(matched_field.entity_type, "ENTITY_UNRESOLVED"),
                        cell_reference=cell.cell_reference,
                    )
                )

        if not txt.strip():
            continue

        # 2. Exact field-code and description/alias line extraction
        for f in registry_fields:
            role = _ENTITY_MAP.get(f.entity_type, "ENTITY_UNRESOLVED")
            exact_labels = (f.field_code, f.field_code.rstrip("'"))
            exact_hit = extract_labeled_value(txt, exact_labels)
            if exact_hit:
                _add(
                    build_candidate(
                        doc=doc,
                        page=page,
                        field_code=f.field_code,
                        original_value=exact_hit[0],
                        supporting_text=exact_hit[1],
                        extraction_method="exact_field_code",
                        entity_role=role,
                    )
                )
                continue

            desc_and_aliases = tuple(
                x
                for x in (f.description.strip(), *FIELD_ALIASES.get(f.field_code, ()))
                if x
            )
            if desc_and_aliases:
                label_hit = extract_labeled_value(txt, desc_and_aliases)
                if label_hit:
                    _add(
                        build_candidate(
                            doc=doc,
                            page=page,
                            field_code=f.field_code,
                            original_value=label_hit[0],
                            supporting_text=label_hit[1],
                            extraction_method="label_value",
                            entity_role=role,
                        )
                    )

        # 3. Safe identifier regex fallback
        for m_email in EMAIL_PATTERN.finditer(txt):
            _add(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FEMAILID'",
                    original_value=m_email.group(1),
                    supporting_text=m_email.group(0),
                    extraction_method="generic_regex",
                    entity_role="FIRM",
                )
            )
        for m_mob in MOBILE_PATTERN.finditer(txt):
            _add(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FMOBNO'",
                    original_value=m_mob.group(1),
                    supporting_text=m_mob.group(0),
                    extraction_method="generic_regex",
                    entity_role="FIRM",
                )
            )
        for m_gst in GSTIN_PATTERN.finditer(txt.upper()):
            _add(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FGST'",
                    original_value=m_gst.group(1),
                    supporting_text=m_gst.group(0),
                    extraction_method="generic_regex",
                    entity_role="FIRM",
                )
            )
        for m_ud in UDYAM_PATTERN.finditer(txt):
            _add(
                build_candidate(
                    doc=doc,
                    page=page,
                    field_code="FUDYAM'",
                    original_value=m_ud.group(1),
                    supporting_text=m_ud.group(0),
                    extraction_method="generic_regex",
                    entity_role="FIRM",
                )
            )

    return candidates

