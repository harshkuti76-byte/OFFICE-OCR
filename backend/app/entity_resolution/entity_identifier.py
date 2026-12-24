"""Entity identification and candidate-to-entity attribution."""

from __future__ import annotations

import uuid

from backend.app.entity_resolution.identity_matcher import find_matching_entity
from backend.app.entity_resolution.relationship_resolver import detect_explicit_role
from backend.app.normalization.name_normalizer import normalize_name
from backend.app.schemas.entity import EntityRecord, EntityRole
from backend.app.schemas.field_candidate import FieldCandidate
from backend.app.schemas.ocr import DocumentOCRResult

_PERSONAL_ROLE_TO_PREFIX: dict[EntityRole, str] = {
    "PROPRIETOR": "PROP",
    "GUARANTOR_1": "G1",
    "GUARANTOR_2": "G2",
    "GUARANTOR_3": "G3",
    "ASSOCIATE": "ASSOC",
}

_PROP_SUFFIX_MAP: dict[str, str] = {
    "PROPNAME'": "NAME'",
    "PROPFANAME'": "FANAME'",
    "PROPADD'": "ADD'",
    "PROPPAN'": "PAN'",
    "PROPDOB'": "DOB'",
    "PROPADHAR'": "ADHAR'",
    "PCIBIL'": "CIBIL'",
    "PCIBILDATE'": "CIBILDATE'",
    "PCRIF'": "CRIF'",
    "PCRIFDATE'": "CRIFDATE'",
}


def _remap_field_code_for_role(field_code: str, role: EntityRole) -> str:
    """Remap generic personal field code (e.g. PROPPAN') to G1PAN'/G2PAN'/G3PAN' when role is resolved."""
    if role not in _PERSONAL_ROLE_TO_PREFIX or role == "PROPRIETOR":
        return field_code
    prefix = _PERSONAL_ROLE_TO_PREFIX[role]
    suffix = _PROP_SUFFIX_MAP.get(field_code)
    if not suffix:
        return field_code
    if role == "ASSOCIATE" and suffix in {"PAN'", "ADD'", "NAME'", "CIBIL'", "CIBILDATE'", "CRIF'", "CRIFDATE'"}:
        return f"{prefix}{suffix}"
    if role in {"GUARANTOR_1", "GUARANTOR_2", "GUARANTOR_3"}:
        return f"{prefix}{suffix}"
    return field_code


