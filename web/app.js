// 编辑器主逻辑：选指令 → 解析 → 仿真 → 逐 tick 画出来；或者跑一个多图层场景。
//
// 两种模式共用同一个渲染器与同一个播放循环，区别只在「谁在推进时间」：
//   单指令模式 → 一个 Simulation
//   场景模式   → 一个 ScenePlayer（内部同时活着多个 Simulation）
// 这样切模式时相机、播放速度、循环开关都不用重新学一遍。
//
// 一条关键的设计取舍：不做「预先烘焙所有帧」。6000 个粒子 × 上千 tick 存成帧序列
// 会吃掉几百 MB，而这条链路里真正贵的只有「编译表达式」，而它本来就有缓存
// （`src/engine/eval.js` 里的 Map）。所以每次循环重跑一遍仿真，几十毫秒的事。

import { parseCommand } from '../src/command/parser.js';
import { upgradeLegacyCommand } from '../src/command/legacy.js';
import { createSimulation } from '../src/sim/simulator.js';
import { PointRenderer } from './renderer.js';
import { SceneUI } from './scene_ui.js';
import { ShapeUI } from './shape_ui.js';
import { DocUI } from './doc_ui.js';
import { ScenePlayer, sceneBounds } from '../src/scene/player.js';
import { addLayer, emptyScene, normalizeScene, validateScene, eventShape } from '../src/scene/scene.js';
import { identifyShape } from './shape_id.js';
import { paintThumbs } from './shape_thumb.js';
import { clearScene, loadScene, saveScene } from './scene_store.js';

const TICKS_PER_SECOND = 20; // 与原版一致：20 tick = 1 秒

const $ = (id) => document.getElementById(id);
const canvas = $('canvas');
const listEl = $('list');
const statusEl = $('status');
const noticesEl = $('notices');
const tickbox = $('tickbox');
const errorbar = $('errorbar');
const commandBox = $('command');

const renderer = new PointRenderer(canvas);
renderer.onchange = () => drawCurrent();

let examplesData = null;
let scenesData = null;   // 手写场景配方（web/scenes.json），一配方 = 一组同时存在的图层
let sim = null;          // 单指令模式下的仿真
let player = null;       // 场景模式下的播放器（与 sim 互斥）
let sceneUI = null;
let shapeUI = null;
let docUI = null;
let sceneMode = false;
// 场景模式里可以就地打开造型面板生成指令（不用切到造型 tab 再复制回来）。
let sceneShapeOpen = false;
// 编辑选中事件时的防抖计时器（见 previewSceneCommand）
let previewTimer = 0;
// 上次会话恢复出来的图层数；0 表示没有存档。用于进入场景页时提示一次。
let restoredLayers = 0;
let simTicks = 0;
let playing = true;
let currentText = '';
// `run()` 有两个 await（等铺点、算包围盒），期间用户可能又点了一条案例。
// 每次 run 领一个序号，await 回来发现序号变了就整个放弃，否则旧的那次会把
// 新的 sim / status 覆盖掉，表现为「点了有反应但显示 0 粒子」。
let runSeq = 0;
let lastFrame = 0;
let acc = 0;

// ---------------------------------------------------------------------------
// 数据
// ---------------------------------------------------------------------------

async function loadExamples() {
  const res = await fetch('./examples.json');
  if (!res.ok) throw new Error(`读取 examples.json 失败：${res.status}`);
  examplesData = await res.json();
}

/**
 * 读 web/scenes.json（手写场景配方）。
 *
 * 与 examples.json 分开一个文件：案例来自别人的存档，是历史资料；场景配方是
 * 我们自己生成的、要跟着形状参数一起演进。混在一个文件里改一个就会动到另一个
 * 的 diff。
 *
 * 缺文件不致命——老版本没有它，页面该照常跑，只是少一块配方。
 */
async function loadScenes() {
  const res = await fetch('./scenes.json');
  if (!res.ok) throw new Error(`读取 scenes.json 失败：${res.status}`);
  scenesData = await res.json();
}

/**
 * 填充左栏列表。
 *
 * `autoSelect` 默认开着（点开「官方案例」就该直接看到第一条的效果）。
 * 首屏要关掉：那时默认页是造型面板，列表自动跑一条案例会先把造型的结果盖掉，
 * 而且白跑一次几百毫秒的仿真。
 */
function renderList(kind, autoSelect = true) {
  listEl.innerHTML = '';
  if (kind === 'recipe') {
    renderRecipes();
  }
  // 默认选中第一条
  if (autoSelect) {
    const first = listEl.querySelector('.item');
    if (first) first.click();
  }
}

/**
 * 「配方」列表：官方案例 + 连招，两段顺序渲染。
 *
 * 为什么合成一个 tab：官方案例（别人的单条指令）与连招（别人的多条成组）
 * 在用法上是同一件事——「点一下看效果」，而「造型」是「自己调出来的」。
 * 原来四个 tab 时左栏每栏只有 42px 宽，「官方案例」四个字要 50px，
 * 一直被省略号截断（实测 scrollWidth 50 > clientWidth 40）。
 *
 * 两段的分段标题沿用 `.group-label`，案例保留作者分组——作者是这些指令的
 * 来源信息，去掉之后「这条是谁做的」就查不到了。
 */
/**
 * 上一次案例缩略图那一轮的取消函数。
 *
 * 列表被重建（切 tab、重新载入）时旧的一轮还在往已脱离文档的 canvas 上画，
 * 不取消就是白烧 CPU；而且会与新的一轮抢 requestAnimationFrame 的帧。
 * 声明放在 renderRecipes 之前：模块顶层的 `let` 在 IIFE 里被用到时
 * 已经初始化完了，但读代码的人不该靠这个顺序去推。
 */
let cancelCaseThumbs = null;

