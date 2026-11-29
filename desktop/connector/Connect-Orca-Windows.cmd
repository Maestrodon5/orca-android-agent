@echo off
rem Orca: connect this PC's AI apps (Claude Desktop, Codex, Cursor, Antigravity) to your phone.
where node >nul 2>nul
if errorlevel 1 (
  echo Orca needs Node.js. Install it from https://nodejs.org ^(or: winget install OpenJS.NodeJS.LTS^), then run this again.
  pause
  exit /b 1
)
set /p CODE="Code from Orca (Brain > Computer apps > Connect a computer), or press Enter to tap Allow on the phone: "
if "%CODE%"=="" (node "%~dp0orca-setup.js") else (node "%~dp0orca-setup.js" --code %CODE%)
pause
