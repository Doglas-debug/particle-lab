// 场景面板：图层列表 + 时间轴。
//
// 两个视图编辑同一份 Scene（`src/scene/scene.js`），没有第二份数据：
//   左栏 = 图层树（哪个图层、哪些事件、第几 tick）
//   下栏 = 时间轴（同一些事件，横轴是 tick，一行一个图层）
// 点时间轴上的事件 = 把那条指令灌进命令框；点空白 = 把播放头挪过去。
//
// 为什么时间轴用 canvas 而不是 DOM：一行一个图层、每个事件一个标记，DOM 方案在
// 几百个事件时会产生几百个绝对定位元素，每次拖动播放头都要重排。canvas 只重绘。

import {
  addLayer, removeLayer, addEvent, removeEvent,
  sceneDuration, sceneStats, toMcfunctions, toPlaybackFunction, sceneToJSON, sceneFromJSON,
  LAYER_COLORS,
} from '../src/scene/scene.js';

const ROW_H = 22;
const AXIS_H = 18;
const PAD_L = 84;
const PAD_R = 16;
const EVENT_R = 4.5;
// 轴的最小跨度（tick）。没有它的话，一条 tick 0 的指令会让整条轴只有 20 tick 宽，
// 点哪儿都是 0~20，想把第二条事件放到第 40 tick 就没法点了。
const MIN_AXIS = 120;

export class SceneUI {
  /**
   * @param {object} opts
   * @param {HTMLElement} opts.listEl      左栏容器
   * @param {HTMLCanvasElement} opts.canvasEl 时间轴画布
   * @param {(command: string) => void} opts.onPickCommand 点事件时把指令灌进命令框
   * @param {() => void} opts.onChange     场景结构变了（需要重跑）
   * @param {() => boolean} [opts.onPreviewCommand] 「替换选中事件」预览时调用：
   *        返回 true 表示已经就地替换、只重播当前层（不必整场从 0 重跑）
   */
  constructor({ listEl, canvasEl, onPickCommand, onChange }) {
    this.listEl = listEl;
    this.canvas = canvasEl;
    this.ctx = canvasEl.getContext('2d');
    this.onPickCommand = onPickCommand;
    this.onChange = onChange || (() => {});
    this.onPreviewCommand = null;   // 由 app.js 注入，见 replaySelected / hasSelection
    this.scene = { version: 1, layers: [] };
    this.playhead = 0;
    this.selected = null; // { layerId, index }
    this._bindCanvas();
  }

  // -------------------------------------------------------------------------
  // 场景存取
  // -------------------------------------------------------------------------

  setScene(scene) {
    this.scene = scene;
    this.selected = null;
    this.playhead = 0;
    this.render();
  }

  getScene() {
    return this.scene;
  }

  setPlayhead(tick) {
    if (this.playhead === tick) return;
    this.playhead = tick;
    this.drawTimeline();
  }

  // -------------------------------------------------------------------------
  // 操作
  // -------------------------------------------------------------------------

  newLayer() {
    const layer = addLayer(this.scene);
    this.selected = { layerId: layer.id, index: -1 };
    this.render();
    this.onChange();
    return layer;
  }

  deleteLayer(layerId) {
    if (!removeLayer(this.scene, layerId)) return;
    if (this.selected && this.selected.layerId === layerId) this.selected = null;
    this.render();
    this.onChange();
  }

  /**
   * 往指定图层加一条事件。tick 缺省用当前播放头——这是「在播放头位置插入」的
   * 直接含义，也省得用户每次手填。
   */
  addEventToLayer(layerId, command, tick) {
    const layer = this.scene.layers.find((l) => l.id === layerId);
    if (!layer) return null;
    const event = addEvent(layer, tick === undefined ? this.playhead : tick, command);
    this.selected = { layerId, index: layer.events.indexOf(event) };
    this.render();
    this.onChange();
    return event;
  }