function renderRecipes() {
  // 缩略图收集器：键 → canvas，以及键 → 指令原文。
  // 案例没有稳定 id，用递增序号当键（同一 source 可能重名）。
  const thumbs = {};
  const caseCmds = {};
  let thumbSeq = 0;

  // ---- 连招（放前面）----
  //
  // 放前面不是排版偏好：连招是**四条一组**，点任意一条只能看到其中一句，
  // 所以每组要有一个「发全部」把四条一次性铺进场景的新图层——这才是它
  // 唯一的正确用法。案例条目本身就是完整的，放后面让人先看到更实用的那块。
  // ---- 场景配方（放最前面）----
  //
  // 放最前面的理由与连招放前面不同：这些是**一次就位**的成品，点一下三个图层
  // 同时出现在 tick 0，不用调任何参数就能看见效果。用户进来第一个该试的是它。
  if (scenesData && scenesData.scenes.length > 0) {
    listEl.appendChild(el('div', 'group-label', '场景配方（多图层同时存在）'));
    for (const sc of scenesData.scenes) {
      const box = el('div', 'recipe');
      const head = el('div', 'recipe-head');
      head.appendChild(el('span', 'recipe-title', sc.name));
      head.appendChild(el('span', 'recipe-count', `${sc.layers.length} 层`));
      const send = el('button', 'recipe-send', '铺进场景');
      send.type = 'button';
      send.title = `把这 ${sc.layers.length} 条指令各铺一个图层，全部落在 tick 0`;
      send.onclick = (ev) => {
        ev.stopPropagation();
        applySceneRecipe(sc);
      };
      head.appendChild(send);
      box.appendChild(head);

      if (sc.note) {
        const note = el('div', 'recipe-note', sc.note);
        box.appendChild(note);
      }
      for (const ly of sc.layers) {
        const node = el('div', 'item');
        const dot = el('span', 'layer-dot');
        dot.style.background = ly.color || '#4ea1ff';
        const text = el('div', 'item-text');
        text.appendChild(el('div', 'name', ly.name));
        const meta = el('div', 'meta', ly.command.slice(0, 40) + '…');
        meta.title = ly.command;
        text.appendChild(meta);
        node.appendChild(dot);
        node.appendChild(text);
        node.dataset.cmd = ly.command;
        node.onclick = () => selectItem(node, ly.command);
        box.appendChild(node);
      }
      listEl.appendChild(box);
    }
  }

  listEl.appendChild(el('div', 'group-label', '连招（多条叠加）'));
  for (const seq of examplesData.sequences) {
    const box = el('div', 'recipe');
    const head = el('div', 'recipe-head');
    head.appendChild(el('span', 'recipe-title', seq.label));
    head.appendChild(el('span', 'recipe-count', `${seq.commands.length} 条`));
    box.appendChild(head);

    const send = el('button', 'recipe-send', '发全部');
    send.type = 'button';
    send.title = '把这组指令按 10 tick 的间隔依次加进场景的新图层';
    send.onclick = (ev) => {
      ev.stopPropagation();
      sendRecipe(seq);
    };
    head.appendChild(send);

    for (let i = 0; i < seq.commands.length; i++) {
      const cmd = upgradeLegacyCommand(seq.commands[i]);
      const node = el('div', 'item');
      node.appendChild(el('div', 'name', `第 ${i + 1} 条`));
      node.appendChild(el('div', 'meta', cmd.slice(0, 42) + '…'));
      node.onclick = () => selectItem(node, cmd);
      node.dataset.cmd = cmd;
      box.appendChild(node);
    }
    listEl.appendChild(box);
  }

  // ---- 官方案例（按作者分组）----
  const groups = new Map();
  for (const e of examplesData.examples) {
    if (!groups.has(e.author)) groups.set(e.author, []);
    groups.get(e.author).push(e);
  }
  for (const [author, items] of groups) {
    listEl.appendChild(el('div', 'group-label', author));
    for (const e of items) {
      const node = el('div', 'item');
      // 缩略图 + 文字两列，与造型列表同一套结构（.item 的两列网格）
      const thumb = el('canvas', 'thumb');
      const text = el('div', 'item-text');
      text.appendChild(el('div', 'name', e.source));
      const meta = el('div', 'meta', e.command.slice(0, 42) + '…');
      meta.title = e.command;
      text.appendChild(meta);
      node.appendChild(thumb);
      node.appendChild(text);
      // 展示与 dataset 保留案例原文（那是历史存档），进输入框时再升级字面量
      node.onclick = () => selectItem(node, upgradeLegacyCommand(e.command));
      node.dataset.cmd = e.command;
      listEl.appendChild(node);
      // 缩略图键用 dataset 里的索引而不是 shape id——案例没有 id，
      // 而同一个 source 名字可能出现两次（三个作者都有「正方体」类的东西）。
      thumbs[`c${thumbSeq++}`] = thumb;
      caseCmds[`c${thumbSeq - 1}`] = upgradeLegacyCommand(e.command);
    }
  }

  // 分帧画：18 条案例各跑一次仿真（十条 tick），一次性画完会卡住首屏。
  // 传 commands 表让它走 drawCommandThumb 而不是造型库的 drawThumb。
  cancelCaseThumbs?.();
  cancelCaseThumbs = paintThumbs(thumbs, undefined, caseCmds);
}


/**
 * 把一组连招铺进场景：新建一个图层，四条指令按 RECIPE_GAP 的间隔排开。
 *
 * 间隔取 10 tick（0.5 秒）：连招本身是「开场 → 持续 → 收场」的时序，
 * 四条同 tick 会同时发生，收场那条立刻把前面清的清掉；间隔太大会让
 * 用户点完看不到效果。10 tick 是能在时间轴上分得清、又不用等的长度。
 */
function sendRecipe(seq) {
  if (!sceneUI) {
    addNotice('场景还没准备好。', true);
    return;
  }
  const layer = sceneUI.newLayer();
  const RECIPE_GAP = 10;
  for (let i = 0; i < seq.commands.length; i++) {
    sceneUI.addEventToLayer(layer.id, upgradeLegacyCommand(seq.commands[i]), i * RECIPE_GAP);
  }
  const tail = (seq.commands.length - 1) * RECIPE_GAP;
  addNotice(`「${seq.label}」已进图层：${seq.commands.length} 条，0~${tail} tick`);
}

/**
 * 把一条场景配方铺成图层：**一层一条指令，全部在 tick 0**。
 *
 * 与 sendRecipe（连招）的区别就在这个 0：连招是四条按 10 tick 依次上场，
 * 所以必须错开；场景配方是「同时存在的几个部件」（核心、光晕、外爆），
 * 错开就变成先后播放，看到的是第一个部件单独出现——完全不是设计意图。
 *
 * 直接操作 scene 而不走 sceneUI.newLayer()：那个方法会为每一层调一次
 * render() + onChange()，三层就是三次全量重绘。这里在循环外只做一次。
 */
function applySceneRecipe(sc) {
  if (!sceneUI) {
    addNotice('场景还没准备好。', true);
    return;
  }
  const scene = sceneUI.getScene();
  for (const ly of sc.layers) {
    // addLayer 按新层序号从 LAYER_COLORS 取色，但配方自己指定了颜色（核心金、
    // 光晕青、外爆红）。取回来改掉——时间轴上层的色条是唯一能一眼看出
    // 「这条指令是哪一层的」的线索，配色必须跟设计一致。
    const layer = addLayer(scene, {
      name: ly.name,
      events: [{ tick: ly.tick || 0, command: ly.command }],
    });
    if (ly.color) layer.color = ly.color;
  }
  sceneUI.selected = null;
  sceneUI.render();
  // 注意：sceneUI.onChange() 是 onSceneChanged，它在非场景模式下会直接 return
  // （那时不该重启播放器）。所以落盘要自己做，否则在配方页铺完、切到场景页
  // 一看还在，刷新就没了。
  const saved = saveScene(scene);
  if (!saved.ok) addNotice(saved.error, true);
  addNotice(`「${sc.name}」已铺成 ${sc.layers.length} 个图层，同在 tick 0`);
}

function selectItem(node, cmd) {
  for (const n of listEl.querySelectorAll('.item.on')) n.classList.remove('on');
  node.classList.add('on');
  commandBox.value = cmd;
  run(cmd);
}

function el(tag, cls, text) {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text !== undefined) n.textContent = text;
  return n;
}

// ---------------------------------------------------------------------------
// 运行
// ---------------------------------------------------------------------------

