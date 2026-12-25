# Office OCR — Windows Desktop Release Acceptance Report (v1.0.0)

**Date:** 2026-12-24  
**Product Name:** Office OCR  
**Tagline:** Document Extraction & Data Capture  
**Release Version:** 1.0.0  
**Project Root:** `E:\spring boot\Office-OCR`  
**Release Output Directory:** `E:\spring boot\Office-OCR\release\`  
**Deployment Model:** 100% Offline Windows Desktop Software (USB Pen Drive Distribution, Main Office LAN Server `192.168.1.23:8080` + Lightweight Desktop Clients)

---

## 1. Final Release Artifacts (USB Pen Drive Ready)

Both Windows x64 NSIS installers were compiled and verified on this development PC and published to `E:\spring boot\Office-OCR\release\`:

| File | Location | Size | PE Header | SHA-256 Checksum | Pen Drive Compatibility |
|---|---|---|---|---|---|
| **`Office-OCR-Server-Setup.exe`** | `E:\spring boot\Office-OCR\release\Office-OCR-Server-Setup.exe` | **516.50 MB** (`541,584,460` bytes) | `MZ` (Valid x64 EXE) | `e8098f91f861e36b0e40e55260c309cf8894a58668f6b162cd5774d7ac56f20f` | FAT32 / exFAT / NTFS (< 4 GB) |
| **`Office-OCR-Client-Setup.exe`** | `E:\spring boot\Office-OCR\release\Office-OCR-Client-Setup.exe` | **89.57 MB** (`93,922,873` bytes) | `MZ` (Valid x64 EXE) | `fc286697a58949907220fcf1c78f741b9f075f7836d8d5c5d11a280b9c0a951a` | FAT32 / exFAT / NTFS (< 4 GB) |
| `SHA256SUMS.txt` | `E:\spring boot\Office-OCR\release\SHA256SUMS.txt` | 193 bytes | Text (UTF-8) | Generated directly from final EXEs | All |
| `INSTALLATION_GUIDE.txt` | `E:\spring boot\Office-OCR\release\INSTALLATION_GUIDE.txt` | 4,237 bytes | Text (UTF-8) | Step-by-step Main PC & Colleague PC setup | All |
| `RELEASE_NOTES.txt` | `E:\spring boot\Office-OCR\release\RELEASE_NOTES.txt` | 1,922 bytes | Text (UTF-8) | v1.0.0 release summary | All |

> **Clean Distribution Verified:** No source code repositories, `.git` metadata, development credentials, or confidential client documents (`storage/documents`, `OCR-Service/tmp_jobs`) are included inside either installer.

---

## 2. Official Branding Assets Applied

Generated strictly from the supplied green **Office OCR** logo (preserving original colors, scanner symbol, and proportions):

- [office-ocr-logo.png](file:///e:/spring%20boot/Office-OCR/assets/branding/office-ocr-logo.png) (`621,201` bytes) — Full logo for header & About modal
- [office-ocr-icon.png](file:///e:/spring%20boot/Office-OCR/assets/branding/office-ocr-icon.png) (`162,712` bytes) — Scanner symbol icon
- [office-ocr-icon.ico](file:///e:/spring%20boot/Office-OCR/assets/branding/office-ocr-icon.ico) (`91,758` bytes) — Multi-resolution Windows ICO (`16x16`, `24x24`, `32x32`, `48x48`, `64x64`, `128x128`, `256x256`) applied to EXE icons, NSIS installers/uninstallers, desktop shortcuts, Start Menu shortcuts, window titlebar, and Windows taskbar
- [favicon.png](file:///e:/spring%20boot/Office-OCR/assets/branding/favicon.png) (`6,894` bytes) — Browser & Electron page favicon (`frontend/index.html`)
- [splash-logo.png](file:///e:/spring%20boot/Office-OCR/assets/branding/splash-logo.png) (`195,596` bytes) — Desktop splash screen (`desktop/splash.html`)

Default Electron and Vite icons/titles have been removed.

---

## 3. Bundled Offline Runtimes & Dependencies

### Server Installer (`Office-OCR-Server-Setup.exe`)
No manual Java, Python, Node.js, Tesseract, or PaddleOCR installation is required on the main office PC:
- **Bundled Java Runtime (`jre/`):** Self-contained slim JRE generated via `jlink` from JDK 21 (`java.base`, `java.logging`, `java.xml`, `java.sql`, `java.naming`, `java.desktop`, `java.management`, `java.instrument`, `java.security.jgss`, `java.net.http`, `jdk.unsupported`, `jdk.crypto.ec`)
- **Java Backend (`backend/`):** Production Spring Boot JAR (`office-ocr-backend-0.1.0.jar`, `50,401,464` bytes) with Jsoup, Apache POI, and local disk session persistence
- **Bundled Python 3.11 Runtime (`python/`):** Full offline Python 3.11 interpreter + site-packages (FastAPI, Uvicorn, OpenCV, pypdf, pypdfium2, pdfplumber, PaddleOCR/PaddlePaddle, Pillow, pytesseract)
- **Python OCR Application (`ocr-service/app/`):** Clean application source without caches/tests/jobs
- **Bundled Tesseract (`tesseract/`):** `tesseract.exe`, native DLLs, and `eng.traineddata`, `guj.traineddata`, `hin.traineddata`, `osd.traineddata`
- **Bundled Offline PaddleOCR Models (`paddlex/official_models/`):** `PP-OCRv5_server_det` and `en_PP-OCRv5_mobile_rec` (offline inference; zero runtime downloads)
- **Windows Service, Firewall & Backup Scripts (`scripts/`):**
  - [install-server-services.ps1](file:///e:/spring%20boot/Office-OCR/scripts/server-runtime/install-server-services.ps1) — Creates `%ProgramData%\OfficeOCRData\` (`clients`, `uploads`, `results`, `database`, `backups`, `temporary`, `logs`, `configuration`), configures restricted inbound Windows Firewall rule for TCP `8080` on `192.168.1.0/24` (Private/Domain profiles only; port `8000` remains localhost-only), and registers `OfficeOCRServerService` Scheduled Task (`AtStartup`, `SYSTEM`, auto-restart up to 3x)
  - [start-office-ocr-server.ps1](file:///e:/spring%20boot/Office-OCR/scripts/server-runtime/start-office-ocr-server.ps1) — Starts bundled Python OCR on `127.0.0.1:8000` and bundled Java backend on `0.0.0.0:8080`
  - [stop-office-ocr-server.ps1](file:///e:/spring%20boot/Office-OCR/scripts/server-runtime/stop-office-ocr-server.ps1) — Cleanly stops server processes on uninstall while preserving `%ProgramData%\OfficeOCRData\`
  - [backup-office-ocr-data.ps1](file:///e:/spring%20boot/Office-OCR/scripts/server-runtime/backup-office-ocr-data.ps1) — Local backup script for data directory

### Client Installer (`Office-OCR-Client-Setup.exe`)
- **Electron 35.7.5 Desktop Shell (`desktop/`):** [main.js](file:///e:/spring%20boot/Office-OCR/desktop/main.js), [preload.js](file:///e:/spring%20boot/Office-OCR/desktop/preload.js), [splash.html](file:///e:/spring%20boot/Office-OCR/desktop/splash.html)
- **React Production Bundle (`frontend-dist/`):** Built with Vite 6.4.6 + TypeScript 5.7.2 (no Vite dev server required; no Java or Python bundled)
- **Default Server Address:** `https://192.168.1.23:8080` (configurable via Server Settings UI with connection test and device enrollment)

