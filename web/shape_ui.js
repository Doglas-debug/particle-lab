// 造型面板：左边一列形状，下面一组滑杆，实时生成 /particlex 指令。
//
// 交互上的一个刻意选择：滑杆拖动时只更新命令框里的文字，**松手才重新跑仿真**。
// 理由不是性能洁癖——`球面 3000 点` 一次要生成 3001 个粒子，拖动过程中每帧重跑
// 会让页面在松开鼠标前一直卡，而且用户根本看不清中间态。松手出结果更像是
// 「调参数」，而不是「每动一下画面就跳一次」。

import {
  SHAPES, PARTICLE_CHOICES, defaultValues, buildShapeCommand, findShape,
} from './shapes.js';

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

export class ShapeUI {
  /**
   * @param {{listEl: HTMLElement, panelEl: HTMLElement, onCommand: (text: string) => void}} opts
   *        `onCommand` 在「松手/点选」时被调用，参数是完整指令文本。
   */
  constructor({ listEl, panelEl, onCommand }) {
    this.listEl = listEl;
    this.panelEl = panelEl;
    this.onCommand = onCommand;

    this.shapeId = SHAPES[0].id;
    this.values = {};

    this._renderList();
    this.select(this.shapeId);
  }

  _renderList() {
    this.listEl.innerHTML = '';
    this.listEl.appendChild(el('div', 'group-label', '形状'));
    for (const s of SHAPES) {
      const node = el('div', 'item');
      node.appendChild(el('div', 'name', s.name));
      node.appendChild(el('div', 'meta', s.note));
      node.dataset.shape = s.id;
      node.addEventListener('click', () => this.select(s.id));
      this.listEl.appendChild(node);
    }
  }

  select(id) {
    this.shapeId = findShape(id).id;
    // 每次切形状都把参数重置成默认值：形状之间的滑杆含义不同（球面有「螺线圈数」，
    // 心形没有），留着上一次的值只会让人困惑。
    this.values = defaultValues(findShape(this.shapeId));
    for (const n of this.listEl.querySelectorAll('.item')) {
      n.classList.toggle('on', n.dataset.shape === this.shapeId);
    }
    this._renderPanel();
    this.emit(true);
  }

  _slider(key, spec) {
    const wrap = el('label', 'param');
    wrap.appendChild(el('span', 'param-label', spec.label));

    const range = document.createElement('input');
    range.type = 'range';
    range.min = String(spec.min);
    range.max = String(spec.max);
    range.step = String(spec.step);
    range.value = String(this.values[key]);

    const out = el('span', 'param-value', show(this.values[key], spec.step));

    range.addEventListener('input', () => {
      this.values[key] = parseFloat(range.value);
      out.textContent = show(this.values[key], spec.step);
      this.emit(false);
    });
    // `change` 在滑杆上就是「松开鼠标」，此时才真的重跑。
    // 这里要再读一次 range.value：真实拖动一定先有 input，但键盘方向键、
    // 点轨道、程序改值都可能只发 change，只靠 input 更新的 values 会停在旧值上。
    range.addEventListener('change', () => {
      this.values[key] = parseFloat(range.value);
      out.textContent = show(this.values[key], spec.step);
      this.emit(true);
    });

    wrap.appendChild(range);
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
    wrap.appendChild(el('span', 'param-label', spec.label));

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

    wrap.appendChild(sel);
    wrap.appendChild(el('span', 'param-value', ''));
    return wrap;
  }

