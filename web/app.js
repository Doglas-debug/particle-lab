// 预览页的主逻辑：选指令 → 解析 → 仿真 → 逐 tick 画出来。
//
// 一条关键的设计取舍：不做「预先烘焙所有帧」。6000 个粒子 × 上千 tick 存成帧序列
// 会吃掉几百 MB，而这条链路里真正贵的只有「编译表达式」，而它本来就有缓存
// （`src/engine/eval.js` 里的 Map）。所以每次循环重跑一遍仿真，几十毫秒的事。

import { parseCommand } from '../src/command/parser.js';
import { upgradeLegacyCommand } from '../src/command/legacy.js';
import { createSimulation } from '../src/sim/simulator.js';
import { PointRenderer } from './renderer.js';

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
let sim = null;
let simTicks = 0;
let playing = true;
let currentText = '';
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

function renderList(kind) {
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
  const first = listEl.querySelector('.item');
  if (first) first.click();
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

  try {
    sim = createSimulation(parsed, { origin: [0, 0, 0], seed: 12345 });
  } catch (e) {
    showError(e, text);
    return;
  }
  simTicks = 0;

  for (const w of sim.warnings) addNotice(w, false);
  for (const er of sim.errors) addNotice(er, true);

  // 图像/文字模式要等异步铺点落地，否则这一帧是空的，看起来像指令没生效。
  if (sim.pending) {
    statusEl.innerHTML = `${escapeHtml(parsed.path.join(' '))} · 正在铺点…`;
    await sim.pending;
    for (const er of sim.errors) addNotice(er, true);
  }

  const total = sim.estimateTicks();
  tickbox.textContent = `tick 0 / ~${total}`;
  statusEl.innerHTML = `${escapeHtml(parsed.path.join(' '))} · <span class="n">${sim.particles.length}</span> 粒子`;

  // 对准：按整条轨迹的包围盒，而不是当前这一帧的点（见 computeBounds 的注释）
  if (!renderer.userMovedCamera) {
    const box = await computeBounds(parsed);
    if (box) renderer.fitBox(box.min, box.max);
    else renderer.fit(sim.particles);
  }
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
// 播放循环
// ---------------------------------------------------------------------------

function drawCurrent() {
  if (!sim) {
    renderer.draw([]);
    return;
  }
  renderer.draw(sim.particles);
}

function advance() {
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

  if (playing && sim) {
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

$('tab-examples').onclick = () => {
  $('tab-examples').classList.add('on');
  $('tab-seq').classList.remove('on');
  renderList('examples');
};
$('tab-seq').onclick = () => {
  $('tab-seq').classList.add('on');
  $('tab-examples').classList.remove('on');
  renderList('seq');
};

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
  if (!currentText) return;
  run(currentText);
};

// ---------------------------------------------------------------------------
// 启动
// ---------------------------------------------------------------------------

(async () => {
  try {
    await loadExamples();
    renderList('examples');
  } catch (e) {
    statusEl.textContent = '加载失败';
    errorbar.textContent = String(e && e.message ? e.message : e);
    errorbar.classList.add('on');
  }
  requestAnimationFrame(frame);
})();
