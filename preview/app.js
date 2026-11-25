// 预览器主程序：把仿真、渲染、相机、UI 四块接起来。
//
// 这个文件只做"接线"和"节奏控制"，所有物理与形状都在 forces.js / sim.js，
// 所有像素都在 renderer.js。分开放是因为仿真要能脱离画面单独跑（判据脚本就是这么用的）。

import { PointRenderer, GizmoRenderer } from './renderer.js';
import { Sim } from './sim.js';
import { OrbitCamera } from './camera.js';
import { SHAPES, buildShape, TICK_RATE, defaultField, isShape4d } from './forces.js';
import {
  captureState, applyState, normalize, toEngineCommands, toMcfunctions, parseEngineCommands,
  save, load, clear, STORAGE_KEY,
} from './preset_io.js';

// ---------------------------------------------------------------- 剖面表
//
// 与游戏端 EngineSprite 的 0..10 一档一档对应。前五个和最后四个各有专用分支，
// 只有 5 / 8 / 9 / 10 这一族由 coreFrac + power 两个参数描述。
// 参数写在这里而不是 shader 里，是为了改一档只用改一行数字。
const PROFILES = [
  { id: 0, name: '实心圆盘', core: 0.80, power: 1 },
  { id: 1, name: '实心中心+平滑外沿', core: 0.45, power: 2 },
  { id: 2, name: '高斯衰减', core: 0.42, power: 2 },
  { id: 3, name: '亮核+宽晕', core: 0.20, power: 2 },
  { id: 4, name: '宽平滑衰减', core: 0.00, power: 2 },
  { id: 5, name: '自然光点（核心 26%）', core: 0.26, power: 3 },
  { id: 6, name: '旧版光点（有台阶，对照）', core: 0.26, power: 3 },
  { id: 7, name: '原版 end_rod（实心方块）', core: 1.00, power: 1 },
  { id: 8, name: '大核心（45%）', core: 0.45, power: 3 },
  { id: 9, name: '小核心（20%）', core: 0.20, power: 5 },
  { id: 10, name: '中核心（32%，默认）', core: 0.32, power: 4 },
];

// ---------------------------------------------------------------- 预设
//
// 每个预设只写它要改的字段，其余保持当前值 —— 这样从"涡流"切到"涡流+阻力"
// 不会把用户刚调好的重力一起重置掉。
const PRESETS = [
  { id: 'none', label: '静止', apply: { gravity: 0, windX: 0, windY: 0, windZ: 0, attractorOn: false, vortexOn: false, drag: 1.0 } },
  { id: 'gravity', label: '重力', apply: { gravity: 0.05, windX: 0, windY: 0, windZ: 0, attractorOn: false, vortexOn: false, drag: 0.98 } },
  { id: 'wind', label: '风', apply: { gravity: 0, windX: 0.04, windY: 0, windZ: 0.02, attractorOn: false, vortexOn: false, drag: 0.99 } },
  { id: 'wave', label: '正弦波', apply: { gravity: 0, windX: 0, windY: 0, windZ: 0, waveAmp: 1.2, waveSpeed: 0.25, attractorOn: false, vortexOn: false } },
  { id: 'attractor', label: '引力点', apply: { gravity: 0, windX: 0, windY: 0, windZ: 0, attractorOn: true, attractorStrength: 0.6, attractorCapture: 1.0, vortexOn: false, drag: 0.96 } },
  { id: 'vortex', label: '涡流', apply: { gravity: 0, windX: 0, windY: 0, windZ: 0, attractorOn: false, vortexOn: true, vortexStrength: 0.5, vortexRadius: 6, drag: 1.0 } },
  { id: 'vortex-drag', label: '涡流+阻力（下沉）', apply: { gravity: 0.02, windX: 0, windY: 0, windZ: 0, attractorOn: false, vortexOn: true, vortexStrength: 0.5, vortexRadius: 6, drag: 0.94 } },
  {
    id: 'bounce', label: '重力 + 碰撞',
    // scatter 是「切向速度 = scatter × 入射速度」的倍数。自由落体 6 秒后入射能到
    // 2.4 格/tick，0.8 就是 38 格/秒的横向速度，一阵就散没了 —— 0.35 才看得出「砸开」。
    apply: { gravity: 0.02, drag: 0.998, collideOn: true, bounce: 0.45, scatter: 0.35, groundY: -10 },
  },
  { id: 'all', label: '全部叠加', apply: { gravity: 0.02, windX: 0.01, windY: 0, windZ: 0.01, waveAmp: 0.6, waveSpeed: 0.18, attractorOn: true, attractorStrength: 0.25, vortexOn: true, vortexStrength: 0.45, vortexRadius: 8, drag: 0.96 } },
];

// ---------------------------------------------------------------- 表达式
//
// 表达式预设：这些是**真正的引擎表达式文本**，直接喂给 src/engine/ 的解析器。
// 语法与游戏端 `particlex engine expr <step> <文本>` 完全一致，可以在页面里跑通了
// 再原样贴进游戏。
//
// 注意三条（文档里反复踩过的）：
//   · 逻辑与是单个 `&`、逻辑或是单个 `|`，`&&` / `||` 会让解析器报错；
//   · 表达式写的是**绝对速度**，但因为 struct 先用当前速度做了种子，
//     不碰 vx 就等于没改 —— 所以下面只有真要改速度的才写 vx/vy/vz；
//   · `t` 是自己按步长累加的时间，不是 tick 数。
// 多赋值必须用分号：`&` / `|` 是逻辑运算符，`vx=0.1&vy=0.2` 整条只算一个赋值，
// 右侧那次赋值的结果被丢掉（实测只有 vx 生效）。游戏端 expr 同理。
const EXPRS = [
  { id: '', label: '不接表达式', text: '' },
  { id: 'drift', label: '持续向东飘（vx）', text: 'vx=0.35' },
  { id: 'rise', label: '上升 + 左右摆（t）', text: 'vy=0.02;vz=sin(t)*0.1' },
  { id: 'swirl', label: '绕 Y 轴涡旋（dis/s1/s2）',
    text: 's1=s1+0.06;vx=sin(s1+PI/2)*0.3;vz=cos(s1+PI/2)*0.3' },
  { id: 'breathe', label: '径向呼吸（dis）',
    text: 'dis=dis*(1+sin(t*0.5)*0.02);vx=cos(s2)*cos(s1)*0.2;vy=sin(s2)*0.2;vz=cos(s2)*sin(s1)*0.2' },
  { id: 'tint', label: '变色 + 变大（cr/cg/cb/size）',
    text: 'cr=0.5+0.5*sin(t*0.7);cg=0.4;cb=0.8;size=1.8' },
  // 「按年龄消失」写成 destory=age>60（注意游戏端字段拼写就是 destory，
  // 与 docs 里"改名 destroy"的说法不符 —— 以 ParticleStruct 的字段名为准）。
  { id: 'fade', label: '按年龄消失（destory）',
    text: 'destory=age>60' },
];

const LIVES = [
  { id: 'none', label: '一直存在', value: null },
  { id: 'short', label: '3 秒（淡入淡出）', value: { ticks: 60, fadeIn: 12, fadeOut: 24, endScale: 0.35 } },
  { id: 'mid', label: '6 秒（淡入淡出）', value: { ticks: 120, fadeIn: 20, fadeOut: 50, endScale: 0.35 } },
  { id: 'long', label: '12 秒（长驻）', value: { ticks: 240, fadeIn: 30, fadeOut: 90, endScale: 0.35 } },
];

// ---------------------------------------------------------------- 主流程

const canvas = document.getElementById('gl');
const renderer = new PointRenderer(canvas);
// 地面网格与坐标轴：参考物，不是效果本身。30 格、每格 1.5 格。
const gizmo = new GizmoRenderer(canvas, 30, 1.5);
const sim = new Sim();
const cam = new OrbitCamera();

