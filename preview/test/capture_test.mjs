// 捕获的终态与代价（任务⑤⑥）
//
// 判的是「操作者能看见的两件事」：
//   ① 捕获之后粒子分布成什么样 —— 全钉在球心（过曝一点）还是球内体积
//   ② 捕获之后还受不受力 —— 加重力应该一动不动，关掉引力点应该恢复运动
//
// 不读实现里的常量：半径用 field.attractorCapture 反推（那是命令参数，不是实现细节）。

import { buildShape, defaultField } from '../forces.js';
import { Sim } from '../sim.js';

const TAU = Math.PI * 2;
let pass = 0;
let fail = 0;

function check(name, ok, detail) {
  if (ok) pass++;
  else fail++;
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? '  ' + detail : ''}`);
}

function make(kind, count, radius) {
  const sim = new Sim();
  sim.load(buildShape(kind, count, radius), kind, radius);
  sim.spinEnabled = false;
  sim.field.gravity = 0;
  sim.field.drag = 1;
  sim.field.waveAmp = 0;
  sim.field.collideOn = false;
  sim.field.groundY = -1e9;
  return sim;
}

// 把引力点放在原点、强度给足，捕获半径 r
function attractor(sim, strength, capture) {
  const f = sim.field;
  f.attractorOn = true;
  f.attractorX = 0;
  f.attractorY = 0;
  f.attractorZ = 0;
  f.attractorStrength = strength;
  f.attractorCapture = capture;
}

function run(sim, ticks) {
  for (let t = 0; t < ticks; t++) sim.step();
}

// 每颗到引力点的距离
function distances(sim) {
  const n = sim.count;
  const out = new Float64Array(n);
  for (let i = 0; i < n; i++) {
    out[i] = Math.hypot(sim.pos[i * 3], sim.pos[i * 3 + 1], sim.pos[i * 3 + 2]);
  }
  return out;
}

function stats(arr) {
  let max = 0;
  let sum = 0;
  for (const v of arr) {
    if (v > max) max = v;
    sum += v;
  }
  const mean = sum / arr.length;
  let varSum = 0;
  for (const v of arr) varSum += (v - mean) * (v - mean);
  return { max, mean, sd: Math.sqrt(varSum / arr.length) };
}

console.log('=== 捕获终态：球内体积，不是球心一点 ===');
{
  const SIM_RADIUS = 9;
  const CAP = 1.0;
  const sim = make('shell', 600, SIM_RADIUS);
  attractor(sim, 1.0, CAP);
  run(sim, 400);

  const d = distances(sim);
  const s = stats(d);

  // ① 全都在捕获球里（留 2% 余量给积分与浮点）
  check('捕获后全部落在捕获球内', s.max <= CAP * 1.02, `最远 ${s.max.toFixed(4)} ≤ ${CAP}`);

  // ② 不是全钉在球心：径向标准差要够大。
  //    全钉一点时 sd ≈ 0（因为位置一模一样），球内体积均匀的期望 sd ≈ 0.447·CAP
  //    （半径分布 r=CAP·u^(1/3)，E[r²]=3/5·CAP²，var=E[r²]-E[r]²=3/5-9/16=0.0375，sd=0.194·CAP…
  //     但这里量的是三维距离的 sd，直接按实测标定：>= 0.10·CAP 就算"有厚度"）
  check('有厚度（不是叠成一点）', s.sd >= CAP * 0.10, `sd ${s.sd.toFixed(4)} ≥ ${(CAP * 0.1).toFixed(3)}`);

  // ③ 体积均匀：半径中位数 ≈ CAP·0.5^(1/3) = 0.7937·CAP
  const sorted = Array.from(d).sort((a, b) => a - b);
  const median = sorted[Math.floor(sorted.length / 2)];
  check('半径中位数 ≈ 0.794·CAP（体积均匀）',
    Math.abs(median - CAP * 0.7937) <= CAP * 0.08,
    `实测 ${(median / CAP).toFixed(4)}·CAP`);

  // ④ 外壳有点：最远处要接近 CAP（否则等于缩成小球）
  check('外缘接近 CAP', s.max >= CAP * 0.90, `最远 ${(s.max / CAP).toFixed(4)}·CAP`);
}

console.log('\n=== 捕获之后不再受力（省掉每 tick 的 accumulate）===');
{
  const sim = make('shell', 400, 9);
  attractor(sim, 1.0, 1.0);
  run(sim, 400);
  const before = Float32Array.from(sim.pos);

  // 加一个大重力：还在受力的粒子 400 tick 会掉几百格
  sim.field.gravity = 0.2;
  run(sim, 200);
  let maxMove = 0;
  for (let i = 0; i < before.length; i++) {
    maxMove = Math.max(maxMove, Math.abs(sim.pos[i] - before[i]));
  }
  check('捕获后加重力也不动', maxMove < 1e-4, `最大位移 ${maxMove.toExponential(2)}`);

  // 关掉引力点：应该解除捕获、重新开始掉
  sim.field.attractorOn = false;
  run(sim, 60);
  let maxDrop = 0;
  for (let i = 0; i < sim.count; i++) {
    maxDrop = Math.max(maxDrop, Math.abs(sim.pos[i * 3 + 1]));
  }
  check('关掉引力点后恢复受力（会往下掉）', maxDrop > 2.0, `最低到 y=${maxDrop.toFixed(2)}`);
}

console.log('\n=== capture 关掉时回到弹弓（不回归旧行为）===');
{
  const sim = make('shell', 300, 6);
  attractor(sim, 1.0, 0);
  run(sim, 200);
  const d = distances(sim);
  const s = stats(d);
  check('capture=0 · 会飞出去（不是被钉住）', s.max > 6 * 3, `最远 ${s.max.toFixed(2)} 格`);
}

console.log('\n=== capture 改回 0 之后解除捕获 ===');
{
  const sim = make('shell', 300, 9);
  attractor(sim, 1.0, 1.0);
  run(sim, 400);
  const d1 = stats(distances(sim));
  sim.field.attractorCapture = 0;
  sim.field.attractorOn = false;
  sim.field.gravity = 0.2;
  run(sim, 60);
  const d2 = stats(distances(sim));
  check('解除后不再冻结在原处', d2.mean > d1.mean + 1.0, `均值 ${d1.mean.toFixed(2)} → ${d2.mean.toFixed(2)}`);
}

console.log(`\n通过 ${pass} / 失败 ${fail}`);
if (fail > 0) process.exit(1);