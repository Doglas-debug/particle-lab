// 造型面板：左边一列形状，一组分组可折叠的滑杆，实时生成 /particlex 指令。
//
// 交互上的两个刻意选择：
//
// 1. 滑杆拖动时只更新命令框里的文字，**松手才重新跑仿真**。理由不是性能洁癖——
//    `球面 3000 点` 一次要生成 3001 个粒子，拖动过程中每帧重跑会让页面在松开
//    鼠标前一直卡，而且用户根本看不清中间态。松手出结果更像是「调参数」。
//
// 2. 参数按语义分组、默认只展开常用的两组。原先二十来个滑杆平铺在一个 168px
//    高的盒子里（实测 scrollHeight 234 > clientHeight 168，本来就在裁内容），
//    用户想调「倾斜」得先滚到底。分组之后每组有自己的折叠头，不用滚。
//
// 双击参数标签复位到默认值——这不是完整的撤销栈，但解决了「调过头只能手拖回去」
// 这个最常见的场景，代价几乎为零。

import {
  SHAPES, PARTICLE_CHOICES, COMMON_DEFAULTS, defaultValues, buildShapeCommand, findShape,
  hasFlowPhase,
} from './shapes.js';
import { paintThumbs } from './shape_thumb.js';

const el = (tag, cls, text) => {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text !== undefined) n.textContent = text;
  return n;
};

/** 滑杆值的显示：整数不带小数点，小数保留两位。 */
function show(v, step) {
  if (step >= 1) return String(Math.round(v));
  return v.toFixed(2).replace(/0$/, '');
}

/**
 * 参数分组。
 *
 * 顺序就是面板上的顺序：形状自己的参数永远在第一组（它的含义随形状变），
 * 后面三组是所有形状共用的。
 *
 * `open` 决定默认是否展开。形状组和朝向组默认开——这两组是搭构图时一直在动的；
 * 运动组和外观组默认关——它们多数时候不动，展开会再把面板撑爆一次。
 */
const GROUPS = [
  { id: 'shape', title: '形状', open: true },
  { id: 'orient', title: '朝向', open: true },
  { id: 'motion', title: '运动与自转', open: false },
  { id: 'look', title: '外观', open: false },
];

/**
 * 每个通用参数属于哪一组。
 *
 * <p>**这张表已经不参与渲染了**：`_renderPanel` 里每个控件都由 `add('组名', node)`
 * 直接指定归属，空组按 `counts` 实时统计后整块 remove。曾经用它来按 key 反查分组，
 * 后来发现同一个 key 在不同条件下可能落到不同组（形状参数就是），就地 `add()`
 * 比反查更直白，于是渲染路径改掉了、表留了下来。
 *
 * <p>保留它的唯一用途是**查某参数该归哪一组**（比如新增控件时先看一眼同类参数在哪）。
 * 如果你要改渲染分组，改 `_renderPanel` 里的 `add(...)` 调用，不要改这里——
 * 改了这张表不会有任何效果，这是实测确认过的（grep `KEY_GROUP` 只有定义处）。
 */
// 造型列表的语义分组。
//
// 为什么用「语义族」而不是「二维/三维」这种几何分类：用户找形状时想的是
// 「我要个圆」「我要个能当核心的球」，不是「我要一个旋转体」。18 个形状平铺
// 是 972px，而左栏可用 676px——必须折叠，那就得按人找东西的方式折。
//
// `open` 只对默认状态生效，折叠状态会跨 tab 切换保留（与参数分组同思路）。
const FAMILIES = [
  { id: 'basic', title: '基础', open: true },
  { id: 'rot', title: '旋转体', open: false },
  { id: 'solid', title: '立体', open: false },
  { id: 'flower', title: '花与叶', open: false },
  { id: 'field', title: '场与混沌', open: false },
  { id: 'galaxy', title: '星系与光', open: false },
];

const KEY_GROUP = {
  alpha: 'look', color: 'look', particle: 'look', age: 'look',
  spin: 'motion', spinAxis: 'motion', edgeLock: 'motion',
  chaosWobble: 'motion', chaosSpeed: 'motion', breath: 'motion', stiff: 'motion',
  stand: 'orient', facing: 'orient', tiltX: 'orient', tiltY: 'orient', tiltZ: 'orient',
  bobAmp: 'motion', bobFreq: 'motion', rise: 'motion', drift: 'motion', driftZ: 'motion',
  glow: 'motion', glowSpeed: 'motion', glowMode: 'motion',
  tint: 'look', color2: 'look', tintSpread: 'look', tintAnim: 'look', growRate: 'look',
  spread: 'motion', burst: 'motion', burstFreq: 'motion', burstFade: 'motion',
  waveAmp: 'motion', waveLen: 'motion', waveSpeed: 'motion', waveAxis: 'motion', waveDir: 'motion',
  group: 'look',
};