if (!renderer.ok) {
  document.body.insertAdjacentHTML('beforeend',
    '<div style="position:fixed;inset:0;display:grid;place-items:center;color:#f66;font-size:15px;">'
    + 'WebGL 初始化失败 —— 这个浏览器不支持 WebGL，或者被显卡驱动挡住了。</div>');
}

let shapeKind = 'shell';
let count = 2600;
let radius = 9;
let profile = PROFILES[10];
let paused = false;

// 外观参数（渲染器每帧读一次）
const view = {
  pixelRatio: Math.min(2, window.devicePixelRatio || 1),
  maxPixel: 0,
  atten: 55,
  sizeMul: 2.6,
  profile: profile.id,
  coreFrac: profile.core,
  power: profile.power,
  gain: 1,
};

function rebuild() {
  const shape = buildShape(shapeKind, count, radius);
  sim.load(shape, shapeKind, radius);
  cam.distance = Math.max(16, radius * 3.2);
}

rebuild();

// ---------------------------------------------------------------- 控件绑定

const $ = (id) => document.getElementById(id);

// ---------------------------------------------------------------- 折叠与跳转
//
// 9 组参数全平铺是 3000px 的长滚：想找「呼吸」得滚过力场、作用域、碰撞整三组。
// 这里做两件事：①每组包进 <details> 可折叠 ②标题下给一排跳转胶囊。
//
// 清单从 DOM 读，不再抄一份「组名表」—— 上面已经有一份 40 项的「字段→控件」
// 清单了（applyPreset 里的 map），再抄一份组名就是又一处会漂移的真相。
{
  const jump = $('jump');
  const sections = [...document.querySelectorAll('#panel > section.group')];
  for (const sec of sections) {
    const title = sec.querySelector('summary h2, h2');
    if (!title || !jump) continue;
    const full = title.textContent.trim();
    const btn = document.createElement('button');
    btn.type = 'button';
    // 两字缩写：中文组名取前两字就够认（力场作用域 → 力场 会撞上级，
    // 所以对已知的长名单独给缩写）
    const short = {
      '力场作用域': '作用域',
      '表达式与生命周期': '表达式',
      '导出与存档': '导出',
    }[full] || full.slice(0, 2);
    btn.textContent = short;
    btn.title = `跳到「${full}」`;
    btn.addEventListener('click', () => {
      const details = sec.querySelector('details');
      if (details) details.open = true;
      sec.scrollIntoView({ behavior: 'smooth', block: 'start' });
      for (const b of jump.querySelectorAll('button')) b.classList.toggle('on', b === btn);
    });
    jump.appendChild(btn);
  }
}

/**
 * 把一个 `<output>` 换成可输入的框，提交后写回滑块。
 *
 * 为什么要它：面板上 40 个控件里 36 个是 `type="range"`，唯一的 number 是表达式步长。
 * 于是「把重力精确设成 0.07」只能靠拖 —— 拖不准、拖过了还得反向拖回去。
 * 滑块本身保留（它擅长扫范围），但数值必须能直接打字。
 */
function openEditor(el, out, applyValue) {
  if (out.dataset.editing === '1') return;
  out.dataset.editing = '1';

  const input = document.createElement('input');
  input.type = 'number';
  input.className = 'row-edit';
  input.step = el.step || 'any';
  if (el.min !== '') input.min = el.min;
  if (el.max !== '') input.max = el.max;
  input.value = String(Number(el.value));
  out.replaceWith(input);
  input.focus();
  input.select();

  // done 守卫：Enter 之后 input 会被移出 DOM，那会再触发一次 blur，
  // 没有这个标记就会提交两遍（第二遍读到的是已经拆掉的元素）。
  let done = false;
  const finish = (commit) => {
    if (done) return;
    done = true;
    if (commit) {
      let v = Number(input.value);
      if (!Number.isFinite(v) || input.value.trim() === '') v = Number(el.value);
      // 先夹到量程再交给滑块：range 会自己吸附到 step，越界值会被浏览器
      // 静默截到端点而不报错，这里夹一次至少让行为可预期。
      if (el.min !== '') v = Math.max(Number(el.min), v);
      if (el.max !== '') v = Math.min(Number(el.max), v);
      el.value = String(v);
      applyValue();
    }
    input.replaceWith(out);
    out.dataset.editing = '';
  };
  input.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') { e.preventDefault(); finish(true); }
    else if (e.key === 'Escape') { e.preventDefault(); finish(false); }
  });
  input.addEventListener('blur', () => finish(true));
}

/**
 * 给一个滑块补上「调参三件基本操作」：双击标签回默认、点数值直接打字、数值跟手。
 *
 * 双击复位照抄 web/shape_ui.js 的做法（那里的注释写着「这不是完整的撤销栈，
 * 但解决了『调过头只能手拖回去』这个最常见的场景，代价几乎为零」）——
 * 预览器这边连这个都没有，两种调参通道都堵着。
 *
 * 默认值取 `el.defaultValue`（HTML 属性），不是绑定时的 `el.value`：
 * 后者在启动恢复存档之后会被改掉，那时双击就"复位到上次的存档值"了。
 */
function makeAdjustable(el, out, applyValue) {
  const def = el.defaultValue;

  const label = el.parentElement && el.parentElement.querySelector('span');
  if (label) {
    label.title = '双击复位';
    label.style.cursor = 'pointer';
    label.addEventListener('dblclick', (e) => {
      e.preventDefault();
      el.value = def;
      applyValue();
    });
  }

  out.title = '点一下可以直接输入';
  out.style.cursor = 'text';
  out.addEventListener('click', (e) => {
    // 外层是 <label>，不拦的话点 output 会转发成点滑块，焦点立刻被抢走。
    e.preventDefault();
    e.stopPropagation();
    openEditor(el, out, applyValue);
  });
}

/** 把一个 range 绑到 sim.field 的某个字段，并同步右侧的数字。 */
function bindRange(id, target, key, format) {
  const el = $(id);
  const out = $(`${id}-v`);
  const show = () => {
    const v = Number(el.value);
    out.textContent = format ? format(v) : el.value;
    if (target) target[key] = v;
  };
  el.addEventListener('input', show);
  makeAdjustable(el, out, show);
  show();
  return el;
}

/** 绑定一个只需要重新载入外观参数的滑块（不进仿真）。 */
function bindView(id, key, format) {
  const el = $(id);
  const out = $(`${id}-v`);
  const show = () => {
    const v = Number(el.value);
    view[key] = v;
    out.textContent = format ? format(v) : el.value;
  };
  el.addEventListener('input', show);
  makeAdjustable(el, out, show);
  show();
  return el;
}

const f = sim.field;
bindRange('gravity', f, 'gravity', (v) => v.toFixed(3));
bindRange('windX', f, 'windX', (v) => v.toFixed(3));
bindRange('windY', f, 'windY', (v) => v.toFixed(3));
bindRange('windZ', f, 'windZ', (v) => v.toFixed(3));
bindRange('waveAmp', f, 'waveAmp', (v) => v.toFixed(2));
bindRange('waveSpeed', f, 'waveSpeed', (v) => v.toFixed(2));
bindRange('attractorStrength', f, 'attractorStrength', (v) => v.toFixed(2));
bindRange('attractorCapture', f, 'attractorCapture', (v) => (v === 0 ? '0（弹弓）' : v.toFixed(2)));
bindRange('vortexStrength', f, 'vortexStrength', (v) => v.toFixed(2));
bindRange('vortexRadius', f, 'vortexRadius', (v) => v.toFixed(1));
bindRange('drag', f, 'drag', (v) => v.toFixed(3));
bindRange('zoneRadius', f, 'zoneRadius', (v) => v.toFixed(1));
bindRange('zoneX', f, 'zoneX', (v) => v.toFixed(1));
bindRange('zoneY', f, 'zoneY', (v) => v.toFixed(1));
bindRange('zoneZ', f, 'zoneZ', (v) => v.toFixed(1));
bindRange('zoneSoft', f, 'zoneSoft', (v) => v.toFixed(2));

