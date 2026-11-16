// 页面骨架的静态守卫。不启动浏览器，只读 index.html 与 style.css 的文本。
//
// 这道关存在的原因：布局改坏时 JS 一行都不会报错，页面照样跑出一条指令、
// 粒子照样在动，只是画布被挤成一条缝、或者某个控件的 id 在重排时丢了。
// 前者要靠人眼看，后者要到用户点那一刻才炸。两条都在这里用文本断言挡掉。
//
// 它不验证「看起来好看」——那件事只能人验收。它只验证结构性事实：
//   1. JS 用到的每个 DOM id 都还在页面里
//   2. #app 是三栏 grid，且画布那栏是 1fr
//   3. 参数面板与指令框都在右栏（而不是还在底部）
//   4. style.css 里没有 `//` 注释（会把紧跟的规则整段吞掉，见文件头的坑）
//   5. 缩略图不向布局问尺寸（问布局会在元素隐藏时拿到 0，静默画错画布）

import { readFileSync } from 'node:fs';
import path from 'node:path';

const ROOT = path.resolve(import.meta.dirname, '..');
const html = readFileSync(path.join(ROOT, 'web/index.html'), 'utf8');
const css = readFileSync(path.join(ROOT, 'web/style.css'), 'utf8');

const fails = [];
const ok = (name) => console.log(`✔ ${name}`);
const bad = (name, detail) => { fails.push(name); console.log(`✘ ${name}${detail ? ` — ${detail}` : ''}`); };

// --- 1. JS 引用的 id 必须在页面上 -------------------------------------------

const jsFiles = ['app.js', 'scene_ui.js', 'shape_ui.js', 'doc_ui.js', 'renderer.js'];
const used = new Set();
for (const f of jsFiles) {
  const src = readFileSync(path.join(ROOT, 'web', f), 'utf8');
  for (const m of src.matchAll(/\$\('([a-z0-9-]+)'\)/g)) used.add(m[1]);
  for (const m of src.matchAll(/getElementById\('([a-z0-9-]+)'\)/g)) used.add(m[1]);
}
// 模板里拼出来的 id（如 `tab-${name}`）扫不到，这里显式补上 app.js 里那组 tab。
for (const n of ['tab-shape', 'tab-examples', 'tab-seq', 'tab-scene']) used.add(n);
// 时间轴那条 toolbar 的按钮由 scene_ui 自己按 id 取，见下一条扫描。
{
  const src = readFileSync(path.join(ROOT, 'web/scene_ui.js'), 'utf8');
  for (const m of src.matchAll(/getElementById\('([a-z0-9-]+)'\)/g)) used.add(m[1]);
}

const present = new Set([...html.matchAll(/id="([a-z0-9-]+)"/g)].map((m) => m[1]));
const missing = [...used].filter((id) => !present.has(id)).sort();
if (missing.length === 0) ok(`JS 引用的 ${used.size} 个 DOM id 全部存在`);
else bad('JS 引用的 DOM id 齐全', `页面里没有：${missing.join(', ')}`);

// --- 2. 三栏骨架 -----------------------------------------------------------

if (/grid-template-columns:\s*clamp\([^)]*\)\s+1fr\s+clamp\(/.test(css)) {
  ok('#app 是三栏 grid，中栏 1fr（画布拿剩余宽度）');
} else {
  bad('#app 三栏 grid', '没找到 `clamp(...) 1fr clamp(...)`；布局可能被改回两栏');
}

for (const id of ['rail', 'inspector']) {
  if (html.includes(`id="${id}"`)) ok(`有 #${id}`);
  else bad(`有 #${id}`, '左右两栏缺一栏');
}

// --- 3. 参数与指令搬进右栏 ------------------------------------------------

const inspector = html.slice(html.indexOf('id="inspector"'));
if (/id="inspector"[\s\S]*id="shape-panel"/.test(html)) ok('#shape-panel 在 #inspector 里');
else bad('#shape-panel 在右栏', '参数面板不在右栏');

