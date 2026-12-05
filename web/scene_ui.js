// 场景面板：图层列表 + 时间轴。
//
// 两个视图编辑同一份 Scene（`src/scene/scene.js`），没有第二份数据：
//   左栏 = 图层树（哪个图层、哪些事件、第几 tick）
//   下栏 = 时间轴（同一些事件，横轴是 tick，一行一个图层）
// 点时间轴上的事件 = 把那条指令灌进命令框；点空白 = 把播放头挪过去。
// 拖事件点 = 改它什么时候开始；拖生命线的右端 = 改它活多久（改的是指令里的 age）。
//
// 事件点后面那条淡色横条是「生命线」：从事件 tick 画到 tick + age。以前只画点，
// 用户看不出这条指令是闪一下就没还是一直挂着——寿命其实早就写在指令的 age 里
// （见 src/scene/lifespan.js），只是没画出来。
//
// 为什么时间轴用 canvas 而不是 DOM：一行一个图层、每个事件一个标记，DOM 方案在
// 几百个事件时会产生几百个绝对定位元素，每次拖动播放头都要重排。canvas 只重绘。

import {
  addLayer, removeLayer, addEvent, removeEvent,
  sceneDuration, sceneStats, toMcfunctions, toPlaybackFunction, sceneToJSON, sceneFromJSON,
  setEventShape, eventShape,
  LAYER_COLORS,
} from '../src/scene/scene.js';
import { eventLifespan, withLifespan, sceneReach } from '../src/scene/lifespan.js';
import { identifyShape } from './shape_id.js';

