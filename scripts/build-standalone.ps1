param(
    [switch]$SkipTests,
    [switch]$SkipInstaller
)

$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
$Stage = Join-Path $Root 'build-stage\standalone-bundle'
$Release = Join-Path $Root 'release'
$Desktop = Join-Path $Root 'desktop'
$JavaHome = if ($env:JAVA_HOME) { $env:JAVA_HOME } else { 'C:\Program Files\Java\jdk-21.0.10+7' }
$PythonRoot = if ($env:OFFICE_OCR_PYTHON_ROOT) { $env:OFFICE_OCR_PYTHON_ROOT } else { 'C:\Python311' }
$TesseractRoot = if ($env:OFFICE_OCR_TESSERACT_ROOT) { $env:OFFICE_OCR_TESSERACT_ROOT } else { 'C:\Program Files\Tesseract-OCR' }
$PaddleRoot = if ($env:OFFICE_OCR_PADDLE_MODELS) { $env:OFFICE_OCR_PADDLE_MODELS } else { Join-Path $env:USERPROFILE '.paddlex\official_models' }

function Assert-Path($Path, $Description) {
    if (-not (Test-Path -LiteralPath $Path)) { throw "Missing ${Description}: $Path" }
}

function Copy-Tree($Source, $Destination, $Description) {
    Assert-Path $Source $Description
    New-Item -ItemType Directory -Force -Path $Destination | Out-Null
    & robocopy $Source $Destination /E /R:2 /W:1 /XD '__pycache__' '.pytest_cache' 'tmp_jobs' 'tests' '__pycache__' /XF '*.pyc' '*.pdb' | Out-Null
    if ($LASTEXITCODE -gt 7) { throw "Could not copy $Description (robocopy exit $LASTEXITCODE)" }
}

Write-Host 'Office OCR standalone build 2.0.0' -ForegroundColor Cyan
Assert-Path (Join-Path $JavaHome 'bin\jlink.exe') 'Java jlink'
Assert-Path (Join-Path $Root 'backend\mvnw.cmd') 'Maven wrapper'
Assert-Path (Join-Path $PythonRoot 'python.exe') 'Python runtime'
Assert-Path (Join-Path $TesseractRoot 'tesseract.exe') 'Tesseract runtime'
Assert-Path (Join-Path $PaddleRoot 'PP-OCRv5_server_det\inference.pdiparams') 'Paddle detection model'
Assert-Path (Join-Path $PaddleRoot 'en_PP-OCRv5_mobile_rec\inference.pdiparams') 'Paddle recognition model'

Write-Host '[1/9] Running backend tests and package build' -ForegroundColor Cyan
Push-Location $Root
$env:JAVA_HOME = $JavaHome
if (-not $SkipTests) {
    & .\backend\mvnw.cmd -o -q -f backend\pom.xml test
    if ($LASTEXITCODE -ne 0) { throw 'Backend tests failed.' }
}
& .\backend\mvnw.cmd -o -q -f backend\pom.xml package -DskipTests
if ($LASTEXITCODE -ne 0) { throw 'Backend package build failed.' }
Pop-Location

Write-Host '[2/9] Building frontend' -ForegroundColor Cyan
Push-Location (Join-Path $Root 'frontend')
& npm.cmd run build
if ($LASTEXITCODE -ne 0) { throw 'Frontend production build failed.' }
Pop-Location

Write-Host '[3/9] Preparing clean standalone runtime bundle' -ForegroundColor Cyan
if (Test-Path -LiteralPath $Stage) { Remove-Item -LiteralPath $Stage -Recurse -Force }
New-Item -ItemType Directory -Force -Path $Stage | Out-Null
Copy-Tree (Join-Path $Root 'OCR-Service\app') (Join-Path $Stage 'ocr-service\app') 'OCR service'
Copy-Tree (Join-Path $Root 'ML') (Join-Path $Stage 'ML') 'offline ML rules'
Copy-Tree (Join-Path $Root 'config') (Join-Path $Stage 'config') 'document templates'
Copy-Tree $PythonRoot (Join-Path $Stage 'python') 'bundled Python'
Copy-Tree (Join-Path $PaddleRoot 'PP-OCRv5_server_det') (Join-Path $Stage 'paddlex\official_models\PP-OCRv5_server_det') 'Paddle detection model'
Copy-Tree (Join-Path $PaddleRoot 'en_PP-OCRv5_mobile_rec') (Join-Path $Stage 'paddlex\official_models\en_PP-OCRv5_mobile_rec') 'Paddle recognition model'

