@echo off
setlocal enabledelayedexpansion
cd /d "%~dp0\.."

set "PID_DIR=%CD%\storage\.pids"

echo === Stopping Office-OCR Processes ===

for %%F in (frontend.pid java.pid ocr.pid) do (
    if exist "%PID_DIR%\%%F" (
        set /p TARGET_PID=<"%PID_DIR%\%%F"
        if defined TARGET_PID (
            tasklist /FI "PID eq !TARGET_PID!" 2>nul | findstr /C:"!TARGET_PID!" >nul
            if !errorlevel!==0 (
                echo Stopping %%F PID !TARGET_PID! ...
                taskkill /PID !TARGET_PID! /T /F >nul 2>&1
            )
        )
        del "%PID_DIR%\%%F" >nul 2>&1
    )
)

echo Done. Only Office-OCR processes were targeted.
endlocal
exit /b 0