// 复选框 → 力场开关，并且把依赖它的滑块置灰
function bindCheck(id, onChange) {
  const el = $(id);
  const sync = () => {
    document.querySelectorAll(`[data-dep="${id}"]`).forEach((row) => {
      row.classList.toggle('off', !el.checked);
    });
    onChange(el.checked);
  };
  el.addEventListener('change', sync);
  sync();
  return el;
}
bindCheck('attractorOn', (v) => { f.attractorOn = v; });
bindCheck('vortexOn', (v) => { f.vortexOn = v; });
bindCheck('zoneOn', (v) => { f.zoneOn = v; });
bindCheck('spinEnabled', (v) => { sim.spinEnabled = v; });
// 4D 转动：只控制转角推进，不碰三维自转（两者可以同时开，一个在 4D 里转、一个在 3D 里转）
$('rot4dOn').addEventListener('change', (e) => {
  sim.rot4dOn = e.target.checked;
});
// 度/秒 → 弧度/tick（20 tick = 1 秒），与 Java 的 engine spin 单位一致。
// bindRange 只做「滑块 → target[key]」，所以 target 给 sim、key 先指向一个临时字段，
// 再由监听器换算 —— 直接用 key: 'spinSpeed' 会把度当成弧度写进去。
const spinEl = $('spinSpeed');
const spinOut = $('spinSpeed-v');
const syncSpin = () => {
  const degPerSec = Number(spinEl.value);
  spinOut.textContent = degPerSec.toFixed(0);
  sim.spinSpeed = (degPerSec * Math.PI / 180) / 20;
};
spinEl.addEventListener('input', syncSpin);
syncSpin();

// 整团环绕：相机不动、形状整体绕世界 Y 轴转。
// 这事跟「形状自转」是两回事，之前藏在诊断卡的按钮里，和自转轴滑块同名不同义，
// 是「粒子一开始就在转」的最大误解源。现在提成显式开关 + 速度滑块，且默认关。
const worldSpinEl = $('worldSpin');
const worldSpinRateEl = $('worldSpinRate');
const syncWorldSpin = () => {
  sim.worldSpinRate = Number(worldSpinRateEl.value);
  $('worldSpinRate-v').textContent = Number(worldSpinRateEl.value).toFixed(2);
};
worldSpinEl.addEventListener('change', () => {
  sim.worldSpinOn = worldSpinEl.checked;
  document.querySelectorAll('[data-dep="worldSpin"]').forEach((row) => {
    row.classList.toggle('off', !worldSpinEl.checked);
  });
  // 诊断卡那个按钮是同一个开关的另一个入口，文案要跟着走
  syncCamButton();
});
worldSpinRateEl.addEventListener('input', syncWorldSpin);
syncWorldSpin();
worldSpinEl.checked = sim.worldSpinOn;


// 粒子数 / 半径：拖动时只更新数字，**松手才重建**。
//
// 原先两行都是 input 里直接 rebuild()。实测 buildShape+load 2600 颗 0.77ms、
// 40000 颗 5.08ms —— 不卡，但语义是错的：滑块每动一格就把整团粒子重新铺一遍，
// 全部位置、速度、自转角度归零。用户想表达的是「变密一点」，看到的是「重生」，
// 而且一路拖到底不可能停在想要的密度上（松手那一下才决定终值）。
//
// 松手用 change 事件（拖动结束才发）。keydown 的方向键只发 input 不发 change，
// 所以再补一个 300ms 的防抖兜底 —— 否则键盘调参完全不生效。
function bindRebuild(id, onValue, format) {
  const el = $(id);
  const out = $(`${id}-v`);
  let timer = 0;

  const commit = () => {
    clearTimeout(timer);
    timer = 0;
    onValue(Number(el.value));
    rebuild();
  };
  const show = () => {
    out.textContent = format(Number(el.value));
    // 拖动中：先挂一个兜底，等到真的松手时 change 会先把它清掉。
    // 兜底里也要写 state —— 键盘方向键只发 input 不发 change，
    // 只 rebuild 不写 state 会让画面与滑块长期不一致。
    clearTimeout(timer);
    timer = setTimeout(commit, 300);
  };

  el.addEventListener('input', show);
  el.addEventListener('change', commit);
  makeAdjustable(el, out, show);
  out.textContent = format(Number(el.value));
  return el;
}

// 注意 onValue 只在真正提交时写 —— 拖动中途圆值不进 state，
// 否则「松手前已 rebuild 一次」的窗口里 count 和画面对不上。
bindRebuild('count', (v) => { count = v; }, (v) => String(v));
bindRebuild('radius', (v) => { radius = v; }, (v) => v.toFixed(1));

// 自转轴：三个滑块合成一个方向。全 0 时回落到 Y 轴（否则归一化除零）。
const bindAxis = () => {
  const x = Number($('axisX').value);
  const y = Number($('axisY').value);
  const z = Number($('axisZ').value);
  sim.spinAxis = (x === 0 && y === 0 && z === 0) ? { x: 0, y: 1, z: 0 } : { x, y, z };
};
for (const id of ['axisX', 'axisY', 'axisZ']) {
  $(id).addEventListener('input', (e) => {
    $(id + '-v').textContent = Number(e.target.value).toFixed(2);
    bindAxis();
    markAxisPreset();
  });
}
bindAxis();

// 转轴预设：三个 -1..1 的分量滑块，要「绕 Z 转」得把 y 拖到 0、z 拖到 1，
// 中间全是没意义的过渡态。给四个常用方向一个按钮，滑块留给精确调。
// 高亮规则：当前方向归一化后与预设的夹角 < 1°，就算选中。
const AXIS_PRESETS = [
  { key: '0,1,0', v: [0, 1, 0] },
  { key: '1,0,0', v: [1, 0, 0] },
  { key: '0,0,1', v: [0, 0, 1] },
  { key: '1,1,0', v: [1, 1, 0] },
];
function markAxisPreset() {
  const a = sim.spinAxis;
  const la = Math.hypot(a.x, a.y, a.z) || 1;
  let best = null;
  let bestDot = -2;
  for (const p of AXIS_PRESETS) {
    const lp = Math.hypot(p.v[0], p.v[1], p.v[2]);
    const dot = (a.x * p.v[0] + a.y * p.v[1] + a.z * p.v[2]) / (la * lp);
    if (dot > bestDot) { bestDot = dot; best = p.key; }
  }
  document.querySelectorAll('.axis-presets button').forEach((b) => {
    b.classList.toggle('on', bestDot > 0.9998 && b.dataset.axis === best);
  });
}
document.querySelectorAll('.axis-presets button').forEach((b) => {
  b.addEventListener('click', () => {
    const [x, y, z] = b.dataset.axis.split(',').map(Number);
    $('axisX').value = String(x);
    $('axisY').value = String(y);
    $('axisZ').value = String(z);
    for (const id of ['axisX', 'axisY', 'axisZ']) {
      $(id + '-v').textContent = Number($(id).value).toFixed(2);
    }
    bindAxis();
    markAxisPreset();
  });
});