export class ShapeUI {
  /**
   * @param {{listEl: HTMLElement, panelEl: HTMLElement, onCommand: (text: string, runNow: boolean) => void}} opts
   *        `onCommand` 在「松手/点选」时被调用，第二个参数 true 表示要真的重跑仿真。
   */
  constructor({ listEl, panelEl, onCommand }) {
    this.listEl = listEl;
    this.panelEl = panelEl;
    this.onCommand = onCommand;

    this.shapeId = SHAPES[0].id;
    this.values = {};
    // 记住每组折叠状态：切形状时不要把它重置掉，否则用户刚收起的组又弹开了。
    this.groupOpen = Object.fromEntries(GROUPS.map((g) => [g.id, g.open]));
    // 造型列表的折叠状态，与参数分组分开存（两组 id 不冲突，但语义无关，
    // 混在一个对象里以后想清理谁都说不清）。
    this.familyOpen = Object.fromEntries(FAMILIES.map((f) => [f.id, f.open]));

    this._hint = '';
    this._renderList();
    this.select(this.shapeId);
  }

  /**
   * 面板顶部那句「这组参数是哪来的」。
   *
   * <p>只在「参数不是用户自己调出来的」时才有内容：比如选中一条手改过指令的
   * 事件，形状认得出、参数只能给默认值——不说清楚，用户会以为自己上次调好的
   * 数值被代码改回去了。
   */
  setHint(text) {
    const next = String(text || '');
    if (next === this._hint) return;
    this._hint = next;
    this._renderPanel();
  }

  _renderList() {
    this.listEl.innerHTML = '';
    const thumbs = {};
    // 按族分发：先建 6 个折叠容器，再往里塞形状。
    //
    // 折叠头复用参数分组那套视觉（`.param-group-head`），但外层类名换成
    // `.shape-family` —— 两者都叫 group 会让「按族折叠」和「按参数分组折叠」
    // 在 CSS 和调试时互相干扰。
    for (const fam of FAMILIES) {
      const items = SHAPES.filter((s) => (s.family || 'basic') === fam.id);
      if (items.length === 0) continue;

      const block = el('div', 'shape-family');
      block.dataset.family = fam.id;
      const open = this.familyOpen[fam.id] !== false;
      block.classList.toggle('open', open);

      const head = el('button', 'param-group-head');
      head.type = 'button';
      head.setAttribute('aria-expanded', String(open));
      head.appendChild(el('span', 'param-group-caret', open ? '▾' : '▸'));
      head.appendChild(el('span', 'param-group-title', fam.title));
      head.appendChild(el('span', 'param-group-count', String(items.length)));

      const body = el('div', 'family-body');
      body.hidden = !open;

      head.addEventListener('click', () => {
        const nowOpen = !block.classList.contains('open');
        block.classList.toggle('open', nowOpen);
        body.hidden = !nowOpen;
        head.setAttribute('aria-expanded', String(nowOpen));
        head.querySelector('.param-group-caret').textContent = nowOpen ? '▾' : '▸';
        this.familyOpen[fam.id] = nowOpen;
      });

      block.appendChild(head);
      block.appendChild(body);
      this.listEl.appendChild(block);

      for (const s of items) {
        const node = el('div', 'item');
        // 缩略图 + 文字两列：只在左侧多占 40px，条目高度不变。
        // 不做三列网格的原因：那一版会把每条的说明文字整段丢掉，而「有疏密 / 无接缝」
        // 这类判语恰恰是区分相近形状的依据。
        const thumb = el('canvas', 'thumb');
        const text = el('div', 'item-text');
        text.appendChild(el('div', 'name', s.name));
        const meta = el('div', 'meta', s.note);
        // 说明只显示一行（见 style.css 里那条注释），全文挂在 title 上。
        meta.title = s.note;
        text.appendChild(meta);
        node.appendChild(thumb);
        node.appendChild(text);
        node.dataset.shape = s.id;
        node.addEventListener('click', () => this.select(s.id));
        body.appendChild(node);
        thumbs[s.id] = thumb;
      }
    }
    // 分帧画：一次性画完要 130ms，首屏会卡。每帧一个形状，缩略图逐格长出来。
    // 收起族里的缩略图也要画——canvas 宽度是常量 THUMB_SIZE，不依赖布局，
    // 展开时不必重画。
    this.cancelThumbs?.();
    this.cancelThumbs = paintThumbs(thumbs);
  }

  /**
   * 把面板切到「某个已存在的事件」上：形状 + 参数都按事件里记的来。
   *
   * <p>与 `select()` 的区别是**不 emit**。`select()` 代表「用户在列表里挑了一个
   * 形状」这个动作，场景模式下会直接落一条事件；而这里是「用户点了已有事件」，
   * 再生一条就成了复制。真正把新参数写回事件，靠用户接着拖滑杆时的那次 emit。
   */
  loadFrom(id, values) {
    const shape = findShape(id);
    this.shapeId = shape.id;
    this.values = { ...defaultValues(shape), ...(values || {}) };
    for (const n of this.listEl.querySelectorAll('.item')) {
      n.classList.toggle('on', n.dataset.shape === this.shapeId);
    }
    this._renderPanel();
  }

