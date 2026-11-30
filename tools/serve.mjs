// 极简静态服务器：只为了在本地打开 web/ 下的预览页。
//
// 不能用 `file://` 直接打开——预览页是以 ES module 导入 `../src/**` 的，
// 浏览器对 file:// 下的模块导入一律按跨域拒绝（CORS），控制台只报
// "Access to script ... has been blocked by CORS policy"，看起来像路径写错了。
//
// 用法：node tools/serve.mjs [端口]
// 默认 http://127.0.0.1:8712/
//
// 路径解析规则（两个根，按顺序找）：
//   1. `<root>/web` + 请求路径  —— 页面本身与它的相对资源（./app.js、./examples.json）
//   2. `<root>` + 请求路径      —— 页面里 `../src/**` 这类跨目录导入
// 只用一个根会有坑：页面在 `/` 下，`./examples.json` 会解析成 `/examples.json`，
// 若根是项目目录就会 404；若根是 web/ 又会让 `../src` 跑到项目外。

import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';

const ROOT = path.resolve(import.meta.dirname, '..');
const WEB = path.join(ROOT, 'web');
const PORT = Number(process.argv[2] || 8712);

// ---------------------------------------------------------------- 游戏通道反代
//
// 为什么必须在这里反代，而不是让页面直连 25580：
// 页面的源是 127.0.0.1:8712，游戏通道是 127.0.0.1:25580，端口不同就是跨域。
// 实测三种写法全废（详见 docs/网页到游戏一键推送.md）：
//   mode:'cors'  → DebugServer 不返 Access-Control-Allow-Origin，TypeError
//   json 头 POST → 触发 OPTIONS 预检，dispatch 没有 OPTIONS 分支，落到 404
//   no-cors      → 指令能投进去，但响应是 opaque，读不到 accepted / stats / dump
// 同源反代把跨域变成同源：页面打 /api/cmd，由 Node 去连 25580。
//
// 安全：反代只绑 127.0.0.1，但"任意本地网页都能 POST 过来"这个洞仍然存在
// （跨域 simple request 不需要预检就能发出）。所以 /api/cmd 强制要求
// Content-Type: application/json —— 它不是 simple request 的三种合法类型
// （text/plain / x-www-form-urlencoded / multipart），跨域必须走预检，
// 而本服务不应答预检，浏览器就直接拒发。同源页面自己发则畅通无阻。
const GAME = 'http://127.0.0.1:25580';
const GAME_TOKEN = process.env.PARTICLE_LAB_TOKEN || '';
// 只放行这几个读端点。不把 /screenshot 链进来是因为它返回的是 base64 大图，
// 走反代没有收益，直接用 tools/mc_http.py 抓更省事。
const GAME_GET_ALLOW = new Set(['health', 'stats', 'dump', 'chat', 'cap', 'nettest', 'groups', 'engine']);

// 单条指令的字符上限。这个数不是随便取的：指令最终经
// ClientPacketListener.sendCommand → ServerboundChatCommandPacket 发出，
// 那个包的 writeUtf 默认上限是 32767 字符，超了服务端不是回错误、而是
// 客户端编码失败直接断线（实测：String too big (was 33101 characters, max 32767)
// → 掉回标题界面）。留 67 字符余量。
const CMD_MAX_CHARS = 32700;