// 哪些形状有自转、哪些只有呼吸 —— 从数据判，不抄清单。
// 球壳与波面的 spinRadius 全是 0，游戏端 `if (spinning) ... else if (hasOrbit)`
// 走的是呼吸分支，勾了自转也不动。面板得说出来，否则就是「调了没反应」。
function shapeSpins(kind) {
  const sh = buildShape(kind, 64, radius);
  for (let i = 0; i < 64; i++) if (sh.spinRadius[i] !== 0) return true;
  return false;
}
function refreshSpinAvailability() {
  const canSpin = shapeSpins(shapeKind);
  const head = $('spinEnabled');
  const note = $('spin-note');
  const breatheRow = $('breathe-row');
  head.disabled = !canSpin;
  if (head.parentElement) head.parentElement.classList.toggle('off', !canSpin);
  if (note) {
    note.classList.toggle('warn', !canSpin);
    note.textContent = canSpin
      ? '三个分量合成一个方向（会自动归一化，长度不影响转速）。'
      : '这个形状没有自转：它走的是「呼吸」那条分支（球壳与波面都是），勾上也不动 —— 与游戏端一致。'
        + ' 想让它看起来在转，用上面的「整团环绕」。';
  }
  // 有自转的形状用不了呼吸（else if 分支），反过来也一样，所以两边互相指一下
  if (breatheRow) {
    breatheRow.title = canSpin
      ? '这个形状走自转分支，呼吸对它不起作用（游戏端是 else if）'
      : '这个形状走呼吸分支，这两个值才是它真正在用的';
    breatheRow.style.opacity = canSpin ? '0.5' : '';
  }
  // 四维转动只对 4D 形体有意义：三维形状没有第四维，给它看这个开关只会让人试出来"没反应"
  const rot4dBlock = $('rot4d-block');
  if (rot4dBlock) rot4dBlock.hidden = !isShape4d(shapeKind);
}


$('hue').addEventListener('input', (e) => {
  sim.hue = Number(e.target.value);
  $('hue-v').textContent = Number(e.target.value).toFixed(0);
});
$('sat').addEventListener('input', (e) => {
  const pct = Number(e.target.value);
  sim.sat = pct / 100;
  $('sat-v').textContent = pct.toFixed(0) + '%';
});
$('breatheAmp').addEventListener('input', (e) => {
  sim.breathe.amp = Number(e.target.value);
  $('breatheAmp-v').textContent = Number(e.target.value).toFixed(2);
});
$('breatheSpeed').addEventListener('input', (e) => {
  sim.breathe.speed = Number(e.target.value);
  $('breatheSpeed-v').textContent = Number(e.target.value).toFixed(2);
});

$('pulseAmp').addEventListener('input', (e) => {
  sim.pulse.amp = Number(e.target.value);
  $('pulseAmp-v').textContent = Number(e.target.value).toFixed(2);
});
$('pulseSpeed').addEventListener('input', (e) => {
  sim.pulse.speed = Number(e.target.value);
  $('pulseSpeed-v').textContent = Number(e.target.value).toFixed(2);
});
bindCheck('pulseWave', (v) => { sim.pulse.wave = v; });

bindView('sizeMul', 'sizeMul', (v) => v.toFixed(2));
bindView('atten', 'atten', (v) => (v === 0 ? '关' : String(v)));
bindView('gain', 'gain', (v) => v.toFixed(2));
bindView('maxPixel', 'maxPixel', (v) => (v === 0 ? '关' : String(v)));

// 剖面下拉
const profileSel = $('profile');
for (const p of PROFILES) {
  const opt = document.createElement('option');
  opt.value = String(p.id);
  opt.textContent = p.name;
  if (p.id === profile.id) opt.selected = true;
  profileSel.appendChild(opt);
}
profileSel.addEventListener('change', () => {
  profile = PROFILES.find((p) => p.id === Number(profileSel.value)) || PROFILES[10];
  view.profile = profile.id;
  view.coreFrac = profile.core;
  view.power = profile.power;
});

// 表达式：预设下拉只负责把文本填进 textarea，真正生效要点「应用」。
// 这样能一边改一边看，不会每敲一个字就重编译一次。
const exprPreset = $('expr-preset');
const exprText = $('expr');
const exprStep = $('expr-step');
const exprNote = $('expr-note');
const exprNoteHtml = exprNote.innerHTML;

for (const e of EXPRS) {
  const opt = document.createElement('option');
  opt.value = e.id;
  opt.textContent = e.label;
  exprPreset.appendChild(opt);
}
exprPreset.addEventListener('change', () => {
  const e = EXPRS.find((x) => x.id === exprPreset.value);
  exprText.value = e ? e.text : '';
});

function applyExpression() {
  const step = Number(exprStep.value) || 1;
  const ok = sim.setExpression(exprText.value.trim(), step);
  exprNote.classList.toggle('err', !ok);
  exprNote.innerHTML = ok
    ? (sim.exprBlock ? '正在跑 <code>' + escapeHtml(exprText.value.trim()) + '</code>（t 步长 ' + step + '）' : exprNoteHtml)
    : '解析失败：' + escapeHtml(sim.exprError);
  sim.clearOffsets();
}
$('expr-apply').addEventListener('click', applyExpression);
$('expr-clear').addEventListener('click', () => {
  exprText.value = '';
  exprPreset.value = '';
  applyExpression();
});
// Ctrl/Cmd+Enter 直接应用，写表达式时手不用离开键盘。
exprText.addEventListener('keydown', (e) => {
  if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) applyExpression();
});

