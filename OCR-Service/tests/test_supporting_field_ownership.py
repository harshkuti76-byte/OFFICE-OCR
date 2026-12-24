from app.extractors.base_extractor import ExtractionContext
from app.extractors.generic_extractor import GenericExtractor


def values(text):
    result = GenericExtractor().extract(ExtractionContext("SUPPORTING_DOCUMENT", text))
    return {c.semanticField: c.value for c in result.candidates}


def test_owner_and_father_are_separate_and_qualification_is_documented():
    result = values("Proprietor Name: Alex Rao\nPROPFANAME': Dev Rao\nProprietor Qualification: B.Com")
    assert result["PROP_NAME"] == "Alex Rao"
    assert result["PROP_FATHER_NAME"] == "Dev Rao"
    assert result["PROP_QUALIFICATION"] == "B.Com"


def test_generic_contact_needs_an_explicit_firm_label():
    assert "FIRM_EMAIL" not in values("Branch Manager\nEmail: branch@example.org")
    assert values("Firm Email: firm@example.org")["FIRM_EMAIL"] == "firm@example.org"
def test_compact_and_table_delimited_labels_preserve_ownership():
    from app.extraction.label_matcher import match_label_or_next_line

    for text in ("Firm Email:office@example.test", "Firm Email | office@example.test"):
        assert match_label_or_next_line(text, ("Firm Email",))[0] == "office@example.test"
    assert match_label_or_next_line("Firm Emailer:personal@example.test", ("Firm Email",)) is None

