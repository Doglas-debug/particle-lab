// 生命周期缓动判据：四条曲线的端点/中点/单调性、淡入淡出与尺寸是否共用一条形状。
//
// 为什么从这个角度判：曲线本身是个纯函数，但真正会坏的是「谁用了它」——
// 淡入用了、淡出忘了，或者尺寸还留在线性插值上，肉眼看都是「曲线没生效」。
// 所以这里不读 easeCurve，而是走 sim.toRenderState()，量操作者最终看到的东西。
import { buildShape } from '../forces.js';
import { Sim } from '../sim.js';
import { TICK_RATE } from '../forces.js';

const RADIUS = 9;
const TICKS = 100;
const FADE = 20;
const END_SCALE = 0.35;

function make(curve) {
  const sim = new Sim();
  sim.load(buildShape('shell', 200, RADIUS), 'shell', RADIUS);
  sim.field.groundY = -1e9;
  sim.field.collideOn = false;
  sim.field.gravity = 0;
  sim.field.drag = 1;
  sim.field.waveAmp = 0;
  sim.breathe.amp = 0;
  sim.pulse.amp = 0;
  sim.spinEnabled = false;
  sim.life = { ticks: TICKS, fadeIn: FADE, fadeOut: FADE, endScale: END_SCALE };
  sim.lifeCurve = curve;
  return sim;
}

/** 把仿真时间摆到第 tick 个 tick，返回 (alpha, size 倍率)。 */
function at(sim, tick) {
  sim.age = tick / TICK_RATE;
  const st = sim.toRenderState();
  const base = sim.shape.size[0];
  return { a: st.alpha[0], s: st.size[0] / base };
}

let pass = 0;
let fail = 0;
function row(label, ok, detail) {
  if (ok) pass++;
  else fail++;
  console.log(`${label.padEnd(38)} ${detail}  ${ok ? 'PASS' : 'FAIL'}`);
}

function near(a, b, tol = 1e-4) {
  return Math.abs(a - b) <= tol;
}

// ---------------------------------------------------------------- 端点与形状
const expectFadeIn = { linear: 0.25, smooth: 0.15625, in: 0.0625, out: 0.4375 };
// 淡入进行到一半时四条曲线各自的 alpha：linear 与 smooth 都是 0.5，in 落后（0.25），out 领先（0.75）。
const expectHalf = { linear: 0.5, smooth: 0.5, in: 0.25, out: 0.75 };
for (const curve of ['linear', 'smooth', 'in', 'out']) {
  const sim = make(curve);
  const p0 = at(sim, 0);
  const quarter = at(sim, FADE * 0.25);
  const half = at(sim, FADE * 0.5);
  const mid = at(sim, TICKS * 0.5);
  row(`${curve} · 起点 alpha=0`, near(p0.a, 0), `实测 ${p0.a.toFixed(5)}`);
  row(`${curve} · 淡入 1/4`, near(quarter.a, expectFadeIn[curve]),
      `实测 ${quarter.a.toFixed(5)} 期望 ${expectFadeIn[curve]}`);
  row(`${curve} · 淡入中点`, near(half.a, expectHalf[curve]),
      `实测 ${half.a.toFixed(5)} 期望 ${expectHalf[curve]}`);
  row(`${curve} · 中段 alpha=1`, near(mid.a, 1), `实测 ${mid.a.toFixed(5)}`);
}

// 四条曲线在淡入中点：linear 与 smooth 都是 0.5，in 是 0.25，out 是 0.75
row('曲线形状可区分（中点）', (() => {
  const vals = ['in', 'out'].map((c) => at(make(c), FADE * 0.5).a);
  return near(vals[0], 0.25) && near(vals[1], 0.75);
})(), 'in=0.25 out=0.75');

// ---------------------------------------------------------------- 单调性
for (const curve of ['linear', 'smooth', 'in', 'out']) {
  const sim = make(curve);
  let prev = -1;
  let ok = true;
  for (let k = 0; k <= FADE; k++) {
    const a = at(sim, k).a;
    if (a < prev - 1e-6) ok = false;
    prev = a;
  }
  row(`${curve} · 淡入单调不减`, ok, `${FADE + 1} 个采样点`);
}

// ---------------------------------------------------------------- 尺寸插值
for (const curve of ['linear', 'smooth', 'in', 'out']) {
  const sim = make(curve);
  const s0 = at(sim, 0).s;
  const sh = at(sim, TICKS * 0.25).s;
  const send = at(sim, TICKS).s;
  const want = 1 + (END_SCALE - 1) * expectFadeIn[curve];
  row(`${curve} · 尺寸首端 1.0`, near(s0, 1), `实测 ${s0.toFixed(5)}`);
  row(`${curve} · 尺寸 1/4 处`, near(sh, want), `实测 ${sh.toFixed(5)} 期望 ${want.toFixed(5)}`);
  row(`${curve} · 尺寸末端 endScale`, near(send, END_SCALE), `实测 ${send.toFixed(5)}`);
}

// ---------------------------------------------------------------- 关掉与不越界
{
  const sim = new Sim();
  sim.load(buildShape('shell', 100, RADIUS), 'shell', RADIUS);
  sim.life = null;
  sim.age = 3;
  const st = sim.toRenderState();
  const allOne = st.alpha.every((v) => near(v, 1));
  row('关掉生命周期 · alpha 全 1', allOne, `n=${st.alpha.length}`);
  row('关掉生命周期 · 尺寸不缩放', near(st.size[0] / sim.shape.size[0], 1),
      `倍率 ${(st.size[0] / sim.shape.size[0]).toFixed(5)}`);
}
{
  const sim = make('smooth');
  const over = at(sim, TICKS * 3);
  row('超过寿命后不越界', over.a >= 0 && over.a <= 1 && over.s >= END_SCALE - 1e-6,
      `alpha=${over.a.toFixed(5)} size=${over.s.toFixed(5)}`);
}

// ---------------------------------------------------------------- 端点真值（四条曲线都 0→1）
{
  const sim = make('out');
  const a0 = at(sim, 0).a;
  const aFull = at(sim, FADE).a;
  row('端点不动（out）', near(a0, 0) && near(aFull, 1),
      `0 → ${a0.toFixed(5)} / 满 → ${aFull.toFixed(5)}`);
}

console.log(`\n通过 ${pass} / 失败 ${fail}`);
process.exit(fail === 0 ? 0 : 1);