  select(id) {
    this.shapeId = findShape(id).id;
    // 每次切形状都把**形状参数**重置成默认值：形状之间的滑杆含义不同
    // （球面有「螺线圈数」，心形没有），留着上一次的值只会让人困惑。
    //
    // 但组名不重置。它是「这条指令生成的东西归谁管」，与用哪个几何形状无关：
    // 做聚变核心时常常先试球面、再试球壳，组名一直是 reactor_core，
    // 每切一次就要重打一遍是把「形状实验」和「交付归类」混在一起了。
    // 折叠状态（groupOpen）同理，已经在构造函数外面单独保着了。
    const keepGroup = this.values.group;
    this.values = defaultValues(findShape(this.shapeId));
    if (keepGroup !== undefined) this.values.group = keepGroup;
    for (const n of this.listEl.querySelectorAll('.item')) {
      n.classList.toggle('on', n.dataset.shape === this.shapeId);
    }
    this._renderPanel();
    // 传 'select'：场景模式下这是「点了一个形状」这个动作本身，外面据此
    // 直接落一条事件，用户不必再回时间轴点一次「加一条事件」。
    this.emit(true, 'select');
  }

  /**
   * 双击标签复位。
   *
   * 只复位这一个参数，不碰其它——「把半径改回 5」和「把整个形状重置」是两件事，
   * 后者用切形状（会重置全部）就够了。
   *
   * 复位后走 emit(true)：用户双击就是为了看回默认值的效果。
   */
  _bindReset(labelNode, key, applyDefault) {
    labelNode.title = '双击复位';
    labelNode.addEventListener('dblclick', (e) => {
      e.preventDefault();
      applyDefault();
      this.emit(true);
    });
  }

  _slider(key, spec) {
    // 通用参数不写 value：默认值就是 shapes.js 的 COMMON_DEFAULTS，双击复位
    // 必须回到那个数。两边各写一份的话，改了 COMMON_DEFAULTS 而忘了这里，
    // 双击就会把值改成另一个「看起来是默认值」的数。
    const spec2 = { value: COMMON_DEFAULTS[key], ...spec };
    const wrap = el('label', 'param');
    const labelNode = el('span', 'param-label', spec2.label);
    wrap.appendChild(labelNode);

    const range = document.createElement('input');
    range.type = 'range';
    range.min = String(spec2.min);
    range.max = String(spec2.max);
    range.step = String(spec2.step);
    range.value = String(this.values[key]);

    const out = el('span', 'param-value', show(this.values[key], spec2.step));

    range.addEventListener('input', () => {
      this.values[key] = parseFloat(range.value);
      out.textContent = show(this.values[key], spec2.step);
      this.emit(false);
    });
    // `change` 在滑杆上就是「松开鼠标」，此时才真的重跑。
    // 这里要再读一次 range.value：真实拖动一定先有 input，但键盘方向键、
    // 点轨道、程序改值都可能只发 change，只靠 input 更新的 values 会停在旧值上。
    range.addEventListener('change', () => {
      this.values[key] = parseFloat(range.value);
      out.textContent = show(this.values[key], spec2.step);
      this.emit(true);
    });

    this._bindReset(labelNode, key, () => {
      this.values[key] = spec2.value;
      range.value = String(spec2.value);
      out.textContent = show(spec2.value, spec2.step);
    });

    wrap.appendChild(range);
    wrap.appendChild(out);
    return wrap;
  }

  /**
   * 布尔开关（勾选框）。
   *
   * <p>为什么不复用 `_select` 做「开/关」两选项：两选项下拉要点两下（展开、选），
   * 勾选框一下。差别在参数面板这种一行一个控件的地方很明显。
   *
   * <p>与 `_slider` 同样的原则：默认值只从 `COMMON_DEFAULTS` 取，双击标签复位。
   */
  _bool(key, spec) {
    const def = COMMON_DEFAULTS[key] !== false;
    const wrap = el('label', 'param');
    const labelNode = el('span', 'param-label', spec.label);
    wrap.appendChild(labelNode);

    const box = document.createElement('input');
    box.type = 'checkbox';
    box.className = 'param-check';
    box.checked = this.values[key] !== false;

    const out = el('span', 'param-value', this.values[key] !== false ? '开' : '关');
    box.addEventListener('change', () => {
      this.values[key] = box.checked;
      out.textContent = box.checked ? '开' : '关';
      this.emit(true);
    });
    this._bindReset(labelNode, key, () => {
      this.values[key] = def;
      box.checked = def;
      out.textContent = def ? '开' : '关';
    });

    wrap.appendChild(box);
    wrap.appendChild(out);
    return wrap;
  }