/**
 * 跑一遍一次性仿真，求整条轨迹的包围盒。
 *
 * 为什么不直接拿当前帧的点去 fit：tick 模式刚建好时只有第一批 `cpt` 个粒子，
 * 按那点数量出来的相机是贴着底部尖端的；等后面几百个批次铺开，形状早就飞出
 * 视野，看起来像「渲染坏了」。这里多跑一遍只为了量尺寸，代价几十毫秒。
 *
 * 上限 400 tick / 30 万粒子·tick：够覆盖所有官方案例，又不至于让
 * 「begin=-3000 end=3000 step=0.01」这类极端指令把页面卡住。
 */
const BOUNDS_MAX_TICKS = 400;
const BOUNDS_MAX_WORK = 300000;

async function computeBounds(parsed) {
  let probe;
  try {
    probe = createSimulation(parsed, { origin: [0, 0, 0], seed: 12345 });
  } catch {
    return null;
  }
  // image / text 的铺点是异步的（读图、栅格化文字）。不 await 的话下面这个
  // 同步循环里 probe.step() 每次都直接 return，包围盒永远是空的。
  if (probe.pending) await probe.pending;
  const min = [Infinity, Infinity, Infinity];
  const max = [-Infinity, -Infinity, -Infinity];
  let work = 0;
  let ticks = 0;

  const visit = () => {
    for (const p of probe.particles) {
      if (p.x < min[0]) min[0] = p.x;
      if (p.y < min[1]) min[1] = p.y;
      if (p.z < min[2]) min[2] = p.z;
      if (p.x > max[0]) max[0] = p.x;
      if (p.y > max[1]) max[1] = p.y;
      if (p.z > max[2]) max[2] = p.z;
    }
    work += probe.particles.length;
  };

  visit();
  while (ticks < BOUNDS_MAX_TICKS && work < BOUNDS_MAX_WORK) {
    if (probe.done && probe.particles.length === 0) break;
    probe.step();
    ticks++;
    visit();
  }

  if (!Number.isFinite(min[0])) return null;
  return { min, max };
}

async function run(rawText) {
  // 领号：后面每个 await 之后都要确认自己还是最新那次，否则新指令的结果会被旧的那次覆盖。
  const my = ++runSeq;
  // 允许用户直接粘官网的老指令（`particleex polarparameter ...`）
  const text = upgradeLegacyCommand(rawText);
  currentText = text;
  errorbar.classList.remove('on');
  errorbar.textContent = '';
  noticesEl.innerHTML = '';

  let parsed;
  try {
    parsed = parseCommand(text);
  } catch (e) {
    showError(e, text);
    return;
  }

  let next;
  try {
    next = createSimulation(parsed, { origin: [0, 0, 0], seed: 12345 });
  } catch (e) {
    showError(e, text);
    return;
  }
  sim = next;
  simTicks = 0;

  for (const w of sim.warnings) addNotice(w, false);
  for (const er of sim.errors) addNotice(er, true);

  // 图像/文字模式要等异步铺点落地，否则这一帧是空的，看起来像指令没生效。
  if (sim.pending) {
    statusEl.innerHTML = `${escapeHtml(parsed.path.join(' '))} · 正在铺点…`;
    await sim.pending;
    if (my !== runSeq) return;
    for (const er of sim.errors) addNotice(er, true);
  }

  const total = sim.estimateTicks();
  tickbox.textContent = `tick 0 / ~${total}`;
  statusEl.innerHTML = `${escapeHtml(parsed.path.join(' '))} · <span class="n">${sim.particles.length}</span> 粒子`;

  // 对准：按整条轨迹的包围盒，而不是当前这一帧的点（见 computeBounds 的注释）
  if (!renderer.userMovedCamera) {
    const box = await computeBounds(parsed);
    if (my !== runSeq) return;
    if (box) renderer.fitBox(box.min, box.max);
    else renderer.fit(sim.particles);
  }
  if (my !== runSeq) return;
  drawCurrent();
}

function showError(e, text) {
  const cur = e && typeof e.cursor === 'number' ? e.cursor : -1;
  let msg = (e && e.message) || String(e);
  if (cur >= 0 && cur <= text.length) {
    msg += `\n位置 ${cur}：${text.slice(0, cur)}⟪这里⟫${text.slice(cur)}`;
  }
  errorbar.textContent = msg;
  errorbar.classList.add('on');
  statusEl.textContent = '指令有误';
  sim = null;
  renderer.draw([], { background: '#0a0d12' });
}

function addNotice(text, isErr) {
  // 同一条提示已经压在最下面就跳过。场景里连点「替换选中事件」、或在没选中事件
  // 时反复按 Ctrl+回车，会堆出十来个字完全一样的提示条，把画布上方糊住——实测
  // 撞到过。判等用文本 + 是否错误，两条不同的提示仍然都保留。
  const last = noticesEl.lastElementChild;
  if (last && last.textContent === text && last.classList.contains('err') === !!isErr) return;
  noticesEl.appendChild(el('div', isErr ? 'notice err' : 'notice', text));
}

function escapeHtml(s) {
  return s.replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[c]);
}

// ---------------------------------------------------------------------------
// 游戏通道：把指令推到运行中的游戏，再把粒子读回来对比
// ---------------------------------------------------------------------------
//
// 页面不能直连 25580，必须走 tools/serve.mjs 的 /api/* 同源反代。
// 三种直连写法实测全废（cors 被拒、json 头触发 OPTIONS 预检 404、no-cors 读不到响应），
// 细节见 docs/网页到游戏一键推送.md。
//
// 之所以不复用 `sim`，是因为「推送到游戏」和「预览」是两件事：
// 推送只要求指令语法合法，不要求已经算完仿真；反过来推送失败（游戏没开）也不该
// 影响预览。所以它自己解析一次、自己报错。

/** 调反代。返回解析后的 JSON；失败抛带中文消息的 Error。 */
async function gameApi(path, init) {
  let res;
  try {
    res = await fetch('/api/' + path, init);
  } catch (e) {
    // fetch 本身抛（不是 4xx/5xx）通常是预览服务没起来
    throw new Error(`连不上预览服务：${e.message}`);
  }
  const text = await res.text();
  let data;
  try {
    data = JSON.parse(text);
  } catch {
    data = { raw: text };
  }
  if (!res.ok) {
    const msg = data.message || data.raw || `HTTP ${res.status}`;
    throw new Error(data.error === 'game-unreachable' ? `连不上游戏（模组没开？）：${msg}` : msg);
  }
  return data;
}

/** 从命令行里取 group。取不到就当它没写（游戏侧 null）。 */
function groupOf(parsed) {
  const arg = parsed.args.find((a) => a.name === 'group');
  const v = arg && arg.value;
  return typeof v === 'string' && v && v !== 'null' ? v : null;
}