---

## 4. Electron & LAN Security Verification

- **Electron Security (`desktop/main.js`):**
  - `contextIsolation: true`
  - `nodeIntegration: false`
  - `sandbox: true`
  - `webSecurity: true`
  - `setWindowOpenHandler(() => ({ action: 'deny' }))` and `will-navigate` restricted to `file://`
  - Device tokens encrypted at rest using Electron `safeStorage` (Windows DPAPI)
  - Strict IPC URL validation (`/^https?:\/\/[a-zA-Z0-9.\-:]+$/`)
- **LAN Security:**
  - Only Java server port `8080` allowed inbound on `192.168.1.0/24` (Private/Domain profiles)
  - Python OCR port `8000` bound strictly to `127.0.0.1`
  - Windows Firewall remains enabled; no public router port forwarding
  - `deleteAppDataOnUninstall: false` preserves client data during upgrades/uninstalls

---

## 5. Reproducible Master Build Script

- [build-office-ocr-release.ps1](file:///e:/spring%20boot/Office-OCR/scripts/build-office-ocr-release.ps1) — End-to-end reproducible build script for Java JAR, React production bundle, `jlink` JRE + Python + Tesseract + PaddleOCR staging, Client & Server NSIS EXE generation, and `SHA256SUMS.txt` publishing.

---

## 6. Executed vs. Pending Verification Results

| Verification Check | Status | Measured Evidence |
|---|---|---|
| Java Backend Production Build (`mvnw.cmd package -DskipTests`) | **PASS** | `office-ocr-backend-0.1.0.jar` (`50.4 MB`) |
| React Frontend Typecheck & Production Build (`tsc --noEmit && vite build`) | **PASS** | `FE_BUILD=0`, `dist/assets/index-BX9ePlDF.js` |
| Python OCR-Service Regression Suite (`pytest tests -q`) | **PASS** | `72 passed, 0 failed` |
| End-to-End 13-Document OCR, PAN-only, CIBIL-only, Conflict, Restart & Export Suite | **PASS** | `ALL_PERMANENT_FIX_TESTS: PASS` (see `PERMANENT_OCR_EXTRACTION_REPLACEMENT_REPORT.md`) |
| Unified 0–3 Guarantor Dashboard Stats, Filters & Duration Format | **PASS** | `G=0..3` totals `56/72/88/104`, `1402732 ms -> 23 min 22 sec` |
| Client Windows Installer Build (`dist:client`) | **PASS** | `Office-OCR-Client-Setup.exe` (`89.57 MB`, `MZ`, SHA-256 verified) |
| Server Windows Installer Build (`dist:server`) | **PASS** | `Office-OCR-Server-Setup.exe` (`516.50 MB`, `MZ`, SHA-256 verified) |
| **Clean Windows PC Install Test (No Java/Python/Node/OCR)** | **PENDING (Physical Target PC)** | No separate clean Windows VM/PC available on this dev machine; execute on target PC using `INSTALLATION_GUIDE.txt` |
| **Physical Office LAN Test (`192.168.1.23:8080` + Colleague PCs)** | **PENDING (Physical Office LAN)** | Target IP `192.168.1.23` is not reachable from this dev environment; test on office LAN after pen-drive install |

---

## 7. Remaining Blockers / Notes for Deployment

1. **Code Signing:** Installers are unsigned (`no code signing certificate configured`). Windows SmartScreen may show "More info → Run anyway" on first run until an organizational code-signing certificate is configured.
2. **Office-Local TLS Certificate:** Default client URL is `https://192.168.1.23:8080`. If deploying initially over HTTP LAN (`http://192.168.1.23:8080`) before installing a trusted office-local TLS certificate on `192.168.1.23`, update the Server Settings URL inside the client app or configure the PKCS#12 keystore in `server-config.json` / Spring Boot `application.properties`.
3. **Administrator Approval:** Running `Office-OCR-Server-Setup.exe` on the main office PC requires Administrator approval (UAC) to register the Windows Firewall rule (`192.168.1.0/24` TCP `8080`) and the `OfficeOCRServerService` startup task.

