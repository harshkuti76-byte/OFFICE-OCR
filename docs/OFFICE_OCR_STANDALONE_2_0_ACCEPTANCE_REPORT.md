# Office OCR Standalone 2.0.0 Acceptance Report

Date: 2026-12-25

## Outcome

The repository now has a single Electron Windows installer build that owns the
frontend, Java backend, Python OCR service, Tesseract runtime, OCR models, and
Java runtime. The application binds only to loopback and selects free ports at
startup. No GitHub push or public release was performed.

## Root cause found

The previous desktop packaging was split into separate Client and Server
installers. The client defaulted to `https://192.168.1.23:8080`, while the
server and OCR launcher used fixed ports (`8080`, `8000`, and `5173`) and
required system-installed runtimes. The frontend also exposed office-LAN server
configuration and device-enrollment controls. That architecture was not a
self-contained offline Windows application and was vulnerable to port and LAN
configuration failures.

## Implemented

- Added `desktop/runtime-manager.js` to start and supervise bundled Python and
  Java processes on dynamically assigned `127.0.0.1` ports.
- Replaced the desktop entry point with a single-process Electron shell and
  splash/readiness flow in `desktop/main.js`.
- Removed visible LAN server settings and device-enrollment controls from the
  current frontend workflow.
- Added bundled runtime environment variables for storage, OCR models,
  Tesseract, and the backend-to-OCR URL.
- Added `desktop/electron-builder-standalone.yml` for one universal x64 NSIS
  installer.
- Updated desktop version and packaging scripts to 2.0.0.
- Added `scripts/build-standalone.ps1` and root `build-standalone.bat`.
- Added a Windows-safe SHA-256 publication step that works in PowerShell 7.
- Preserved session persistence under `%LOCALAPPDATA%\OfficeOCR` and did not
  modify the existing Client/Server legacy artifacts.

## Verification

| Check | Result |
|---|---|
| Frontend TypeScript and production build | PASS |
| Backend Maven test suite | PASS |
| OCR Python test suite | PASS — 73 passed, 2 warnings |
| Electron/runtime JavaScript syntax | PASS |
| PowerShell build script syntax | PASS |
| Dynamic free-port allocation | PASS |
| Standalone installer build | PASS |
| Bundled Python readiness | PASS — HTTP 200 from `/internal/health` |
| Bundled Java readiness | PASS — Spring Boot started and dynamic port assigned |
| Installer artifact checksum | PASS — see `release/SHA256SUMS.txt` |
| Code signing | NOT SIGNED — no signing certificate was supplied |
| Clean machine with no Java/Python/Node/Tesseract installed | NOT RUN |
| Internet-disabled machine test | NOT RUN |
| Standard-user install on a separate Windows machine | NOT RUN |
| Restart persistence and pen-drive execution | NOT RUN |
| Simultaneous Office OCR instances | NOT RUN |

## Artifact

- `release/Office-OCR-Setup-2.0.0.exe`
- `release/SHA256SUMS.txt`
- `release/BUILD-REPORT.txt`

The older `Office-OCR-Client-Setup.exe` and `Office-OCR-Server-Setup.exe`
files remain in the working release directory as legacy artifacts; the new
desktop package does not reference or produce them.

## Restrictions honored

No application business logic was intentionally redesigned, no external AI
API was introduced, no server/LAN dependency is used by the new desktop
runtime, no production credentials were added, and no GitHub push or public
release was performed.