function escapeHtml(t) {
  return t.replace(/[&<>]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;' }[c]));
}

// 生命周期下拉
const lifeSel = $('life');
for (const l of LIVES) {
  const opt = document.createElement('option');
  opt.value = l.id;
  opt.textContent = l.label;
  lifeSel.appendChild(opt);
}
lifeSel.addEventListener('change', () => {
  const l = LIVES.find((x) => x.id === lifeSel.value);
  sim.life = l ? l.value : null;
  sim.reset();
});

const lifeCurveSel = $('lifeCurve');
lifeCurveSel.addEventListener('change', () => {
  sim.lifeCurve = lifeCurveSel.value;
});

// 形状按钮
const shapeGrid = $('shapes');
for (const s of SHAPES) {
  const b = document.createElement('button');
  b.textContent = s.label;
  b.title = s.hint;
  if (s.id === shapeKind) b.classList.add('active');
  b.addEventListener('click', () => {
    shapeKind = s.id;
    shapeGrid.querySelectorAll('button').forEach((x) => x.classList.remove('active'));
    b.classList.add('active');
    rebuild();
    refreshSpinAvailability();
  });
  shapeGrid.appendChild(b);
}

// 预设按钮
const presetBox = $('presets');
for (const p of PRESETS) {
  const b = document.createElement('button');
  b.textContent = p.label;
  b.addEventListener('click', () => {
    presetBox.querySelectorAll('button').forEach((x) => x.classList.remove('active'));
    b.classList.add('active');
    applyPreset(p.apply);
  });
  presetBox.appendChild(b);
}

/**
 * 应用预设：复位 → 写字段 → 回填控件 → 清偏移。
 *
 * 必须先复位再套预设值。否则「涡流」会继承上一次「正弦波」留下的 waveAmp=1.2，
 * 演示出来的不是涡流而是涡流 + 波动 —— 第一版就是这样，实测点「涡流」后
 * field.waveAmp 仍是 1.2。预设的语义是"这一套力"，不是"在现有基础上改这几项"。
 *
 * 复位走 Object.assign(sim.field, defaultField()) 而不是换对象：
 * 上面第 160 行 const f = sim.field 抓的是引用，换对象会让所有绑定读到旧值。
 */
function applyPreset(values) {
  Object.assign(sim.field, defaultField(), values);
  const map = {
    gravity: ['gravity', f.gravity, (v) => v.toFixed(3)],
    windX: ['windX', f.windX, (v) => v.toFixed(3)],
    windY: ['windY', f.windY, (v) => v.toFixed(3)],
    windZ: ['windZ', f.windZ, (v) => v.toFixed(3)],
    waveAmp: ['waveAmp', f.waveAmp, (v) => v.toFixed(2)],
    waveSpeed: ['waveSpeed', f.waveSpeed, (v) => v.toFixed(2)],
    attractorStrength: ['attractorStrength', f.attractorStrength, (v) => v.toFixed(2)],
    attractorCapture: ['attractorCapture', f.attractorCapture, (v) => (v === 0 ? '0（弹弓）' : v.toFixed(2))],
    vortexStrength: ['vortexStrength', f.vortexStrength, (v) => v.toFixed(2)],
    vortexRadius: ['vortexRadius', f.vortexRadius, (v) => v.toFixed(1)],
    drag: ['drag', f.drag, (v) => v.toFixed(3)],
    groundY: ['groundY', f.groundY, (v) => v.toFixed(1)],
    bounce: ['bounce', f.bounce, (v) => v.toFixed(2)],
    scatter: ['scatter', f.scatter, (v) => v.toFixed(2)],
    contactFriction: ['contactFriction', f.contactFriction, (v) => v.toFixed(2)],
  };
  // 全量回填、不是「只回填 values 里提到的项」：上面已经复位过了，
  // 未提到的项现在也是默认值，滑块必须跟着回到默认值。
  // 第一版有 `if (!(key in values)) continue;` —— 点「涡流」后 field.waveAmp 已经是 0，
  // 滑块却还停在「全部叠加」留下的 1.2，画面与面板不一致。
  for (const [id, val, fmt] of Object.values(map)) {
    $(id).value = String(val);
    $(`${id}-v`).textContent = fmt(Number(val));
  }
  $('attractorOn').checked = f.attractorOn;
  $('vortexOn').checked = f.vortexOn;
  $('collide').checked = f.collideOn;
  document.querySelectorAll('[data-dep="attractorOn"]').forEach((row) => {
    row.classList.toggle('off', !f.attractorOn);
  });
  document.querySelectorAll('[data-dep="vortexOn"]').forEach((row) => {
    row.classList.toggle('off', !f.vortexOn);
  });
  document.querySelectorAll('[data-dep="collide"]').forEach((row) => {
    row.classList.toggle('off', !f.collideOn);
  });
  sim.clearOffsets();
}

// ---------------------------------------------------------------- 导出 / 导入 / 自动保存
//
// 这一段的写法有个刻意的选择：回填控件时不去复制一份「字段 → 控件」的清单，
// 而是把值塞进控件再派发一次 input/change，让已经绑好的监听器自己去写 sim。
// 上面那 40 个控件的绑定本来就存在，再抄一份清单就有了两份真相 ——
// 加一个参数要改两处，漏一处就是「面板显示的和仿真跑的不一样」。
// applyPreset 里那份手写 map 是历史包袱（它还得顺带复位），这里不再增加同一类债。

const ioNote = $('io-note');
const ioNoteHtml = ioNote.innerHTML;
const ioText = $('io-text');
const ioImportWrap = $('io-import-wrap');

/** 在提示行上显示一句话。kind = 'ok' | 'warn' | ''（恢复默认文案）。 */
function ioMessage(text, kind) {
  ioNote.classList.toggle('ok', kind === 'ok');
  ioNote.classList.toggle('warn', kind === 'warn');
  if (text === null) ioNote.innerHTML = ioNoteHtml;
  else ioNote.textContent = text;
}

/** 设置控件值并派发事件，让既有监听器把改动写回 sim / view。 */
function pokeInput(id, value) {
  const el = $(id);
  if (!el) return;
  el.value = String(value);
  el.dispatchEvent(new Event('input', { bubbles: true }));
}

function pokeCheck(id, checked) {
  const el = $(id);
  if (!el) return;
  el.checked = Boolean(checked);
  el.dispatchEvent(new Event('change', { bubbles: true }));
}

function pokeSelect(id, value) {
  const el = $(id);
  if (!el) return;
  el.value = String(value);
  el.dispatchEvent(new Event('change', { bubbles: true }));
}

// 导入可能带来任意生命周期（比如从游戏命令里读到的 180 tick），
// 而下拉里只有四档固定值。这时插一条「自定义」而不是把 sim.life 悄悄清掉。
let customLifeOption = null;
function syncLifeSelect() {
  let match = LIVES.find((l) => {
    if (!sim.life) return l.value === null;
    if (!l.value) return false;
    return l.value.ticks === sim.life.ticks
      && l.value.fadeIn === sim.life.fadeIn
      && l.value.fadeOut === sim.life.fadeOut
      && Math.abs(l.value.endScale - sim.life.endScale) < 1e-9;
  });

  if (!match && sim.life) {
    if (!customLifeOption) {
      customLifeOption = document.createElement('option');
      customLifeOption.value = '__custom';
      lifeSel.appendChild(customLifeOption);
    }
    customLifeOption.textContent = `自定义（${sim.life.ticks} tick）`;
    match = { id: '__custom' };
  } else if (customLifeOption) {
    customLifeOption.remove();
    customLifeOption = null;
  }

  lifeSel.value = match ? match.id : 'none';
}

/** 把当前状态铺回界面。导入、恢复默认、以及首次载入存档都走它。 */
function refreshUI(state) {
  shapeKind = state.shape;
  // count 与 radius 吸附到滑块的步长。理由不是"顺手"：range 控件会把 value
  // 吸附到最近的合法值（step=200 时写 900 会变成 1000），于是拖一下就跳、
  // 而且面板位置与实际粒子数对不上。导入的游戏命令里 count 是任意整数（如 900），
  // 这里认它的近似值 —— 900 与 1000 颗在画面上分不出来，一致性更值钱。
  count = Math.min(40000, Math.max(200, Math.round(state.count / 200) * 200));
  radius = Math.round(state.radius * 2) / 2;

  // 形状按钮的 active 类
  const shapeBtns = shapeGrid.querySelectorAll('button');
  shapeBtns.forEach((b, i) => b.classList.toggle('active', SHAPES[i].id === shapeKind));

  // count / radius 的监听器会自己 rebuild()，所以这里直接写值 + 手动重建一次，
  // 不走 input 事件：两个都 poke 会重建两次，第二次拿到的还是旧 radius。
  $('count').value = String(count);
  $('count-v').textContent = String(count);
  $('radius').value = String(radius);
  $('radius-v').textContent = radius.toFixed(1);
  rebuild();

  pokeInput('gravity', state.field.gravity);
  pokeInput('windX', state.field.windX);
  pokeInput('windY', state.field.windY);
  pokeInput('windZ', state.field.windZ);
  pokeInput('waveAmp', state.field.waveAmp);
  pokeInput('waveSpeed', state.field.waveSpeed);
  pokeInput('attractorStrength', state.field.attractorStrength);
  pokeInput('attractorCapture', state.field.attractorCapture);
  pokeInput('vortexStrength', state.field.vortexStrength);
  pokeInput('vortexRadius', state.field.vortexRadius);
  pokeInput('drag', state.field.drag);
  pokeInput('zoneRadius', state.field.zoneRadius);
  pokeInput('zoneX', state.field.zoneX);
  pokeInput('zoneY', state.field.zoneY);
  pokeInput('zoneZ', state.field.zoneZ);
  pokeInput('zoneSoft', state.field.zoneSoft);
  pokeInput('groundY', state.field.groundY);
  pokeInput('bounce', state.field.bounce);
  pokeInput('scatter', state.field.scatter);
  pokeInput('contactFriction', state.field.contactFriction);

  pokeCheck('attractorOn', state.field.attractorOn);
  pokeCheck('vortexOn', state.field.vortexOn);
  pokeCheck('zoneOn', state.field.zoneOn);
  pokeCheck('collide', state.field.collideOn);

  pokeCheck('worldSpin', state.motion.worldSpinOn);
  pokeInput('worldSpinRate', state.motion.worldSpinRate);
  pokeCheck('spinEnabled', state.motion.spinEnabled);
  pokeInput('spinSpeed', state.motion.spinSpeedDeg);
  pokeInput('axisX', state.motion.spinAxis.x);
  pokeInput('axisY', state.motion.spinAxis.y);
  pokeInput('axisZ', state.motion.spinAxis.z);
  pokeInput('breatheAmp', state.motion.breatheAmp);
  pokeInput('breatheSpeed', state.motion.breatheSpeed);
  pokeInput('pulseAmp', state.motion.pulseAmp);
  pokeInput('pulseSpeed', state.motion.pulseSpeed);
  pokeCheck('pulseWave', state.motion.pulseWave);
  pokeInput('hue', state.motion.hue);
  pokeInput('sat', state.motion.sat * 100);

  // 剖面下拉：它连带写 view.coreFrac / view.power，所以走 change 事件。
  pokeSelect('profile', state.view.profile);
  pokeInput('sizeMul', state.view.sizeMul);
  pokeInput('atten', state.view.atten);
  pokeInput('gain', state.view.gain);
  pokeInput('maxPixel', state.view.maxPixel);

  exprText.value = state.expr.text;
  exprStep.value = String(state.expr.step);
  applyExpression();

  syncLifeSelect();
  pokeSelect('lifeCurve', state.lifeCurve);

  sim.clearOffsets();
}

/** 当前状态的一份快照（含文本框里的内容，哪怕还没点应用）。 */
function snapshot() {
  return captureState({
    sim, view, shapeKind, count, radius, exprText: exprText.value,
  });
}

// 自动保存：40 个滑块是连续拖的，一秒钟能触发上百次 input，
// 所以这里的防抖不是优化、是必须的（web/ 那套「每次改动即落盘」在那边成立，
// 因为那边一次改动就是一次完整的场景重建）。
let saveTimer = 0;
let saveWarned = false;
function scheduleSave() {
  clearTimeout(saveTimer);
  saveTimer = setTimeout(() => {
    const r = save(window.localStorage, snapshot());
    if (!r.ok && !saveWarned) {
      saveWarned = true;
      ioMessage(`自动保存失败（${r.error}）：关掉页面后参数会丢`, 'warn');
    }
  }, 400);
}
document.addEventListener('input', scheduleSave);
document.addEventListener('change', scheduleSave);

/** 复制到剪贴板。优先用 Clipboard API，失败时退回临时 textarea。 */
async function copyText(text) {
  try {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      await navigator.clipboard.writeText(text);
      return true;
    }
  } catch {
    // 非安全上下文 / 用户拒绝授权时会抛，下面还有一条退路
  }
  try {
    const ta = document.createElement('textarea');
    ta.value = text;
    ta.style.position = 'fixed';
    ta.style.opacity = '0';
    document.body.appendChild(ta);
    ta.select();
    const ok = document.execCommand('copy');
    ta.remove();
    return ok;
  } catch {
    return false;
  }
}

