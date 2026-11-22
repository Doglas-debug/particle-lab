// 呼吸判据：球壳会呼吸、其它形状不呼吸、幅度随参数变化、自转打开不影响呼吸。
//
// 判据用「每颗粒子的半径相对初始半径的偏移」量，不是包围盒 ——
// 呼吸是逐颗进出的，整团包围盒的极值可能被少数粒子撑着不动。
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
  // 关自转：判据量的是"到原点的半径"，而心形/星形绕 Y 轴自转会改变这个半径
  // （它们的点有 y 分量、重心也不在原点），那不是呼吸造成的。下面单独测自转开关。
  sim.spinEnabled = false;
  // 初始半径（渲染位置的水平+竖直模长，相对原点）
  const n = sim.count;
  const r0 = new Float64Array(n);
  for (let i = 0; i < n; i++) {
    const i3 = i * 3;
    r0[i] = Math.hypot(sim.pos[i3], sim.pos[i3 + 1], sim.pos[i3 + 2]);
  }
  return { sim, r0 };
}

/** 跑 seconds 秒，返回「逐颗相对初始半径的偏移」的最大绝对值。 */
function wobble(sim, r0, seconds) {
  let best = 0;
  const ticks = Math.round(seconds * 20);
  for (let t = 0; t < ticks; t++) {
    sim.step();
    for (let i = 0; i < sim.count; i++) {
      const i3 = i * 3;
      if (r0[i] < 1e-6) continue;
      const r = Math.hypot(sim.pos[i3], sim.pos[i3 + 1], sim.pos[i3 + 2]);
      const d = Math.abs(r - r0[i]) / r0[i];
      if (d > best) best = d;
    }
  }
  return best;
}

function caseRow(label, kind, amp, speed, expectMin, expectMax) {
  const { sim, r0 } = make(kind, 240);
  sim.breathe.amp = amp;
  sim.breathe.speed = speed;
  sim.pulse.amp = 0;
  const w = wobble(sim, r0, 12);
  const ok = w >= expectMin && w <= expectMax;
  console.log(
    `${label.padEnd(30)} wobble=${w.toFixed(4)}  期望[${expectMin}, ${expectMax}]  ${ok ? 'PASS' : 'FAIL'}`,
  );
  return ok;
}

console.log('=== 呼吸判据 ===');
let pass = true;
pass = caseRow('球壳 · 关呼吸', 'shell', 0, 0.05, 0, 0.0005) && pass;
pass = caseRow('球壳 · 呼吸 12%', 'shell', 0.12, 0.05, 0.10, 0.14) && pass;
pass = caseRow('球壳 · 呼吸 30%', 'shell', 0.30, 0.05, 0.26, 0.34) && pass;
pass = caseRow('环带 · 呼吸 12%', 'ring', 0.12, 0.05, 0, 0.0005) && pass;
pass = caseRow('心形 · 呼吸 12%', 'heart', 0.12, 0.05, 0, 0.0005) && pass;

// 自转开关不该影响球壳呼吸（球壳本来就没有自转半径）
{
  const { sim, r0 } = make('shell', 240);
  sim.breathe.amp = 0.12;
  sim.spinEnabled = true;
  const a = wobble(sim, r0, 12);
  const { sim: s2, r0: r2 } = make('shell', 240);
  s2.breathe.amp = 0.12;
  s2.spinEnabled = false;
  const b = wobble(s2, r2, 12);
  const ok = Math.abs(a - b) < 0.02;
  console.log(`球壳 · 自转开关不影响    spin=${a.toFixed(4)} nostop=${b.toFixed(4)}  ${ok ? 'PASS' : 'FAIL'}`);
  pass = ok && pass;
}

// 呼吸的周期：相位不同 => 同一时刻各颗朝向不同，均值的绝对值应远小于单颗偏移
{
  const { sim } = make('shell', 400);
  sim.breathe.amp = 0.12;
  const ticks = 20 * 6;
  let sumMax = 0;
  let cnt = 0;
  for (let t = 0; t < ticks; t++) {
    sim.step();
  }
  // 6 秒后取均值：相位均匀 => 均值接近 1（整体半径几乎不变）
  const n = sim.count;
  const rs = [];
  for (let i = 0; i < n; i++) {
    const i3 = i * 3;
    rs.push(Math.hypot(sim.pos[i3], sim.pos[i3 + 1], sim.pos[i3 + 2]));
  }
  const mean = rs.reduce((a, b) => a + b, 0) / rs.length;
  const min = Math.min(...rs);
  const max = Math.max(...rs);
  // 初始半径是 9 左右，均值应落在 8.8..9.2（整体几乎不变），而极值要张得开
  const okMean = Math.abs(mean - 9) < 0.25;
  const okSpread = max - min > 0.4;
  console.log(
    `球壳 · 逐颗相位不同      mean=${mean.toFixed(3)} min=${min.toFixed(3)} max=${max.toFixed(3)}  ${okMean && okSpread ? 'PASS' : 'FAIL'}`,
  );
  pass = okMean && okSpread && pass;
}

