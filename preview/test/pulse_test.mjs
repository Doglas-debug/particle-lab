// 脉动判据：两条分支都要脉动（自转形状 / 球壳）、幅度对得上、波相位按角度错开。
//
// 回归背景：脉动一度只在 hasOrbit 分支乘，自转形状完全没脉动。
// 判据量「形状半径的相对偏移」，不用包围盒 —— 逐颗相位不同，极值会被少数粒子撑着。
import { buildShape } from '../forces.js';
import { Sim } from '../sim.js';

const RADIUS = 9;
const GROUND = -1e9;

function make(kind, count) {
  const sim = new Sim();
  sim.load(buildShape(kind, count, RADIUS), kind, RADIUS);
  sim.field.groundY = GROUND;
  sim.field.collideOn = false;
  sim.field.gravity = 0;
  sim.field.drag = 1;
  sim.field.waveAmp = 0;
  sim.breathe.amp = 0;
  return { sim, r0: radii(sim) };
}

/** 形状半径：自转形状量到自转轴的投影半径，球壳量到原点。 */
function radii(sim) {
  const n = sim.count;
  const out = new Float64Array(n);
  for (let i = 0; i < n; i++) {
    const i3 = i * 3;
    out[i] = sim.shape.spinRadius[i] > 0
      ? Math.hypot(sim.pos[i3], sim.pos[i3 + 2])
      : Math.hypot(sim.pos[i3], sim.pos[i3 + 1], sim.pos[i3 + 2]);
  }
  return out;
}

/** 跑 seconds 秒，返回逐颗相对偏移的最大绝对值、以及同一时刻的最大跨度。 */
function sweep(sim, r0, seconds) {
  let bestAbs = 0;
  let bestSpread = 0;
  const ticks = Math.round(seconds * 20);
  for (let t = 0; t < ticks; t++) {
    sim.step();
    const r = radii(sim);
    let lo = Infinity;
    let hi = -Infinity;
    for (let i = 0; i < sim.count; i++) {
      if (r0[i] < 1e-6) continue;
      const d = r[i] / r0[i] - 1;
      const a = Math.abs(d);
      if (a > bestAbs) bestAbs = a;
      if (d < lo) lo = d;
      if (d > hi) hi = d;
    }
    if (hi - lo > bestSpread) bestSpread = hi - lo;
  }
  return { bestAbs, bestSpread };
}

let pass = 0;
let fail = 0;
function row(label, ok, detail) {
  if (ok) pass++;
  else fail++;
  console.log(`${label.padEnd(34)} ${detail}  ${ok ? 'PASS' : 'FAIL'}`);
}

function ampCase(label, kind, amp) {
  const { sim, r0 } = make(kind, 400);
  sim.pulse.amp = amp;
  sim.pulse.speed = 0.05;
  const { bestAbs } = sweep(sim, r0, 14);
  const ok = amp === 0
    ? bestAbs < 0.0005
    : bestAbs >= amp * 0.9 && bestAbs <= amp * 1.1;
  row(label, ok, `max偏移=${bestAbs.toFixed(4)} 期望${amp === 0 ? '[0,0.0005]' : `[${(amp * 0.9).toFixed(2)},${(amp * 1.1).toFixed(2)}]`}`);
}

// 自转形状（回归重点）、球壳、平面图元
ampCase('圆环 · 脉动 20%（自转分支）', 'ring', 0.2);
ampCase('立方体 · 脉动 20%（自转分支）', 'cube', 0.2);
ampCase('球壳 · 脉动 20%（orbit 分支）', 'shell', 0.2);
ampCase('五边形 · 脉动 20%（平面图元）', 'pentagon', 0.2);
ampCase('圆环 · 脉动 0', 'ring', 0);

// 相位：不勾波时全形状同相（跨度≈0），勾上时相位按角度错开（跨度≈2×幅度）
function waveCase(kind, wave, expectMin, expectMax) {
  const { sim, r0 } = make(kind, 400);
  sim.pulse.amp = 0.2;
  sim.pulse.speed = 0.05;
  sim.pulse.wave = wave;
  const { bestSpread } = sweep(sim, r0, 14);
  const ok = bestSpread >= expectMin && bestSpread <= expectMax;
  row(`${kind} · 脉动成波=${wave}`, ok, `跨度=${bestSpread.toFixed(4)} 期望[${expectMin},${expectMax}]`);
}
waveCase('ring', false, 0, 0.02);
waveCase('ring', true, 0.25, 0.45);
waveCase('shell', false, 0, 0.02);
waveCase('shell', true, 0.25, 0.45);

// 呼吸与脉动同时开时互不吞掉（球壳上两者相乘叠加）
{
  const { sim, r0 } = make('shell', 400);
  sim.pulse.amp = 0.15;
  sim.pulse.speed = 0.05;
  sim.breathe.amp = 0.15;
  sim.breathe.speed = 0.05;
  const { bestAbs } = sweep(sim, r0, 20);
  const ok = bestAbs >= 0.15;
  row('球壳 · 呼吸+脉动同时', ok, `max偏移=${bestAbs.toFixed(4)} 期望>=0.15`);
}

console.log(`\n通过 ${pass} / 失败 ${fail}`);
process.exit(fail === 0 ? 0 : 1);
