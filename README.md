# Office-OCR (Phase 1 Foundation)

Offline internal office document intelligence and automatic data extraction foundation.

## Phase 1 Scope

- Local-only FastAPI + SQLite + OpenPyXL backend (`127.0.0.1:8000`)
- React + TypeScript + Vite + Tailwind CSS upload workspace (`127.0.0.1:5173`)
- Read-only Excel template inspection & 114-field dynamic registry
- Isolated processing sessions with per-session access tokens
- Secure multiple-document upload (`.pdf`, `.jpg`, `.jpeg`, `.png`, `.tiff`, `.bmp`, `.txt`, `.docx`, `.xls`, `.xlsx`) with extension, magic-byte signature, size, and SHA-256 duplicate checks

> **Note:** OCR extraction (`PaddleOCR`, `Tesseract`), local AI (`Ollama`/`Qwen2.5 7B`), conflict resolution, and Excel export generation are scheduled for **Phase 2** and are intentionally disabled in Phase 1.

## Setup & Running on Windows

1. Place the master Excel template in `templates/DATA- BLANK SHEET WITH FULL FORM.xlsx` (and optionally `templates/OCR_Code_and_Data.xlsx`).
2. Run installation:
   ```bat
   scripts\install.bat
   ```
3. Start backend and frontend:
   ```bat
   scripts\start.bat
   ```
4. Open `http://127.0.0.1:5173`.
5. Stop only Office-OCR processes:
   ```bat
   scripts\stop.bat
   ```

## Manual Commands

- **Backend**: `uvicorn backend.app.main:app --host 127.0.0.1 --port 8000`
- **Frontend**: `cd frontend && npm run dev`
- **Backend Tests**: `pytest backend/tests -q`
- **Frontend Typecheck & Build**: `cd frontend && npm run typecheck && npm run build`
