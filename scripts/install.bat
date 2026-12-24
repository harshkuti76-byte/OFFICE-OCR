@echo off
setlocal enabledelayedexpansion
cd /d "%~dp0\.."

echo === Office-OCR Phase 1 Installation ===

set "PYTHON_CMD="
where py >nul 2>&1
if !errorlevel!==0 (
    py -3.11 --version >nul 2>&1
    if !errorlevel!==0 set "PYTHON_CMD=py -3.11"
)
if not defined PYTHON_CMD (
    where python >nul 2>&1
    if !errorlevel! neq 0 (
        echo [ERROR] Python 3.11+ was not found in PATH. Please install Python 3.11 and retry.
        exit /b 1
    )
    set "PYTHON_CMD=python"
)

for /f "tokens=*" %%v in ('!PYTHON_CMD! --version 2^>^&1') do echo Found %%v

where node >nul 2>&1
if !errorlevel! neq 0 (
    echo [ERROR] Node.js was not found in PATH. Please install Node.js LTS and retry.
    exit /b 1
)
for /f "tokens=*" %%v in ('node --version 2^>^&1') do echo Found Node.js %%v

where npm >nul 2>&1
if !errorlevel! neq 0 (
    echo [ERROR] npm was not found in PATH. Please install Node.js/npm and retry.
    exit /b 1
)

if not exist ".env" (
    copy ".env.example" ".env" >nul
    echo Created .env from .env.example
)

if not exist ".venv\Scripts\python.exe" (
    echo Creating Python virtual environment in .venv ...
    !PYTHON_CMD! -m venv .venv
    if !errorlevel! neq 0 (
        echo [ERROR] Failed to create Python virtual environment.
        exit /b 1
    )
)

echo Installing backend Python dependencies...
call ".venv\Scripts\activate.bat"
python -m pip install --upgrade pip
if !errorlevel! neq 0 (
    echo [ERROR] Failed to upgrade pip.
    exit /b 1
)
python -m pip install -r backend\requirements.txt
if !errorlevel! neq 0 (
    echo [ERROR] Failed to install backend dependencies from backend\requirements.txt.
    exit /b 1
)

echo Installing frontend Node dependencies...
pushd frontend
call npm install --no-audit --no-fund
if !errorlevel! neq 0 (
    popd
    echo [ERROR] Failed to install frontend dependencies.
    exit /b 1
)
popd

echo.
echo [OK] Office-OCR Phase 1 installation complete.
echo Run scripts\start.bat to launch the application.
endlocal
exit /b 0