function describeWarnings(warnings) {
  if (!warnings.length) return '';
  return '\n' + warnings.map((w) => `· ${w}`).join('\n');
}

$('io-export-json').addEventListener('click', async () => {
  const text = JSON.stringify(snapshot(), null, 2);
  const ok = await copyText(text);
  ioMessage(ok
    ? `已复制 ${text.length} 字符的 JSON（含形状、力场、运动、表达式、外观）`
    : '复制失败：浏览器不允许写剪贴板，请从控制台 preview.snapshot() 取', ok ? 'ok' : 'warn');
});

$('io-export-cmd').addEventListener('click', async () => {
  const { lines, warnings } = toEngineCommands(snapshot());
  // 带前导斜杠：粘进聊天栏要它。DebugServer 与 particlexs 都会自己去掉，多写不坏。
  const text = lines.map((l) => '/' + l).join('\n');
  const ok = await copyText(text);

  // 聊天栏有 256 字符的硬上限（ChatScreen 的 EditBox.setMaxLength），超了会被
  // 静默截断成半截命令 —— 这不是我们能修的，只能说清哪几条超了、让人走命令方块。
  const tooLong = lines.filter((l) => l.length + 1 > 256);
  const longNote = tooLong.length
    ? `\n注意：有 ${tooLong.length} 条超过聊天栏 256 字符上限，直接粘会被截断。`
      + '这些请用「发送到游戏」（32700 上限）或「下载 mcfunction」。'
    : '';

  ioMessage((ok
    ? `已复制 ${lines.length} 条命令（带前导斜杠），粘进游戏聊天栏即可`
    : '复制失败：浏览器不允许写剪贴板') + longNote + describeWarnings(warnings),
  ok ? (warnings.length || tooLong.length ? 'warn' : 'ok') : 'warn');
});

// ---------------------------------------------------------------------------
// 发送到游戏
//
// 和旧引擎 web/ 走同一条路：同源打 /api/cmd，由 tools/serve.mjs 反代到游戏的
// 25580（DebugServer 的 POST /cmd）。预览器自己不发跨域请求，所以只要页面是从
// serve.mjs 起的（http://127.0.0.1:8712/preview/index.html），这条链路就通。
//
// 与 web/ 的一个区别：这里不带 /particlex group remove。预览器一次只模拟一个
// 形状、也没有 group 概念，导出的命令里不会出现 group，推多少次都不会累加到
// 16384 —— 那个上限只在同名组反复推送时才咬人。
// ---------------------------------------------------------------------------

/** 调 serve.mjs 的反代。返回解析后的 JSON；失败抛带中文消息的 Error。 */
async function gameApi(path, init) {
  let res;
  try {
    res = await fetch('/api/' + path, init);
  } catch (e) {
    // fetch 自己抛（不是 4xx/5xx）通常意味着页面不是从 serve.mjs 起的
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

$('io-push').addEventListener('click', async () => {
  const { lines, warnings } = toEngineCommands(snapshot());
  if (!lines.length) {
    ioMessage('没有可发送的命令', 'warn');
    return;
  }

  // 按顺序一条一条发：一条失败就停，并说清停在哪一条。
  // 一次全塞进 /api/cmd 也行（它按 \R 拆行），但那样失败时不知道该怪谁。
  ioMessage(`正在发送 0 / ${lines.length}…`, null);
  for (let i = 0; i < lines.length; i++) {
    const cmd = '/' + lines[i];
    try {
      await gameApi('cmd', {
        method: 'POST',
        // serve.mjs 对 /api/cmd 强制要求 application/json：
        // 跨域 simple request 不需要预检就能发出，但同源页面自己发则畅通。
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ command: cmd }),
      });
    } catch (e) {
      ioMessage(`发送失败（第 ${i + 1}/${lines.length} 条：${lines[i]}）：${e.message}`
        + describeWarnings(warnings), 'warn');
      return;
    }
    if (i % 4 === 3) ioMessage(`正在发送 ${i + 1} / ${lines.length}…`, null);
  }
  ioMessage(`已发送 ${lines.length} 条到游戏` + describeWarnings(warnings),
    warnings.length ? 'warn' : 'ok');
});

