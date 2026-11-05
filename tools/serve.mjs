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