async function pushToGame() {
  const raw = commandBox.value.trim();
  if (!raw) return addNotice('命令框是空的', true);
  const text = upgradeLegacyCommand(raw);

  let parsed;
  try {
    parsed = parseCommand(text);
  } catch (e) {
    showError(e, text);
    return;
  }

  // 带位置参数的命令在游戏里按玩家脚下算，这里不做坐标替换；
  // 但 `~` 是相对玩家，所以推送前必须让玩家站到想放的位置。
  const group = groupOf(parsed);
  // 同一个组名反复推送会一直累加，直到撞上 16384 上限然后静默丢弃。
  // 先清一次是最省事的做法，代价是会把别处同名的组也清掉。
  const lines = [text];
  if (group) lines.unshift(`/particlex group remove ${group}`);

  try {
    const r = await gameApi('cmd', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ commands: lines }),
    });
    addNotice(`已发送 ${r.accepted} 条到游戏${group ? `（先清了组 ${group}）` : ''}`, false);
    if (sim) setTimeout(() => compareWithGame({ quiet: true }), 600);
  } catch (e) {
    addNotice(e.message, true);
  }
}

// /dump 的行格式（ParticleRunner.describeGroup）：
//   EndRodParticle[1] pos=(1.000, 2.000, 3.000) v=(0.0000, ...) age=41 rgba=...
// 只取 pos 就够算统计量了；速度与颜色不在对比范围内（浮点与 RNG 都不同源）。
const DUMP_LINE = /pos=\(([-\d.]+), ([-\d.]+), ([-\d.]+)\)/;

/** 从 /dump 的行里算统计量。与预览侧用同一套定义，数字才可比。 */
function statsOf(points) {
  const n = points.length;
  if (!n) return null;
  let sx = 0, sy = 0, sz = 0;
  let minX = Infinity, maxX = -Infinity;
  let minY = Infinity, maxY = -Infinity;
  let minZ = Infinity, maxZ = -Infinity;
  for (const [x, y, z] of points) {
    sx += x; sy += y; sz += z;
    if (x < minX) minX = x;
    if (x > maxX) maxX = x;
    if (y < minY) minY = y;
    if (y > maxY) maxY = y;
    if (z < minZ) minZ = z;
    if (z > maxZ) maxZ = z;
  }
  const cx = sx / n, cy = sy / n, cz = sz / n;
  // 半径用「到质心的距离」，与预览侧一致；不用包围盒对角线，那个对稀疏形状太敏感。
  let r2 = 0;
  for (const [x, y, z] of points) {
    const dx = x - cx, dy = y - cy, dz = z - cz;
    r2 += dx * dx + dy * dy + dz * dz;
  }
  return {
    n,
    centroid: [cx, cy, cz],
    rms: Math.sqrt(r2 / n),
    span: [maxX - minX, maxY - minY, maxZ - minZ],
  };
}

async function compareWithGame(opts = {}) {
  const group = sim ? groupOf(sim.cmd) : null;
  if (!group) {
    addNotice('这条指令没有组名，游戏里读不回来（组名是最后一个参数）', true);
    return;
  }

  let dump;
  try {
    dump = await gameApi(`dump?group=${encodeURIComponent(group)}&limit=20000`, { method: 'GET' });
  } catch (e) {
    addNotice(e.message, true);
    return;
  }

  const gamePoints = [];
  for (const line of dump.lines || []) {
    const m = DUMP_LINE.exec(line);
    if (m) gamePoints.push([+m[1], +m[2], +m[3]]);
  }
  if (!gamePoints.length) {
    addNotice(`游戏里组 ${group} 没有粒子（${dump.summary || ''}）`, true);
    return;
  }

  const game = statsOf(gamePoints);
  // 预览侧原点在 [0,0,0]，游戏侧在世界坐标——算半径/跨度前先把质心差抵掉，
  // 否则会看到「(0,0,0) 与 (-230, 8, -31) 差 230 米」这种毫无意义的数字。
  const previewPoints = sim ? sim.particles.map((p) => [p.x, p.y, p.z]) : [];
  const preview = statsOf(previewPoints);

  const lines = [
    `游戏：${game.n} 粒子 · RMS ${game.rms.toFixed(3)} · 跨度 ${game.span.map((v) => v.toFixed(2)).join(' × ')}`,
  ];
  if (preview) {
    lines.push(
      `预览：${preview.n} 粒子 · RMS ${preview.rms.toFixed(3)} · 跨度 ${preview.span.map((v) => v.toFixed(2)).join(' × ')}`,
    );
    const dn = game.n - preview.n;
    const dr = Math.abs(game.rms - preview.rms);
    // 判据是量级不是逐点：粒子数差为零、半径差在 1e-2 以内即认为一致。
    // 逐点对拍做不了——模组侧是 new Random() 无种子，预览侧种子固定 12345。
    const ok = dn === 0 && dr < 0.01;
    lines.push(ok ? '✓ 一致（粒子数与半径都在误差内）' : `✗ 不一致（粒子数差 ${dn}，RMS 差 ${dr.toFixed(4)}）`);
  }
  for (const l of lines) addNotice(l, preview ? !(game.n === preview.n) : false);
  if (!opts.quiet) statusEl.textContent = '已对比';
}
//
// 进入场景模式时把 `sim` 让位给 `player`：两者都会推进时间，同时存在就会双重
// 推进。`sceneMode` 这个布尔量是唯一的真值来源，渲染/推进/对准三处都先看它。

function enterSceneMode() {
  sceneMode = true;
  sim = null;
  $('scene-list').hidden = false;
  $('list').hidden = true;
  $('timeline-wrap').hidden = false;
  restartScene();
  // 必须放在 restartScene() 之后：它开头会 `noticesEl.innerHTML = ''`，
  // 先加提示就会被自己抹掉。
  if (restoredLayers > 0) {
    addNotice(`已恢复上次的场景：${restoredLayers} 个图层`, false);
    restoredLayers = 0;
  }
}

function exitSceneMode() {
  sceneMode = false;
  player = null;
  $('scene-list').hidden = true;
  $('list').hidden = false;
  $('timeline-wrap').hidden = true;
  if (currentText) run(currentText);
}

function restartScene() {
  const scene = sceneUI.getScene();
  const check = validateScene(scene);
  noticesEl.innerHTML = '';
  for (const e of check.errors.slice(0, 5)) {
    addNotice(`${e.layerName} · tick ${e.tick}：${e.message}`, true);
  }
  if (check.errors.length > 5) addNotice(`…还有 ${check.errors.length - 5} 条错误`, true);

  player = new ScenePlayer(scene, { origin: [0, 0, 0], seed: 12345 });
  simTicks = 0;
  seekKeys.clear();
  sceneUI.setPlayhead(0);
  statusEl.innerHTML = `场景 · <span class="n">0</span> 粒子`;
  tickbox.textContent = 'tick 0 / ~0';
  playing = true;
  $('playing').checked = true;
  acc = 0;

  // 相机按整条时间线对准（场景里第一条指令可能只有 1 个粒子，按它对准会缩到贴脸）
  sceneBounds(scene).then((box) => {
    if (!sceneMode) return;
    if (box) renderer.fitBox(box.min, box.max);
    else renderer.fit(player.particles);
    renderer.userMovedCamera = false;
    drawCurrent();
  });

  const pend = player.pending;
  if (pend) pend.then(() => drawCurrent());
  drawCurrent();
}

