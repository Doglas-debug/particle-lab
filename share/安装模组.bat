@echo off
chcp 65001 >nul
setlocal enabledelayedexpansion
cd /d "%~dp0"
title Particle Lab 安装

echo.
echo   ==========================================
echo    Particle Lab 粒子特效模组 - 安装
echo   ==========================================
echo.

rem 版本号写在文件名里，升级时不用改这个脚本：认 particle-lab-*.jar 里最大的那个
set "JARDIR=%~dp0mods"
set "JAR="
set "JARNAME="
for %%F in ("!JARDIR!\particle-lab-*.jar") do (
  set "JAR=%%~fF"
  set "JARNAME=%%~nxF"
)
if not defined JAR (
  for %%F in ("%~dp0particle-lab-*.jar") do (
    set "JAR=%%~fF"
    set "JARNAME=%%~nxF"
  )
)
if not defined JAR (
  echo   [x] 找不到 particle-lab-*.jar
  echo       它应该在 mods 子文件夹里。请不要单独把这个 bat 拿出来。
  echo.
  pause
  exit /b 1
)

rem ---------------------------------------------------------------- 找游戏目录
set "MC="
if exist "%APPDATA%\.minecraft\versions\" (
  set "MC=%APPDATA%\.minecraft"
  goto :found
)
goto :ask

:ask
echo   没有在默认位置找到 .minecraft。
echo.
echo   请把 .minecraft 文件夹拖到本窗口，然后按回车。
echo   PCL 的话，就是启动器设置里显示的那个「游戏目录」。
echo.
set /p "MC=  > "
set "MC=!MC:"=!"
if "!MC!"=="" goto :fail
if not exist "!MC!\versions\" (
  echo.
  echo   [x] 这个目录下没有 versions 文件夹：!MC!
  echo.
  pause
  exit /b 1
)

:found
echo   游戏目录：!MC!
echo.
echo   已安装的游戏版本：
set /a n=0
for /d %%D in ("!MC!\versions\*") do (
  set /a n+=1
  set "V!n!=%%~nxD"
  echo     !n!. %%~nxD
)
if !n!==0 (
  echo.
  echo   [x] 一个版本都没有。先用启动器装好 Minecraft 26.3 + Fabric。
  echo.
  pause
  exit /b 1
)

echo.
set /p "pick=  输入要装的版本序号（选名字里带 Fabric 的那个）："
set "VER=!V%pick%!"
if "!VER!"=="" (
  echo.
  echo   [x] 序号无效。
  echo.
  pause
  exit /b 1
)

set "MODS=!MC!\versions\!VER!\mods"
set "ISFAB="
if exist "!MC!\versions\!VER!\!VER!.json" (
  findstr /i /c:"fabric-loader" "!MC!\versions\!VER!\!VER!.json" >nul 2>&1
  if not errorlevel 1 set "ISFAB=1"
)

echo.
echo   目标：!VER!
if not defined ISFAB (
  echo   [!] 这个版本看起来不是 Fabric 版本，模组装上也不会生效。
  set /p "go=  回车继续，输入 n 退出："
  if /i "!go!"=="n" exit /b 1
)

rem ---------------------------------------------------------------- 放 mod
if not exist "!MODS!\" mkdir "!MODS!"
copy /y "!JAR!" "!MODS!\" >nul
if errorlevel 1 (
  echo.
  echo   [x] 复制失败，可能是游戏正开着，或者没有写权限。
  echo       关掉游戏再试一次。
  echo.
  pause
  exit /b 1
)
echo   [ok] !JARNAME!

set "HASAPI="
for %%F in ("!MODS!\fabric-api-*.jar") do set "HASAPI=%%~nxF"
if defined HASAPI (
  echo   [ok] 已经有 !HASAPI!，跳过
) else (
  set "API="
  for %%F in ("!JARDIR!\fabric-api-*.jar") do set "API=%%~fF"
  if defined API (
    copy /y "!API!" "!MODS!\" >nul
    echo   [ok] fabric-api
  ) else (
    echo   [!] 包里没带 fabric-api，去 Modrinth 搜 Fabric API 装到同一个 mods 文件夹
  )
)

echo.
echo   ==========================================
echo    装好了。用启动器启动 !VER!，进游戏后在
echo    聊天栏敲  /particlex  试试。
echo   ==========================================
echo.
pause
exit /b 0

:fail
echo.
echo   [x] 没拿到有效的游戏目录。
echo.
pause
exit /b 1
