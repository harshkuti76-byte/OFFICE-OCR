"""Table-aware extractor for Word tables, PDF tables, and Excel worksheets."""

from __future__ import annotations

from backend.app.schemas.ocr import PageResult, TableCell


def extract_table_key_values(page: PageResult) -> list[tuple[str, str, TableCell]]:
    """Extract adjacent key -> value pairs from structured tables on a page."""
    pairs: list[tuple[str, str, TableCell]] = []
    for table in page.tables:
        rows: dict[int, list[TableCell]] = {}
        for cell in table:
            rows.setdefault(cell.row, []).append(cell)
        for r_idx in sorted(rows.keys()):
            row_cells = sorted(rows[r_idx], key=lambda c: c.column)
            for idx in range(len(row_cells) - 1):
                key_cell = row_cells[idx]
                val_cell = row_cells[idx + 1]
                key_text = key_cell.text.strip().rstrip(":")
                val_text = val_cell.text.strip()
                if key_text and val_text:
                    pairs.append((key_text, val_text, val_cell))
    return pairs