function advanceScene() {
  if (!player) return;
  const pend = player.pending;
  if (pend) {
    pend.then(() => drawCurrent());
    return;
  }
  if (player.finished) {
    // 空场景没有可循环的内容。不判这一条的话，finished 恒为 true（没有事件要
    // 触发，`every` 在空数组上返回 true），于是每 tick 都 restartScene 一次——
    // 既白白重建播放器，又每 tick 清空 notices，把「已清空」这类提示当场擦掉。
    const empty = ScenePlayer.flatten(sceneUI.getScene()).length === 0;
    if (!empty && $('loop').checked) {
      restartScene();
      return;
    }
    playing = false;
    $('playing').checked = false;
    return;
  }
  player.step();
  simTicks = player.tick;
  storeSeekKey(player);   // 正常播放也在存：第二次拖回同一段能直接续跑
  sceneUI.setPlayhead(player.tick);
  const n = player.particles.length;
  statusEl.innerHTML = `场景 · <span class="n">${n}</span> 粒子 · ${player.running.length} 个仿真`;
  tickbox.textContent = `tick ${player.tick} / ~${player.estimateTicks()}`;
  if (player.errors.length > 0) {
    for (const er of player.errors.splice(0)) addNotice(er, true);
  }
}

/** 从当前播放头重新开始播场景（改了图层/事件之后调用）。 */
function onSceneChanged() {
  if (!sceneMode) return;
  // 每次改动都落盘。场景文档只有几 KB，写 localStorage 是同步的微秒级操作，
  // 不需要防抖；而「忘了保存」这个失败模式比多写几次代价大得多。
  const saved = saveScene(sceneUI.getScene());
  if (!saved.ok) addNotice(saved.error, true);
  dropSeekKeys();
  restartScene();
}

/**
 * 把编辑过的指令套到「选中的那条事件」上（场景模式）。
 *
 * 为什么不是加事件：加事件会在同一个 tick 留下第二条，旧的那条还在跑，
 * 用户看到的是「改了没反应」。这也正是修之前的行为。
 */
function applyCommandToSelected(cmd, { strict = true, shape = null } = {}) {
  if (!sceneMode) return false;
  if (!sceneUI.hasSelection()) {
    if (strict) addNotice('先在时间轴上点一个事件，再改指令或点「替换选中事件」。', true);
    return false;
  }
  const text = cmd || commandBox.value.trim();
  if (!text) {
    if (strict) addNotice('命令框是空的。', true);
    return false;
  }
  const upgraded = upgradeLegacyCommand(text);
  // 边打字边预览时指令必然有半截状态（`particlex normal ~` 少参数）。这种中间
  // 状态**不能**写进事件：写进去就把用户原来那条好指令毁掉了，而且随手一个停顿
  // 就会落盘。所以先试解析，解析不了就保持原样，等下一次输入。
  try {
    parseCommand(upgraded);
  } catch (e) {
    if (strict) addNotice(`指令还不完整：${e.message}`, true);
    return false;
  }
  // 从参数面板来的改动要带上旁注，否则每次调参都会把旁注清掉、下次选中
  // 事件就回填不出参数；从命令框来的改动没有旁注，等于用户手改了指令，
  // 旧旁注已经对不上，replaceSelectedCommand 会自己清掉。
  const side = shape ? { id: shape.id, values: { ...shapeUI.values } } : null;
  if (!sceneUI.applyToSelected(upgraded, { shape: side })) {
    addNotice('替换失败：选中的事件已经不在了。', true);
    return false;
  }
  // 静默替换不走 onChange，落盘得自己来——否则改完刷新页面又变回旧指令。
  const saved = saveScene(sceneUI.getScene());
  if (!saved.ok) addNotice(saved.error, true);
  return true;
}

/**
 * 在造型列表里点了一个形状 → 直接落一条事件。
 *
 * 以前这条路要走四步：点「造型…」把左栏换成形状列表 → 挑形状 → 拖参数 →
 * 回时间轴点「加一条事件」。中间任何一步忘了都会停在「点了没反应」的状态，
 * 因为场景模式下没选中事件时滑杆是静默的。现在挑形状这一个动作就落事件，
 * 剩下的调参再走命令框预览那条老路。
 *
 * 落点规则和时间轴上的「加一条事件」一致：有选中的图层就用它，否则第一个
 * 图层，一个图层都没有才新建。落地后自动选中并切回图层树，让用户看得见。
 */
function addShapeEvent(cmd, shape) {
  const text = upgradeLegacyCommand(String(cmd || '').trim());
  if (!text) {
    addNotice('这个造型没有生成指令。', true);
    return false;
  }
  // 造型库生成的指令理论上一定能解析，解析不了说明造型本身坏了——宁可报错也
  // 不要往场景里写一条跑不起来的指令。
  try {
    parseCommand(text);
  } catch (e) {
    addNotice(`这个造型的指令解析不了：${e.message}`, true);
    return false;
  }
  const current = sceneUI.getScene();
  const pick = sceneUI.selected ? current.layers.find((l) => l.id === sceneUI.selected.layerId) : null;
  let target = pick || current.layers[0];
  if (!target) target = sceneUI.newLayer();
  // 旁注记下「这条是哪个造型、哪组参数生成的」，见 src/scene/scene.js
  // 的 setEventShape：它不是第二份真值，stamp 与指令对不上就整块作废。
  const side = shape ? { id: shape.id, values: { ...shapeUI.values } } : null;
  const event = sceneUI.addEventToLayer(target.id, text, undefined, side);
  if (!event) {
    addNotice('没能加进图层。', true);
    return false;
  }
  const saved = saveScene(sceneUI.getScene());
  if (!saved.ok) addNotice(saved.error, true);
  setShapePanel(false);           // 切回图层树，让新事件露出来
  commandBox.value = text;
  addNotice(`已加到「${target.name}」的 t${event.tick}：${shape?.name || '造型'}。拖右栏滑杆继续调。`, false);
  return true;
}

/**
 * 命令框在场景模式下改字的防抖入口。
 *
 * 250ms 的理由：一次敲键到下一次通常 100ms 以内，250ms 能合掉一串连打；
 * 再长会让「改完看着没反应」的时间变长。真正重播的代价是重跑几十上百 tick，
 * 比整场 restartScene（含重新对准相机）便宜一个数量级。
 */
function previewSceneCommand() {
  if (!sceneMode) return;
  // 没选中事件时静默跳过：否则用户每敲一个字都会弹一条「先在时间轴上点一个
  // 事件」，提示栏立刻变成刷屏。
  if (!sceneUI.hasSelection()) return;
  clearTimeout(previewTimer);
  previewTimer = setTimeout(() => applyCommandToSelected(undefined, { strict: false }), 250);
}

/**
 * 按当前播放头重播场景，不重新对准相机。
 *
 * 和 seekScene 的区别只有两点：目标 tick 取当前播放头，以及播完不把 playing
 * 关掉——用户是在编辑，不是在拖动预览。
 */