  /**
   * 组名输入框。
   *
   * <p>为什么单独写而不是复用 `_select`：组名是**自由文本**，不是从固定列表里挑。
   * 建筑装饰要用 `<建筑>_<部件>` 这种命名（`engine_core` / `dyson_ring`），
   * 而且一个名字可以挂多个组（`engine_core|engine_all`），下拉框表达不了。
   *
   * <p>右侧的 param-value 显示**实际会写进指令的那个串**（需要引号时带引号）。
   * 这一栏不是装饰：用户写 `core|glow` 时看到 `"core|glow"` 才知道竖线会被引号包住，
   * 否则他会以为指令里真的是一根竖线、清理时照着敲却报「多余的尾随内容」。
   */
  _groupInput() {
    const wrap = el('label', 'param');
    const labelNode = el('span', 'param-label', '组名');
    labelNode.title = '双击复位。多个组用竖线隔开，例如 engine_core|engine_all';
    wrap.appendChild(labelNode);

    const input = document.createElement('input');
    input.type = 'text';
    input.value = String(this.values.group ?? COMMON_DEFAULTS.group);
    input.spellcheck = false;
    input.placeholder = COMMON_DEFAULTS.group;

    // 显示「实际写进指令的形态」，与 shapes.js 的 groupArg 保持同一判定。
    // 这里不能直接调 groupArg——它不导出，而且只有三个字符的规则，
    // 复制一份比多开一个模块级导出的成本低。
    const shown = () => {
      const raw = input.value === '' ? COMMON_DEFAULTS.group : input.value;
      return /^[0-9A-Za-z_.+-]+$/.test(raw) ? raw : `"${raw}"`;
    };
    const out = el('span', 'param-value', shown());

    const commit = (runNow) => {
      // 空串回落到默认组，而不是生成一个空组名——空组名在指令里是无法表达的
      // （会让 groupArg 前的空格变成连续空格，解析器直接报错）。
      this.values.group = input.value === '' ? COMMON_DEFAULTS.group : input.value;
      out.textContent = shown();
      this.emit(runNow);
    };
    // 用 `input` 逐字更新（只改右侧提示），`change` 才重跑——边打字边重跑仿真
    // 会把一整个形状重算十几遍，而且中间态（比如刚打到 `|`）还会闪红。
    input.addEventListener('input', () => { out.textContent = shown(); });
    input.addEventListener('change', () => { commit(true); });
    input.addEventListener('keydown', (e) => {
      // 回车提交。文本框在表单里不按回车不会触发 change，用户会以为没生效。
      if (e.key === 'Enter') { e.preventDefault(); input.blur(); commit(true); }
    });

    this._bindReset(labelNode, 'group', () => {
      input.value = COMMON_DEFAULTS.group;
      this.values.group = COMMON_DEFAULTS.group;
      out.textContent = shown();
    });

    wrap.appendChild(input);
    wrap.appendChild(out);
    return wrap;
  }

  /**
   * 下拉选择，用于分布方式这类「非数值」参数。
   *
   * 和 _slider 分开是因为滑杆的 value 一定是 number，混用会让 emit 里的
   * fmt() 把字符串变成 NaN。选项里 key 存字符串，值与形状参数同名。
   */
  _select(key, spec) {
    const wrap = el('label', 'param');
    const labelNode = el('span', 'param-label', spec.label);
    wrap.appendChild(labelNode);

    const sel = document.createElement('select');
    for (const [v, label] of spec.options) {
      const o = document.createElement('option');
      o.value = v;
      o.textContent = label;
      if (String(this.values[key] ?? spec.value) === v) o.selected = true;
      sel.appendChild(o);
    }
    sel.addEventListener('change', () => {
      this.values[key] = sel.value;
      this.emit(true);
    });

    // 与 _slider 同一个理由：通用参数的复位值只从 COMMON_DEFAULTS 取。
    const resetTo = key in COMMON_DEFAULTS ? COMMON_DEFAULTS[key] : spec.value;
    this._bindReset(labelNode, key, () => {
      this.values[key] = resetTo;
      sel.value = String(resetTo);
    });

    wrap.appendChild(sel);
    wrap.appendChild(el('span', 'param-value', ''));
    return wrap;
  }

  /** 一个可折叠的参数组：标题行 + 内容容器。 */
  _groupBlock(group) {
    const block = el('div', 'param-group');
    block.dataset.group = group.id;

    const open = this.groupOpen[group.id] !== false;
    block.classList.toggle('open', open);

    const head = el('button', 'param-group-head');
    head.type = 'button';
    head.setAttribute('aria-expanded', String(open));
    head.appendChild(el('span', 'param-group-caret', open ? '▾' : '▸'));
    head.appendChild(el('span', 'param-group-title', group.title));
    const count = el('span', 'param-group-count', '');
    head.appendChild(count);

    const body = el('div', 'param-grid');
    body.hidden = !open;

    head.addEventListener('click', () => {
      const nowOpen = !block.classList.contains('open');
      block.classList.toggle('open', nowOpen);
      body.hidden = !nowOpen;
      head.setAttribute('aria-expanded', String(nowOpen));
      head.querySelector('.param-group-caret').textContent = nowOpen ? '▾' : '▸';
      this.groupOpen[group.id] = nowOpen;
    });

    block.appendChild(head);
    block.appendChild(body);
    this.panelEl.appendChild(block);
    return { block, body, count };
  }

