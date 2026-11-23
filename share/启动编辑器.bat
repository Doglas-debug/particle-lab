@echo off
chcp 65001 >nul
cd /d "%~dp0"
title Particle Lab 粒子编辑器

echo.
echo   正在启动粒子编辑器……
echo.

powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0serve.ps1" -Port 8712
if errorlevel 1 (
  echo.
  pause
)
