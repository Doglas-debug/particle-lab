// 把 web/ 打成一个可双击打开的单文件 HTML（share/粒子编辑器.html）。
//
// 为什么需要它：web/index.html 用 ES module 跨目录导入 `../src/**`，
// 浏览器在 file:// 下把这些导入一律按跨域拒绝（控制台只报 blocked by CORS policy），
// 所以直接双击 web/index.html 是一片空白。把整条依赖链合成一段脚本之后，
// 页面不再发任何外部请求，双击就能跑。
//
// examples.json / scenes.json 两个数据文件不靠改源码内联，而是在页面最前面
// 拦一层 fetch——原代码里的 fetch('./examples.json') 照常命中，只是数据从内存里来。
// 这样 web/ 下的源码一个字都不用为打包改，测试仍然测的是同一份代码。
//
// 用法：node tools/build_share.mjs
// 依赖 esbuild（本机在 .tmp/bundletest 下，或用 ESBUILD 环境变量指定）。

import fs from 'node:fs';
import path from 'node:path';
import { spawnSync } from 'node:child_process';

const ROOT = path.resolve(import.meta.dirname, '..');
const WEB = path.join(ROOT, 'web');
const OUT_DIR = path.join(ROOT, 'share');
const OUT_HTML = path.join(OUT_DIR, '粒子编辑器.html');
const TMP = path.join(ROOT, '.tmp', 'share-build');

// 只找原生 exe：node_modules/.bin 下那三个是 shim（shell 脚本 / .cmd / .ps1），
// 不经 shell 直接 spawn 会拿到 ENOENT。
function findEsbuild() {
  if (process.env.ESBUILD) return process.env.ESBUILD;
  const candidates = [
    path.join(ROOT, '.tmp', 'bundletest', 'node_modules', '@esbuild', 'win32-x64', 'esbuild.exe'),
    path.join(ROOT, 'node_modules', '@esbuild', 'win32-x64', 'esbuild.exe'),
  ];
  for (const p of candidates) if (fs.existsSync(p)) return p;
  throw new Error(
    '找不到 esbuild。装一个或用 ESBUILD=<esbuild.exe 路径> 指定，例如：\n'
    + '   cmd.exe /c "npm install --no-save esbuild"\n'
    + `已查找：\n  ${candidates.join('\n  ')}`,
  );
}

/** 把一段 JS 塞进 <script> 里之前必须处理的两个序列。 */
function safeForScript(code) {
  // `</script` 会提前结束脚本块；`<!--` 会把后续内容拖进 legacy 转义状态。
  const escaped = code.replace(/<\/script/gi, '<\\/script').replace(/<!--/g, '<\\!--');
  if (/<!--/.test(escaped)) throw new Error('内联脚本里仍有未转义的 <!--');
  return escaped;
}

const esbuild = findEsbuild();
fs.mkdirSync(TMP, { recursive: true });

const bundlePath = path.join(TMP, 'app.bundle.js');
console.log(`esbuild: ${esbuild}`);
const built = spawnSync(
  esbuild,
  [
    path.join(WEB, 'app.js'),
    '--bundle',
    '--format=iife',
    '--target=es2020',
    '--outfile=' + bundlePath,
    '--log-level=warning',
  ],
  { cwd: ROOT, encoding: 'utf8', shell: false },
);
if (built.status !== 0) {
  throw new Error(`esbuild 失败（${built.status}）：\n${built.stderr || built.stdout}`);
}
if (built.stderr && built.stderr.trim()) console.log(built.stderr.trim());

const bundle = fs.readFileSync(bundlePath, 'utf8');
const css = fs.readFileSync(path.join(WEB, 'style.css'), 'utf8');
const examples = JSON.parse(fs.readFileSync(path.join(WEB, 'examples.json'), 'utf8'));
const scenes = JSON.parse(fs.readFileSync(path.join(WEB, 'scenes.json'), 'utf8'));

let html = fs.readFileSync(path.join(WEB, 'index.html'), 'utf8');

// 1) 外链样式 → 内联样式
const linkTag = '<link rel="stylesheet" href="./style.css">';
if (!html.includes(linkTag)) throw new Error('index.html 里找不到 style.css 的外链，打包脚本要跟着改');
html = html.replace(linkTag, `<style>\n${css}\n</style>`);

// 2) 外链模块 → 内联数据 + 内联脚本
const scriptTag = '<script type="module" src="./app.js"></script>';
if (!html.includes(scriptTag)) throw new Error('index.html 里找不到 app.js 的脚本标签，打包脚本要跟着改');

const dataLiteral = JSON.stringify({ 'examples.json': examples, 'scenes.json': scenes })
  // JSON 里的 U+2028/U+2029 在旧解析器里还会断行；顺手换成转义。
  .replace(/\u2028/g, '\\u2028')
  .replace(/\u2029/g, '\\u2029');

const prelude = `<script>
// ---- 单文件版的自带数据 ----
// 原版页面 fetch('./examples.json') / fetch('./scenes.json')；单文件版没有同名文件可读，
// 所以在这里拦一层 fetch，数据直接从内存里回。web/ 下的源码不用为打包改任何一个字。
const __INLINE_DATA__ = ${dataLiteral};
(() => {
  const realFetch = window.fetch ? window.fetch.bind(window) : null;
  window.fetch = (input, init) => {
    const key = String(input).replace(/^\\.\\//, '');
    if (Object.prototype.hasOwnProperty.call(__INLINE_DATA__, key)) {
      return Promise.resolve(new Response(JSON.stringify(__INLINE_DATA__[key]), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      }));
    }
    // /api/** 走的是"推送到游戏"，单文件版没有本地服务可连，让它照原样失败，
    // 页面会显示"连不上预览服务"。想要推送就用 启动编辑器.bat 起服务。
    if (!realFetch) return Promise.reject(new Error('当前环境没有 fetch'));
    return realFetch(input, init);
  };
})();
</script>
<script>
${safeForScript(bundle)}
</script>`;

html = html.replace(scriptTag, prelude);

// 单文件版里不该再有任何外部引用；有的话是打包漏了。
const leftovers = [...html.matchAll(/(?:src|href)="(?!#|data:)([^"]+)"/g)].map((m) => m[1]);
if (leftovers.length) throw new Error(`单文件里还剩外部引用：${leftovers.join(', ')}`);

fs.mkdirSync(OUT_DIR, { recursive: true });
fs.writeFileSync(OUT_HTML, html, 'utf8');

const kb = (n) => (n / 1024).toFixed(1) + ' KB';
console.log(`\n已写出 ${path.relative(ROOT, OUT_HTML)}`);
console.log(`  脚本 ${kb(Buffer.byteLength(bundle))} · 样式 ${kb(Buffer.byteLength(css))}`
  + ` · 数据 ${kb(Buffer.byteLength(dataLiteral))} · 合计 ${kb(Buffer.byteLength(html))}`);
