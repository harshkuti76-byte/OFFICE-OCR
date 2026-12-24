"""Deterministic identity matching (PAN, GSTIN, Aadhaar, Name+DOB). Never merges by name similarity alone."""

from __future__ import annotations

from backend.app.normalization.name_normalizer import normalize_name
from backend.app.schemas.entity import EntityRecord


def find_matching_entity(
    entities: list[EntityRecord],
    *,
    pan: str | None = None,
    gstin: str | None = None,
    aadhaar: str | None = None,
    name: str | None = None,
    dob: str | None = None,
) -> EntityRecord | None:
    """Match an entity only on strong identifiers or exact Name + DOB (never similar name alone)."""
    if pan:
        for ent in entities:
            if ent.identifiers.get("PAN") == pan:
                return ent

    if gstin:
        for ent in entities:
            if ent.identifiers.get("GSTIN") == gstin:
                return ent
            if ent.identifiers.get("PAN") and ent.identifiers["PAN"] == gstin[2:12]:
                return ent

    if aadhaar and "X" not in aadhaar and "*" not in aadhaar:
        for ent in entities:
            if ent.identifiers.get("AADHAAR") == aadhaar:
                return ent

    if name and dob:
        norm_name = normalize_name(name, strip_prefix=True)
        for ent in entities:
            ent_name = normalize_name(ent.display_name, strip_prefix=True)
            if ent_name == norm_name and dob in ent.dates_of_birth:
                # Never merge if both have conflicting PANs
                if pan and ent.identifiers.get("PAN") and ent.identifiers["PAN"] != pan:
                    continue
                return ent

    return None