def resolve_entities_and_candidates(
    docs: list[DocumentOCRResult],
    candidates: list[FieldCandidate],
) -> tuple[list[EntityRecord], list[FieldCandidate]]:
    """Identify Firm, Bank, and Personal entities and attribute candidates conservatively."""
    entities: list[EntityRecord] = []
    doc_by_id = {d.document_id: d for d in docs}
    cands_by_doc: dict[str, list[FieldCandidate]] = {}
    for c in candidates:
        cands_by_doc.setdefault(c.source_document_id, []).append(c)

    # 1. Establish Firm and Bank entities from firm-scoped documents first
    firm_entity: EntityRecord | None = None
    bank_entity: EntityRecord | None = None

    for doc in docs:
        doc_cands = cands_by_doc.get(doc.document_id, [])
        firm_cands = [c for c in doc_cands if c.entity_role == "FIRM"]
        if firm_cands:
            if firm_entity is None:
                firm_entity = EntityRecord(
                    entity_id=f"ent-{uuid.uuid4().hex[:8]}",
                    role="FIRM",
                    confidence=0.9,
                )
                entities.append(firm_entity)
            if doc.document_id not in firm_entity.supporting_document_ids:
                firm_entity.supporting_document_ids.append(doc.document_id)
                firm_entity.supporting_document_names.append(doc.filename)
            for fc in firm_cands:
                fc.entity_id = firm_entity.entity_id
                if fc.field_code == "FNAME'" and not firm_entity.display_name:
                    firm_entity.display_name = fc.original_value
                elif fc.field_code == "FGST'" and fc.validation_status == "VALID":
                    firm_entity.identifiers["GSTIN"] = fc.normalized_value
                    firm_entity.identifiers.setdefault("PAN", fc.normalized_value[2:12])
                elif fc.field_code == "FPAN'" and fc.validation_status == "VALID":
                    firm_entity.identifiers["PAN"] = fc.normalized_value
                elif fc.field_code == "FUDYAM'" and fc.validation_status == "VALID":
                    firm_entity.identifiers["UDYAM"] = fc.normalized_value
                elif fc.field_code in {"FRADD'", "FFADD'"} and fc.normalized_value not in firm_entity.addresses:
                    firm_entity.addresses.append(fc.normalized_value)

        bank_cands = [c for c in doc_cands if c.entity_role == "BANK"]
        if bank_cands:
            if bank_entity is None:
                bank_entity = EntityRecord(
                    entity_id=f"ent-{uuid.uuid4().hex[:8]}",
                    role="BANK",
                    display_name="Bank / Branch",
                    confidence=0.9,
                )
                entities.append(bank_entity)
            for bc in bank_cands:
                bc.entity_id = bank_entity.entity_id

    # 2. Identify personal / unresolved entities from KYC & credit reports
    for doc in docs:
        doc_cands = cands_by_doc.get(doc.document_id, [])
        unresolved_cands = [
            c for c in doc_cands if c.entity_role not in {"FIRM", "BANK"}
        ]
        if not unresolved_cands:
            continue

        full_text = "\n".join(p.text for p in doc.pages)
        explicit_role = detect_explicit_role(full_text, doc.filename)

        pan = next((c.normalized_value for c in unresolved_cands if "PAN" in c.field_code and c.validation_status == "VALID"), None)
        aadhaar = next((c.normalized_value for c in unresolved_cands if ("ADHAR" in c.field_code or "AADHAR" in c.field_code) and c.validation_status == "VALID"), None)
        name = next((c.original_value for c in unresolved_cands if "NAME" in c.field_code), None)
        dob = next((c.normalized_value for c in unresolved_cands if ("DOB" in c.field_code) and c.validation_status == "VALID"), None)

        # Check if explicit role already exists in entities
        matched = find_matching_entity(entities, pan=pan, aadhaar=aadhaar, name=name, dob=dob)
        if matched is None and explicit_role is not None:
            matched = next((e for e in entities if e.role == explicit_role), None)
            # Never merge if conflicting PAN or conflicting non-similar names
            if matched is not None and pan and matched.identifiers.get("PAN") and matched.identifiers["PAN"] != pan:
                matched = None
            elif matched is not None and name and matched.display_name and normalize_name(name, True) != normalize_name(matched.display_name, True):
                matched = None

        if matched is None:
            assigned_role: EntityRole = explicit_role or "ENTITY_UNRESOLVED"
            matched = EntityRecord(
                entity_id=f"ent-{uuid.uuid4().hex[:8]}",
                role=assigned_role,
                display_name=name or "",
                confidence=0.85 if explicit_role else 0.4,
                unresolved_reason=None if explicit_role else "No explicit Proprietor/Guarantor/Associate role evidence in document",
            )
            entities.append(matched)
        elif explicit_role and matched.role == "ENTITY_UNRESOLVED":
            matched.role = explicit_role
            matched.confidence = 0.85
            matched.unresolved_reason = None

        if doc.document_id not in matched.supporting_document_ids:
            matched.supporting_document_ids.append(doc.document_id)
            matched.supporting_document_names.append(doc.filename)
        if pan:
            matched.identifiers["PAN"] = pan
        if aadhaar:
            matched.identifiers["AADHAAR"] = aadhaar
        if name and not matched.display_name:
            matched.display_name = name
        if dob and dob not in matched.dates_of_birth:
            matched.dates_of_birth.append(dob)

        for uc in unresolved_cands:
            uc.entity_id = matched.entity_id
            if uc.entity_role == "ENTITY_UNRESOLVED" and matched.role != "ENTITY_UNRESOLVED":
                uc.entity_role = matched.role
                uc.field_code = _remap_field_code_for_role(uc.field_code, matched.role)

    # 3. Also check if a personal entity has a role-prefixed candidate (e.g. G1NAME' from notepad)
    for c in candidates:
        if not c.entity_id and c.entity_role != "ENTITY_UNRESOLVED":
            existing = next((e for e in entities if e.role == c.entity_role), None)
            if existing is None:
                existing = EntityRecord(
                    entity_id=f"ent-{uuid.uuid4().hex[:8]}",
                    role=c.entity_role,
                    display_name=c.original_value if "NAME" in c.field_code else "",
                    confidence=0.8,
                )
                entities.append(existing)
            c.entity_id = existing.entity_id
            doc = doc_by_id.get(c.source_document_id)
            if doc and doc.document_id not in existing.supporting_document_ids:
                existing.supporting_document_ids.append(doc.document_id)
                existing.supporting_document_names.append(doc.filename)

    return entities, candidates

