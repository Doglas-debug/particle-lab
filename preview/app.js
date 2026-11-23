// 预览器主程序：把仿真、渲染、相机、UI 四块接起来。
//
// 这个文件只做"接线"和"节奏控制"，所有物理与形状都在 forces.js / sim.js，
// 所有像素都在 renderer.js。分开放是因为仿真要能脱离画面单独跑（判据脚本就是这么用的）。

import { PointRenderer, GizmoRenderer } from './renderer.js';
import { Sim } from './sim.js';
import { OrbitCamera } from './camera.js';
import { SHAPES, buildShape, TICK_RATE, defaultField } from './forces.js';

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
  gain: 1.5,
};

function rebuild() {
  const shape = buildShape(shapeKind, count, radius);
  sim.load(shape, shapeKind, radius);
  cam.distance = Math.max(16, radius * 3.2);
}

rebuild();

// ---------------------------------------------------------------- 控件绑定

const $ = (id) => document.getElementById(id);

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

// 粒子数 / 半径改动后要重建形状（位置是按 count 铺的，增量改会错位）
$('count').addEventListener('input', (e) => {
  count = Number(e.target.value);
  $('count-v').textContent = String(count);
  rebuild();
});
$('radius').addEventListener('input', (e) => {
  radius = Number(e.target.value);
  $('radius-v').textContent = radius.toFixed(1);
  rebuild();
});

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
  });
}
bindAxis();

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

// 诊断按钮
$('btn-reset').addEventListener('click', () => sim.clearOffsets());
$('btn-pause').addEventListener('click', (e) => {
  paused = !paused;
  e.target.classList.toggle('on', paused);
  e.target.textContent = paused ? '继续' : '暂停';
});
$('btn-cam').addEventListener('click', (e) => {
  // 转的是形状，不是相机：相机一转，地面与坐标轴跟着走，
  // 「静止的参考物在动」比「东西在转」更扎眼。见 sim.js 的 worldSpin 注释。
  sim.worldSpinOn = !sim.worldSpinOn;
  e.target.classList.toggle('on', !sim.worldSpinOn);
  e.target.textContent = sim.worldSpinOn ? '停止旋转' : '开始旋转';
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
  if (e.code === 'Space') {
    e.preventDefault();
    $('btn-pause').click();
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
    acc += dt;
    const stepMs = 1000 / TICK_RATE;
    let guard = 0;
    while (acc >= stepMs && guard < 8) {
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
  const b = sim.bounds();
  if (b) {
    $('d-bbox').textContent = `${b.w.toFixed(1)} × ${b.h.toFixed(1)} × ${b.d.toFixed(1)}`;
    $('d-spread').textContent = b.spread.toFixed(2);
  }
}

requestAnimationFrame(frame);

// 把句柄挂到 window 上，方便在控制台里直接调参数做对照
window.preview = { sim, cam, renderer, gizmo, view, applyPreset, rebuild, PROFILES, PRESETS };