if (/id="inspector"[\s\S]*id="command"/.test(html)) ok('#command 在 #inspector 里');
else bad('#command 在右栏', '指令框不在右栏');

if (/id="inspector"[\s\S]*id="doc-body"/.test(html)) ok('#doc-body 在 #inspector 里');
else bad('#doc-body 在右栏', '指令说明不在右栏');

if (inspector.includes('id="shape-panel"') && inspector.indexOf('id="shape-panel"') < inspector.indexOf('id="command"')) {
  ok('参数在指令之上（高频动作靠上）');
} else {
  bad('参数在指令之上', '顺序反了');
}

if (html.includes('id="command-wrap"')) ok('指令区可折叠（<details id="command-wrap">）');
else bad('指令可折叠', '缺 #command-wrap');

// 底部只剩播放控制 + 时间轴
const bottom = html.slice(html.indexOf('class="bottom"'), html.indexOf('id="inspector"'));
for (const id of ['speed', 'playing', 'timeline']) {
  if (bottom.includes(id)) ok(`底部条含 #${id}`);
  else bad(`底部条含 #${id}`);
}
for (const id of ['shape-panel', 'id="command"']) {
  if (!bottom.includes(id)) ok(`底部条不含 ${id}（已搬走）`);
  else bad(`底部条不含 ${id}`, '还有残留');
}

// --- 4. CSS 注释只能用 /* */ ---------------------------------------------

{
  const stripped = css.replace(/\/\*[\s\S]*?\*\//g, '');
  const lines = stripped.split('\n')
    .map((line, i) => ({ i: i + 1, line }))
    .filter(({ line }) => /^\s*\/\//.test(line));
  if (lines.length === 0) ok('style.css 无 // 注释');
  else bad('style.css 无 // 注释', `第 ${lines.map((l) => l.i).join(', ')} 行；会把紧跟的规则整段吞掉`);
}

// --- 5. 缩略图不能向布局问尺寸 -------------------------------------------
//
// drawThumb 第一版写的是 `canvas.getBoundingClientRect().width || canvas.width`。
// #shape-list 还没显示时 rect 宽是 0，于是回退到 canvas 的默认 width = 300，
// 14 张缩略图分别只点亮 90,000 个像素里的 394 个（0.4%），缩成 40px 显示时
// 淡得像坏了——不报错、不抛异常，只是"看起来有点淡"。
// 尺寸必须是模块常量，不能被布局或 DOM 状态影响。

{
  const thumb = readFileSync(path.join(ROOT, 'web/shape_thumb.js'), 'utf8');
  // 只看代码，不看注释：文件头正解释这个坑，注释里提到 API 名字不算调用。
  const thumbCode = thumb
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .split('\n').filter((l) => !/^\s*\/\//.test(l)).join('\n');
  if (/\.getBoundingClientRect\s*\(/.test(thumbCode)) {
    bad('缩略图不向布局问尺寸', 'shape_thumb.js 里还有 getBoundingClientRect 调用，隐藏时会拿到 0');
  } else {
    ok('缩略图不向布局问尺寸');
  }
  if (/export const THUMB_SIZE\s*=\s*40/.test(thumb)) ok('THUMB_SIZE 是常量 40');
  else bad('THUMB_SIZE 是常量 40', '与 style.css 的 .item .thumb 40px 不对应');

  // 绘制时 canvas.width 必须由 size 推导，而不是沿用 canvas 自己的默认值
  if (/canvas\.width\s*=\s*Math\.round\(size\s*\*\s*dpr\)/.test(thumb)) {
    ok('canvas 尺寸由 size 推导');
  } else {
    bad('canvas 尺寸由 size 推导', '尺寸没有显式赋值，会停留在 canvas.width 默认的 300');
  }
}

// --- 汇总 -----------------------------------------------------------------

if (fails.length > 0) {
  console.error(`\n页面骨架：${fails.length} 项失败`);
  process.exit(1);
}
console.log('\n页面骨架：全部通过');
