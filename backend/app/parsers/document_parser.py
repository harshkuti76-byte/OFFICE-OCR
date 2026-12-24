"""Offline document parser for PDF, DOCX, XLS, XLSX, TXT, and image formats."""

from __future__ import annotations

import time
from pathlib import Path

from openpyxl import load_workbook
from openpyxl.utils import get_column_letter

from backend.app.ocr.engine import OfflineOCREngine
from backend.app.schemas.ocr import DocumentOCRResult, PageResult, TableCell, TextBlock


class OfflineDocumentParser:
    """Parses digital documents directly and routes images/scanned pages to offline OCR."""

    def __init__(self, ocr_engine: OfflineOCREngine | None = None) -> None:
        self.ocr_engine = ocr_engine or OfflineOCREngine()

    def parse(self, file_path: Path, document_id: str, session_id: str, original_filename: str, file_type: str) -> DocumentOCRResult:
        started = time.perf_counter()
        ext = file_path.suffix.lower()
        pages: list[PageResult] = []
        errors: list[str] = []

        if ext == ".txt":
            pages, errors = self._parse_txt(file_path, document_id)
        elif ext == ".docx":
            pages, errors = self._parse_docx(file_path, document_id)
        elif ext == ".xlsx":
            pages, errors = self._parse_xlsx(file_path, document_id)
        elif ext == ".xls":
            pages, errors = self._parse_xls(file_path, document_id)
        elif ext == ".pdf":
            pages, errors = self._parse_pdf(file_path, document_id)
        else:
            pages, errors = self._parse_image(file_path, document_id)

        elapsed_ms = round((time.perf_counter() - started) * 1000.0, 2)
        return DocumentOCRResult(
            document_id=document_id,
            session_id=session_id,
            filename=original_filename,
            file_type=file_type,
            page_count=len(pages),
            pages=pages,
            errors=errors,
            processing_ms=elapsed_ms,
        )

    def _parse_txt(self, path: Path, document_id: str) -> tuple[list[PageResult], list[str]]:
        raw = path.read_bytes()
        text = ""
        for enc in ("utf-8-sig", "utf-16", "utf-8", "cp1252"):
            try:
                text = raw.decode(enc)
                break
            except UnicodeDecodeError:
                continue
        else:
            text = raw.decode("utf-8", errors="replace")

        blocks = [TextBlock(text=line) for line in text.splitlines() if line.strip()]
        return [PageResult(document_id=document_id, page_number=1, text=text, blocks=blocks, method="direct")], []

    def _parse_docx(self, path: Path, document_id: str) -> tuple[list[PageResult], list[str]]:
        try:
            from docx import Document

            doc = Document(str(path))
            para_lines = [p.text for p in doc.paragraphs if p.text.strip()]
            tables: list[list[TableCell]] = []
            for table in doc.tables:
                t_cells: list[TableCell] = []
                for r_idx, row in enumerate(table.rows, start=1):
                    for c_idx, cell in enumerate(row.cells, start=1):
                        val = (cell.text or "").strip()
                        t_cells.append(
                            TableCell(
                                row=r_idx,
                                column=c_idx,
                                text=val,
                                cell_reference=f"T{len(tables) + 1}:R{r_idx}C{c_idx}",
                            )
                        )
                if t_cells:
                    tables.append(t_cells)

            table_lines = [
                " | ".join(c.text for c in row_group if c.text)
                for row_group in tables
            ]
            combined = "\n".join(para_lines + table_lines)
            blocks = [TextBlock(text=line) for line in para_lines]
            return [
                PageResult(
                    document_id=document_id,
                    page_number=1,
                    text=combined,
                    blocks=blocks,
                    tables=tables,
                    method="python-docx",
                )
            ], []
        except Exception as exc:
            return [], [f"DOCX parse error: {exc}"]

    def _parse_xlsx(self, path: Path, document_id: str) -> tuple[list[PageResult], list[str]]:
        wb = None
        try:
            wb = load_workbook(filename=path, read_only=True, data_only=True)
            pages: list[PageResult] = []
            for p_idx, sheet_name in enumerate(wb.sheetnames, start=1):
                ws = wb[sheet_name]
                cells: list[TableCell] = []
                lines: list[str] = []
                for r_idx, row in enumerate(ws.iter_rows(values_only=True), start=1):
                    row_texts: list[str] = []
                    for c_idx, val in enumerate(row, start=1):
                        if val is None or str(val).strip() == "":
                            continue
                        text_val = str(val).strip()
                        ref = f"{get_column_letter(c_idx)}{r_idx}"
                        cells.append(
                            TableCell(
                                row=r_idx,
                                column=c_idx,
                                text=text_val,
                                worksheet=sheet_name,
                                cell_reference=ref,
                            )
                        )
                        row_texts.append(text_val)
                    if row_texts:
                        lines.append(" | ".join(row_texts))
                pages.append(
                    PageResult(
                        document_id=document_id,
                        page_number=p_idx,
                        worksheet=sheet_name,
                        text="\n".join(lines),
                        blocks=[TextBlock(text=line) for line in lines],
                        tables=[cells] if cells else [],
                        method="openpyxl",
                    )
                )
            return pages, []
        except Exception as exc:
            return [], [f"XLSX parse error: {exc}"]
        finally:
            if wb is not None:
                wb.close()

    def _parse_xls(self, path: Path, document_id: str) -> tuple[list[PageResult], list[str]]:
        try:
            import xlrd

            book = xlrd.open_workbook(str(path))
            pages: list[PageResult] = []
            for p_idx, sheet in enumerate(book.sheets(), start=1):
                cells: list[TableCell] = []
                lines: list[str] = []
                for r_idx in range(sheet.nrows):
                    row_texts: list[str] = []
                    for c_idx in range(sheet.ncols):
                        val = sheet.cell_value(r_idx, c_idx)
                        if val is None or str(val).strip() == "":
                            continue
                        text_val = str(val).strip()
                        ref = f"{get_column_letter(c_idx + 1)}{r_idx + 1}"
                        cells.append(
                            TableCell(
                                row=r_idx + 1,
                                column=c_idx + 1,
                                text=text_val,
                                worksheet=sheet.name,
                                cell_reference=ref,
                            )
                        )
                        row_texts.append(text_val)
                    if row_texts:
                        lines.append(" | ".join(row_texts))
                pages.append(
                    PageResult(
                        document_id=document_id,
                        page_number=p_idx,
                        worksheet=sheet.name,
                        text="\n".join(lines),
                        blocks=[TextBlock(text=line) for line in lines],
                        tables=[cells] if cells else [],
                        method="xlrd",
                    )
                )
            return pages, []
        except Exception as exc:
            return [], [f"XLS parse error: {exc}"]

    def _parse_pdf(self, path: Path, document_id: str) -> tuple[list[PageResult], list[str]]:
        pages: list[PageResult] = []
        errors: list[str] = []
        try:
            import pdfplumber
            from pypdf import PdfReader

            reader = PdfReader(str(path))
            plumber_pdf = None
            try:
                plumber_pdf = pdfplumber.open(str(path))
            except Exception:
                plumber_pdf = None

            try:
                num_pages = len(reader.pages)
                for idx in range(num_pages):
                    page_num = idx + 1
                    text = (reader.pages[idx].extract_text() or "").strip()
                    tables: list[list[TableCell]] = []
                    method = "pypdf"

                    if plumber_pdf is not None and idx < len(plumber_pdf.pages):
                        p_page = plumber_pdf.pages[idx]
                        if not text:
                            text = (p_page.extract_text() or "").strip()
                            if text:
                                method = "pdfplumber"
                        try:
                            raw_tables = p_page.extract_tables() or []
                            for tbl in raw_tables:
                                t_cells: list[TableCell] = []
                                for r_i, row in enumerate(tbl or [], start=1):
                                    for c_i, val in enumerate(row or [], start=1):
                                        if val is not None and str(val).strip():
                                            t_cells.append(TableCell(row=r_i, column=c_i, text=str(val).strip()))
                                if t_cells:
                                    tables.append(t_cells)
                        except Exception:
                            pass

                    blocks = [TextBlock(text=line) for line in text.splitlines() if line.strip()]
                    ocr_conf: float | None = None
                    page_errors: list[str] = []

                    # Scanned page fallback using pypdfium2 + offline OCR if digital text is empty
                    if not text and not tables:
                        ocr_txt, ocr_blocks, ocr_conf, ocr_method, ocr_err = self._ocr_pdf_page(path, idx)
                        if ocr_txt:
                            text = ocr_txt
                            blocks = ocr_blocks
                            method = ocr_method
                        elif ocr_err:
                            page_errors.append(ocr_err)

                    pages.append(
                        PageResult(
                            document_id=document_id,
                            page_number=page_num,
                            text=text,
                            blocks=blocks,
                            tables=tables,
                            method=method,
                            ocr_confidence=ocr_conf,
                            errors=page_errors,
                        )
                    )
            finally:
                if plumber_pdf is not None:
                    plumber_pdf.close()
            return pages, errors
        except Exception as exc:
            return [], [f"PDF parse error: {exc}"]

    def _ocr_pdf_page(self, path: Path, page_index: int) -> tuple[str, list[TextBlock], float | None, str, str | None]:
        try:
            import pypdfium2 as pdfium

            pdf = pdfium.PdfDocument(str(path))
            page = pdf[page_index]
            bitmap = page.render(scale=2.0)
            pil_img = bitmap.to_pil()
            return self.ocr_engine.recognize_image(pil_img)
        except Exception as exc:
            return "", [], None, "ocr_unavailable", f"PDF OCR fallback error: {exc}"

    def _parse_image(self, path: Path, document_id: str) -> tuple[list[PageResult], list[str]]:
        txt, blocks, conf, method, err = self.ocr_engine.recognize_image(path)
        page_errors = [err] if err else []
        return [
            PageResult(
                document_id=document_id,
                page_number=1,
                text=txt,
                blocks=blocks,
                method=method,
                ocr_confidence=conf,
                errors=page_errors,
            )
        ], page_errors

