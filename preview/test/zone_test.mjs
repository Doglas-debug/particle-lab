// 力场作用域判据：球内受力、球外不动，边界按软边渐变，涡流与捕获也受限制。
//
// 判据都从「哪些粒子应该动、哪些应该一动不动」出发，不去读实现里的常量：
// 关掉作用域时全体都动；开起来、球放在形状外面时全体都不动；球落在形状里时
// 只有球内那些粒子动。最后一条是反向检查 —— 让判据自己有可能失败。
import { buildShape, zoneWeight, defaultField } from '../forces.js';
import { Sim } from '../sim.js';

const RADIUS = 6;
const GROUND = -1e9;

let pass = 0;
let fail = 0;
function row(name, ok, detail) {
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}  ${detail}`);
  if (ok) pass++;
  else fail++;
}

/** 建一个只开重力的场：重力是最好量「动没动」的力（位移沿 y 直上直下）。 */
function make(kind, count, cfg) {
  const sim = new Sim();
  sim.load(buildShape(kind, count, RADIUS), kind, RADIUS);
  sim.field.groundY = GROUND;
  sim.field.collideOn = false;
  sim.field.gravity = 0.05;
  sim.field.drag = 0.98;
  sim.field.waveAmp = 0;
  sim.breathe.amp = 0;
  sim.pulse.amp = 0;
  Object.assign(sim.field, cfg);
  const r0 = new Float64Array(sim.count);
  const x0 = new Float64Array(sim.count);
  for (let i = 0; i < sim.count; i++) {
    const i3 = i * 3;
    r0[i] = Math.hypot(sim.base[i3], sim.base[i3 + 1], sim.base[i3 + 2]);
    x0[i] = sim.base[i3];
  }
  return { sim, r0, x0 };
}

/** 跑 seconds 秒，按分组返回平均 |off|。 */
function runBy(sim, groupOf, seconds) {
  const ticks = Math.round(seconds * 20);
  for (let t = 0; t < ticks; t++) sim.step();
  const n = sim.count;
  const sum = new Map();
  const cnt = new Map();
  for (let i = 0; i < n; i++) {
    const i3 = i * 3;
    const g = groupOf(i);
    if (g === null) continue;   // 落在分界带上、这次不判的粒子
    const d = Math.hypot(sim.off[i3], sim.off[i3 + 1], sim.off[i3 + 2]);
    sum.set(g, (sum.get(g) || 0) + d);
    cnt.set(g, (cnt.get(g) || 0) + 1);
  }
  const out = new Map();
  for (const g of sum.keys()) out.set(g, sum.get(g) / cnt.get(g));
  return out;
}

console.log('=== 作用域：开 / 关 ===');
{
  const { sim } = make('shell', 600, {});
  const m = runBy(sim, () => 'all', 20);
  row('关作用域 · 全体都受重力', m.get('all') > 1, `平均|off|=${m.get('all').toFixed(3)} 期望>1`);
}
{
  const { sim } = make('shell', 600, { zoneOn: true, zoneRadius: 3, zoneSoft: 0 });
  const m = runBy(sim, () => 'all', 20);
  row('作用域半径 3 包不住球壳 r=6 · 一颗都不动', m.get('all') === 0, `平均|off|=${m.get('all').toFixed(4)} 期望=0`);
}

console.log('=== 作用域：球内动、球外不动（实心球切开） ===');
{
  const { sim, r0 } = make('ball', 1200, { zoneOn: true, zoneRadius: 3, zoneSoft: 0 });
  // 实心球的点是按体积均匀撒的，任何半径区间里都有粒子 —— 不能判「边界带没人」。
  // 分界两侧各让开 0.05 格：落在 2.95..3.05 的粒子本来就该按权重算，判它们没意义。
  const m = runBy(sim, (i) => (r0[i] < 2.95 ? 'in' : r0[i] >= 3.05 ? 'out' : null), 20);
  row('球内（r<2.95）在动', m.get('in') > 1, `平均|off|=${m.get('in').toFixed(3)} 期望>1`);
  row('球外（r>=3.05）一动不动', (m.get('out') || 0) === 0, `平均|off|=${(m.get('out') || 0).toFixed(4)} 期望=0`);
}

console.log('=== 作用域：按空间位置分左右（球心挪到 x=6） ===');
{
  const { sim, x0 } = make('shell', 1200, { zoneOn: true, zoneX: 6, zoneRadius: 4, zoneSoft: 0 });
  const m = runBy(sim, (i) => (x0[i] > 3 ? 'right' : x0[i] < -3 ? 'left' : 'mid'), 20);
  row('右半（x>3，在球内）在动', m.get('right') > 1, `平均|off|=${m.get('right').toFixed(3)} 期望>1`);
  row('左半（x<-3，在球外）一动不动', (m.get('left') || 0) === 0, `平均|off|=${(m.get('left') || 0).toFixed(4)} 期望=0`);
}

console.log('=== 软边：连续 vs 硬边界 ===');
{
  const f = defaultField();
  f.zoneOn = true;
  f.zoneRadius = 3;
  f.zoneSoft = 0.4;
  let maxJump = 0;
  let prev = zoneWeight(0, 0, 0, f);
  for (let r = 0.01; r <= 3.2; r += 0.01) {
    const w = zoneWeight(r, 0, 0, f);
    maxJump = Math.max(maxJump, Math.abs(w - prev));
    prev = w;
  }
  row('软边 0.4 · 权重连续（步长 0.01 的最大跳变 < 0.02）', maxJump < 0.02, `最大跳变=${maxJump.toFixed(4)}`);

  const hard = defaultField();
  hard.zoneOn = true;
  hard.zoneRadius = 3;
  hard.zoneSoft = 0;
  const inside = zoneWeight(2.99, 0, 0, hard);
  const outside = zoneWeight(3.01, 0, 0, hard);
  row('软边 0 · 硬边界处确实跳变（反向检查判据有效）', inside - outside > 0.99,
    `r=2.99 → ${inside.toFixed(3)}，r=3.01 → ${outside.toFixed(3)}`);
}

console.log('=== 涡流也受作用域限制 ===');
{
  const vcfg = { gravity: 0, drag: 1, vortexOn: true, vortexStrength: 0.5, vortexRadius: 6 };
  const a = make('shell', 600, { ...vcfg, zoneOn: true, zoneRadius: 3, zoneSoft: 0 });
  const ticks = 200;
  for (let t = 0; t < ticks; t++) a.sim.step();
  let maxAngle = 0;
  for (let i = 0; i < a.sim.count; i++) maxAngle = Math.max(maxAngle, Math.abs(a.sim.vortexAngle[i]));
  row('球外（r=6 > 3）涡流角度冻结在 0', maxAngle === 0, `最大转角=${maxAngle.toFixed(4)} 期望=0`);

  const b = make('shell', 600, { ...vcfg, zoneOn: false });
  for (let t = 0; t < ticks; t++) b.sim.step();
  let maxAngle2 = 0;
  for (let i = 0; i < b.sim.count; i++) maxAngle2 = Math.max(maxAngle2, Math.abs(b.sim.vortexAngle[i]));
  row('关掉作用域后涡流照转（反向检查）', maxAngle2 > 1, `最大转角=${maxAngle2.toFixed(3)} rad`);
}

console.log(`\n通过 ${pass} / 失败 ${fail}`);
process.exit(fail === 0 ? 0 : 1);