async function replaySceneToTick() {
  if (!sceneMode) return;
  // 清掉上一轮的错误：改好之后旧报错还挂着，会让人以为改的没生效。
  noticesEl.innerHTML = '';
  const target = Math.max(0, simTicks);
  const my = ++seekSeq;
  const scene = sceneUI.getScene();
  const hit = findSeekKey(target);
  player = new ScenePlayer(scene, { origin: [0, 0, 0], seed: 12345 });
  simTicks = 0;
  if (hit) {
    try {
      player.restore(hit.entry);
      simTicks = player.tick;
    } catch (e) {
      seekKeys.clear();
      player = new ScenePlayer(scene, { origin: [0, 0, 0], seed: 12345 });
      simTicks = 0;
    }
  }
  while (player.tick < target) {
    const pend = player.pending;
    if (pend) await pend;
    if (my !== seekSeq) return;
    if (player.finished) break;
    player.step();
    storeSeekKey(player);
  }
  const pend = player.pending;
  if (pend) await pend;
  if (my !== seekSeq) return;
  simTicks = player.tick;
  sceneUI.setPlayhead(player.tick);
  statusEl.innerHTML = `场景 · <span class="n">${player.particles.length}</span> 粒子 · ${player.running.length} 个仿真`;
  tickbox.textContent = `tick ${player.tick} / ~${player.estimateTicks()}`;
  drawCurrent();
}

// ---------------------------------------------------------------------------
// 播放循环
// ---------------------------------------------------------------------------

function drawCurrent() {
  if (sceneMode) {
    renderer.draw(player ? player.particles : []);
    return;
  }
  if (!sim) {
    renderer.draw([]);
    return;
  }
  renderer.draw(sim.particles);
}

function advance() {
  if (sceneMode) {
    advanceScene();
    return;
  }
  if (!sim) return;
  // 还有粒子没死就继续推进——`sim.done` 只表示「不再生成新粒子」，
  // 一次性铺点的模式（normal / 非 tick 的 parameter）done 之后粒子还在飞。
  if (sim.done && sim.particles.length === 0) {
    if ($('loop').checked) {
      sim = createSimulation(parseCommand(currentText), { origin: [0, 0, 0], seed: 12345 });
      simTicks = 0;
      for (const w of sim.warnings) addNotice(w, false);
      // 图像/文字重播时同样要等铺点完成，否则这几帧画的是空场景
      if (sim.pending) sim.pending.then(() => drawCurrent());
      return;
    }
    playing = false;
    $('playing').checked = false;
    return;
  }
  sim.step();
  simTicks++;
  statusEl.innerHTML = `${escapeHtml(sim.cmd.path.join(' '))} · <span class="n">${sim.particles.length}</span> 粒子`;
  tickbox.textContent = `tick ${simTicks} / ~${sim.estimateTicks() + simTicks}`;
}

function frame(ts) {
  requestAnimationFrame(frame);
  if (!lastFrame) lastFrame = ts;
  const dt = Math.min(0.25, (ts - lastFrame) / 1000);
  lastFrame = ts;

  if (playing && (sim || player)) {
    acc += dt * TICKS_PER_SECOND * Number($('speed').value);
    // 单帧最多补 8 个 tick，避免卡顿后一次性追帧追到原地爆炸
    let budget = 8;
    while (acc >= 1 && budget-- > 0) {
      advance();
      acc -= 1;
      if (!playing) break;
    }
    if (acc > 8) acc = 8;
    drawCurrent();
  }
}

// ---------------------------------------------------------------------------
// 交互
// ---------------------------------------------------------------------------

function selectTab(name) {
  for (const id of ['tab-shape', 'tab-recipe', 'tab-scene']) {
    $(id).classList.toggle('on', id === `tab-${name}`);
  }
  // 三个 tab 对应三块互斥的左栏内容。造型面板是独立的 DOM，和列表、场景树都不共用，
  // 所以这里不能只切 #list 的显示，还要显式管另外两块。
  $('shape-list').hidden = name !== 'shape';
  // 参数面板现在常驻右栏，不再随 tab 显示隐藏。切到配方/场景时它继续
  // 显示当前形状的参数，这比空一块更合理——用户随时可以拖一下滑杆
  // 回到造型模式看效果（emit 会把指令填进命令框）。
  $('list').hidden = name === 'shape' || name === 'scene';
  // 场景模式下开了造型面板时，左栏让位给形状列表：两个 flex:1 的列表并排会
  // 各自挤成一半高度，哪个都不好用。关掉面板就切回图层树。
  $('scene-list').hidden = name !== 'scene' || sceneShapeOpen;
  $('shape-list').hidden = name === 'shape' ? false : !(name === 'scene' && sceneShapeOpen);

  if (name === 'scene') {
    enterSceneMode();
    return;
  }
  if (sceneMode) exitSceneMode();
  if (name === 'shape') {
    // 回到上次选中的那个形状，而不是重置：用户从造型切到配方再切回来，
    // 期望看到自己刚才调的东西。
    if (shapeUI) shapeUI.emit(true);
    return;
  }
  renderList(name);
}

$('tab-shape').onclick = () => selectTab('shape');
$('tab-recipe').onclick = () => selectTab('recipe');
$('tab-scene').onclick = () => selectTab('scene');

$('run').onclick = () => run(commandBox.value.trim());
$('push').onclick = () => pushToGame();
$('compare').onclick = () => compareWithGame();

commandBox.addEventListener('keydown', (e) => {
  if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) {
    e.preventDefault();
    // 场景模式下 Ctrl+回车是「就地替换选中事件」，不是跑单指令仿真——
    // 场景里没有 sim，跑了也只会把播放中的场景顶掉。
    if (sceneMode) applyCommandToSelected();
    else run(commandBox.value.trim());
  }
});

// 场景模式下改命令框即替换选中事件（防抖）。input 而不是 change：用户是边看
// 边敲，松焦才生效会显得没反应。
commandBox.addEventListener('input', () => {
  if (sceneMode) previewSceneCommand();
  // 说明面板跟着命令框走，但用防抖：每敲一个字重排一段文字没有意义。
  if (docUI) docUI.refresh();
});

$('playing').onchange = (e) => {
  playing = e.target.checked;
};
$('glow').onchange = (e) => {
  renderer.glow = e.target.checked;
  drawCurrent();
};
$('fit').onclick = async () => {
  if (sceneMode) {
    const box = await sceneBounds(sceneUI.getScene());
    if (box) renderer.fitBox(box.min, box.max);
    else renderer.fit(player ? player.particles : []);
    renderer.userMovedCamera = false;
    drawCurrent();
    return;
  }
  if (!sim) return;
  if (currentText) {
    const parsed = (() => { try { return parseCommand(currentText); } catch { return null; } })();
    const box = parsed && (await computeBounds(parsed));
    if (box) {
      renderer.fitBox(box.min, box.max);
      renderer.userMovedCamera = false;
      drawCurrent();
      return;
    }
  }
  renderer.fit(sim.particles);
  renderer.userMovedCamera = false;
  drawCurrent();
};
$('rewind').onclick = () => {
  if (sceneMode) {
    restartScene();
    return;
  }
  if (!currentText) return;
  run(currentText);
};

// ---- 时间轴工具栏 ----

$('tl-add-layer').onclick = () => sceneUI.newLayer();

