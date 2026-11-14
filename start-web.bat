@echo off
chcp 65001 >nul
rem Start the particle preview page, then open it in the default browser.
rem
rem Why a script instead of just double-clicking index.html: the page is written
rem as ES modules, and browsers block module imports from file:// (the console
rem reports "blocked by CORS policy"). It needs a local HTTP server.
rem This file is just that one command, wrapped, plus opening the browser.
cd /d "%~dp0"
echo.
echo   Preview: http://127.0.0.1:8712/
echo   Close this window to stop the server.
echo.
start "" http://127.0.0.1:8712/
node tools/serve.mjs
pause