function download(name, text, mime) {
  const blob = new Blob([text], { type: mime || 'text/plain;charset=utf-8' });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = name;
  a.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

$('io-download-mcfunction').addEventListener('click', () => {
  const { name, body, warnings } = toMcfunctions(snapshot());
  download(name, body, 'text/plain;charset=utf-8');
  ioMessage(`已下载 ${name}（${body.split('\n').length - 1} 行）。`
    + '放进 datapacks/<包名>/data/<命名空间>/functions/ 后 /reload 即可调用。'
    + describeWarnings(warnings), warnings.length ? 'warn' : 'ok');
});

$('io-import').addEventListener('click', () => {
  const showing = !ioImportWrap.hidden;
  ioImportWrap.hidden = showing;
  if (!showing) {
    ioText.focus();
    ioMessage('粘一段 /particlex engine … 命令，或一份导出的 JSON', null);
  }
});

$('io-cancel').addEventListener('click', () => {
  ioImportWrap.hidden = true;
  ioMessage(null);
});

$('io-apply').addEventListener('click', () => {
  const raw = ioText.value.trim();
  if (!raw) {
    ioMessage('没有内容可以导入', 'warn');
    return;
  }

  // 两种输入都收：JSON（认识 version 字段）和命令文本。
  let next = null;
  let warnings = [];
  if (raw.startsWith('{')) {
    try {
      next = normalize(JSON.parse(raw), warnings);
    } catch (e) {
      ioMessage(`JSON 解析失败：${e.message}`, 'warn');
      return;
    }
  } else {
    const parsed = parseEngineCommands(raw);
    warnings = parsed.warnings;
    // 命令文本只描述一部分参数，未提到的沿用当前值 —— 否则粘一条 `gravity 0.1`
    // 会顺手把形状、外观、表达式全部清掉。
    const base = snapshot();
    next = normalize({ ...base, ...parsed.state, field: { ...base.field, ...parsed.state.field } }, warnings);
    if (parsed.state.motion) {
      next.motion = { ...normalize(base).motion, ...parsed.state.motion };
    }
    if (parsed.state.view) {
      next.view = { ...normalize(base).view, ...parsed.state.view };
    }
    if (parsed.state.expr && parsed.state.expr.text !== undefined) {
      next.expr = { ...normalize(base).expr, ...parsed.state.expr };
      // 表达式没写 step 时沿用当前步长
      if (parsed.state.expr.step === undefined) next.expr.step = base.expr.step;
    }
    if (parsed.state.life) next.life = parsed.state.life;
    if (parsed.state.lifeCurve) next.lifeCurve = parsed.state.lifeCurve;
    if (parsed.state.shape) next.shape = parsed.state.shape;
    if (parsed.state.count !== undefined) next.count = parsed.state.count;
    if (parsed.state.radius !== undefined) next.radius = parsed.state.radius;
  }

  applyState({ sim, view }, next);
  refreshUI(normalize(next));
  ioImportWrap.hidden = true;
  ioText.value = '';
  ioMessage('已导入并应用' + describeWarnings(warnings), warnings.length ? 'warn' : 'ok');
  scheduleSave();
});

$('io-reset-all').addEventListener('click', () => {
  const fresh = normalize({});
  applyState({ sim, view }, fresh);
  refreshUI(fresh);
  ioImportWrap.hidden = true;
  ioMessage('已恢复默认参数（存档会在片刻后覆盖成默认值）', 'ok');
  scheduleSave();
});

// 诊断按钮

// 回 0：年龄 / 表达式时间 / 速度 / 位移 / 自转全部归零，等于「重新播放一遍」。
// 与「重置偏移」的差别是它连 age 和 exprT 一起清 —— 生命周期与表达式都从头算。
$('btn-rewind').addEventListener('click', () => {
  sim.reset();
  updateDiag();
});

$('btn-reset').addEventListener('click', () => sim.clearOffsets());

// 对准：按当前包围盒重设 target 与 distance。
//
// 之前相机距离只在 rebuild() 里设一次（radius*3.2），于是「表达式把粒子吹到
// 200 格外」「groundY 调到 -20」「zone 球心偏移」之后画面可能整个空掉，
// 而没有任何提示。有这个按钮就随时能找回来。
//
// 取距离的公式与 rebuild() 一致（r*3.2），但用包围盒的**对角线半径**而不是
// shape 的 radius：后者是生成时的标称值，力场跑一会儿之后就没意义了。
// 让包围球刚好塞满视口所对应的距离。
//
// 不能用 rebuild() 里那个 `radius * 3.2`：那个系数是给「生成时取景」定的，
// 目标是让形状占屏幕三分之一左右、留出看力场效果的余地。而「对准」的语义是
// 「把这个东西完整放进画面」，3.2 会让它只占三分之一（20 格的团算出来 45 格远，
// 而按 70° FOV 只要约 26 格就满屏）。
//
// 取包围球半径 0.5*|(w,h,d)| 而不是最大半边长：相机能转到任意角度，
// 取最大半边长只在正对一个面时成立，斜着看会切角。
function fitDistance(b) {
  const R = 0.5 * Math.hypot(b.w, b.h, b.d);
  // 竖直半 FOV 决定了能装多高（水平那边更宽，不是约束）
  const halfFov = (cam.fov * Math.PI) / 360;
  // 1.06 是余量：正好贴边时粒子自身还有直径，压线会有一圈被切掉
  return R / Math.tan(halfFov) * 1.06;
}

$('btn-fit').addEventListener('click', () => {
  const b = sim.bounds();
  if (!b) return;
  cam.target = [b.center[0], b.center[1], b.center[2]];
  cam.distance = Math.max(2, Math.min(400, fitDistance(b)));
});
// 「对准」只改距离与中心，不动角度 —— 因为用户可能正从侧面看某个力场。
// 但默认视角是斜的（yaw -0.6 / pitch 0.28），平躺的环带会被看成椭圆，
// 很容易被当成「形状自己倾斜了」。双击这个按钮回到正视，把两件事分开。
$('btn-fit').title = '按当前包围盒重新取景（表达式把粒子吹跑了就点这个）· 双击回正视';
$('btn-fit').addEventListener('dblclick', () => {
  cam.yaw = 0;
  cam.pitch = 0;
});
$('btn-pause').addEventListener('click', (e) => {
  paused = !paused;
  e.target.classList.toggle('on', paused);
  e.target.textContent = paused ? '继续' : '暂停';
});
// 诊断卡这个按钮和面板里的「整团环绕」是同一个开关，两个入口必须互相同步，
// 否则会出现「面板上勾着、按钮写着停止」这种自相矛盾的状态。
function syncCamButton() {
  const btn = $('btn-cam');
  if (!btn) return;
  // 转的是整团，不是相机：相机一转，地面与坐标轴跟着走，
  // 「静止的参考物在动」比「东西在转」更扎眼。见 sim.js 的 worldSpin 注释。
  btn.classList.toggle('on', sim.worldSpinOn);
  btn.textContent = sim.worldSpinOn ? '停止环绕' : '开始环绕';
  btn.title = '整团绕世界 Y 轴转（相机不动）。与「形状自转」是两回事';
  if ($('worldSpin').checked !== sim.worldSpinOn) {
    $('worldSpin').checked = sim.worldSpinOn;
    document.querySelectorAll('[data-dep="worldSpin"]').forEach((row) => {
      row.classList.toggle('off', !sim.worldSpinOn);
    });
  }
}
$('btn-cam').addEventListener('click', () => {
  sim.worldSpinOn = !sim.worldSpinOn;
  syncCamButton();
});

// ---------------------------------------------------------------- 鼠标

let dragging = false;
let lastX = 0;
let lastY = 0;
canvas.addEventListener('pointerdown', (e) => {
  dragging = true;
  lastX = e.clientX;
  lastY = e.clientY;
  canvas.setPointerCapture(e.pointerId);
});
canvas.addEventListener('pointermove', (e) => {
  if (!dragging) return;
  // 符号与旧预览器 web/renderer.js:81-82 一致：拖右看图往右走（yaw 减），拖下看图往下走（pitch 加）。
  cam.rotate(-(e.clientX - lastX) * 0.006, (e.clientY - lastY) * 0.006);
  lastX = e.clientX;
  lastY = e.clientY;
});
canvas.addEventListener('pointerup', (e) => {
  dragging = false;
  canvas.releasePointerCapture(e.pointerId);
});
canvas.addEventListener('wheel', (e) => {
  e.preventDefault();
  cam.zoom(e.deltaY > 0 ? 1.08 : 1 / 1.08);
}, { passive: false });
window.addEventListener('keydown', (e) => {
  // 在输入框里打字时不要抢键 —— 表达式与导入框都要能正常打字。
  const tag = (e.target && e.target.tagName) || '';
  if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return;
  if (e.code === 'Space') {
    e.preventDefault();
    $('btn-pause').click();
  } else if (e.code === 'Home') {
    e.preventDefault();
    $('btn-rewind').click();
  } else if (e.code === 'KeyF') {
    e.preventDefault();
    $('btn-fit').click();
  }
});

// 提示条 6 秒后淡出
setTimeout(() => { $('hint').style.opacity = '0'; }, 6000);

// ---------------------------------------------------------------- 碰撞

bindCheck('collide', (on) => { sim.field.collideOn = on; });
bindRange('groundY', sim.field, 'groundY', (v) => `${v.toFixed(1)}`);
bindRange('bounce', sim.field, 'bounce', (v) => v.toFixed(2));
bindRange('scatter', sim.field, 'scatter', (v) => v.toFixed(2));
bindRange('contactFriction', sim.field, 'contactFriction', (v) => v.toFixed(2));

// ---------------------------------------------------------------- 主循环

// 时间倍率。滑块 0..1 上「1× 恰好在正中间」，左边对数降到 0.05×、右边对数升到 4×。
//
// 为什么分段而不是一条 log：0.05~4 的几何中点是 0.447×，一条 log 会让中点在
// 0.45× 而不是 1× —— 默认状态就不在中间，往两边拖的手感还不对称。
// 为什么对数而不是线性：线性时慢速区（0.1~0.5×）挤在最左边几个像素里，
// 而那正是最常用的「慢放看清涡流」区间。
const SPEED_MIN = 0.05;
const SPEED_MAX = 4;
const SPEED_LOG_MIN = Math.log(SPEED_MIN);   // 负数
const SPEED_LOG_MAX = Math.log(SPEED_MAX);   // 正数

/** t=0 → 0.05×、t=0.5 → 1×、t=1 → 4×，两侧各自对数。 */
function speedFromSlider(t) {
  const u = Math.max(0, Math.min(1, t));
  return u <= 0.5
    ? Math.exp(SPEED_LOG_MIN * (1 - u * 2))
    : Math.exp(SPEED_LOG_MAX * (u * 2 - 1));
}

/** 显示用：小于 1 给一位小数，整倍给整数。 */
function formatSpeed(v) {
  return (v < 1 ? v.toFixed(2).replace(/0$/, '') : v.toFixed(2)) + '×';
}

let speedMul = 1;

$('speed').addEventListener('input', (e) => {
  speedMul = speedFromSlider(Number(e.target.value));
  const text = formatSpeed(speedMul);
  $('speed-v').textContent = text;
  $('tb-rate').textContent = text;
});
// 初始化一次，让 titlebar 与滑块一致（滑块默认 0.5 恰好是 1×）
$('speed').value = '0.5';
$('speed').dispatchEvent(new Event('input'));

let lastTime = performance.now();
let acc = 0;              // 累积的仿真时间（毫秒）
let frames = 0;
let fpsTime = 0;
let fps = 0;

function frame(now) {
  const dt = Math.min(200, now - lastTime);
  lastTime = now;

  // 固定步长推进：仿真永远按 1/20 秒走，与游戏 tick 一致。
  // 按真实帧间隔走的话，帧率一变涡流的手感就变了，测出来的数也没法和游戏比。
  if (!paused) {
    acc += dt * speedMul;
    const stepMs = 1000 / TICK_RATE;
    let guard = 0;
    // 上限跟着倍率走：4× 时一帧最多要补 8*4=32 tick，仍限成 32 是有意的 ——
    // 掉帧时宁可让仿真落后一点，也不要一帧里补出几百 tick 把画面卡死。
    const maxSub = Math.min(64, Math.max(8, Math.ceil(8 * speedMul)));
    while (acc >= stepMs && guard < maxSub) {
      sim.step();
      acc -= stepMs;
      guard++;
    }
    if (acc > stepMs) acc = 0;   // 卡了太久就丢掉，不追帧
  }

  // 暂停时形状也停：否则"暂停"只是停了仿真，画面还在慢慢转。
  if (sim.worldSpinOn && !paused) sim.worldSpin += sim.worldSpinRate * (dt / 1000);

  const w = window.innerWidth;
  const h = window.innerHeight;
  const ratio = Math.min(2, window.devicePixelRatio || 1);
  view.pixelRatio = ratio;
  renderer.resize(w, h, ratio);

  const m = cam.matrices(w / h, h);
  // 清屏与网格都走 gizmo，粒子那套 draw 不清屏（否则会把网格擦掉）。
  gizmo.clearAndDraw(m.mvp, sim.field.groundY);
  renderer.upload(sim.toRenderState(), { ...view, mvp: m.mvp, focal: m.focal });
  renderer.draw();

  // 帧率与诊断每 300ms 刷一次，别让 DOM 写入吃掉帧时间
  frames++;
  fpsTime += dt;
  if (fpsTime >= 300) {
    fps = Math.round((frames * 1000) / fpsTime);
    frames = 0;
    fpsTime = 0;
    updateDiag();
  }

  requestAnimationFrame(frame);
}

function updateDiag() {
  $('d-fps').textContent = `${fps}`;
  $('d-count').textContent = String(sim.count);
  // 时钟：tick 是游戏里的时间单位（20 tick = 1 秒），age 是预览器内部的秒。
  // 两个都给，因为表达式里的 age / t 用 tick、life 用 tick、而人读秒。
  // age 是浮点累加的，直接乘 20 会得到 78.99999999999989 这种尾巴 —— 显示取整。
  const ticks = Math.round(sim.ticks);
  $('d-tick').textContent = `${ticks} · ${(ticks / TICK_RATE).toFixed(1)}s`;
  const b = sim.bounds();
  if (b) {
    $('d-bbox').textContent = `${b.w.toFixed(1)} × ${b.h.toFixed(1)} × ${b.d.toFixed(1)}`;
    $('d-spread').textContent = b.spread.toFixed(2);
  }
}

requestAnimationFrame(frame);

// 启动时先按当前形状把「自转 / 呼吸」的可用性标出来，
// 再把诊断卡那个环绕按钮的文案对齐到真实状态。
refreshSpinAvailability();
markAxisPreset();
syncCamButton();

// ---------------------------------------------------------------- 启动时恢复
//
// 放在最后：上面所有控件都已经绑好、rebuild() 也已经跑过一次，
// 这时才用存档覆盖，就不会出现「监听器还没挂上，值已经被改掉」的空窗。
{
  const saved = load(window.localStorage);
  if (saved) {
    const warnings = applyState({ sim, view }, saved);
    refreshUI(normalize(saved));
    refreshSpinAvailability();
    markAxisPreset();
    syncCamButton();
    if (warnings.length) ioMessage('已恢复上次的参数' + describeWarnings(warnings), 'warn');
  }
}

// 把句柄挂到 window 上，方便在控制台里直接调参数做对照
window.preview = {
  sim, cam, renderer, gizmo, view, applyPreset, rebuild, PROFILES, PRESETS,
  snapshot, toEngineCommands, parseEngineCommands, applyState, normalize,
};