$TessOut = Join-Path $Stage 'tesseract'
New-Item -ItemType Directory -Force -Path (Join-Path $TessOut 'tessdata') | Out-Null
Copy-Item (Join-Path $TesseractRoot '*.exe') $TessOut -Force
Copy-Item (Join-Path $TesseractRoot '*.dll') $TessOut -Force
foreach ($lang in @('eng.traineddata', 'guj.traineddata', 'hin.traineddata', 'osd.traineddata')) {
    Assert-Path (Join-Path $TesseractRoot "tessdata\$lang") "Tesseract language data $lang"
    Copy-Item (Join-Path $TesseractRoot "tessdata\$lang") (Join-Path $TessOut "tessdata\$lang") -Force
}

Write-Host '[4/9] Building bundled Java runtime and backend' -ForegroundColor Cyan
New-Item -ItemType Directory -Force -Path (Join-Path $Stage 'backend') | Out-Null
Copy-Item (Join-Path $Root 'backend\target\office-ocr-backend-0.1.0.jar') (Join-Path $Stage 'backend') -Force
& (Join-Path $JavaHome 'bin\jlink.exe') --add-modules java.base,java.logging,java.xml,java.sql,java.naming,java.desktop,java.management,java.instrument,java.security.jgss,java.net.http,jdk.unsupported,jdk.crypto.ec --strip-debug --no-man-pages --no-header-files --compress=zip-6 --output (Join-Path $Stage 'jre')
if ($LASTEXITCODE -ne 0) { throw 'Bundled Java runtime creation failed.' }

Write-Host '[5/9] Validating staged resources' -ForegroundColor Cyan
Assert-Path (Join-Path $Stage 'backend\office-ocr-backend-0.1.0.jar') 'staged backend JAR'
Assert-Path (Join-Path $Stage 'python\python.exe') 'staged Python'
Assert-Path (Join-Path $Stage 'jre\bin\java.exe') 'staged Java'
Assert-Path (Join-Path $Stage 'ocr-service\app\main.py') 'staged OCR entrypoint'
Assert-Path (Join-Path $Stage 'ML\models\filename_doc_classifier.json') 'staged classifier model'
Assert-Path (Join-Path $Stage 'config\document_templates') 'staged document templates'

Write-Host '[6/9] Building universal Electron installer' -ForegroundColor Cyan
Push-Location $Desktop
& npm.cmd run dist:standalone
if ($LASTEXITCODE -ne 0) { throw 'Electron installer build failed.' }
Pop-Location

if (-not $SkipInstaller) {
    Write-Host '[7/9] Publishing installer and checksums' -ForegroundColor Cyan
    New-Item -ItemType Directory -Force -Path $Release | Out-Null
    $installer = Join-Path $Root 'release-build\Office-OCR-Setup-2.0.0.exe'
    Assert-Path $installer 'universal Office OCR installer'
    Copy-Item $installer (Join-Path $Release 'Office-OCR-Setup-2.0.0.exe') -Force
    $installerPath = Join-Path $Release 'Office-OCR-Setup-2.0.0.exe'
    $sha256 = [System.Security.Cryptography.SHA256]::Create()
    try {
        $hash = ([System.BitConverter]::ToString($sha256.ComputeHash([System.IO.File]::ReadAllBytes($installerPath)))).Replace('-', '').ToLowerInvariant()
    }
    finally {
        $sha256.Dispose()
    }
    "$hash  Office-OCR-Setup-2.0.0.exe" | Set-Content (Join-Path $Release 'SHA256SUMS.txt') -Encoding UTF8
    $size = [math]::Round((Get-Item (Join-Path $Release 'Office-OCR-Setup-2.0.0.exe')).Length / 1MB, 2)
    @(
        'Office OCR Standalone Build 2.0.0'
        "Installer: Office-OCR-Setup-2.0.0.exe"
        "SizeMB: $size"
        "SHA256: $hash"
        'Code signing: NOT SIGNED (no signing credentials supplied)'
        'External server dependency: none'
        'LAN exposure: none; Java and Python bind to 127.0.0.1'
    ) | Set-Content (Join-Path $Release 'BUILD-REPORT.txt') -Encoding UTF8
}

Write-Host '[8/9] Build artifacts ready' -ForegroundColor Green
Write-Host '[9/9] Standalone build completed' -ForegroundColor Green