  deleteSelectedEvent() {
    if (!this.selected || this.selected.index < 0) return false;
    const layer = this.scene.layers.find((l) => l.id === this.selected.layerId);
    if (!layer) return false;
    if (!removeEvent(layer, this.selected.index)) return false;
    this.selected = null;
    this.render();
    this.onChange();
    return true;
  }

  /**
   * 把选中的事件换成新指令。
   *
   * `silent` 时不调 onChange：`onChange` 在 app.js 里是「整场从 0 重跑 + 重新
   * 对准相机」，编辑指令时每敲一个字都那样重建一次太贵，也没必要。静默替换后
   * 由调用方决定怎么重播（见 applyToSelected）。
   */
  replaceSelectedCommand(command, { silent = false } = {}) {
    if (!this.selected || this.selected.index < 0) return false;
    const layer = this.scene.layers.find((l) => l.id === this.selected.layerId);
    if (!layer || !layer.events[this.selected.index]) return false;
    layer.events[this.selected.index].command = command;
    this.render();
    if (!silent) this.onChange();
    return true;
  }

  /** 当前是否选中了某条事件（不是只选中了图层）。 */
  hasSelection() {
    return !!(this.selected && this.selected.index >= 0);
  }

  /** 选中事件当前的指令（没选中就是空串）。 */
  selectedCommand() {
    if (!this.hasSelection()) return '';
    const layer = this.scene.layers.find((l) => l.id === this.selected.layerId);
    const event = layer && layer.events[this.selected.index];
    return event ? event.command : '';
  }

  /**
   * 场景模式下「编辑选中的那条事件」的唯一入口。
   *
   * 换指令必须走**替换**，不能走「加到图层」——后者是新增事件，同一 tick 会
   * 留下两条、旧的那条还在跑，用户看到的就是「改了没反应」（这正是修之前
   * 的行为）。替换本身是静默的，重播交给 onPreviewCommand：它保存播放头位置
   * 重跑一遍，不重新对准相机，比整场 restart 便宜得多。
   */
  applyToSelected(command) {
    if (!this.hasSelection()) return false;
    if (!this.replaceSelectedCommand(command, { silent: true })) return false;
    if (this.onPreviewCommand) this.onPreviewCommand();
    else this.onChange();
    return true;
  }

  /** 把选中的事件挪到另一个 tick，顺带重排。 */
  moveSelectedToTick(tick) {
    if (!this.selected || this.selected.index < 0) return false;
    const layer = this.scene.layers.find((l) => l.id === this.selected.layerId);
    if (!layer) return false;
    const event = layer.events[this.selected.index];
    if (!event) return false;
    event.tick = Math.max(0, Math.trunc(tick));
    layer.events.sort((a, b) => a.tick - b.tick);
    this.selected = { layerId: layer.id, index: layer.events.indexOf(event) };
    this.render();
    this.onChange();
    return true;
  }

  exportJSON() {
    return sceneToJSON(this.scene);
  }

  importJSON(text) {
    const raw = JSON.parse(text);
    this.setScene(sceneFromJSON(raw));
    this.onChange();
  }

  /**
   * 导出 mcfunction：每个图层一份（给人读、看分段），外加一份能真正按 tick 回放的
   * `playback.mcfunction`（挂进 tick.json 就能跑，见 `toPlaybackFunction`）。
   */
  exportMcfunctions(options = {}) {
    return [...toMcfunctions(this.scene), toPlaybackFunction(this.scene, options)];
  }

  // -------------------------------------------------------------------------
  // 渲染：左栏图层树
  // -------------------------------------------------------------------------

