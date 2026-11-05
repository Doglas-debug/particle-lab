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
import { ScenePlayer, sceneBounds } from '../src/scene/player.js';
import { emptyScene, normalizeScene, validateScene } from '../src/scene/scene.js';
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
let sim = null;          // 单指令模式下的仿真
let player = null;       // 场景模式下的播放器（与 sim 互斥）
let sceneUI = null;
let shapeUI = null;
let sceneMode = false;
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
 * 填充左栏列表。
 *
 * `autoSelect` 默认开着（点开「官方案例」就该直接看到第一条的效果）。
 * 首屏要关掉：那时默认页是造型面板，列表自动跑一条案例会先把造型的结果盖掉，
 * 而且白跑一次几百毫秒的仿真。
 */
function renderList(kind, autoSelect = true) {
  listEl.innerHTML = '';
  if (kind === 'examples') {
    const groups = new Map();
    for (const e of examplesData.examples) {
      if (!groups.has(e.author)) groups.set(e.author, []);
      groups.get(e.author).push(e);
    }
    for (const [author, items] of groups) {
      listEl.appendChild(el('div', 'group-label', author));
      for (const e of items) {
        const node = el('div', 'item');
        node.appendChild(el('div', 'name', e.source));
        node.appendChild(el('div', 'meta', e.command.slice(0, 46) + '…'));
        // 展示与 dataset 保留案例原文（那是历史存档），进输入框时再升级字面量
        node.onclick = () => selectItem(node, upgradeLegacyCommand(e.command));
        node.dataset.cmd = e.command;
        listEl.appendChild(node);
      }
    }
  } else {
    for (const seq of examplesData.sequences) {
      listEl.appendChild(el('div', 'group-label', seq.label));
      seq.commands.forEach((rawCmd, i) => {
        const cmd = upgradeLegacyCommand(rawCmd);
        const node = el('div', 'item');
        node.appendChild(el('div', 'name', `第 ${i + 1} 条`));
        node.appendChild(el('div', 'meta', cmd.slice(0, 46) + '…'));
        node.onclick = () => selectItem(node, cmd);
        node.dataset.cmd = cmd;
        listEl.appendChild(node);
      });
    }
  }
  // 默认选中第一条
  if (autoSelect) {
    const first = listEl.querySelector('.item');
    if (first) first.click();
  }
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
  noticesEl.appendChild(el('div', isErr ? 'notice err' : 'notice', text));
}

function escapeHtml(s) {
  return s.replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[c]);
}

// ---------------------------------------------------------------------------
// 场景模式
// ---------------------------------------------------------------------------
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
  restartScene();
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
  for (const id of ['tab-shape', 'tab-examples', 'tab-seq', 'tab-scene']) {
    $(id).classList.toggle('on', id === `tab-${name}`);
  }
  // 四个 tab 对应三块互斥的左栏内容。造型面板是独立的 DOM，和列表、场景树都不共用，
  // 所以这里不能只切 #list 的显示，还要显式管另外两块。
  $('shape-list').hidden = name !== 'shape';
  $('shape-panel').hidden = name !== 'shape';
  $('list').hidden = name === 'shape' || name === 'scene';
  $('scene-list').hidden = name !== 'scene';

  if (name === 'scene') {
    enterSceneMode();
    return;
  }
  if (sceneMode) exitSceneMode();
  if (name === 'shape') {
    // 回到上次选中的那个形状，而不是重置：用户从造型切到案例再切回来，
    // 期望看到自己刚才调的东西。
    if (shapeUI) shapeUI.emit(true);
    return;
  }
  renderList(name);
}

$('tab-shape').onclick = () => selectTab('shape');
$('tab-examples').onclick = () => selectTab('examples');
$('tab-seq').onclick = () => selectTab('seq');
$('tab-scene').onclick = () => selectTab('scene');

$('run').onclick = () => run(commandBox.value.trim());

commandBox.addEventListener('keydown', (e) => {
  if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) {
    e.preventDefault();
    run(commandBox.value.trim());
  }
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
  const target = sceneUI.selected
    ? scene.layers.find((l) => l.id === sceneUI.selected.layerId)
    : scene.layers[0];
  if (!target) {
    addNotice('还没有图层，先点「+ 图层」。', true);
    return;
  }
  sceneUI.addEventToLayer(target.id, upgradeLegacyCommand(cmd));
};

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
  // 多个图层就多个文件；只有一个时直接给一个文件
  for (const f of files) download(f.name, f.body, 'text/plain');
  addNotice(`已导出 ${files.length} 个 mcfunction（放在 datapacks/<包>/data/<命名空间>/functions/ 下）`, false);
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
    onPickCommand: (cmd) => {
      commandBox.value = cmd;
      if (!sceneMode) run(cmd);
    },
    onChange: () => onSceneChanged(),
  });
  sceneUI.onRequestCommand = () => commandBox.value.trim();
  sceneUI.onSeek = (tick) => seekScene(tick);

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
    onCommand: (cmd, runNow) => {
      commandBox.value = cmd;
      if (runNow && !sceneMode) run(cmd);
    },
  });

  try {
    await loadExamples();
    renderList('examples', false);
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
 * 实现方式是「从 0 重新跑到目标 tick」而不是「往前跳」——因为场景里的指令会生成
 * 粒子，粒子状态无法从某一帧直接算出（每颗都带着自己的 moveT 与 RNG 派生种子）。
 * 目标 tick 通常就在播放头附近，重跑几十上百 tick 是毫秒级的事。
 */
// 拖动播放头时会连续发很多次 seek，而每次 seek 都要从 0 重跑。用一个代际号让
// 后来者作废前面的：否则一次拖动排队的十几个 seek 会依次跑完才轮到最后一个，
// 用户看到的是「松手后画面还在慢慢追」。
let seekSeq = 0;

async function seekScene(target) {
  if (!sceneMode) return;
  const my = ++seekSeq;
  const scene = sceneUI.getScene();
  player = new ScenePlayer(scene, { origin: [0, 0, 0], seed: 12345 });
  simTicks = 0;
  for (let t = 0; t < target; t++) {
    const pend = player.pending;
    if (pend) await pend;
    if (my !== seekSeq) return;      // 有更新的一次 seek 在跑，这次直接放弃
    if (player.finished) break;
    player.step();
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
