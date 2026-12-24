@echo off
setlocal
cd /d "%~dp0\.."

if not exist ".venv\Scripts\python.exe" (
    echo [ERROR] Virtual environment not found. Run scripts\install.bat first.
    exit /b 1
)
if not exist "frontend\node_modules" (
    echo [ERROR] Frontend dependencies not installed. Run scripts\install.bat first.
    exit /b 1
)

call ".venv\Scripts\python.exe" "scripts\_launcher.py"
if errorlevel 1 exit /b 1
endlocal
exit /b 0
