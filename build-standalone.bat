@echo off
setlocal
cd /d "%~dp0"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\build-standalone.ps1" %*
if errorlevel 1 (
  echo Office OCR standalone build failed.
  exit /b 1
)
echo Office OCR standalone build completed.
