# 本地预览服务（PowerShell 版，不需要 Node）
#
# 做什么：
#   1. 在 127.0.0.1:8712 上把 粒子编辑器.html 提供出来
#   2. 把 /api/* 转发到游戏模组自带的 127.0.0.1:25580
#
# 为什么要有这一步：编辑器页面在 file:// 下打不开“发送到游戏”——页面的源是 null，
# 而游戏通道在另一个端口，浏览器按跨域处理，先发 OPTIONS 预检，模组那边没有这个
# 分支，直接 404，于是请求根本发不出去。把页面放到 http://127.0.0.1:8712 之后，
# /api/* 和页面同源，浏览器不再拦，转发这件事由这个脚本做。
#
# 用法：双击 启动编辑器.bat，或者
#   powershell -NoProfile -ExecutionPolicy Bypass -File serve.ps1 -Port 8712

param(
  [int]$Port = 8712,
  [string]$GamePort = 25580,
  # 自动化测试用：不自动开浏览器
  [switch]$NoBrowser
)

$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$page = Join-Path $here '粒子编辑器.html'

if (-not (Test-Path -LiteralPath $page)) {
  Write-Host "找不到 粒子编辑器.html（应该在 $here 里）" -ForegroundColor Red
  exit 1
}

$listener = New-Object System.Net.HttpListener
$prefix = "http://127.0.0.1:$Port/"
$listener.Prefixes.Add($prefix)

try {
  $listener.Start()
} catch {
  Write-Host "端口 $Port 起不来：$($_.Exception.Message)" -ForegroundColor Red
  Write-Host "可能是已经有一个编辑器在跑（那就直接用浏览器打开 $prefix），或者端口被别的程序占了。"
  exit 1
}

Write-Host ""
Write-Host "  粒子编辑器已启动：$prefix" -ForegroundColor Green
Write-Host "  推送到游戏走这里转发 -> http://127.0.0.1:$GamePort" -ForegroundColor DarkGray
Write-Host "  关掉这个窗口就停了。" -ForegroundColor DarkGray
Write-Host ""

if (-not $NoBrowser) { Start-Process $prefix }

# 单条指令上限，与模组侧保持一致：超了不是“指令失败”，是客户端编码失败直接掉线。
$CmdMaxChars = 32700
$GetAllow = @('health', 'stats', 'dump', 'chat', 'cap', 'nettest', 'groups', 'engine')

function Send-Bytes($res, [int]$code, [string]$ctype, [byte[]]$bytes) {
  $res.StatusCode = $code
  $res.ContentType = $ctype
  $res.ContentLength64 = $bytes.Length
  $res.OutputStream.Write($bytes, 0, $bytes.Length)
  $res.OutputStream.Close()
}

function Send-Text($res, [int]$code, [string]$text) {
  Send-Bytes $res $code 'text/plain; charset=utf-8' ([System.Text.Encoding]::UTF8.GetBytes($text))
}

function Send-Json($res, [int]$code, [string]$json) {
  Send-Bytes $res $code 'application/json; charset=utf-8' ([System.Text.Encoding]::UTF8.GetBytes($json))
}

# HttpListener 不会自己给你 body，得从 InputStream 读。
function Read-Body($req) {
  if (-not $req.HasEntityBody) { return '' }
  $reader = New-Object System.IO.StreamReader($req.InputStream, [System.Text.Encoding]::UTF8)
  try { return $reader.ReadToEnd() } finally { $reader.Close() }
}

try {
  while ($listener.IsListening) {
    $ctx = $listener.GetContext()
    $req = $ctx.Request
    $res = $ctx.Response
    $path = $req.Url.AbsolutePath

    try {
      if ($path -eq '/' -or $path -eq '/index.html') {
        Send-Bytes $res 200 'text/html; charset=utf-8' ([System.IO.File]::ReadAllBytes($page))
        continue
      }

      if ($path -eq '/favicon.ico') {
        Send-Bytes $res 204 'image/x-icon' ([byte[]]@())
        continue
      }

      if ($path.StartsWith('/api/')) {
        $name = ($path.Substring(5) -split '/')[0]
        $isCmd = ($name -eq 'cmd')

        if ($isCmd -and $req.HttpMethod -ne 'POST') {
          Send-Text $res 405 "405 $($req.HttpMethod) not allowed for /api/$name"
          continue
        }
        if (-not $isCmd) {
          if ($req.HttpMethod -ne 'GET') {
            Send-Text $res 405 "405 $($req.HttpMethod) not allowed for /api/$name"
            continue
          }
          if ($GetAllow -notcontains $name) {
            Send-Text $res 404 "404 /api/$name 不在白名单"
            continue
          }
        }

        $body = ''
        if ($isCmd) {
          $ctype = ''
          if ($req.ContentType) { $ctype = $req.ContentType.ToLower() }
          if (-not $ctype.StartsWith('application/json')) {
            Send-Text $res 415 '415 /api/cmd 需要 Content-Type: application/json'
            continue
          }
          $raw = Read-Body $req
          # 收 {"command": "..."} 或 {"commands": [...]}，也容忍直接给一段文本
          try {
            $obj = $raw | ConvertFrom-Json
            $c = $obj.command
            if ($null -eq $c) { $c = $obj.commands }
            if ($c -is [array]) { $body = ($c -join "`n") } else { $body = [string]$c }
          } catch {
            $body = $raw
          }
          if ($body.Length -gt $CmdMaxChars) {
            $msg = "指令 $($body.Length) 字符，超过上限 $CmdMaxChars。再长会被游戏客户端拒发并直接断线（数据包 32767 字符上限）。要跑更长的指令请拆成多条。"
            Send-Json $res 413 ("{""error"":""command-too-long"",""message"":""" + $msg + """}")
            continue
          }
        }

        $target = "http://127.0.0.1:$GamePort/$name"
        if ($req.Url.Query) { $target += $req.Url.Query }

        try {
          $init = @{ Method = $req.HttpMethod; Uri = $target; TimeoutSec = 20 }
          if ($isCmd) {
            $init.Body = [System.Text.Encoding]::UTF8.GetBytes($body)
            $init.ContentType = 'application/json; charset=utf-8'
          }
          $up = Invoke-WebRequest @init -UseBasicParsing
          Send-Json $res 200 $up.Content
        } catch [System.Net.WebException] {
          $we = $_.Exception
          if ($we.Response) {
            # 游戏回了 4xx/5xx：原样转回去，别把状态码吃掉
            $sr = New-Object System.IO.StreamReader($we.Response.GetResponseStream())
            $txt = $sr.ReadToEnd()
            $sr.Close()
            Send-Json $res ([int]$we.Response.StatusCode) $txt
          } else {
            $msg = $we.Message -replace '\\', '\\\\' -replace '"', '\"'
            Send-Json $res 502 ("{""error"":""game-unreachable"",""message"":""连不上游戏（127.0.0.1:$GamePort）：" + $msg + """}")
          }
        }
        continue
      }

      Send-Text $res 404 "404 $path"
    } catch {
      try { Send-Text $res 500 $_.Exception.Message } catch { }
    } finally {
      if ($res) { $res.Close() }
    }
  }
} finally {
  $listener.Stop()
  $listener.Close()
}