  render() {
    this.listEl.innerHTML = '';
    const stats = sceneStats(this.scene);
    const head = el('div', 'scene-head');
    head.appendChild(el('span', 'scene-stat', `${stats.layers} 图层 / ${stats.events} 事件`));
    const addBtn = el('button', 'mini', '+ 图层');
    addBtn.onclick = () => this.newLayer();
    head.appendChild(addBtn);
    this.listEl.appendChild(head);

    if (this.scene.layers.length === 0) {
      this.listEl.appendChild(el('div', 'scene-empty', '还没有图层。点「+ 图层」建一个，再在下面把命令框里的指令加进去。'));
    }

    for (const layer of this.scene.layers) {
      const box = el('div', 'layer');
      if (this.selected && this.selected.layerId === layer.id) box.classList.add('on');

      const row = el('div', 'layer-row');
      const dot = el('span', 'dot');
      dot.style.background = layer.color;
      dot.title = '点一下换颜色';
      dot.onclick = (e) => {
        e.stopPropagation();
        const i = LAYER_COLORS.indexOf(layer.color);
        layer.color = LAYER_COLORS[(i + 1) % LAYER_COLORS.length];
        this.render();
      };
      row.appendChild(dot);

      const name = el('input', 'layer-name');
      name.value = layer.name;
      name.oninput = () => { layer.name = name.value; this.drawTimeline(); };
      name.onchange = () => this.onChange();
      row.appendChild(name);

      const mute = el('button', 'mini' + (layer.muted ? ' on' : ''), layer.muted ? '静音' : '响');
      mute.title = '静音后这个图层不参与播放';
      mute.onclick = (e) => {
        e.stopPropagation();
        layer.muted = !layer.muted;
        this.render();
        this.onChange();
      };
      row.appendChild(mute);

      const del = el('button', 'mini danger', '×');
      del.title = '删除图层';
      del.onclick = (e) => {
        e.stopPropagation();
        this.deleteLayer(layer.id);
      };
      row.appendChild(del);
      box.appendChild(row);

      // 事件列表
      const evBox = el('div', 'events');
      if (layer.events.length === 0) {
        evBox.appendChild(el('div', 'events-empty', '（空）'));
      }
      layer.events.forEach((event, index) => {
        const item = el('div', 'event');
        const isSel = this.selected && this.selected.layerId === layer.id && this.selected.index === index;
        if (isSel) item.classList.add('on');
        item.appendChild(el('span', 'event-tick', `t${event.tick}`));
        item.appendChild(el('span', 'event-cmd', shortCommand(event.command)));
        item.title = '点一下把指令载入命令框；改完点「替换选中事件」或直接 Ctrl+回车';
        item.onclick = () => {
          this.selected = { layerId: layer.id, index };
          this.render();
          this.onPickCommand?.(event.command);
        };
        evBox.appendChild(item);
      });
      box.appendChild(evBox);

      const addEv = el('button', 'mini wide', '＋ 加当前指令到此图层（新增一条）');
      addEv.onclick = (e) => {
        e.stopPropagation();
        const cmd = this.onRequestCommand ? this.onRequestCommand() : '';
        if (!cmd) return;
        this.addEventToLayer(layer.id, cmd);
      };
      box.appendChild(addEv);

      this.listEl.appendChild(box);
    }

    this.drawTimeline();
  }

  // -------------------------------------------------------------------------
  // 渲染：时间轴
  // -------------------------------------------------------------------------

