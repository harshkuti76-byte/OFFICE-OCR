from app.classification import document_types as dt
from app.extraction.layout_matcher import OcrTokenBox
from app.extractors.base_extractor import ExtractionContext
from app.extractors.personal_cibil_extractor import PersonalCibilExtractor
from app.extractors.personal_crif_extractor import PersonalCrifExtractor
from app.api.internal_routes import _process_single_document
import pytest


def fields(text, tokens=()):
    ctx=ExtractionContext(dt.PERSONAL_CIBIL,text,tokens=list(tokens),page_dims=(1000,1300))
    return {c.semanticField:c.value for c in PersonalCibilExtractor().extract(ctx).candidates}


@pytest.mark.parametrize("value",["299","901","000","Account Number 626","300 - 900","CRIF Score: 767","8873848"])
def test_no_false_scores(value):
    assert "PERS_CIBIL_SCORE" not in fields("Consumer CIR\nCIBIL Score: "+value)


@pytest.mark.parametrize("value",["300","900","NH","NA","NO HIT","NOT AVAILABLE","-1"])
def test_explicit_score(value):
    assert fields("TransUnion CIBIL Score: "+value)["PERS_CIBIL_SCORE"]==value


def test_personal_only():
    for text in ("CIBIL Commercial Credit Information Report","CRIF HIGH MARK","Company CIBIL","CIBIL Rank CMR-2"):
        assert not fields(text+"\nCIBIL Score: 620\nReport Date & Time: 19/05/2025")


def test_dates_independent():
    text="Report Date & Time: 07/04/2025 19:23\nDate of Request: 12/04/2025\nDate of Issue: 15/04/2025"
    assert fields(text)["PERS_CIBIL_DATE"]=="07/04/2025"
    for data,expected in [(text,"15-04-2025"),(text.splitlines()[0],None),(text.replace("15/04","07/04"),"07-04-2025")]:
        out=PersonalCrifExtractor().extract(ExtractionContext(dt.PERSONAL_CRIF,data))
        assert next((c.value for c in out.candidates if c.semanticField=="PERS_CRIF_DATE"),None)==expected
    assert "PERS_CIBIL_DATE" not in fields("Report Date & Time:\nDOB: 02/04/1990\nDate of Issue: 02/04/2025")


def test_header_position_and_date_spacing():
    tokens=[OcrTokenBox("R E P O R T DATE & T1ME :",[24,10,209,30]),
            OcrTokenBox("2 6 . 0 8 . 2 0 2 5 (09:00)",[28,36,200,54]),
            OcrTokenBox("Report Date & Time: 04/05/2024",[620,15,915,32])]
    assert fields("",tokens)["PERS_CIBIL_DATE"]=="26/08/2025"
    assert "PERS_CIBIL_DATE" not in fields("",tokens[2:])


def test_html_document(tmp_path):
    path=tmp_path/"file.html"
    path.write_text("<h1>Consumer CIR</h1><table><tr><td>Report Date &amp; Time</td>"
                    "<td>17/01/2025 11:25</td></tr><tr><td>TransUnion CIBIL Score</td>"
                    "<td><strong>686</strong></td></tr></table><script>900</script>")
    result=_process_single_document(0,path.name,path,"eng")
    values={c.semanticField:c.value for c in result.candidates}
    assert values["PERS_CIBIL_SCORE"]=="686"
    assert values["PERS_CIBIL_DATE"]=="17/01/2025"


def test_digital_pdf(tmp_path):
    from pypdf import PdfWriter
    from pypdf.generic import NameObject, DictionaryObject, DecodedStreamObject
    path=tmp_path/"report.pdf"
    writer=PdfWriter()
    page=writer.add_blank_page(width=600,height=800)
    font=DictionaryObject({NameObject("/Type"):NameObject("/Font"),NameObject("/Subtype"):NameObject("/Type1"),
                           NameObject("/BaseFont"):NameObject("/Helvetica")})
    page[NameObject("/Resources")]=DictionaryObject({NameObject("/Font"):DictionaryObject({NameObject("/F1"):font})})
    stream=DecodedStreamObject()
    stream.set_data(b"BT /F1 10 Tf 25 755 Td (Report Date & Time: 23/08/2025 16:15) Tj "
                    b"0 -40 Td (Consumer CIR) Tj 0 -90 Td (CIBIL TransUnion Score) Tj "
                    b"150 -65 Td /F1 30 Tf (684) Tj 0 -25 Td /F1 10 Tf (300       900) Tj ET")
    page[NameObject("/Contents")]=writer._add_object(stream)
    writer.write(path)
    result=_process_single_document(0,path.name,path,"eng")
    values={c.semanticField:c for c in result.candidates}
    assert values["PERS_CIBIL_SCORE"].value=="684"
    assert values["PERS_CIBIL_SCORE"].boundingBox
    assert values["PERS_CIBIL_DATE"].value=="23/08/2025"
