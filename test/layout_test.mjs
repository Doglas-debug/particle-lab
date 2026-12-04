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
// 模板里拼出来的 id（如 `tab-${name}`）扫不到，这里从 app.js 里那组 tab 名单抓。
// 不写死名单：tab 从四个合并成三个时，写死的名单会让这条断言假失败（已发生过一次），
// 而它本来要检查的是「JS 会去取的 id 在页面里存在」。
{
  const appSrc = readFileSync(path.join(ROOT, 'web/app.js'), 'utf8');
  for (const m of appSrc.matchAll(/'(tab-[a-z0-9-]+)'/g)) used.add(m[1]);
}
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

// --- 6. 组名可配置，且默认值不变 -----------------------------------------
//
// 组名前是写死的 `1.0 shape`，于是整张地图所有装饰共用一个组——
// `group remove shape` 会一起端掉，做建筑的人不可能只有一个装饰。
//
// 两条断言守住两件不同的事：
//   a) 组名真的从参数来（不能再有写死的 `1.0 shape` 字面量）；
//   b) 默认组名仍然是 `shape`（老指令一个字节都不变，否则之前存的场景
//      和文档里所有例子都对不上）。

{
  const shapes = readFileSync(path.join(ROOT, 'web/shapes.js'), 'utf8');
  const shapesCode = shapes
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .split('\n').filter((l) => !/^\s*\/\//.test(l)).join('\n');

  // 写死的组名：指令尾部 `1.0 shape` / `1.0 shape\``。改成 groupArg(p) 后不该再有。
  const hardcoded = shapesCode.match(/1\.0\s+shape[\s`'"]/g);
  if (hardcoded) {
    bad('组名不写死', `shapes.js 里还有 ${hardcoded.length} 处写死的 \`1.0 shape\`，改回参数化`);
  } else {
    ok('组名不写死（走 groupArg(p)）');
  }

  // 两条 return 都必须经过 groupArg
  const callSites = (shapesCode.match(/\$\{groupArg\(p\)\}/g) || []).length;
  if (callSites >= 2) ok(`两条 return 都走 groupArg（${callSites} 处）`);
  else bad('两条 return 都走 groupArg', `只有 ${callSites} 处，conditional 或 parameter 漏了`);

  // 默认组名必须是 shape
  if (/^\s*group:\s*'shape',/m.test(shapesCode)) ok("COMMON_DEFAULTS.group 默认 'shape'");
  else bad('默认组名是 shape', '老指令会变，之前存的场景与文档例子全对不上');

  // UI 里要有组名输入框，并且真的被 add 进某个组——
  // 只定义 `_groupInput()` 而忘了在 `_renderPanel` 里 add 的话，
  // 输入框根本不会出现在面板上（`counts` 按 add 的调用次数统计）。
  const ui = readFileSync(path.join(ROOT, 'web/shape_ui.js'), 'utf8');
  const uiCode = ui.replace(/\/\*[\s\S]*?\*\//g, '')
    .split('\n').filter((l) => !/^\s*\/\//.test(l)).join('\n');
  if (/_groupInput\s*\(/.test(uiCode)) ok('面板有组名输入框（_groupInput）');
  else bad('面板有组名输入框', '缺 _groupInput，组名只能在指令里手改');
  if (/add\(['"][a-z]+['"],\s*this\._groupInput\(\)\)/.test(uiCode)) {
    ok('组名输入框被 add 进参数组');
  } else {
    bad('组名输入框被 add 进参数组', '只定义了没挂上，面板里不会出现');
  }
}

// --- 7. 造型按语义族分组，且每个形状都有族 -------------------------------
//
// 18 个形状平铺是 972px，左栏可用 676px——必须折叠。折叠依据必须是形状自己
// 声明的 `family`，不是 UI 里另写一份映射：那份映射在加形状时必然被忘掉，
// 而漏掉族的形状会静默消失（`SHAPES.filter` 抓不到它）。
{
  const shapes = readFileSync(path.join(ROOT, 'web/shapes.js'), 'utf8');
  const ids = [...shapes.matchAll(/^    id: '([a-z0-9-]+)',$/gm)].map((m) => m[1]);
  const fams = [...shapes.matchAll(/^    family: '([a-z]+)',$/gm)].map((m) => m[1]);
  if (ids.length > 0 && ids.length === fams.length) {
    ok(`${ids.length} 个形状都有 family`);
  } else {
    bad('每个形状都有 family',
      `形状 ${ids.length} 个但 family ${fams.length} 个：缺族的形状会被列表静默丢掉`);
  }

  // 族名必须都在 FAMILIES 里登记，否则那个族整块不渲染。
  const ui = readFileSync(path.join(ROOT, 'web/shape_ui.js'), 'utf8');
  const declared = new Set([...ui.matchAll(/\{ id: '([a-z]+)', title: '/g)].map((m) => m[1]));
  const unknown = [...new Set(fams)].filter((f) => !declared.has(f));
  if (unknown.length === 0) ok('族名都已在 FAMILIES 里登记');
  else bad('族名都已在 FAMILIES 里登记', `未登记：${unknown.join(', ')}（这些形状整块不显示）`);
}

// --- 8. 三个 tab，且配方那段两种内容都在 --------------------------------
//
// 四个 tab 时每栏只有 42px 宽，「官方案例」要 50px，一直被省略号截断
// （实测 scrollWidth 50 > clientWidth 40）。
{
  const html = readFileSync(path.join(ROOT, 'web/index.html'), 'utf8');
  const tabs = [...html.matchAll(/id="(tab-[a-z0-9-]+)"/g)].map((m) => m[1]);
  if (tabs.length === 3) ok(`三个 tab（${tabs.join(' / ')}）`);
  else bad('三个 tab', `现在是 ${tabs.length} 个：${tabs.join(', ')}`);

  const app = readFileSync(path.join(ROOT, 'web/app.js'), 'utf8');
  // 配方 tab 必须同时渲染官方案例与连招，否则那个 tab 只是改了名字。
  if (/renderRecipes/.test(app) && /examplesData\.examples/.test(app) && /examplesData\.sequences/.test(app)) {
    ok('配方 tab 同时渲染案例与连招');
  } else {
    bad('配方 tab 同时渲染案例与连招', '只渲染了一种，另一个 tab 的内容等于被删掉');
  }
  // 连招必须有「发全部」这个组级动作——点单条只能看到四条里的一句，
  // 没有组级入口时「连招」这个内容在界面上就等于不存在。
  if (/sendRecipe\s*\(/.test(app) && /recipe-send/.test(app)) {
    ok('连招有组级动作（发全部）');
  } else {
    bad('连招有组级动作（发全部）', '连招只能逐条点，四条叠在一起的效果看不到');
  }
}

// --- 9. 案例也有缩略图 --------------------------------------------------
//
// 案例没有 id，缩略图键用递增序号；paintThumbs 的第三个参数是「键 → 指令」表。
// 少传这个参数时案例条目会是没有缩略图的纯文字，而且不报错。
{
  const thumb = readFileSync(path.join(ROOT, 'web/shape_thumb.js'), 'utf8');
  if (/export function drawCommandThumb\s*\(/.test(thumb)) ok('有 drawCommandThumb（任意指令出缩略图）');
  else bad('有 drawCommandThumb', '案例不是造型库形状，没法走 drawThumb');

  const app = readFileSync(path.join(ROOT, 'web/app.js'), 'utf8');
  if (/paintThumbs\(thumbs,\s*undefined,\s*caseCmds\)/.test(app)) {
    ok('案例缩略图传了指令表');
  } else {
    bad('案例缩略图传了指令表', 'paintThumbs 会按 shape id 找形状，案例全都找不到');
  }
}


// --- 着色与生长（web/shapes.js 的子命令切换） ------------------------------

{
  // 这一节盯的是「默认档位不能改变老指令」与「打开开关必须真的换子命令」。
  // 两者都只能靠读代码来保：浏览器里要跑一遍仿真才看得出来，而仿真 2000 颗
  // 要几百毫秒，不适合放进这关。
  const shapes = readFileSync(path.join(ROOT, 'web/shapes.js'), 'utf8');
  // 剥掉注释再扫，否则解释这些坑的注释本身会被当成代码命中。
  const code = shapes.replace(/\/\*[\s\S]*?\*\//g, '')
    .split('\n').filter((l) => !/^\s*\//.test(l)).join('\n');

  // 默认档位：tint='none'、growRate=0 时必须仍然是 parameter，不能出现 rgba-/tick-。
  const cd = code.match(/export const COMMON_DEFAULTS = \{([\s\S]*?)\n\};/);
  if (cd && /tint:\s*'none'/.test(cd[1])) ok('默认不着色（tint=none）');
  else bad('默认不着色', "COMMON_DEFAULTS 里 tint 必须默认 'none'，否则所有老指令都会换成 rgba- 开头");
  if (cd && /growRate:\s*0/.test(cd[1])) ok('默认不生长（growRate=0）');
  else bad('默认不生长', 'growRate 必须默认 0，否则老指令会多出一个 cpt 参数');

  // 四条子命令映射都要有，缺一条就有一类形状无法着色/生长。
  for (const k of ['rgba-polar-parameter', 'rgba-parameter', 'tick-polar-parameter', 'tick-parameter']) {
    if (code.includes(`'${k}'`)) ok(`有子命令 ${k}`);
    else bad(`有子命令 ${k}`, '缺这条映射时，极坐标/直角坐标的某一类形状会静默不换子命令');
  }

  // 流动色必须在速度式里写（生成阶段的变量不跨阶段）。
  if (/kph=/.test(code) && /cr=0\.5\+0\.5\*sin\(kph\)/.test(code)) {
    ok('流动色写在速度式里（kph）');
  } else {
    bad('流动色写在速度式里', '生成阶段写的变量不会保留到速度阶段，色相轮必须放进 speedExpression');
  }
}

// --- 径向散开与爆发 -------------------------------------------------------

{
  // 这三条盯的是「默认值必须让老指令一字节不变」与「方向必须取出生偏移」。
  // 后者是这段代码里最容易被人「顺手改好」的地方：按当前位置写更直观，
  // 但它是正反馈，实测 400 tick 半径从 3 涨到 1982。
  const shapes = readFileSync(path.join(ROOT, 'web/shapes.js'), 'utf8');
  const code = shapes.replace(/\/\*[\s\S]*?\*\//g, '')
    .split('\n').filter((l) => !/^\s*\//.test(l)).join('\n');

  const cd = code.match(/export const COMMON_DEFAULTS = \{([\s\S]*?)\n\};/);
  if (cd && /spread:\s*0,/.test(cd[1])) ok('默认不散开（spread=0）');
  else bad('默认不散开', 'spread 必须默认 0，否则老指令会多出径向速度项');
  if (cd && /burst:\s*0,/.test(cd[1])) ok('默认不爆发（burst=0）');
  else bad('默认不爆发', 'burst 必须默认 0，否则老指令会多出振荡项');
  if (cd && /tintLoop:\s*true,/.test(cd[1])) ok('渐变默认首尾相接（tintLoop=true）');
  else bad('渐变默认首尾相接', 'tintLoop 默认 true 才是闭环；默认 false 会让闭合形状上留一道接缝');

  // 方向必须用出生偏移 dx/dy/dz。按当前位置写（x/|x|）在速度累加下是正反馈。
  // 例外是有界散开：它的目标半径随相位往返，跟随力必须沿**当前**半径方向，
  // 走出生方向会与自转耦合共振（实测 900 tick 从 12.6 炸到 3.6e19）。
  if (/vx=vx\+dx\/gr\*/.test(code) || /vx=vx\+dx\*bw/.test(code)) {
    ok('径向方向取出生偏移（dx/gr）');
  } else {
    bad('径向方向取出生偏移', '散开/爆发必须按 dx,dy,dz 推；按当前位置 x,y,z 推会指数爆炸');
  }
  if (/gr=max\(gr,0\.0001\)/.test(code)) ok('径向长度有下限（防 NaN）');
  else bad('径向长度有下限', '形状中心那颗偏移为 0，除它会得到 NaN，那颗粒子会直接死掉');
}

// --- 有界散开：散开范围与胀缩节奏 -----------------------------------------

{
  // 单向散开没有上界，跑久了会把整团推到很远（实测 1500 tick 从 12.6 涨到 110）。
  // 用户要的是「涨到一定大小后收缩回来再重新散开」。四种子方案里只有相位跟随
  // 可用：三阶跟随相位滞后更大（峰从 t≈63 推到 t≈75）、硬截断会塌成一层壳、
  // destory 是永久死亡不重生（实测 3497 颗全灭）。
  const shapes2 = readFileSync(path.join(ROOT, 'web/shapes.js'), 'utf8');
  const code2 = shapes2.replace(/\/\*[\s\S]*?\*\//g, '')
    .split('\n').filter((l) => !/^\s*\//.test(l)).join('\n');
  const cd2 = code2.match(/export const COMMON_DEFAULTS = \{([\s\S]*?)\n\};/);

  if (cd2 && /spreadRange:\s*0,/.test(cd2[1])) ok('默认不限散开范围（spreadRange=0）');
  else bad('默认不限散开范围', 'spreadRange 默认必须是 0，否则老指令的散开会从单向变成往返');
  if (cd2 && /spreadFreq:\s*0\.05,/.test(cd2[1])) ok('默认胀缩节奏 0.05');
  else bad('默认胀缩节奏', 'spreadFreq 默认 0.05 与 spreadRange=0 配套，改了两者会一起变');

  // 有界跟随必须沿当前半径方向：x/cr2，不能是 dx/gr。
  if (/vx=vx\+x\/cr2\*er\*/.test(code2)) ok('有界散开沿当前半径方向（x/cr2）');
  else bad('有界散开沿当前半径方向', '必须用 x/cr2；用 dx/gr 会与自转共振，实测 900 tick 炸到 3.6e19');
  if (/tr=gr\*\(1\+/.test(code2) && /kk=0\.5-0\.5\*cos\(t\*/.test(code2)) {
    ok('散开范围用余弦在 gr 与 gr*range 之间往返');
  } else {
    bad('散开范围用余弦往返', '目标半径要在出生半径与出生半径*范围之间平滑往返，不能硬截断');
  }

  // lightarm 的亮度段不能再自己算 fade——它曾经覆盖掉 growOutward 段算好的 alpha，
  // 导致「修好了」但生成出来的指令里还是旧公式。
  const armSeg = code2.match(/const light =[\s\S]*?`size=/);
  if (armSeg && !/sqrt\(x\*x\+y\*y\+z\*z\)\/max\(/.test(armSeg[0])) {
    ok('光的旋臂亮度段不再算半径比 fade');
  } else {
    bad('光的旋臂亮度段不再算半径比 fade', '两处都写 alpha，后者赢；fade 要交给 growOutward 段统一处理');
  }

  // 底噪上限必须够亮：0.14 顶格换算成 alpha 只有 9%~16%，等于看不见。
  const hazeSpec = code2.match(/\{ key: 'haze',[\s\S]*?\}/);
  const hazeMax = hazeSpec && Number((hazeSpec[0].match(/max:\s*([\d.]+)/) || [])[1]);
  if (hazeMax >= 0.4) ok(`星尘底噪上限够亮（max=${hazeMax}）`);
  else bad('星尘底噪上限够亮', `max 是 ${hazeMax}，换算成 alpha 只有 ~${(hazeMax * 0.9 * 100).toFixed(0)}%，用户会说看不见`);
}

// --- 参数面板的控件种类 ---------------------------------------------------

{
  // 勾选框和自由文本框都是后加的，两种都容易被重构成滑杆（`input[type=range]`
  // 是这里的默认写法）。它们各自的理由写在 shape_ui.js 的注释里，这里只保证
  // 「控件真的被挂到面板上」，否则 COMMON_DEFAULTS 里加了字段、面板上没有入口，
  // 那参数就永远改不了——而且不会报错。
  const ui = readFileSync(path.join(ROOT, 'web/shape_ui.js'), 'utf8');
  const code = ui.replace(/\/\*[\s\S]*?\*\//g, '')
    .split('\n').filter((l) => !/^\s*\//.test(l)).join('\n');

  if (/_bool\s*\(\s*key\s*,\s*spec\s*\)/.test(code)) ok('有勾选框控件 _bool');
  else bad('有勾选框控件', '布尔参数需要勾选框；写成滑杆要拖 0/1，写成下拉要点两下');
  if (/type\s*=\s*'checkbox'/.test(code)) ok('勾选框用 checkbox');
  else bad('勾选框用 checkbox', '_bool 里必须真的造 checkbox');
  if (/add\(['"]look['"],\s*this\._bool\(/.test(code)) ok('首尾相接挂到外观组');
  else bad('首尾相接挂到外观组', 'COMMON_DEFAULTS 里加了 tintLoop 却没挂控件，参数改不了');
  if (/add\(['"][a-z]+['"],\s*this\._groupInput\(\)\)/.test(code)) ok('组名输入框挂到面板');
  else bad('组名输入框挂到面板', '组名参数必须真的渲染出来');
}

// --- 流光方式 --------------------------------------------------------------

{
  // 四种流光是 2026-12-04 加的（用户 m11395「保留现有的。添加新的，看看效果。三个都看」）。
  // 断言的重点是**默认仍然是 flow**：glowMode 一旦换了默认值，18 个形状的默认指令
  // 全变，老场景与文档例子全部对不上，而那种改动不会让任何测试报错。
  const shapes = readFileSync(path.join(ROOT, 'web/shapes.js'), 'utf8');
  const ui = readFileSync(path.join(ROOT, 'web/shape_ui.js'), 'utf8');
  const code = shapes.replace(/\/\*[\s\S]*?\*\//g, '')
    .split('\n').filter((l) => !/^\s*\/\//.test(l)).join('\n');

  if (/^\s*glowMode:\s*'flow',/m.test(code)) ok("glowMode 默认 'flow'");
  else bad("glowMode 默认 'flow'", '默认一换，18 个形状的默认指令全变');

  for (const m of ['flow', 'sweep', 'ripple', 'pulse']) {
    if (new RegExp(`\\|\\s*'${m}'|'${m}',`).test(code) || code.includes(`'${m}'`)) ok(`流光方式含 ${m}`);
    else bad(`流光方式含 ${m}`, '四种里少一种，面板上就选不到');
  }

  // 面板上必须有入口，否则 COMMON_DEFAULTS 里加了字段也改不了，而且不会报错。
  if (/_select\('glowMode'/.test(ui)) ok('流光方式挂到面板');
  else bad('流光方式挂到面板', '加了参数没挂控件，用户永远选不到');

  // 涟漪的相位不能是纯 dis：球面/球壳上每颗的 dis 都等于半径，会退化成 pulse。
  if (/flr=sin\(\(dis\+[\d.]+\*dy\)/.test(code)) ok('涟漪相位带纵向项');
  else bad('涟漪相位带纵向项', '纯 dis 在球面上恒为一个值，涟漪会退化成整体呼吸');
}

// --- 正弦波与球面填充 ------------------------------------------------------

{
  // 这两样是用户 m03091 直接点出来的缺口（「添加正弦波的运动方式，这是波，不
  // 适用自转，可以通过改变相位实现波的运动形式」/「我没找到一团的设置在哪」）。
  //
  // 断言的重点不是「代码里有这个词」，而是**默认不启用**：waveAmp 默认 0、
  // fill 默认 surface，只要有一个默认值被改掉，18 个形状的默认指令就全变了，
  // 之前存的场景与文档例子全部对不上——而那种改动不会让任何测试报错。
  const shapes = readFileSync(path.join(ROOT, 'web/shapes.js'), 'utf8');
  const code = shapes.replace(/\/\*[\s\S]*?\*\//g, '')
    .split('\n').filter((l) => !/^\s*\/\//.test(l)).join('\n');

  for (const [key, want] of [
    ['waveAmp', '0'],
    ['waveLen', '6'],
    ['waveSpeed', '0.12'],
  ]) {
    const re = new RegExp(`^\\s*${key}:\\s*${want.replace('.', '\\.')},`, 'm');
    if (re.test(code)) ok(`${key} 默认 ${want}`);
    else bad(`${key} 默认 ${want}`, '默认值一变，18 个形状的默认指令全变');
  }
  if (/waveAxis:\s*'x'/.test(code)) ok("waveAxis 默认 'x'");
  else bad("waveAxis 默认 'x'", '非法值要能回落到 x');
  if (/waveDir:\s*'y'/.test(code)) ok("waveDir 默认 'y'");
  else bad("waveDir 默认 'y'", '非法值要能回落到 y');

  // 差分式：赋值式（`vy=A*sin(wp)`）每 tick 被覆盖，粒子只原地抖不传播。
  if (/wv=\$\{fmt\(amp \/ 2\)\}\*\(sin\(wp\)-sin\(wp-/.test(code)) ok('波用差分式推进');
  else bad('波用差分式推进', '写成 vy=A*sin(wp) 会让粒子原地抖，不是波');

  // 波必须接进速度表达式的 enabled 判据，否则表达式整体被判成 "null"、不接管速度。
  if (/waveActive\(p\)/.test(code)) ok('waveActive 接进判据');
  else bad('waveActive 接进判据', 'hasMotion 与 moving 都要认波，否则速度式变成 "null"');

  // 波的五项控件的挂载：只有 waveAmp 常显，其余在自己非 0 时出现。
  const ui = readFileSync(path.join(ROOT, 'web/shape_ui.js'), 'utf8');
  const uiCode = ui.replace(/\/\*[\s\S]*?\*\//g, '')
    .split('\n').filter((l) => !/^\s*\/\//.test(l)).join('\n');
  if (/_slider\('waveAmp'/.test(uiCode)) ok('正弦波幅挂到面板');
  else bad('正弦波幅挂到面板', 'COMMON_DEFAULTS 加了 waveAmp 却没入口，参数改不了');
  if (/_slider\('waveLen'/.test(uiCode) && /_select\('waveDir'/.test(uiCode)) ok('波的四项伴随控件存在');
  else bad('波的四项伴随控件存在', '波长/波速/传播方向/位移方向 缺一个，用户就无法指定波');

  // 球面填充：fill 参数必须在 sphere.params 里，且默认 surface（= 老指令不变）。
  if (/key:\s*'fill',\s*\n?\s*label:\s*'填充'/.test(code)) ok('球面有填充参数');
  else bad('球面有填充参数', '「一团的设置在哪」——填充入口必须在球面的参数里');
  if (/value:\s*'surface'/.test(code)) ok('填充默认表面');
  else bad('填充默认表面', '默认改成实心会让球面默认指令全变');
  // 半径因子：体积均匀要 pow(h,1/3)，不是线性。
  if (/pow\(a,\s*0\.333333\)/.test(code)) ok('体积填充用 pow(1/3)');
  else bad('体积填充用 pow(1/3)', '线性半径会让外圈点数按 r² 堆积，不是体积均匀');

  // 哈希必须用 t 不能用 k：只有 fibonacci 分支有 k。
  if (/a=sin\(t\*127\.1\+3\.7\)/.test(code)) ok('填充哈希用 t');
  else bad('填充哈希用 t', 'grid/random/spiral 三支没有 k，用 k 会生成引用未定义变量的指令');

  // 散开变淡：默认 0（老指令不变），且要按**爆发进度**算而不是按半径比。
  //
  // 半径比那版有两个毛病：①散开无界时 rr/br 会涨到几十倍，max(...,0.15) 把整团
  // （含底噪）一起压到下限；②它与 lightarm 亮度段各写一次 alpha，后者覆盖前者。
  // 改成按 `pr=1-(0.5-0.5*cos(t*w))` 的相位后，只在「炸开的那半个周期」变暗，
  // 收回来时亮度必然回到 1（实测 t=125 时 alpha 全部回 1.00）。
  if (/^\s*burstFade:\s*0,/m.test(code)) ok('burstFade 默认 0');
  else bad('burstFade 默认 0', '默认非 0 会让 18 个形状的默认指令全变');
  if (/pr=1-\(0\.5-0\.5\*cos\(t\*/.test(code) && /alpha=max\(1-\$\{f\}\*pr/.test(code)) {
    ok('变淡按爆发进度（相位）而不是半径比');
  } else {
    bad('变淡按爆发进度而不是半径比', '半径比在散开无界时会把整团（含底噪）压到下限');
  }
  if (!/rr\/br-1/.test(code)) ok('旧的半径比 fade 已清除');
  else bad('旧的半径比 fade 已清除', 'lightarm 亮度段里的旧公式会覆盖新 alpha，修复等于没生效');
  if (/add\(['"]motion['"],\s*this\._slider\('burstFade'/.test(uiCode)) ok('散开变淡挂到面板');
  else bad('散开变淡挂到面板', 'COMMON_DEFAULTS 加了 burstFade 却没入口，参数改不了');
}

// --- 11. 场景配方（scenes.json + 一键铺成多图层）--------------------------
//
// 这一节的断言都在防同一类失败：**配方看起来在、点下去没反应**。
// 场景配方是数据文件驱动的，任何一环（文件、加载、渲染、铺层、落盘）
// 断了，页面上都不会报错，只会安静地少一块。
{
  const app = readFileSync(path.join(ROOT, 'web/app.js'), 'utf8');
  const css = readFileSync(path.join(ROOT, 'web/style.css'), 'utf8');

  // 数据文件必须存在且结构完整。逐层校验比整体 JSON.parse 更有用：
  // parse 通过但 layers 为空，界面上是一个点不动的空组。
  let scenes = null;
  try {
    scenes = JSON.parse(readFileSync(path.join(ROOT, 'web/scenes.json'), 'utf8'));
  } catch (e) {
    bad('scenes.json 可解析', String(e && e.message ? e.message : e));
  }
  if (scenes) {
    ok('scenes.json 可解析');
    const list = Array.isArray(scenes.scenes) ? scenes.scenes : [];
    if (list.length >= 3) ok(`scenes.json 有 ${list.length} 个配方`);
    else bad('scenes.json 配方数', `只有 ${list.length} 个，至少要有聚变核心/行星发动机/波纹幕`);

    const problems = [];
    for (const sc of list) {
      if (!sc.id || !sc.name) problems.push(`${sc.id || '?'}: 缺 id 或 name`);
      if (!Array.isArray(sc.layers) || sc.layers.length === 0) {
        problems.push(`${sc.id}: 没有 layers`);
        continue;
      }
      for (const ly of sc.layers) {
        if (!ly.command) problems.push(`${sc.id}/${ly.name}: 没有 command`);
        // 每条都必须真的是一条 particlex 指令。空串或半截指令会让整层
        // 静默不生成粒子——场景里看着就是「少了一个部件」。
        else if (!/^particlex\s+\S+/.test(ly.command)) {
          problems.push(`${sc.id}/${ly.name}: 不是 particlex 指令`);
        }
        if (!ly.color) problems.push(`${sc.id}/${ly.name}: 没有 color`);
      }
    }
    if (problems.length === 0) ok('每个配方的图层都完整');
    else bad('每个配方的图层都完整', problems.slice(0, 3).join(' / '));
  }

  // 加载入口：缺了 scenes.json 也不该让整页打不开。
  if (/async function loadScenes\s*\(/.test(app)) ok('有 loadScenes');
  else bad('有 loadScenes', 'scenes.json 不会被读');

  // 铺层必须全落在 tick 0。这是与连招最本质的区别：连招错开 10 tick
  // 依次上场，场景配方是「同时存在的几个部件」，错开就变成先后播放。
  if (/function applySceneRecipe\s*\(/.test(app)) ok('有 applySceneRecipe');
  else bad('有 applySceneRecipe', '点「铺进场景」没东西接着');

  const sceneFn = app.slice(app.indexOf('function applySceneRecipe'));
  const body = sceneFn.slice(0, sceneFn.indexOf('\nfunction ', 10) + 1 || 2500);
  if (/addLayer\(/.test(body)) ok('铺层走 addLayer');
  else bad('铺层走 addLayer', '绕开 addLayer 会漏掉 id/颜色/事件归一化');
  if (!/RECIPE_GAP/.test(body)) {
    ok('场景配方不错开 tick');
  } else {
    bad('场景配方不错开 tick', '配方是同时存在的部件，错开就变成先后播放');
  }

  // 落盘。这条是实测踩出来的：onChange() 在非场景模式下直接 return，
  // 铺完配方刷新页面就没了。
  if (/saveScene\(scene\)/.test(body)) ok('铺层后落盘');
  else bad('铺层后落盘', 'onSceneChanged 在配方页不自执行，刷新就丢');

  // 色点：配方自己指定颜色，但 addLayer 会按 LAYER_COLORS 取。没改回来的话
  // 时间轴上的层色条与设计配色对不上。
  if (/layer\.color\s*=/.test(body)) ok('图层使用配方配色');
  else bad('图层使用配方配色', 'addLayer 按序号取色，配方指定的颜色会丢');

  // 样式：没有这两条，色点是一个占满整列的黑方块、说明行贴着边缘。
  if (/\.layer-dot\s*\{/.test(css)) ok('色点有样式');
  else bad('色点有样式', '8px 的 span 没有尺寸会撑成整格');
  if (/\.recipe-note\s*\{/.test(css)) ok('配方说明有样式');
  else bad('配方说明有样式', '说明行会与条目挤在一起');
}

// --- 光的旋臂：速度式只能拼一次 ----------------------------------------------
//
// 2026-11-20 实测的真 bug：lightarm 自己先调 speedExpression 生成完整速度式、
// 当 speedOverride 传给 cmd()，而 speedExpression 的 override 分支是「push 完
// 继续往下走完函数体」，于是散开/爆发/变淡各被拼了两遍。
// 两遍不是等效重复：vx=vx+... 是每 tick 累加，同一个推力给两次就是正反馈。
// 实测用户那条跑 2400 tick 半径从 14 涨到 330（23 倍），alpha 从 1.00 掉到 0.18。
//
// 断言盯的是「生成出来的指令里那几个段只出现一次」，而不是代码怎么写——
// 写法可以变（speedExtra / 拆函数），重复拼接的现象不能回来。
{
  const shapes = readFileSync(path.join(ROOT, 'web/shapes.js'), 'utf8');
  const armBuild = shapes.slice(shapes.indexOf("id: 'lightarm'"));
  const armBody = armBuild.slice(0, armBuild.indexOf('\n  },\n') + 1 || 4000);
  // 只扫代码，不扫注释：这段的注释里正好写着「原来的写法是 speedOverride」，
  // 一起扫会永远报失败（这个坑上一节的 getBoundingClientRect 断言也踩过）。
  const armCode = armBody
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .split('\n').filter((l) => !/^\s*\/\//.test(l)).join('\n');

  if (!/speedOverride/.test(armCode)) ok('光的旋臂不再自拼速度式');
  else bad('光的旋臂不再自拼速度式', 'speedOverride 会被 speedExpression 再叠一遍散开/爆发/变淡');

  if (/speedExtra/.test(armCode)) ok('光的旋臂用 speedExtra 追加亮度');
  else bad('光的旋臂用 speedExtra 追加亮度', '亮度段要靠 speedExtra 挂，不能自己拼整条');
}

// --- 光的旋臂：跑起来不能单调膨胀 --------------------------------------------
//
// 上一条只管「指令文本里没有重复段」，这条管行为：真跑一遍看半径有没有收敛。
// 分开写是因为文本对不代表行为对（第一版 alpha=min(alpha,la) 就是文本干净、
// 行为单调衰减）。这里只测「爆发」——它是唯一设计成往返的开关；
// 散开（spread）本身就是单向的，不该拿来判收敛。
{
  const { buildShapeCommand } = await import('../web/shapes.js');
  const { parseCommand } = await import('../src/command/parser.js');
  const { createSimulation } = await import('../src/sim/simulator.js');

  const { command } = buildShapeCommand('lightarm', {
    radius: 17, arms: 4, twist: 1.6, width: 0.95, thick: 0.7, core: 0.4,
    pattern: 0.3, haze: 0.14, volume: 0.95, count: 1200, spin: 0.5, edgeLock: 1,
    burst: 9, burstFreq: 0.12, burstFade: 0.3, growRate: 0,
  });
  const sim = createSimulation(parseCommand(command), { origin: [0, 0, 0], seed: 7 });
  const maxAt = [];
  for (let i = 0; i <= 1200; i++) {
    if (i % 300 === 0) {
      maxAt.push(Math.max(...sim.particles.map((p) => Math.hypot(p.x, p.y, p.z))));
    }
    sim.step();
  }
  // 末段与中段的天花板不该差一个量级：能回缩的爆发在 17~26 之间来回。
  const peak = Math.max(...maxAt.slice(1));
  const tail = Math.max(...maxAt.slice(-2));
  if (tail < peak * 1.6) ok(`光的旋臂爆发会回缩（峰 ${peak.toFixed(1)}，末段 ${tail.toFixed(1)}）`);
  else bad('光的旋臂爆发会回缩', `只涨不回：峰 ${peak.toFixed(1)} → 末段 ${tail.toFixed(1)}`);
}

// --- 汇总 -----------------------------------------------------------------

if (fails.length > 0) {
  console.error(`\n页面骨架：${fails.length} 项失败`);
  process.exit(1);
}
console.log('\n页面骨架：全部通过');