$('tl-add-event').onclick = () => {
  const cmd = commandBox.value.trim();
  if (!cmd) {
    addNotice('命令框是空的，先写一条指令再加进图层。', true);
    return;
  }
  const scene = sceneUI.getScene();
  let target = sceneUI.selected
    ? scene.layers.find((l) => l.id === sceneUI.selected.layerId)
    : scene.layers[0];
  // 一个图层都没有时直接建一个：用户点「加一条事件」的意思就是要放一条进去，
  // 让他先点「+ 图层」再回来点一次，纯属多一道门。
  if (!target) target = sceneUI.newLayer();
  sceneUI.addEventToLayer(target.id, upgradeLegacyCommand(cmd));
};

// 场景模式下能不能用造型面板：现在参数面板常驻右栏，这个按钮改成
// 「把左栏让给形状列表 + 提醒下一步该点哪个按钮」。
//
// 以前它还要管 #shape-panel 的显示隐藏；面板搬进右栏后那件事消失了，
// 只剩左栏两个列表的互斥。
/**
 * 左栏在「图层树」和「造型列表」之间切换。
 *
 * 抽成函数是因为有两个地方要翻它：工具条上的「造型…」按钮，以及在造型列表里
 * 挑中一个形状之后自动切回图层树。不切回去的话，点完形状左栏还停在列表上，
 * 看不到刚多出来的那条事件，用户又会以为「点了没反应」。
 */
function setShapePanel(open) {
  sceneShapeOpen = open;
  $('shape-panel').classList.toggle('scene-mode', open);
  $('shape-list').hidden = !open;
  $('scene-list').hidden = open;
}

$('tl-shape').onclick = () => {
  setShapePanel(!sceneShapeOpen);
  if (sceneShapeOpen && shapeUI) {
    shapeUI.emit(false);   // 把当前造型的指令填进命令框，用户再决定加/替换
    addNotice(
      sceneUI.hasSelection()
        ? '选好造型后点「替换选中事件」，或改滑杆会即时预览。'
        : '在造型列表里点一下就落一条事件；或先在时间轴上点一个事件再换。',
      false,
    );
  }
};

$('tl-apply').onclick = () => applyCommandToSelected();

$('tl-del-event').onclick = () => {
  if (!sceneUI.deleteSelectedEvent()) addNotice('先在时间轴上点一个事件再删。', true);
};

$('tl-retime').onclick = () => {
  const tick = player ? player.tick : 0;
  if (!sceneUI.moveSelectedToTick(tick)) addNotice('先在时间轴上点一个事件。', true);
};

$('tl-export-json').onclick = () => {
  const text = sceneUI.exportJSON();
  download(`scene.json`, text, 'application/json');
};

$('tl-export-mc').onclick = () => {
  const files = sceneUI.exportMcfunctions();
  if (files.length === 0) {
    addNotice('场景里还没有图层。', true);
    return;
  }
  // 多个图层就多个文件；外加一份 playback.mcfunction（按 tick 自动回放）
  for (const f of files) download(f.name, f.body, 'text/plain');
  addNotice(`已导出 ${files.length} 个 mcfunction（放到 datapacks/<包>/data/<命名空间>/function/ 下）；`
    + '真正按 tick 回放的是 playback.mcfunction，把它挂进 tick.json 即可', false);
};

$('tl-clear').onclick = () => {
  const n = sceneUI.getScene().layers.length;
  if (n === 0) {
    addNotice('场景已经是空的。', false);
    return;
  }
  if (!confirm(`清空全部 ${n} 个图层？这会同时删掉本地存档，导出的 JSON 不受影响。`)) return;
  clearScene();
  sceneUI.setScene(emptyScene());
  restartScene();
  addNotice('场景已清空，本地存档已删除。', false);
};

$('tl-import').onclick = () => {
  const input = document.createElement('input');
  input.type = 'file';
  input.accept = '.json,application/json';
  input.onchange = async () => {
    const file = input.files && input.files[0];
    if (!file) return;
    try {
      sceneUI.importJSON(await file.text());
    } catch (e) {
      addNotice(`导入失败：${(e && e.message) || e}`, true);
    }
  };
  input.click();
};