const ROW_H = 22;
const AXIS_H = 18;
const PAD_L = 84;
const PAD_R = 16;
const EVENT_R = 4.5;
// 轴的最小跨度（tick）。没有它的话，一条 tick 0 的指令会让整条轴只有 20 tick 宽，
// 点哪儿都是 0~20，想把第二条事件放到第 40 tick 就没法点了。
const MIN_AXIS = 120;
// 生命线右端的抓取半径（像素）：小于它算「拖条尾改寿命」，否则算「拖点改时间」。
// 4 太小、8 太大会把点本身盖掉，5 与事件点半径 4.5 相当。
const EDGE_GRAB = 5;
// 拖拽判定阈值：按下后移动不到这么多像素就当作点击，不改 tick。
// 没有它的话，每次「点一下选中」都会因为手抖把事件挪歪一两格。
const DRAG_THRESHOLD = 3;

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
  constructor({ listEl, canvasEl, onPickCommand, onChange, selEl }) {
    this.listEl = listEl;
    this.canvas = canvasEl;
    this.ctx = canvasEl.getContext('2d');
    this.onPickCommand = onPickCommand;
    this.onChange = onChange || (() => {});
    this.selEl = selEl || null;      // 工具栏里那行「正在编辑哪条」
    this.onPreviewCommand = null;   // 由 app.js 注入，见 replaySelected / hasSelection
    this.onEdit = null;             // 拖动改时间/寿命后走这条（存盘 + 重播到当前 tick）
    this.onSelectEvent = null;      // 选中的事件换了人时走这条（把参数面板切过去）
    this._notified = null;          // 上一次通知出去的是哪条 '图层|序号'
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
  addEventToLayer(layerId, command, tick, shape) {
    const layer = this.scene.layers.find((l) => l.id === layerId);
    if (!layer) return null;
    const event = addEvent(layer, tick === undefined ? this.playhead : tick, command);
    if (shape) setEventShape(event, shape);
    this.selected = { layerId, index: layer.events.indexOf(event) };
    this.render();
    this.onChange();
    this.onSelectEvent?.(event);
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
  replaceSelectedCommand(command, { silent = false, shape } = {}) {
    if (!this.selected || this.selected.index < 0) return false;
    const layer = this.scene.layers.find((l) => l.id === this.selected.layerId);
    if (!layer || !layer.events[this.selected.index]) return false;
    const event = layer.events[this.selected.index];
    event.command = command;
    // 换了指令就必须重算旁注：stamp 是「生成时那条指令」的指纹，不跟着改
    // 就会永久失配，面板再也回填不出参数。调用方没给 shape 就说明这次改动
    // 不是从参数面板来的（手改命令框、导入），旧旁注已经不对了，直接清掉。
    if (shape) setEventShape(event, shape);
    else delete event.shape;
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
  applyToSelected(command, { shape } = {}) {
    if (!this.hasSelection()) return false;
    if (!this.replaceSelectedCommand(command, { silent: true, shape })) return false;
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
    this._syncSelLabel();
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
        // 事件行只显示 "parameter / end_rod / …"，两个不同造型长得一模一样，
        // 加完分不清哪个是玫瑰线哪个是银河旋臂。形状是从指令反解出来的
        // （见 web/shape_id.js），不额外存字段，所以导入的旧场景也认得出。
        const shapeName = shapeLabel(event.command);
        if (shapeName) item.appendChild(el('span', 'event-shape', shapeName));
        item.appendChild(el('span', 'event-cmd', shortCommand(event.command)));
        item.title = shapeName
          ? `「${shapeName}」\n${event.command}\n点一下把指令载入命令框；改完点「替换选中事件」或直接 Ctrl+回车`
          : `点一下把指令载入命令框；改完点「替换选中事件」或直接 Ctrl+回车`;
        item.onclick = () => {
          this.selected = { layerId: layer.id, index };
          this.render();
          this.onPickCommand?.(event.command);
          this.onSelectEvent?.(event);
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

  /** 选中事件（不是只选图层）时返回 {layer, event, index}，否则 null。 */
  _selection() {
    if (!this.selected || this.selected.index < 0) return null;
    const layer = this.scene.layers.find((l) => l.id === this.selected.layerId);
    if (!layer) return null;
    const event = layer.events[this.selected.index];
    if (!event) return null;
    return { layer, event, index: this.selected.index };
  }

  /**
   * 工具栏那行「正在编辑：图层 1 · t20 · 活 60」。
   *
   * 以前选中只表现为时间轴上一个加白边的点，用户点完不知道「现在改的到底是哪条」，
   * 而命令框里的内容又随时在变——这是「点不明白」的主要来源之一。
   */
  /**
   * 把「现在能点什么」同步到工具栏。
   *
   * 三个按钮（替换 / 删掉 / 挪到播放头）都要求先选中一条事件，但以前它们永远
   * 可点，点了只弹一句「先在时间轴上点一个事件」——用户分不清是自己没选中还是
   * 功能坏了。置灰之后，「不能点」本身就是说明。
   */
  _syncToolbar() {
    const has = this.hasSelection();
    for (const id of ['tl-apply', 'tl-del-event', 'tl-retime']) {
      const btn = document.getElementById(id);
      if (btn) btn.disabled = !has;
    }
  }

  _syncSelLabel() {
    this._syncToolbar();
    if (!this.selEl) return;
    const sel = this._selection();
    if (!sel) {
      this.selEl.textContent = '未选中事件（点时间轴上的圆点选中，拖圆点改时间，拖条尾改寿命）';
      this.selEl.classList.remove('on');
      return;
    }
    const span = eventLifespan(sel.event.command);
    let life;
    if (!span) life = '无寿命参数';
    else if (span.infinite) life = '无限';
    else life = `活 ${span.ticks} tick`;
    // 形状名放在最前面：选中一条事件后最想确认的是「我选的是哪个形状」，
    // 它比图层名和 tick 都更难从指令里看出来。
    const shapeName = shapeLabel(sel.event.command);
    const head = shapeName ? `${shapeName} · ` : '';
    this.selEl.textContent = `正在编辑：${head}${sel.layer.name} · t${sel.event.tick} · ${life}`;
    this.selEl.classList.add('on');
  }

  // -------------------------------------------------------------------------
  // 渲染：时间轴
  // -------------------------------------------------------------------------

  _bindCanvas() {
    // 这块画布现在有三种拖法，按下时先判是哪一种：
    //   拖空白  → 挪播放头（seek）
    //   拖圆点  → 改事件在哪个 tick 发生（改 event.tick）
    //   拖条尾  → 改这条事件活多久（改指令里的 age）
    // 后两种只在「拖到超过阈值」之后才真正开始改：否则每次点一下选中都会因为
    // 手抖把事件挪歪一两格。
    let dragging = false;        // 正在拖播放头
    let pendingTick = null;
    let raf = 0;
    let evDrag = null;           // 正在拖事件：见 pointerdown 里的构造

    const posOf = (clientX, clientY) => {
      const rect = this.canvas.getBoundingClientRect();
      return { x: clientX - rect.left, y: clientY - rect.top };
    };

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

    /** 把事件挪到新 tick 并重排；返回事件在新数组里的下标。 */
    const retimeEvent = (layer, event, tick) => {
      event.tick = Math.max(0, Math.trunc(tick));
      layer.events.sort((a, b) => a.tick - b.tick);
      return layer.events.indexOf(event);
    };

    this.canvas.addEventListener('pointerdown', (e) => {
      const { x, y } = posOf(e.clientX, e.clientY);

      // 先判「选中事件的条尾」：它画在条的右端，可能离圆点很远，必须先于 _hitTest
      const sel = this._selection();
      if (sel) {
        const span = eventLifespan(sel.event.command);
        if (span && !span.infinite && span.ticks > 0) {
          const rowY = AXIS_H + this.scene.layers.indexOf(sel.layer) * ROW_H + ROW_H / 2;
          const edgeX = Math.min(this.width - PAD_R, this._tickToX(sel.event.tick + span.ticks));
          if (Math.abs(y - rowY) <= 6 && Math.abs(x - edgeX) <= EDGE_GRAB) {
            evDrag = {
              layer: sel.layer, event: sel.event, index: sel.index,
              mode: 'resize', startX: x, startY: y, startAge: span.age > 0 ? span.age : span.ticks,
            };
            this._freezeAxis();
            this.canvas.setPointerCapture?.(e.pointerId);
            return;
          }
        }
      }

      const hit = this._hitTest(x, y);
      if (hit && hit.event) {
        this.selected = { layerId: hit.layer.id, index: hit.index };
        this.render();
        this.onPickCommand?.(hit.event.command);
        this.onSelectEvent?.(hit.event);
        // 选中之后允许继续拖它：按住圆点往左右挪就是改时间
        evDrag = {
          layer: hit.layer, event: hit.event, index: hit.index,
          mode: 'pending', startX: x, startY: y, startTick: hit.event.tick,
        };
        this._freezeAxis();
        this.canvas.setPointerCapture?.(e.pointerId);
        return;
      }

      dragging = true;
      this.canvas.setPointerCapture?.(e.pointerId);
      const tick = xToTick(e.clientX);
      if (tick !== null) this.onSeek?.(tick);
    });

    this.canvas.addEventListener('pointermove', (e) => {
      const { x, y } = posOf(e.clientX, e.clientY);

      if (evDrag) {
        const dx = x - evDrag.startX;
        if (evDrag.mode === 'pending') {
          if (Math.hypot(dx, y - evDrag.startY) < DRAG_THRESHOLD) return;
          evDrag.mode = 'move';
        }
        if (evDrag.mode === 'move') {
          const tick = Math.round(this._xToTick(x));
          if (!Number.isFinite(tick)) return;
          evDrag.index = retimeEvent(evDrag.layer, evDrag.event, tick);
          this.selected = { layerId: evDrag.layer.id, index: evDrag.index };
          this._syncSelLabel();
          this.drawTimeline();
          this.canvas.style.cursor = 'grabbing';
          return;
        }
        if (evDrag.mode === 'resize') {
          const tick = Math.round(this._xToTick(x));
          if (!Number.isFinite(tick)) return;
          const age = Math.max(1, tick - evDrag.event.tick);
          const text = withLifespan(evDrag.event.command, age);
          if (!text) return;
          evDrag.event.command = text;
          // 改 age 也是改指令：旁注里的 stamp 是生成当时那串文本，不改就
          // 永久失配。这里直接清掉——重新反解只认得出形状、参数回落默认，
          // 但「静默显示一组错参数」更糟。
          delete evDrag.event.shape;
          this._syncSelLabel();
          this.drawTimeline();
          this.canvas.style.cursor = 'ew-resize';
          return;
        }
        return;
      }

      if (!dragging) {
        // 不拖的时候给个可拖的提示，比默认箭头更能说明这块能做什么
        this.canvas.style.cursor = this._cursorAt(x, y);
        return;
      }
      pendingTick = xToTick(e.clientX);
      if (pendingTick === null || raf) return;
      raf = requestAnimationFrame(flush);
    });

    const endDrag = (e) => {
      if (evDrag) {
        const wasEdit = evDrag.mode === 'move' || evDrag.mode === 'resize';
        evDrag = null;
        this._thawAxis();
        if (wasEdit) {
          this.render();       // 左栏的 tN 与指令文本要跟着更新
          // 不走 onChange：那是「整场从 0 重跑 + 重新对准相机」，拖动改时间不该
          // 把镜头甩回去。onEdit 是「存盘 + 从当前播放头重播」，与替换指令同一条路径。
          if (this.onEdit) this.onEdit();
          else this.onChange();
        }
        return;
      }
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
      // 双击事件 = 跳到那个 tick（快速「从这里接着编」）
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

  /**
   * 当前这次绘制用的轴长。
   *
   * 不能直接在 `_tickToX` 里调 `_axisMax()`：它要遍历全场景算 sceneReach，
   * 200 条事件是 0.8ms，而画一次时间轴要转 400 多次坐标（每条事件三次），
   * 合计 1.7 秒——拖播放头时整页卡死。轴长在一次 drawTimeline 里是常量，
   * 算一次存下来即可；命中测试也必须用同一份，否则「点哪儿跳哪儿」会错位。
   */
  _span() {
    if (this._axisNow) return this._axisNow;
    this._axisNow = Math.max(20, this._axisMax());
    return this._axisNow;
  }

  /** tick → 画布 x。轴范围留一点余量，最后一个事件不贴着右边缘。 */
  _tickToX(tick) {
    const span = this._span();
    return PAD_L + ((this.width - PAD_L - PAD_R) * tick) / span;
  }

  _xToTick(x) {
    const span = this._span();
    return ((x - PAD_L) / Math.max(1, this.width - PAD_L - PAD_R)) * span;
  }

  _axisMax() {
    // 轴长只看场景内容，不看播放头。
    //
    // 早先写成 `Math.max(sceneDuration, playhead)`，看着贴心（往后拖轴就跟着长），
    // 实际是个自我指涉的陷阱：点一下时间轴 → 播放头移动 → 轴重新缩放 → 事件的
    // x 坐标全都变了，于是「点哪儿」和「跳哪儿」对不上，实测点 40 却跳到 7。
    // 轴固定之后，坐标映射在整个会话里是稳定的。
    // 轴长还要装得下最长的一条生命线：一条 tick 0、age 200 的指令，如果轴只画到 0，
    // 用户看不到它还在跑。sceneReach 只算场景内容（同样不看播放头），所以不会
    // 触发下面注释里那个自我指涉的坑。
    //
    // 拖动期间必须冻结（见 _freezeAxis）：轴长本身取决于事件 tick 与 age，而拖动
    // 又在改它们 —— 不冻结就是一个正反馈：拖条尾 → age 变大 → 轴变长 → 同一个
    // 像素位置算出更大的 tick → age 更大。实测把 age 从 40 拖一下变成 429。
    if (this._frozenAxis) return this._frozenAxis;
    const d = Math.max(MIN_AXIS, sceneDuration(this.scene), sceneReach(this.scene));
    const step = niceTickStep(d);
    return Math.ceil(d / step) * step + step;
  }

  /** 开始拖事件时冻住轴长；松手后放开并按新内容重算。 */
  _freezeAxis() {
    if (!this._frozenAxis) this._frozenAxis = this._axisMax();
    this._axisNow = this._frozenAxis;
  }

  _thawAxis() {
    this._frozenAxis = 0;
    this._axisNow = 0;   // 松手后按新内容重算
  }

  drawTimeline() {
    this._layout();
    // 本次绘制的轴长定下来：下面所有坐标换算都用它（见 _span 的注释）。
    const frozen = this._frozenAxis;
    this._axisNow = frozen || Math.max(20, this._axisMax());
    const { ctx, width, height } = this;
    ctx.fillStyle = '#0e141c';
    ctx.fillRect(0, 0, width, height);

    const layers = this.scene.layers;
    const axisMax = this._axisNow;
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

      layer.events.forEach((event, index) => {
        const isSel = this.selected && this.selected.layerId === layer.id
          && this.selected.index === index;
        this._drawEvent(ctx, layer, event, y, isSel, width);
      });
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

  /**
   * 画一条事件：生命线条 + 圆点 + 右端抓手。
   *
   * 条从事件 tick 画到 tick+age，颜色是图层色但透明度低——它表示「这段有粒子」，
   * 不该比「这条指令在这儿被触发」的圆点更抢眼。
   */
  _drawEvent(ctx, layer, event, y, isSel, width) {
    const x0 = this._tickToX(event.tick);
    const span = eventLifespan(event.command);
    const color = layer.muted ? '#4a5563' : layer.color;
    const right = width - PAD_R;

    if (span && span.ticks > 0) {
      // 无限寿命：画到右边缘 + 一个箭头，不能真的画无穷长
      const x1 = span.infinite ? right : Math.min(right, this._tickToX(event.tick + span.ticks));
      if (x1 > x0 + 1) {
        ctx.fillStyle = hexAlpha(color, layer.muted ? 0.10 : (isSel ? 0.34 : 0.20));
        ctx.fillRect(x0, y - 3, x1 - x0, 6);
        if (span.streaming) {
          // 逐刻家族是「边生成边活」，生成期用虚线区分：这段不是同批粒子在活
          ctx.save();
          ctx.strokeStyle = hexAlpha(color, 0.5);
          ctx.setLineDash([3, 3]);
          ctx.beginPath();
          ctx.moveTo(x0, y - 3.5);
          ctx.lineTo(x1, y - 3.5);
          ctx.stroke();
          ctx.restore();
        }
        if (span.infinite) {
          // 箭头：告诉用户这条不会自己停
          ctx.fillStyle = hexAlpha(color, 0.55);
          ctx.beginPath();
          ctx.moveTo(right - 5, y - 4);
          ctx.lineTo(right, y);
          ctx.lineTo(right - 5, y + 4);
          ctx.closePath();
          ctx.fill();
        }
        if (isSel && !span.infinite) {
          // 选中时把右端抓手画出来：这是「拖这里改寿命」的唯一提示
          ctx.fillStyle = hexAlpha(color, 0.9);
          ctx.fillRect(x1 - 1.5, y - 4.5, 3, 9);
        }
      }
    }

    ctx.beginPath();
    ctx.arc(x0, y, isSel ? EVENT_R + 1.6 : EVENT_R, 0, Math.PI * 2);
    ctx.fillStyle = color;
    ctx.fill();
    if (isSel) {
      ctx.strokeStyle = '#fff';
      ctx.lineWidth = 1.5;
      ctx.stroke();
      ctx.lineWidth = 1;
    }
  }

  /** 鼠标形状：能拖什么就给什么提示。 */
  _cursorAt(x, y) {
    if (y < AXIS_H) return 'ew-resize';
    const sel = this._selection();
    if (sel) {
      const span = eventLifespan(sel.event.command);
      if (span && !span.infinite && span.ticks > 0) {
        const rowY = AXIS_H + this.scene.layers.indexOf(sel.layer) * ROW_H + ROW_H / 2;
        const edgeX = Math.min(this.width - PAD_R, this._tickToX(sel.event.tick + span.ticks));
        if (Math.abs(y - rowY) <= 6 && Math.abs(x - edgeX) <= EDGE_GRAB) return 'ew-resize';
      }
    }
    const hit = this._hitTest(x, y);
    if (hit && hit.event) return 'grab';
    return 'crosshair';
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

/** `#4ea1ff` + alpha → `rgba(...)`。canvas 的 fillStyle 不认 8 位 hex 的简写。 */
function hexAlpha(hex, a) {
  const m = /^#?([0-9a-f]{6})$/i.exec(String(hex || ''));
  if (!m) return `rgba(120,150,190,${a})`;
  const n = parseInt(m[1], 16);
  return `rgba(${(n >> 16) & 255},${(n >> 8) & 255},${n & 255},${a})`;
}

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

/**
 * 事件对应的形状名。
 *
 * 认不出时返回空串（手写指令、老场景里的自定义参数都可能认不出），而不是猜一个
 * 名字——猜错比不显示更糟：用户会照着错名字去找，然后在造型库里找不到。
 * 缓存做在 shape_id.js 里（按指令原文），这里每次重绘全量问一遍也不心疼。
 */
function shapeLabel(command) {
  const hit = identifyShape(command);
  return hit ? hit.name : '';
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
