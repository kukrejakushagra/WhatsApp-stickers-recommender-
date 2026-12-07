@echo off
setlocal
rem AI Sticker Search: describes the stickers in this folder with a model on this PC.
rem The first time, it offers to download what it needs (Python if missing, Ollama and the model)
rem into the "AI model" folder here. Nothing is installed anywhere else.
cd /d "%~dp0"
title AI Sticker Search - describing stickers
set "PYDIR=%~dp0AI model\python"

if exist "%PYDIR%\python.exe" goto :private

rem A Python that really runs (Windows has a "python" shortcut that only opens the Store).
py -3 -c "import sys; sys.exit(0 if sys.version_info >= (3, 9) else 1)" >nul 2>nul
if not errorlevel 1 goto :py
python -c "import sys; sys.exit(0 if sys.version_info >= (3, 9) else 1)" >nul 2>nul
if not errorlevel 1 goto :python

echo Python isn't on this PC. This needs it to run, once, from this folder.
echo It can download a private copy of Python from python.org (about 11 MB) into:
echo   "%PYDIR%"
echo Nothing is installed anywhere else; deleting the folder removes it.
echo.
choice /c YN /m "Download it now"
if errorlevel 2 goto :nopython

powershell -NoProfile -ExecutionPolicy Bypass -Command "$ErrorActionPreference='Stop'; $ProgressPreference='SilentlyContinue'; [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12; $a = 'amd64'; $h = '9e35319bffedab8b36ad44d8f377cb4f1733bcec257a0b6d04d94f01486ddb38'; if ($env:PROCESSOR_ARCHITECTURE -eq 'ARM64') { $a = 'arm64'; $h = '7b58787a047b400edbfcb539aa3cdb4e2ed77bf0f22cae42b7c01cedd7dd6614' }; New-Item -ItemType Directory -Force -Path $env:PYDIR | Out-Null; $z = Join-Path $env:PYDIR 'python.zip'; Write-Host 'Downloading Python...'; Invoke-WebRequest -UseBasicParsing -Uri ('https://www.python.org/ftp/python/3.13.17/python-3.13.17-embed-' + $a + '.zip') -OutFile $z; if ((Get-FileHash -Algorithm SHA256 -Path $z).Hash -ne $h) { Remove-Item $z; throw 'The download is damaged (its checksum does not match).' }; Expand-Archive -Force -Path $z -DestinationPath $env:PYDIR; Remove-Item $z; Write-Host 'Python is ready.'"
if errorlevel 1 goto :failed
if not exist "%PYDIR%\python.exe" goto :failed

:private
"%PYDIR%\python.exe" describe.py %*
goto :eof

:py
py -3 describe.py %*
goto :eof

:python
python describe.py %*
goto :eof

:failed
echo.
echo Python couldn't be downloaded. Check the internet connection and double-click this again,
echo or install Python from https://www.python.org/downloads/ (tick "Add python.exe to PATH").
echo.
pause
goto :eof

:nopython
echo.
echo Nothing was downloaded. To set it up yourself, install Python from
echo https://www.python.org/downloads/ (tick "Add python.exe to PATH"), then double-click this again.
echo.
pause
