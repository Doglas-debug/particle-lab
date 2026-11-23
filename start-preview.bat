@echo off
chcp 65001 >nul
rem 一键打开新引擎预览器（preview/），并自动在默认浏览器里打开。
rem
rem 为什么需要脚本而不是双击 index.html：页面以 ES module 导入，
rem 浏览器对 file:// 下的模块导入一律按跨域拒绝（控制台报
rem "blocked by CORS policy"），看起来像路径写错了。
rem
rem 与 start-web.bat 的差别：那个开旧引擎编辑器（web/），这个开新引擎预览器
rem （preview/）。两个页面在同一个服务上，只是入口 URL 不同 ——
rem 所以如果服务已经在跑（多半是旧引擎开过），这里直接复用，不再起第二个。
rem
rem 注意本文件必须是 CRLF 行尾。LF 行尾时 cmd 会把 goto 与 & 连接的几行拆错，
rem 实测表现为「'ode' is not recognized」这种半个词被当成命令（node 少了首字母）。
cd /d "%~dp0"

set PORT=8712
set PAGE=http://127.0.0.1:%PORT%/preview/index.html

rem 服务已经在跑？直接开浏览器走人。
rem 用 node 探而不是 powershell：这台机器上 powershell 启动要 300ms 起步，
rem 而这段代码是用户每次点快捷方式都要等一次的。
node -e "const r=require('http').get(process.argv[1],{timeout:800},s=>{s.resume();process.exit(s.statusCode===200?0:1)});r.on('error',()=>process.exit(1));r.on('timeout',()=>{r.destroy();process.exit(1)})" "%PAGE%" 2>nul
if errorlevel 1 goto serve

echo.
echo   预览器已经在运行，直接打开：%PAGE%
echo.
if not defined PARTICLE_NO_OPEN start "" "%PAGE%"
exit /b 0

:serve
echo.
echo   预览器：%PAGE%
echo   关闭这个窗口即停止服务。
echo.
echo   （窗口里打印的「预览：http://127.0.0.1:%PORT%/」是旧引擎入口，忽略即可）
echo.
rem 浏览器要等服务真的 listen 之后再打开，否则先看到 ECONNREFUSED 错误页
rem 且不会自动重试。open-when-ready.mjs 负责探到 200 再开。
rem 写成后台跑它、前台跑 serve：serve 在前台才能被 Ctrl+C 或关窗口正常终止。
rem
rem PARTICLE_NO_OPEN 是给自动化自测用的开关（起服务但不开浏览器），
rem 平时不用设；留着是因为这个脚本本身要能在不想弹窗时被验证。
if not defined PARTICLE_NO_OPEN start /b "" node tools/open-when-ready.mjs "%PAGE%" 20
node tools/serve.mjs %PORT%
echo.
echo   服务已停止。
pause
