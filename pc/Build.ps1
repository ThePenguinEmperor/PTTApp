# Builds dist\PTT.exe (one file, no console) with PyInstaller, then refreshes the desktop shortcut.
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot
python -m pip install --quiet --upgrade pywebview pyinstaller
if (-not (Test-Path "Ptt.ico")) { python tools\MakeIcon.py }
python -m PyInstaller --noconfirm --clean --onefile --windowed --name PTT --icon "$PSScriptRoot\Ptt.ico" `
    --add-data "$PSScriptRoot\web;web" --add-data "$PSScriptRoot\Ptt.ico;." `
    --distpath "$PSScriptRoot\dist" --workpath "$PSScriptRoot\build" --specpath "$PSScriptRoot\build" PttPc.py
if ($LASTEXITCODE -ne 0) { throw "PyInstaller failed" }
& "$PSScriptRoot\MakeShortcut.ps1"