  _renderPanel() {
    const shape = findShape(this.shapeId);
    this.panelEl.innerHTML = '';

    const head = el('div', 'panel-head');
    head.appendChild(el('span', 'panel-title', shape.name));
    head.appendChild(el('span', 'panel-note', shape.note));
    this.panelEl.appendChild(head);
    if (this._hint) this.panelEl.appendChild(el('div', 'panel-hint', this._hint));

    // 先建好四组容器，再把每个参数 append 进它该去的那组。
    // 用字典而不是按 GROUPS 顺序 push，是因为同一个控件在不同条件下
    // 可能落到不同组（比如 shape 组的键随形状变）。
    const bodies = {};
    const counts = {};
    for (const g of GROUPS) {
      const { body, count } = this._groupBlock(g);
      bodies[g.id] = body;
      counts[g.id] = { node: count, n: 0 };
    }

    const add = (group, node) => {
      bodies[group].appendChild(node);
      counts[group].n += 1;
    };

    // 波的四个伴随控件只在波幅非 0 时出现，所以要提前读一次当前值。
    // 用 `> 0` 判断而不是真值判断：waveAmp 是滑杆，理论上不会为负，
    // 但 `-0` 和字符串 '0' 都能被 `!!` 判成真，写清楚比省一个比较安全。
    const waveAmp = Number(this.values.waveAmp) > 0;

    // 形状自己的参数
    for (const spec of shape.params) {
      add('shape', spec.options ? this._select(spec.key, spec) : this._slider(spec.key, spec));
    }

    // ---- 外观 ----
    const colorWrap = el('label', 'param');
    const colorLabel = el('span', 'param-label', '颜色');
    colorWrap.appendChild(colorLabel);
    const color = document.createElement('input');
    color.type = 'color';
    color.value = this.values.color;
    color.addEventListener('input', () => {
      this.values.color = color.value;
      this.emit(false);
    });
    color.addEventListener('change', () => {
      this.values.color = color.value;
      this.emit(true);
    });
    this._bindReset(colorLabel, 'color', () => {
      this.values.color = COMMON_DEFAULTS.color;
      color.value = COMMON_DEFAULTS.color;
    });
    colorWrap.appendChild(color);
    colorWrap.appendChild(el('span', 'param-value', ''));
    add('look', colorWrap);

    add('look', this._slider('alpha', { label: '不透明度', min: 0.05, max: 1, step: 0.05 }));

    // age 用离散档位：这是一个「活多久」的语义，连续滑杆没有意义而且容易点错。
    const ageWrap = el('label', 'param');
    const ageLabel = el('span', 'param-label', '寿命');
    ageWrap.appendChild(ageLabel);
    const age = document.createElement('select');
    for (const [v, label] of [['-1', '永久'], ['200', '10 秒'], ['100', '5 秒'], ['40', '2 秒']]) {
      const o = document.createElement('option');
      o.value = v;
      o.textContent = label;
      if (String(this.values.age) === v) o.selected = true;
      age.appendChild(o);
    }
    age.addEventListener('change', () => {
      this.values.age = parseInt(age.value, 10);
      this.emit(true);
    });
    this._bindReset(ageLabel, 'age', () => {
      this.values.age = COMMON_DEFAULTS.age;
      age.value = String(COMMON_DEFAULTS.age);
    });
    ageWrap.appendChild(age);
    ageWrap.appendChild(el('span', 'param-value', ''));
    add('look', ageWrap);

    const pWrap = el('label', 'param');
    const pLabel = el('span', 'param-label', '粒子');
    pWrap.appendChild(pLabel);
    const psel = document.createElement('select');
    for (const id of PARTICLE_CHOICES) {
      const o = document.createElement('option');
      o.value = id;
      o.textContent = id.replace('minecraft:', '');
      if (this.values.particle === id) o.selected = true;
      psel.appendChild(o);
    }
    psel.addEventListener('change', () => {
      this.values.particle = psel.value;
      this.emit(true);
    });
    this._bindReset(pLabel, 'particle', () => {
      this.values.particle = COMMON_DEFAULTS.particle;
      psel.value = COMMON_DEFAULTS.particle;
    });
    pWrap.appendChild(psel);
    pWrap.appendChild(el('span', 'param-value', ''));
    add('look', pWrap);

    // ---- 着色 ----
    //
    // 三种模式共享一个子命令开关：'none' 输出 parameter（与以前逐字节相同），
    // 其余两种换成 rgba-* 并把颜色写进表达式。所以这组控件必须紧跟颜色，
    // 否则用户改了颜色却看不到颜色滑杆生效（换子命令后 color 参数被省掉了）。
    const tintWrap = this._select('tint', {
      label: '着色',
      options: [['none', '单色（默认）'], ['gradient', '渐变'], ['rainbow', '彩虹']],
    });
    // 着色模式决定后面还有哪些控件（渐变要末端色、彩虹要圈数），所以改它必须重绘
    // 面板——`_select` 的默认行为只是改值 + emit，控件列表不会跟着变。
    // 重绘会重建整个面板，所以得在微任务里做，等当前事件派发完。
    tintWrap.querySelector('select').addEventListener('change', () => {
      queueMicrotask(() => this._renderPanel());
    });
    add('look', tintWrap);

    if (this.values.tint === 'gradient') {
      const c2Wrap = el('label', 'param');
      const c2Label = el('span', 'param-label', '末端色');
      c2Wrap.appendChild(c2Label);
      const c2 = document.createElement('input');
      c2.type = 'color';
      c2.value = this.values.color2;
      c2.addEventListener('input', () => {
        this.values.color2 = c2.value;
        this.emit(false);
      });
      c2.addEventListener('change', () => {
        this.values.color2 = c2.value;
        this.emit(true);
      });
      this._bindReset(c2Label, 'color2', () => {
        this.values.color2 = COMMON_DEFAULTS.color2;
        c2.value = COMMON_DEFAULTS.color2;
      });
      c2Wrap.appendChild(c2);
      c2Wrap.appendChild(el('span', 'param-value', ''));
      add('look', c2Wrap);
      // 两个端点是否首尾相接。默认「接上」——形状是闭合的，色带留个断口
      // 看着像贴图没对齐。关掉就是「从这一色渐变到那一色就停」。
      add('look', this._bool('tintLoop', { label: '首尾相接' }));
    }

    // 生长：每秒长出来几颗。0 = 瞬间出现（默认）。
    //
    // 放在外观组而不是运动组：它改的不是「怎么动」，是「多久才能看到完整的形状」，
    // 属于这一条指令长什么样。而且它会把子命令从 parameter 换成 tick-parameter，
    // 与着色同属「换形态」的那一类操作。
    //
    add('look', this._slider('growRate', { label: '生长速度', min: 0, max: 600, step: 20 }));

    if (this.values.tint !== 'none') {
      // 圈数只对彩虹有意义（渐变的两端已由两个颜色定死）；流动速度两种都要。
      if (this.values.tint === 'rainbow') {
        add('look', this._slider('tintSpread', { label: '彩虹圈数', min: 0.25, max: 6, step: 0.25 }));
      }
      add('look', this._slider('tintAnim', { label: '流动速度', min: 0, max: 1, step: 0.05 }));
    }

    // 组名放最后一个：它是「这条指令生成的东西归谁管」，属于交付前的最后一件事，
    // 不是每次调形状都要动的参数。
    add('look', this._groupInput());

    // ---- 运动与自转 ----
    add('motion', this._slider('spin', { label: '每 tick 自转', min: 0, max: 0.5, step: 0.01 }));

    // 边缘静止：自转的角速度按半径衰减，到「形状半径」处归零。
    // 0 = 整团刚体自转（默认，与以前一致）；1 = 中心全速、边缘完全不动。
    add('motion', this._slider('edgeLock', { label: '边缘静止', min: 0, max: 1, step: 0.05 }));

    // 自转轴：默认「跟随形状」，所以 tiltX=90 竖起来之后是绕自己的法线转
    // （传送门），而不是绕世界 y 轴把点甩出去。选 y/x/z 则钉死在世界轴上，
    // 平躺的盘子绕水平轴翻跟头就是这时候的用法。
    const axisWrap = el('label', 'param');
    const axisLabel = el('span', 'param-label', '自转轴');
    axisWrap.appendChild(axisLabel);
    const axisSel = document.createElement('select');
    for (const [v, label] of [
      ['shape', '跟随形状'],
      ['y', '固定 Y（竖直）'],
      ['x', '固定 X（水平）'],
      ['z', '固定 Z（水平）'],
    ]) {
      const o = document.createElement('option');
      o.value = v;
      o.textContent = label;
      if ((this.values.spinAxis || 'shape') === v) o.selected = true;
      axisSel.appendChild(o);
    }
    axisSel.addEventListener('change', () => {
      this.values.spinAxis = axisSel.value;
      this.emit(true);
    });
    this._bindReset(axisLabel, 'spinAxis', () => {
      this.values.spinAxis = COMMON_DEFAULTS.spinAxis;
      axisSel.value = COMMON_DEFAULTS.spinAxis;
    });
    axisWrap.appendChild(axisSel);
    axisWrap.appendChild(el('span', 'param-value', ''));
    add('motion', axisWrap);

    // 混沌：把「定轴自转」换成「旋转轴自己也在变」，外加一层弹性胀缩。
    //
    // 这两组是通用能力，不是某个形状的专属：任何形状把换向幅度拉起来都会开始
    // 翻滚，胀缩幅度拉起来都会呼吸。默认全 0，所以不动它们时指令一个字都不变。
    add('motion', this._slider('chaosWobble', { label: '换向幅度', min: 0, max: 1.5, step: 0.05 }));
    add('motion', this._slider('chaosSpeed', { label: '换向快慢', min: 0.004, max: 0.08, step: 0.002 }));
    add('motion', this._slider('breath', { label: '胀缩幅度', min: 0, max: 0.5, step: 0.02 }));
    add('motion', this._slider('stiff', { label: '弹性刚度', min: 0.02, max: 0.4, step: 0.01 }));

    add('motion', this._slider('bobAmp', { label: '上下摆幅', min: 0, max: 3, step: 0.05 }));
    add('motion', this._slider('bobFreq', { label: '摆动快慢', min: 0.01, max: 0.3, step: 0.01 }));
    add('motion', this._slider('rise', { label: '整体上浮', min: -0.2, max: 0.2, step: 0.005 }));
    add('motion', this._slider('drift', { label: '整体平移 X', min: -0.2, max: 0.2, step: 0.005 }));
    add('motion', this._slider('driftZ', { label: '整体平移 Z', min: -0.2, max: 0.2, step: 0.005 }));

    // 径向散开与爆发-聚拢：两者都是「沿出生方向往外推」，与上面三个整团平移不同。
    //
    // 散开是匀速的（散出去就不回来），爆发是简谐的（散到最远再收回来）。
    // 单位都写成**格**：spread 是每 tick 多少格，burst 是最远散开多少格。
    // 用户看到的是「散开速度」和「爆发幅度」，不该让他自己换算弧度。
    add('motion', this._slider('spread', { label: '径向散开', min: 0, max: 0.2, step: 0.005 }));
    // 「散开范围」把单向散开变成有界胀缩：0 关（还是原来那样一直往外），
    // 1.5 就是最远散到 1.5 倍半径再收回来。它跟下面的「爆发幅度」是两条独立通道，
    // 可以同时开（爆发是简谐呼吸、散开范围是慢胀缩），也可以只开一个。
    const rangeWrap = this._slider('spreadRange', { label: '散开范围', min: 0, max: 4, step: 0.1 });
    add('motion', rangeWrap);
    // 「胀缩节奏」只在范围 > 1（= 真的开了）时出现，所以拉起来要重绘面板。
    rangeWrap.querySelector('input[type=range]')?.addEventListener('change', () => {
      queueMicrotask(() => this._renderPanel());
    });
    if (Number(this.values.spreadRange) > 1) {
      add('motion', this._slider('spreadFreq', { label: '胀缩节奏', min: 0.01, max: 0.2, step: 0.01 }));
    }
    const burstWrap = this._slider('burst', { label: '爆发幅度', min: 0, max: 30, step: 1 });
    add('motion', burstWrap);
    // 「散开变淡」只在爆发非 0 时出现，所以拉起来之后要重绘面板——
    // 与波幅那组同一个做法（change 而不是 input，拖动中重建会打断拖动）。
    burstWrap.querySelector('input[type=range]')?.addEventListener('change', () => {
      queueMicrotask(() => this._renderPanel());
    });
    add('motion', this._slider('burstFreq', { label: '爆发节奏', min: 0.02, max: 0.2, step: 0.01 }));
    // 散开时变淡：只有开了爆发才出现（散开是单向匀速，没有「最远」这个概念，
    // 它只会一直往外，按半径压 alpha 会直接压到下限、把整团变透明）。
    if (Number(this.values.burst) > 0) {
      add('motion', this._slider('burstFade', { label: '散开变淡', min: 0, max: 1, step: 0.1 }));
    }

    // ---- 正弦波 ----
    //
    // 这是**相位场**，不是刚体旋转：每个粒子按自己的位置算相位，
    // 位移沿 waveDir、相位沿 waveAxis 传播。所以它跟自转是两回事（用户 m03091
    // 第四条原话：「这是波，不适用自转，可以通过改变相位实现波的运动形式」）。
    //
    // 只有波幅常显：其余四个控件在波幅为 0 时没有意义，占着位置反而让人
    // 找不到东西（用户同一条消息第二条抱怨「我没找到一团的设置在哪」，
    // 就是因为控件太多没分组）。波幅一拉起来，四个参数原地出现。
    const waveAmpWrap = this._slider('waveAmp', { label: '正弦波幅', min: 0, max: 6, step: 0.25 });
    add('motion', waveAmpWrap);
    if (waveAmp) {
      add('motion', this._slider('waveLen', { label: '波长', min: 1, max: 30, step: 0.5 }));
      add('motion', this._slider('waveSpeed', { label: '波速', min: 0, max: 0.4, step: 0.01 }));
      add('motion', this._select('waveAxis', {
        label: '传播方向',
        options: [['x', '沿 X'], ['y', '沿 Y'], ['z', '沿 Z']],
      }));
      add('motion', this._select('waveDir', {
        label: '位移方向',
        options: [['x', '沿 X'], ['y', '上下'], ['z', '沿 Z']],
      }));
    }
    // 用 change（松手）不用 input（拖动中）：每拖一格就重建面板会把拖动打断，
    // 而波的四个伴随控件只有「从 0 变非 0」那一刻才需要出现，松手重绘正合适。
    waveAmpWrap.querySelector('input[type=range]')?.addEventListener('change', () => {
      queueMicrotask(() => this._renderPanel());
    });

    // 流光：把「光的旋臂」那套搬成通用能力——不改几何，每 tick 改 alpha/size，
    // 让一圈亮带沿图案走起来。默认 0 = 完全不动，老指令一个字节都不变。
    //
    // 相位按形状各自取（球面用经度、波纹面用高度、立方体用斜向平面波…），
    // 表在 shapes.js 的 FLOW_PHASE 里。光的旋臂自己不吃这两个滑杆——它已经有
    // 臂宽/星尘底噪/图案转速三个更贴身的参数。
    // 光的旋臂自带亮度逻辑（臂宽 / 星尘底噪 / 图案转速），通用流光会覆盖它算出来
    // 的 alpha，所以它没有相位函数——那两个滑杆在它身上置灰并写明原因。置灰比
    // 藏起来好：藏起来会让人以为「这个形状没做流光」。
    const glowOk = hasFlowPhase(shape.id);
    const glowHint = glowOk ? '' : '（这个形状自带亮度逻辑，「流动亮带」用不了，另三种可以）';
    const glowWrap = this._slider('glow', { label: '流光' + glowHint, min: 0, max: 1, step: 0.05 });
    const glowSpeedWrap = this._slider('glowSpeed', { label: '流动快慢', min: 0.01, max: 0.3, step: 0.01 });
    // 四种方式都在「只改亮度」这条线上，区别只在相位从哪来。后三种不依赖
    // 形状自己的相位函数，所以任何形状都能用——这就是它们存在的理由：
    // 「流动亮带」会把亮部粒子同时放大到 3.3 倍，半径小的时候挤成一块光斑。
    const glowModeWrap = this._select('glowMode', {
      label: '流光方式',
      options: [
        ['flow', '流动亮带'],
        ['sweep', '绕圈灯塔'],
        ['ripple', '同心涟漪'],
        ['pulse', '整体呼吸'],
      ],
      value: 'flow',
    });
    if (!glowOk) {
      // 只置灰「流动亮带」那一项，不是整组：另外三种在这个形状上是能用的。
      const sel = glowModeWrap.querySelector('select');
      const opt = sel && sel.querySelector('option[value=flow]');
      if (opt) { opt.disabled = true; opt.textContent = '流动亮带（此形状不可用）'; }
      if (sel && sel.value === 'flow') sel.value = 'sweep';
      if (sel && sel.value === 'sweep' && this.values.glowMode === 'flow') this.values.glowMode = 'sweep';
    }
    // 「整体呼吸」没有空间项，尺寸一点都不动，所以「流动快慢」对它只是速度——
    // 灰掉会让人以为它不生效，这里不动它。
    add('motion', glowWrap);
    add('motion', glowSpeedWrap);
    add('motion', glowModeWrap);

    // ---- 朝向 ----
    // 默认全 0 = 躺在 xz 平面上（和以前完全一样），「tiltX 90」就是把它竖起来
    // （xz → xy），「tiltY 90」转到 yz 面。
    //
    // 这里用「绕世界轴」，不是「绕形状自己的轴」：先绕 x 转，再绕 y，再绕 z，
    // 顺序固定。想做万向节那种逐次叠加的，分三个形状做更直观。
    //
    // 另有一对「立起来 / 朝向」（stand/facing）是同一件事的另一种说法，语义更直白：
    // stand 把盘面绕 x 轴立起来（0=躺平，90=竖直），facing 再绕世界 y 轴转到想
    // 面向的一边。两者二选一——只要 stand/facing 有一个非 0，上面三个倾斜角就被
    // 忽略（shapes.js 的 orientOf 是唯一判据）。
    add('orient', this._slider('stand', { label: '立起来°', min: 0, max: 180, step: 5 }));
    add('orient', this._slider('facing', { label: '朝向°', min: -180, max: 180, step: 5 }));
    add('orient', this._slider('tiltX', { label: '倾斜 X°', min: -180, max: 180, step: 5 }));
    add('orient', this._slider('tiltY', { label: '倾斜 Y°', min: -180, max: 180, step: 5 }));
    add('orient', this._slider('tiltZ', { label: '倾斜 Z°', min: -180, max: 180, step: 5 }));

    // 后建的空组直接不显示：某些形状（如立方体表面）可能一个共享参数都用不到，
    // 留一个「0 项」的折叠头只是噪音。
    for (const g of GROUPS) {
      const c = counts[g.id];
      if (c.n === 0) {
        this.panelEl.querySelector(`.param-group[data-group="${g.id}"]`)?.remove();
      } else {
        c.node.textContent = String(c.n);
      }
    }

    this.scaleNote = el('div', 'panel-scale');
    this.panelEl.appendChild(this.scaleNote);
  }