  _bindCanvas() {
    // 按下即定位，之后按住拖动就一路跟随——这是「拖播放头」的直觉含义。
    // 拖拽期间把移动合并到下一个动画帧再发 seek：seek 是从 0 重跑整段场景，
    // 一次拖动会经过几十个 tick，逐个都重跑会把主线程塞满。
    let dragging = false;
    let pendingTick = null;
    let raf = 0;

    const xToTick = (clientX) => {
      const rect = this.canvas.getBoundingClientRect();
      const tick = Math.round(this._xToTick(clientX - rect.left));
      return Number.isFinite(tick) && tick >= 0 ? tick : null;
    };

    const flush = () => {
      raf = 0;
      if (pendingTick === null) return;
      const tick = pendingTick;
      pendingTick = null;
      this.onSeek?.(tick);
    };

    this.canvas.addEventListener('pointerdown', (e) => {
      const rect = this.canvas.getBoundingClientRect();
      const x = e.clientX - rect.left;
      const y = e.clientY - rect.top;
      const hit = this._hitTest(x, y);
      if (hit && hit.event) {
        this.selected = { layerId: hit.layer.id, index: hit.index };
        this.render();
        this.onPickCommand?.(hit.event.command);
        return;
      }
      dragging = true;
      this.canvas.setPointerCapture?.(e.pointerId);
      const tick = xToTick(e.clientX);
      if (tick !== null) this.onSeek?.(tick);
    });

    this.canvas.addEventListener('pointermove', (e) => {
      if (!dragging) {
        // 不拖的时候给个可拖的提示，比默认箭头更能说明这块能做什么
        const rect = this.canvas.getBoundingClientRect();
        this.canvas.style.cursor = (e.clientY - rect.top) < AXIS_H ? 'ew-resize' : 'default';
        return;
      }
      pendingTick = xToTick(e.clientX);
      if (pendingTick === null || raf) return;
      raf = requestAnimationFrame(flush);
    });

    const endDrag = (e) => {
      if (!dragging) return;
      dragging = false;
      if (raf) {
        cancelAnimationFrame(raf);
        raf = 0;
      }
      const tick = xToTick(e.clientX);
      if (tick !== null) this.onSeek?.(tick);
      pendingTick = null;
    };
    this.canvas.addEventListener('pointerup', endDrag);
    this.canvas.addEventListener('pointercancel', endDrag);

    this.canvas.addEventListener('dblclick', (e) => {
      // 双击事件 = 跳到那个 tick 并把指令灌进命令框（快速「从这里接着编」）
      const rect = this.canvas.getBoundingClientRect();
      const hit = this._hitTest(e.clientX - rect.left, e.clientY - rect.top);
      if (hit && hit.event) this.onSeek?.(hit.event.tick);
    });

    const ro = new ResizeObserver(() => this.drawTimeline());
    ro.observe(this.canvas);
  }

  _layout() {
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    const rect = this.canvas.getBoundingClientRect();
    const w = Math.max(1, Math.round(rect.width));
    const h = Math.max(1, Math.round(rect.height));
    if (this.canvas.width !== Math.round(w * dpr) || this.canvas.height !== Math.round(h * dpr)) {
      this.canvas.width = Math.round(w * dpr);
      this.canvas.height = Math.round(h * dpr);
      this.ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    }
    this.width = w;
    this.height = h;
  }

  /** tick → 画布 x。轴范围留一点余量，最后一个事件不贴着右边缘。 */
  _tickToX(tick) {
    const span = Math.max(20, this._axisMax());
    return PAD_L + ((this.width - PAD_L - PAD_R) * tick) / span;
  }

  _xToTick(x) {
    const span = Math.max(20, this._axisMax());
    return ((x - PAD_L) / Math.max(1, this.width - PAD_L - PAD_R)) * span;
  }

  _axisMax() {
    // 轴长只看场景内容，不看播放头。
    //
    // 早先写成 `Math.max(sceneDuration, playhead)`，看着贴心（往后拖轴就跟着长），
    // 实际是个自我指涉的陷阱：点一下时间轴 → 播放头移动 → 轴重新缩放 → 事件的
    // x 坐标全都变了，于是「点哪儿」和「跳哪儿」对不上，实测点 40 却跳到 7。
    // 轴固定之后，坐标映射在整个会话里是稳定的。
    const d = Math.max(MIN_AXIS, sceneDuration(this.scene));
    const step = niceTickStep(d);
    return Math.ceil(d / step) * step + step;
  }