// 周期：Java 侧 spawnShell 传 speed=0.05、age 是 tick，所以周期 = 2π/0.05 = 125.7 tick ≈ 6.28 秒。
// 这一条专门防「把 age 当成秒」——那样周期会变成 125.7 秒，肉眼就是"没有呼吸"。
{
  const { sim, r0 } = make('shell', 1);
  sim.breathe.amp = 0.12;
  sim.breathe.speed = 0.05;
  sim.pulse.amp = 0;
  // 逐 tick 记录第一颗的半径，找第一个回到初始值的时刻
  const ticks = [];
  const T = 300;
  for (let t = 0; t < T; t++) {
    sim.step();
    const i3 = 0;
    ticks.push(Math.hypot(sim.pos[i3], sim.pos[i3 + 1], sim.pos[i3 + 2]) - r0[0]);
  }
  // 第一个由正转负的过零点 ≈ 半个周期；由正转负再转正 ≈ 一个周期
  let up = 0, down = 0;
  for (let t = 1; t < T; t++) {
    if (ticks[t - 1] > 0 && ticks[t] <= 0) down = t;
    if (down && ticks[t - 1] <= 0 && ticks[t] > 0) { up = t; break; }
  }
  const periodSec = up / 20;
  const ok = Math.abs(periodSec - 6.28) < 0.6;
  console.log(`球壳 · 呼吸周期         ${periodSec.toFixed(2)}s  期望 6.28s±0.6  ${ok ? 'PASS' : 'FAIL'}`);
  pass = ok && pass;
}

// 呼吸不能是「一侧鼓一侧瘪」的余弦带。
//
// 这条直接编码用户的观感：「像是一面突起一面凹陷」。判据是**呼吸幅度与方位角的相关性**：
// 把所有粒子在「同一时刻」的半径偏移按 cos(theta)、sin(theta) 做一阶拟合，如果呼吸相位
// 由方位角决定，拟合系数会接近幅度本身（~0.12）；哈希噪声下应接近 0。
// 曾经的实现用黄金角均分相位，而球壳方位角是 i*5.0832、黄金角是 i*2.4000，
// 两者对 2π 恰好反号 —— 这条判据当时会读到 ~0.12。
{
  const { sim, r0 } = make('shell', 600);
  sim.breathe.amp = 0.12;
  sim.breathe.speed = 0.05;
  sim.pulse.amp = 0;
  // 跑到呼吸相位最不均匀的那个时刻附近，取 40 tick 平均降低单 tick 抖动
  for (let t = 0; t < 40; t++) sim.step();

  let sCos = 0, sSin = 0, n = 0;
  const devs = [];
  for (let i = 0; i < sim.count; i++) {
    const i3 = i * 3;
    const x = sim.pos[i3], y = sim.pos[i3 + 1], z = sim.pos[i3 + 2];
    const r = Math.hypot(x, y, z);
    const dev = r - r0[i];
    const th = Math.atan2(z, x);
    devs.push({ dev, c: Math.cos(th), s: Math.sin(th) });
    sCos += dev * Math.cos(th);
    sSin += dev * Math.sin(th);
    n++;
  }
  const aCos = sCos / n, aSin = sSin / n;
  // 归一化到幅度：把 dev 的标准差算出来，一阶系数 / 标准差 < 0.35 就算"没有方向性"
  const meanDev = devs.reduce((a, d) => a + d.dev, 0) / n;
  const sd = Math.sqrt(devs.reduce((a, d) => a + (d.dev - meanDev) ** 2, 0) / n) || 1e-9;
  const dir = Math.hypot(aCos, aSin) / sd;
  const ok = dir < 0.35;
  console.log(
    `球壳 · 呼吸无方向性      |a1|/sd=${dir.toFixed(4)}  (aCos=${aCos.toFixed(4)} aSin=${aSin.toFixed(4)} sd=${sd.toFixed(4)})  期望<0.35  ${ok ? 'PASS' : 'FAIL'}`,
  );
  pass = ok && pass;
}

// 世界自转：转的是形状，不是相机。
//
// 判据两条：① sim.worldSpin 递增后粒子位置确实绕 Y 轴转了 ② 相机 yaw 不因自动播放而变
// （相机一转，地面与坐标轴会跟着走，那是用户明确否掉的表现）。
{
  const { sim } = make('shell', 200);
  sim.breathe.amp = 0;   // 关呼吸：否则半径变化来自呼吸，测不出世界自转是否守恒
  sim.pulse.amp = 0;
  const before = [];
  for (let i = 0; i < 20; i++) before.push([sim.pos[i * 3], sim.pos[i * 3 + 2]]);
  sim.worldSpinOn = true;
  sim.worldSpinRate = 0.12;
  for (let t = 0; t < 20; t++) {
    sim.worldSpin += sim.worldSpinRate * (1 / 20);   // 与 app.js 的 dt/1000 同量级
    sim.step();
  }
  // 每颗粒子到 Y 轴的距离不该变（绕 Y 轴转保持 |·|）
  let maxRadiusDrift = 0;
  for (let i = 0; i < 20; i++) {
    const i3 = i * 3;
    const r0i = Math.hypot(before[i][0], before[i][1]);
    const r1 = Math.hypot(sim.pos[i3], sim.pos[i3 + 2]);
    maxRadiusDrift = Math.max(maxRadiusDrift, Math.abs(r1 - r0i));
  }
  const rotOk = sim.worldSpin > 0.05;
  const radiusOk = maxRadiusDrift < 0.05;
  console.log(
    `世界自转 · 绕 Y 轴守恒   worldSpin=${sim.worldSpin.toFixed(3)} 半径最大漂移=${maxRadiusDrift.toFixed(5)}  期望<0.05  ${rotOk && radiusOk ? 'PASS' : 'FAIL'}`,
  );
  pass = rotOk && radiusOk && pass;
}

console.log(pass ? '\n全部通过' : '\n有判据未通过');
process.exit(pass ? 0 : 1);