  /**
   * 生成一次指令。run=true 时才真的交给外面去跑。
   *
   * `source` 说明这次是「在列表里挑了一个形状」（select）还是「在拖参数」
   * （tune）。场景模式要区分这两件事：挑形状是一次明确的动作，可以直接落一条
   * 事件；拖滑杆则是连续调参，每松一次手都落一条会让场景迅速变成垃圾堆。
   */
  emit(runNow, source = 'tune') {
    const { command, note, shape } = buildShapeCommand(this.shapeId, this.values);
    this.lastCommand = command;
    if (this.scaleNote) this.scaleNote.textContent = note || '';
    this.onCommand?.(command, runNow, { shape, source });
  }

  /** 界面上的「换一组随机的参数」，用来快速碰运气找形状。 */
  randomize() {
    const shape = findShape(this.shapeId);
    const values = defaultValues(shape);
    for (const spec of shape.params) {
      const span = spec.max - spec.min;
      const raw = spec.min + Math.random() * span;
      // 落到滑杆的步长上，否则生成出来的指令小数位乱七八糟、也不好复现。
      values[spec.key] = Math.round(raw / spec.step) * spec.step;
    }
    // 组名不是「形状参数」，随机不到它头上，保留原值。
    values.group = this.values.group;
    this.values = values;
    this._renderPanel();
    this.emit(true);
  }
}