function download(name, text, mime) {
  const blob = new Blob([text], { type: mime || 'text/plain' });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = name;
  a.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

// ---------------------------------------------------------------------------
// 启动
// ---------------------------------------------------------------------------

(async () => {
  // 场景面板先建好：即使案例库加载失败，时间轴也要能用（不然一个网络抖动
  // 就把整个编辑器废掉，而那和场景功能完全无关）。
  sceneUI = new SceneUI({
    listEl: $('scene-list'),
    canvasEl: $('timeline'),
    selEl: $('tl-sel'),
    onPickCommand: (cmd) => {
      commandBox.value = cmd;
      if (!sceneMode) run(cmd);
    },
    onChange: () => onSceneChanged(),
  });
  // 点中一条事件 → 右栏参数面板切到它自己的参数。
  //
  // 以前点事件只把指令灌进命令框，面板还停在上一次挑的形状上，用户想调参数
  // 只能回造型列表重新找一遍——而「重新找一遍」还得先把形状参数从头调对，
  // 等于把已经做过的工作再手工复现一次。现在优先用事件上的旁注（生成时的
  // 形状 + 参数）；没有旁注（手改过指令、旧场景、导入）就按指令反解出形状、
  // 参数回落默认，并在面板顶部注明「数值是默认的」，不假装知道。
  sceneUI.onSelectEvent = (event) => {
    if (!shapeUI) return;
    const side = eventShape(event);
    if (side) {
      shapeUI.loadFrom(side.id, side.values);
      shapeUI.setHint('');
      return;
    }
    const guess = identifyShape(event.command);
    if (guess) {
      shapeUI.loadFrom(guess.id, null);
      shapeUI.setHint('这条事件没记住参数（指令被手改过或来自导入），下面显示的是默认值。');
    } else {
      shapeUI.setHint('认不出这条指令是哪个造型，参数面板保持原样。');
    }
  };
  sceneUI.onRequestCommand = () => commandBox.value.trim();
  sceneUI.onSeek = (tick) => seekScene(tick);
  // 替换选中事件后的重播路径：只回到当前播放头，不重新对准相机。
  sceneUI.onPreviewCommand = () => {
    replaySceneToTick();
  };
  // 拖动改事件时间 / 寿命：只存盘 + 从当前播放头重播，不重新对准相机
  // （镜头在编辑过程中被甩回去是最烦的一种打断）。
  sceneUI.onEdit = () => {
    const saved = saveScene(sceneUI.getScene());
    if (!saved.ok) addNotice(saved.error, true);
    dropSeekKeys();
    replaySceneToTick();
  };

  // 恢复上次的场景。读不到就用空场景——`loadScene` 已经把所有失败路径
  // 收敛成「空场景 + 可选错误信息」，这里不需要再判一次。
  const restored = loadScene();
  sceneUI.setScene(restored.scene);
  if (restored.error) addNotice(restored.error, true);
  // 恢复成功的提示**不能在这里显示**：紧接着 selectTab('shape') 会跑一次
  // 造型指令，而 run() 开头会清空 notices，提示刚加上就被抹掉（实测如此）。
  // 所以记一个标志，等用户真的切进场景页再说。
  if (restored.restored) restoredLayers = restored.scene.layers.length;

  // 造型面板不依赖 examples.json，先建好它，首屏就有东西可玩。
  shapeUI = new ShapeUI({
    listEl: $('shape-list'),
    panelEl: $('shape-panel'),
    onCommand: (cmd, runNow, info) => {
      commandBox.value = cmd;
      if (!runNow) return;
      // 场景模式下造型面板是「给当前事件换效果」的入口：
      //   选着事件 → 就地替换并预览；
      //   在列表里挑了一个形状 → 直接落一条事件，然后切回图层树让用户看见它；
      //   只是在拖滑杆 → 什么都不做，绝不悄悄换成单指令仿真（那会把正在播的场景顶掉）。
      // 第三与第二条的区别靠 info.source：挑形状是明确动作，拖滑杆是连续调参，
      // 每次松手都落一条会让场景迅速堆满重复事件。
      if (sceneMode) {
        if (sceneUI.hasSelection()) {
          // 带上 shape：applyCommandToSelected 会把形状 + 当前面板参数一起
          // 写进事件旁注，这样再点回这条事件时面板能回到刚才的样子。
          applyCommandToSelected(cmd, { shape: info?.shape || null });
          if (info?.source === 'select') {
            addNotice(`已换成「${info.shape?.name || '这个造型'}」，拖右栏滑杆继续调。`, false);
          }
          return;
        }
        if (info?.source === 'select') addShapeEvent(cmd, info.shape);
        return;
      }
      run(cmd);
    },
  });

  docUI = new DocUI({
    root: $('doc-body'),
    getCommand: () => commandBox.value,
  });
  // 展开折叠区时重算一次：收起状态下内容更新了用户也看不见，没必要提前渲染。
  $('doc-wrap').addEventListener('toggle', () => {
    if ($('doc-wrap').open && docUI) docUI.refresh();
  });

  try {
    await loadExamples();
    // scenes.json 是可选的：缺了或坏了都只让配方少一块，不该让整页加载失败。
    try {
      await loadScenes();
    } catch (e) {
      console.warn('[scenes.json]', e && e.message ? e.message : e);
      scenesData = null;
    }
    renderList('recipe', false);
    // 造型 tab 是默认页，但 loadExamples 会把列表填好；首屏应当落在造型上。
    selectTab('shape');
  } catch (e) {
    statusEl.textContent = '加载失败';
    errorbar.textContent = String(e && e.message ? e.message : e);
    errorbar.classList.add('on');
  }
  requestAnimationFrame(frame);
})();

/**
 * 把场景播放头挪到指定 tick。
 *
 * 做法是「从最近的存档点接着跑」，而不是每次都从 0 重跑：粒子状态无法从某一帧
 * 直接算出（每颗都带着自己的 moveT 与 RNG 派生种子），但整个播放器的状态可以被
 * 完整取出（`ScenePlayer.snapshot()/restore()`）。
 *
 * 为什么值得这么做：2 万颗粒子的场景从 0 跑到 tick 300 是几百毫秒，而拖动播放头
 * 时这种重跑一秒会发几十次。存档后每次只需补跑「上一个存档点到目标」之间那几 tick。
 *
 * 存档点按 SEEK_KEY_STEP 分格存在 `seekKeys` 里。格子用「目标 tick / 步长」取整，
 * 于是往回拖和往前拖都能命中同一批存档，命中率随拖动距离上升。
 *
 * 场景内容一变就全丢：存档里没有 scene 本身（那是第二份真值），场景改过之后旧
 * 存档的语义就不再成立。用 `sceneEpoch` 这个世代号来作废旧存档。
 */
// 拖动播放头时会连续发很多次 seek。用一个代际号让后来者作废前面的：否则一次拖动
// 排队的十几个 seek 会依次跑完才轮到最后一个，用户看到的是「松手后画面还在慢慢追」。
let seekSeq = 0;

/** 每多少 tick 存一个档。太小则存档开销吃掉收益，太大则每次要多跑一截。 */
const SEEK_KEY_STEP = 30;
/** 最多保留多少个存档点（每格一份，粒子多的场景一份不小）。 */
const SEEK_KEY_LIMIT = 24;

let sceneEpoch = 0;
let seekKeys = new Map();

/** 场景内容变了：丢掉所有存档。调用点在各处 onChange 之后。 */
function dropSeekKeys() {
  sceneEpoch++;
  seekKeys.clear();
}

/** 找「不晚于 target 的最近一个存档点」，没有就返回 null（从头跑）。 */
function findSeekKey(target) {
  let best = null;
  for (const [tick, entry] of seekKeys) {
    if (tick <= target && (best === null || tick > best.tick)) best = { tick, entry };
  }
  return best;
}

/** 存一份档，顺手把太远的丢掉（按 tick 距离，保留离播放头近的）。 */
function storeSeekKey(player) {
  const tick = player.tick;
  if (tick % SEEK_KEY_STEP !== 0) return;
  const snap = player.snapshot();
  if (!snap) return; // 还在异步铺点（图片/文字），状态没定
  seekKeys.set(tick, snap);
  if (seekKeys.size <= SEEK_KEY_LIMIT) return;
  const keep = Array.from(seekKeys.keys()).sort((a, b) => Math.abs(a - tick) - Math.abs(b - tick));
  for (const k of keep.slice(SEEK_KEY_LIMIT)) seekKeys.delete(k);
}

async function seekScene(target) {
  if (!sceneMode) return;
  const my = ++seekSeq;
  const scene = sceneUI.getScene();

  // 从最近的存档点起跑。存档点比目标还靠后就退回从头——那种情况说明用户往回拖得
  // 比任何一个存档都远，重跑反而更省事。
  const hit = findSeekKey(target);
  const epoch = sceneEpoch;
  player = new ScenePlayer(scene, { origin: [0, 0, 0], seed: 12345 });
  simTicks = 0;
  if (hit) {
    try {
      player.restore(hit.entry);
      simTicks = player.tick;
    } catch (e) {
      // 存档和当前实现不兼容（改过仿真器）。不声张：退回从头跑，结果一样只是慢。
      seekKeys.clear();
      player = new ScenePlayer(scene, { origin: [0, 0, 0], seed: 12345 });
      simTicks = 0;
    }
  }

  while (player.tick < target) {
    const pend = player.pending;
    if (pend) await pend;
    if (my !== seekSeq) return;      // 有更新的一次 seek 在跑，这次直接放弃
    if (player.finished) break;
    player.step();
    if (sceneEpoch !== epoch) return; // 等待期间场景被改了，这次结果已过期
    storeSeekKey(player);
  }
  const pend = player.pending;
  if (pend) await pend;
  if (my !== seekSeq) return;
  simTicks = player.tick;
  sceneUI.setPlayhead(player.tick);
  statusEl.innerHTML = `场景 · <span class="n">${player.particles.length}</span> 粒子 · ${player.running.length} 个仿真`;
  tickbox.textContent = `tick ${player.tick} / ~${player.estimateTicks()}`;
  playing = false;
  $('playing').checked = false;
  drawCurrent();
}
