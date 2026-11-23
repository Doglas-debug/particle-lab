// 等本地服务真的能应答了，再调系统默认浏览器打开它。
//
// 为什么需要这个：`start "" http://...` 如果跑在 serve 起来之前，浏览器会立刻
// 拿到 ECONNREFUSED 并显示「无法访问此网站」——它不会自己重试，用户看到的是
// 一个错误页，然后得手动刷新。先探到 200 再开就没有这个窗口期。
//
// 用法：node tools/open-when-ready.mjs <url> [最多等几秒]
//
// 探不到也照样打开：那时更该让用户看见错误，而不是让脚本静默超时退出。

import http from 'node:http';
import { spawn } from 'node:child_process';

const url = process.argv[2];
if (!url) {
  console.error('用法：node tools/open-when-ready.mjs <url> [最多等几秒]');
  process.exit(2);
}
const budgetMs = (Number(process.argv[3]) || 15) * 1000;
const deadline = Date.now() + budgetMs;

function openIt() {
  // Windows 上走 `start`（cmd 内建），它按默认浏览器打开；
  // 其它平台退回各自的 opener，方便在别的机器上跑本文件自测。
  const cmd = process.platform === 'win32' ? 'cmd'
    : process.platform === 'darwin' ? 'open' : 'xdg-open';
  const args = process.platform === 'win32' ? ['/c', 'start', '', url] : [url];
  spawn(cmd, args, { detached: true, stdio: 'ignore' }).unref();
}

/** 连得上、回了 2xx/3xx 就算就绪。 */
function probe() {
  return new Promise((resolve) => {
    const req = http.get(url, { timeout: 800 }, (res) => {
      res.resume();               // 丢掉响应体，否则 socket 挂着不释放
      resolve(res.statusCode >= 200 && res.statusCode < 400);
    });
    req.on('error', () => resolve(false));
    req.on('timeout', () => { req.destroy(); resolve(false); });
  });
}

while (Date.now() < deadline) {
  if (await probe()) break;
  await new Promise((r) => setTimeout(r, 150));
}
openIt();