  drawTimeline() {
    this._layout();
    const { ctx, width, height } = this;
    ctx.fillStyle = '#0e141c';
    ctx.fillRect(0, 0, width, height);

    const layers = this.scene.layers;
    const axisMax = this._axisMax();
    const rows = Math.max(1, layers.length);

    // 刻度
    const step = niceTickStep(axisMax);
    ctx.strokeStyle = 'rgba(120,150,190,0.16)';
    ctx.fillStyle = '#6d7f93';
    ctx.font = '10px -apple-system, "Segoe UI", "Microsoft YaHei", sans-serif';
    ctx.textBaseline = 'top';
    ctx.lineWidth = 1;
    for (let t = 0; t <= axisMax; t += step) {
      const x = this._tickToX(t);
      if (x > width - 4) break;
      ctx.beginPath();
      ctx.moveTo(x, AXIS_H);
      ctx.lineTo(x, height);
      ctx.stroke();
      ctx.fillText(String(t), x + 2, 3);
    }

    if (layers.length === 0) {
      ctx.fillStyle = '#6d7f93';
      ctx.fillText('时间轴：先建一个图层', PAD_L, AXIS_H + 10);
      return;
    }

    // 每个图层一行
    layers.forEach((layer, i) => {
      const y = AXIS_H + i * ROW_H + ROW_H / 2;
      ctx.fillStyle = layer.muted ? 'rgba(120,140,160,0.5)' : layer.color;
      ctx.font = '11px -apple-system, "Segoe UI", "Microsoft YaHei", sans-serif';
      ctx.textBaseline = 'middle';
      ctx.fillText(clip(layer.name, 12), 6, y);

      // 行底纹（隔行变色，方便对齐）
      if (i % 2 === 1) {
        ctx.fillStyle = 'rgba(255,255,255,0.02)';
        ctx.fillRect(PAD_L, AXIS_H + i * ROW_H, width - PAD_L - PAD_R, ROW_H);
      }

      for (const event of layer.events) {
        const x = this._tickToX(event.tick);
        const isSel = this.selected && this.selected.layerId === layer.id
          && this.selected.index === layer.events.indexOf(event);
        ctx.beginPath();
        ctx.arc(x, y, isSel ? EVENT_R + 1.6 : EVENT_R, 0, Math.PI * 2);
        ctx.fillStyle = layer.muted ? '#4a5563' : layer.color;
        ctx.fill();
        if (isSel) {
          ctx.strokeStyle = '#fff';
          ctx.lineWidth = 1.5;
          ctx.stroke();
          ctx.lineWidth = 1;
        }
      }
    });

    // 播放头
    const px = this._tickToX(this.playhead);
    ctx.strokeStyle = 'rgba(255,120,120,0.85)';
    ctx.beginPath();
    ctx.moveTo(px, 0);
    ctx.lineTo(px, height);
    ctx.stroke();
    ctx.fillStyle = 'rgba(255,120,120,0.95)';
    ctx.fillRect(px - 1, 0, 3, 3);
  }

  _hitTest(x, y) {
    if (y < AXIS_H) return null;
    const i = Math.floor((y - AXIS_H) / ROW_H);
    const layers = this.scene.layers;
    if (i < 0 || i >= layers.length) return null;
    const layer = layers[i];
    const rowY = AXIS_H + i * ROW_H + ROW_H / 2;
    let best = null;
    layer.events.forEach((event, index) => {
      const ex = this._tickToX(event.tick);
      const d = Math.hypot(x - ex, y - rowY);
      if (d <= EVENT_R + 4 && (!best || d < best.d)) best = { d, event, index, layer };
    });
    return best;
  }
}

// ---------------------------------------------------------------------------

function el(tag, cls, text) {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text !== undefined) n.textContent = text;
  return n;
}

function clip(s, n) {
  const str = String(s);
  return str.length <= n ? str : str.slice(0, n - 1) + '…';
}

function shortCommand(cmd) {
  // 去掉根名，只留子命令 + 前两个参数，够认人就行
  const s = String(cmd).replace(/^\/?(particleex|particlex)\s+/, '');
  return s.length <= 34 ? s : s.slice(0, 33) + '…';
}

/** 让刻度落在 1/2/5/10 这类好读的数上。 */
function niceTickStep(span) {
  const raw = Math.max(1, span) / 6;
  const pow = Math.pow(10, Math.floor(Math.log10(raw)));
  for (const m of [1, 2, 5, 10]) {
    if (pow * m >= raw) return Math.max(1, Math.round(pow * m));
  }
  return Math.max(1, Math.round(pow * 10));
}