async function proxyGame(req, res, apiPath, urlObj) {
  const name = apiPath.replace(/^\/api\//, '').split('/')[0];
  const isCmd = name === 'cmd';

  if (isCmd ? req.method !== 'POST' : req.method !== 'GET') {
    res.writeHead(405, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end(`405 ${req.method} not allowed for /api/${name}`);
    return;
  }
  if (!isCmd && !GAME_GET_ALLOW.has(name)) {
    res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end(`404 /api/${name} 不在白名单`);
    return;
  }

  let body;
  if (isCmd) {
    const ctype = (req.headers['content-type'] || '').toLowerCase();
    if (!ctype.startsWith('application/json')) {
      res.writeHead(415, { 'Content-Type': 'text/plain; charset=utf-8' });
      res.end('415 /api/cmd 需要 Content-Type: application/json');
      return;
    }
  }

  try {
    if (isCmd) {
      const chunks = [];
      for await (const c of req) chunks.push(c);
      const raw = Buffer.concat(chunks).toString('utf8');
      // 收 {"command": "..."} 或 {"commands": [...]}，也容忍直接给一段文本
      let text;
      try {
        const parsed = JSON.parse(raw);
        const c = parsed.command ?? parsed.commands;
        text = Array.isArray(c) ? c.join('\n') : String(c ?? '');
      } catch {
        text = raw;
      }
      // 超长会让游戏断线，而不是返回一个错误。宁可在这一层拒掉，
      // 也不要把玩家的客户端踢出世界。
      if (text.length > CMD_MAX_CHARS) {
        res.writeHead(413, { 'Content-Type': 'application/json; charset=utf-8' });
        res.end(JSON.stringify({
          error: 'command-too-long',
          message: `指令 ${text.length} 字符，超过上限 ${CMD_MAX_CHARS}。`
            + '再长会被游戏客户端拒发并直接断线（数据包 32767 字符上限）。'
            + '要跑更长的指令请拆成多条。',
        }));
        return;
      }
      body = text;
    }

    const target = `${GAME}/${name === 'cmd' ? 'cmd' : name}${urlObj.search || ''}`;
    const init = { method: req.method, headers: {} };
    if (GAME_TOKEN) init.headers['Authorization'] = `Bearer ${GAME_TOKEN}`;
    if (body !== undefined) init.body = body;

    const upstream = await fetch(target, init);
    const buf = Buffer.from(await upstream.arrayBuffer());
    res.writeHead(upstream.status, {
      'Content-Type': upstream.headers.get('content-type') || 'application/json; charset=utf-8',
      'Cache-Control': 'no-store',
    });
    res.end(buf);
  } catch (e) {
    // 游戏没开 / 模组没装 / 通道没启，都落到这里。给页面一句能读懂的话，
    // 而不是让它去猜 "Failed to fetch"。
    res.writeHead(502, { 'Content-Type': 'application/json; charset=utf-8' });
    res.end(JSON.stringify({ error: 'game-unreachable', message: String(e?.message || e) }));
  }
}

const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.svg': 'image/svg+xml',
  '.ico': 'image/x-icon',
  '.mp4': 'video/mp4',
  '.webm': 'video/webm',
  '.gif': 'image/gif',
};

const server = http.createServer((req, res) => {
  let urlPath;
  try {
    urlPath = decodeURIComponent(new URL(req.url, 'http://x').pathname);
  } catch {
    res.writeHead(400).end('bad url');
    return;
  }
  if (urlPath === '/') urlPath = '/index.html';

  // 游戏通道反代必须排在静态文件之前：/api/* 在磁盘上不存在，
  // 交给下面的 tryNext 只会得到 404。
  if (urlPath.startsWith('/api/')) {
    proxyGame(req, res, urlPath, new URL(req.url, 'http://x'));
    return;
  }

  // 两个候选根依次尝试；都做目录穿越防护
  const candidates = [WEB, ROOT]
    .map((base) => path.resolve(base, '.' + urlPath))
    .filter((p) => p === ROOT || p.startsWith(ROOT + path.sep));

  if (candidates.length === 0) {
    res.writeHead(403).end('forbidden');
    return;
  }

  const tryNext = (i) => {
    if (i >= candidates.length) {
      res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
      res.end('404 ' + urlPath);
      return;
    }
    const filePath = candidates[i];
    fs.readFile(filePath, (err, data) => {
      if (err) {
        tryNext(i + 1);
        return;
      }
      res.writeHead(200, {
        'Content-Type': MIME[path.extname(filePath).toLowerCase()] || 'application/octet-stream',
        'Cache-Control': 'no-cache',
      });
      res.end(data);
    });
  };
  tryNext(0);
});

server.listen(PORT, '127.0.0.1', () => {
  console.log(`预览：http://127.0.0.1:${PORT}/`);
});