  _renderPanel() {
    const shape = findShape(this.shapeId);
    this.panelEl.innerHTML = '';

    const head = el('div', 'panel-head');
    head.appendChild(el('span', 'panel-title', shape.name));
    head.appendChild(el('span', 'panel-note', shape.note));
    this.panelEl.appendChild(head);

    const grid = el('div', 'param-grid');

    // 形状自己的参数
    for (const spec of shape.params) {
      grid.appendChild(spec.options ? this._select(spec.key, spec) : this._slider(spec.key, spec));
    }

    // 通用参数
    const colorWrap = el('label', 'param');
    colorWrap.appendChild(el('span', 'param-label', '颜色'));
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
    colorWrap.appendChild(color);
    colorWrap.appendChild(el('span', 'param-value', ''));
    grid.appendChild(colorWrap);

    grid.appendChild(this._slider('alpha', { label: '不透明度', min: 0.05, max: 1, step: 0.05 }));
    grid.appendChild(this._slider('spin', { label: '每 tick 自转', min: 0, max: 0.5, step: 0.01 }));
    // 边缘静止：自转的角速度按半径衰减，到「形状半径」处归零。
    // 0 = 整团刚体自转（默认，与以前一致）；1 = 中心全速、边缘完全不动。
    grid.appendChild(this._slider('edgeLock', { label: '边缘静止', min: 0, max: 1, step: 0.05 }));

    // 自转轴：默认「跟随形状」，所以 tiltX=90 竖起来之后是绕自己的法线转
    // （传送门），而不是绕世界 y 轴把点甩出去。选 y/x/z 则钉死在世界轴上，
    // 平躺的盘子绕水平轴翻跟头就是这时候的用法。
    const axisWrap = el('label', 'param');
    axisWrap.appendChild(el('span', 'param-label', '自转轴'));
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
    axisWrap.appendChild(axisSel);
    axisWrap.appendChild(el('span', 'param-value', ''));
    grid.appendChild(axisWrap);

    // 混沌：把「定轴自转」换成「旋转轴自己也在变」，外加一层弹性胀缩。
    //
    // 这两组是通用能力，不是某个形状的专属：任何形状把换向幅度拉起来都会开始
    // 翻滚，胀缩幅度拉起来都会呼吸。默认全 0，所以不动它们时指令一个字都不变。
    // 放在「边缘静止」后面是因为三者都在改自转这一个动作，挨着好对照。
    grid.appendChild(this._slider('chaosWobble', { label: '换向幅度', min: 0, max: 1.5, step: 0.05 }));
    grid.appendChild(this._slider('chaosSpeed', { label: '换向快慢', min: 0.004, max: 0.08, step: 0.002 }));
    grid.appendChild(this._slider('breath', { label: '胀缩幅度', min: 0, max: 0.5, step: 0.02 }));
    grid.appendChild(this._slider('stiff', { label: '弹性刚度', min: 0.02, max: 0.4, step: 0.01 }));

    // 朝向：三个角度轴。默认全 0 = 躺在 xz 平面上（和以前完全一样），
    // 「tiltX 90」就是把它竖起来（xz → xy），「tiltY 90」转到 yz 面。
    //
    // 这里用「绕世界轴」，不是「绕形状自己的轴」：先绕 x 转，再绕 y，再绕 z，
    // 顺序固定。想做万向节那种逐次叠加的，分三个形状做更直观。
    //
    // 另有一对「立起来 / 朝向」（stand/facing）是同一件事的另一种说法，语义更直白：
    // stand 把盘面绕 x 轴立起来（0=躺平，90=竖直），facing 再绕世界 y 轴转到想
    // 面向的一边。两者二选一——只要 stand/facing 有一个非 0，上面三个倾斜角就被
    // 忽略（shapes.js 的 orientOf 是唯一判据）。
    grid.appendChild(this._slider('stand', { label: '立起来°', min: 0, max: 180, step: 5 }));
    grid.appendChild(this._slider('facing', { label: '朝向°', min: -180, max: 180, step: 5 }));
    grid.appendChild(this._slider('tiltX', { label: '倾斜 X°', min: -180, max: 180, step: 5 }));
    grid.appendChild(this._slider('tiltY', { label: '倾斜 Y°', min: -180, max: 180, step: 5 }));
    grid.appendChild(this._slider('tiltZ', { label: '倾斜 Z°', min: -180, max: 180, step: 5 }));

    // 运动：这三组都不改形状，只给已经生成好的点叠一层整体运动。
    // 单独成组是因为它们对任何形状都成立，用户不需要理解 vy/x 怎么来的。
    grid.appendChild(this._slider('bobAmp', { label: '上下摆幅', min: 0, max: 3, step: 0.05 }));
    grid.appendChild(this._slider('bobFreq', { label: '摆动快慢', min: 0.01, max: 0.3, step: 0.01 }));
    grid.appendChild(this._slider('rise', { label: '整体上浮', min: -0.2, max: 0.2, step: 0.005 }));
    grid.appendChild(this._slider('drift', { label: '整体平移 X', min: -0.2, max: 0.2, step: 0.005 }));
    grid.appendChild(this._slider('driftZ', { label: '整体平移 Z', min: -0.2, max: 0.2, step: 0.005 }));

    // age 用离散档位：这是一个「活多久」的语义，连续滑杆没有意义而且容易点错。
    const ageWrap = el('label', 'param');
    ageWrap.appendChild(el('span', 'param-label', '寿命'));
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
    ageWrap.appendChild(age);
    ageWrap.appendChild(el('span', 'param-value', ''));
    grid.appendChild(ageWrap);

    const pWrap = el('label', 'param');
    pWrap.appendChild(el('span', 'param-label', '粒子'));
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
    pWrap.appendChild(psel);
    pWrap.appendChild(el('span', 'param-value', ''));
    grid.appendChild(pWrap);

    this.panelEl.appendChild(grid);

    this.scaleNote = el('div', 'panel-scale');
    this.panelEl.appendChild(this.scaleNote);
  }

  /** 生成一次指令。run=true 时才真的交给外面去跑。 */
  emit(runNow) {
    const { command, note } = buildShapeCommand(this.shapeId, this.values);
    this.lastCommand = command;
    if (this.scaleNote) this.scaleNote.textContent = note || '';
    this.onCommand?.(command, runNow);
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
    this.values = values;
    this._renderPanel();
    this.emit(true);
  }
}
