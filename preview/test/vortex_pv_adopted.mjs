// 新涡流（PV + soft）的实测判据：半径守恒、转角不塌、与别的力共存。
// 对应 Java 侧 EngineForces.vortexRotate，公式逐行一致。
import { buildShape, defaultField, vortexRotate, accumulate } from '../forces.js';

const TICK = 20;

function makeRng(seed) {
  let a = seed >>> 0;
  return function () {
    a = (a + 0x6D2B79F5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/** 分离数组的包围盒跨度（x/y/z 三个方向直径之和），与游戏端 bbox 的 w+d 同口径。 */
function extentSplit(px, py, pz, n) {
  let x0 = Infinity, x1 = -Infinity, y0 = Infinity, y1 = -Infinity, z0 = Infinity, z1 = -Infinity;
  for (let i = 0; i < n; i++) {
    if (px[i] < x0) x0 = px[i];
    if (px[i] > x1) x1 = px[i];
    if (py[i] < y0) y0 = py[i];
    if (py[i] > y1) y1 = py[i];
    if (pz[i] < z0) z0 = pz[i];
    if (pz[i] > z1) z1 = pz[i];
  }
  return (x1 - x0) + (y1 - y0) + (z1 - z0);
}

/** 到涡流轴的垂距平均值 —— 「半径」的判据。 */
function meanRadius(px, py, pz, n, axisX, axisY, axisZ, cx, cy, cz) {
  let sum = 0;
  for (let i = 0; i < n; i++) {
    const x0 = px[i] - cx, y0 = py[i] - cy, z0 = pz[i] - cz;
    const d = x0 * axisX + y0 * axisY + z0 * axisZ;
    const rx = x0 - axisX * d, ry = y0 - axisY * d, rz = z0 - axisZ * d;
    sum += Math.sqrt(rx * rx + ry * ry + rz * rz);
  }
  return sum / n;
}

/**
 * 在「垂直于轴的平面」里的极角。
 *
 * 直接用 atan2(z, x) 只在轴是 Y 时才对；轴倾斜时那量的是绕世界 Y 轴的转角，
 * 与涡流实际转的方向无关 —— 第一次跑倾斜轴就得到 spin 51°，而正确值应该是 690° 量级。
 */
function planeAngle(x, y, z, axisX, axisY, axisZ) {
  // 取一个与轴不平行的参考向量，叉乘得到平面内第一根基 e1，再叉乘得 e2。
  const refX = Math.abs(axisX) < 0.9 ? 1 : 0;
  const refY = Math.abs(axisX) < 0.9 ? 0 : 1;
  const refZ = 0;
  let e1x = refY * axisZ - refZ * axisY;
  let e1y = refZ * axisX - refX * axisZ;
  let e1z = refX * axisY - refY * axisX;
  const e1l = Math.hypot(e1x, e1y, e1z);
  e1x /= e1l; e1y /= e1l; e1z /= e1l;
  const e2x = axisY * e1z - axisZ * e1y;
  const e2y = axisZ * e1x - axisX * e1z;
  const e2z = axisX * e1y - axisY * e1x;
  return Math.atan2(x * e2x + y * e2y + z * e2z, x * e1x + y * e1y + z * e1z);
}

/**
 * 逐颗累计转过的角度。
 *
 * 不能用「首尾角度差」：转过整圈会被 2π 折回小角度，导致"转得多"被误判成"没转"。
 * 第一版就是这么错的 —— shell strength=0.9 显示只转 7°，实际转过好几圈。
 */
function meanSpin(angles) {
  let sum = 0;
  for (let i = 0; i < angles.length; i++) sum += Math.abs(angles[i]);
  return sum / angles.length;
}

function runOnce(kind, n, radius, strength, seconds, opts = {}) {
  const g = buildShape(kind, n, radius);
  const px = new Float64Array(n), py = new Float64Array(n), pz = new Float64Array(n);
  const vx = new Float64Array(n), vy = new Float64Array(n), vz = new Float64Array(n);
  const ang = new Float64Array(n);
  const prev = new Float64Array(n);
  const f = defaultField();
  for (let i = 0; i < n; i++) {
    px[i] = g.base[i * 3]; py[i] = g.base[i * 3 + 1]; pz[i] = g.base[i * 3 + 2];
    prev[i] = planeAngle(px[i], py[i], pz[i], f.vortexAxisX, f.vortexAxisY, f.vortexAxisZ);
  }

  f.vortexOn = true;
  f.vortexStrength = strength;
  f.vortexRadius = radius * 0.7;
  f.vortexAxisX = opts.axisX ?? 0;
  f.vortexAxisY = opts.axisY ?? 1;
  f.vortexAxisZ = opts.axisZ ?? 0;
  f.vortexPivotX = 0; f.vortexPivotY = 0; f.vortexPivotZ = 0;
  f.drag = opts.drag ?? 1.0;
  if (opts.gravity) f.gravity = opts.gravity;
  if (opts.windX) f.windX = opts.windX;

  const r0 = meanRadius(px, py, pz, n, f.vortexAxisX, f.vortexAxisY, f.vortexAxisZ, 0, 0, 0);
  const e0 = extentSplit(px, py, pz, n);

  const acc = new Float64Array(3);
  const rot = new Float64Array(6);
  const ticks = Math.round(seconds * TICK);

  for (let t = 0; t < ticks; t++) {
    for (let i = 0; i < n; i++) {
      let x = px[i], y = py[i], z = pz[i];

      vortexRotate(rot, x, y, z, vx[i], vy[i], vz[i],
        f.vortexAxisX, f.vortexAxisY, f.vortexAxisZ,
        f.vortexStrength, f.vortexRadius,
        f.vortexPivotX, f.vortexPivotY, f.vortexPivotZ);
      x = rot[0]; y = rot[1]; z = rot[2];
      vx[i] = rot[3]; vy[i] = rot[4]; vz[i] = rot[5];

      // 转角：在垂直于轴的平面里量，轴倾斜时才对得上
      const a = planeAngle(x, y, z, f.vortexAxisX, f.vortexAxisY, f.vortexAxisZ);
      let d = a - prev[i];
      while (d > Math.PI) d -= 2 * Math.PI;
      while (d < -Math.PI) d += 2 * Math.PI;
      ang[i] += d;
      prev[i] = a;

      accumulate(acc, x, y, z, f);
      vx[i] = (vx[i] + acc[0] * f.drag) * f.drag;
      vy[i] = (vy[i] + acc[1] * f.drag) * f.drag;
      vz[i] = (vz[i] + acc[2] * f.drag) * f.drag;

      px[i] = x + vx[i];
      py[i] = y + vy[i];
      pz[i] = z + vz[i];
    }
  }

  const r1 = meanRadius(px, py, pz, n, f.vortexAxisX, f.vortexAxisY, f.vortexAxisZ, 0, 0, 0);
  const e1 = extentSplit(px, py, pz, n);
  return {
    extent: e1 / e0,
    radius: r1 / r0,
    spin: meanSpin(ang) * 180 / Math.PI,
    drop: py.reduce((a, b) => a + b, 0) / n,
  };
}


// 螺旋/环带的粒子基准半径本来就不都在同一个圆上：螺旋是 0.5~9 的连续分布（p50 5.31），
// 环带是 9.07 的窄带。判据要按「每颗自己的基准半径」算，否则螺旋的宽分布
// 会被误算成"扩散"。runOnce 里用 baseRadius 归一。
function runSpread(kind, n, radius, strength, seconds) {
  const g = buildShape(kind, n, radius);
  const px = new Float64Array(n), py = new Float64Array(n), pz = new Float64Array(n);
  for (let i = 0; i < n; i++) {
    px[i] = g.base[i*3]; py[i] = g.base[i*3+1]; pz[i] = g.base[i*3+2];
  }
  const f = defaultField();
  f.vortexOn = true; f.vortexStrength = strength; f.vortexRadius = radius * 0.7; f.drag = 1.0;
  const vx = new Float64Array(n), vy = new Float64Array(n), vz = new Float64Array(n);
  const acc = new Float64Array(3), rot = new Float64Array(6);
  const ticks = Math.round(seconds * TICK);
  for (let t = 0; t < ticks; t++) {
    for (let i = 0; i < n; i++) {
      let x = px[i], y = py[i], z = pz[i];
      vortexRotate(rot, x, y, z, vx[i], vy[i], vz[i], 0, 1, 0, f.vortexStrength, f.vortexRadius, 0, 0, 0);
      x = rot[0]; y = rot[1]; z = rot[2];
      vx[i] = rot[3]; vy[i] = rot[4]; vz[i] = rot[5];
      accumulate(acc, x, y, z, f);
      vx[i] = (vx[i] + acc[0]) * f.drag; vy[i] = (vy[i] + acc[1]) * f.drag; vz[i] = (vz[i] + acc[2]) * f.drag;
      px[i] = x + vx[i]; py[i] = y + vy[i]; pz[i] = z + vz[i];
    }
  }
  // 按基准半径归一：每颗的 r/baseR 分布应该是 1
  let dev = 0, maxDev = 0, worst = 0;
  for (let i = 0; i < n; i++) {
    const r0 = Math.hypot(g.base[i*3], g.base[i*3+2]);
    const r1 = Math.hypot(px[i], pz[i]);
    if (r0 < 0.2) continue;
    const ratio = r1 / r0;
    const d = Math.abs(ratio - 1);
    dev += d;
    if (d > maxDev) { maxDev = d; worst = r0; }
  }
  return {meanDev: dev / n, maxDev, worstR0: worst};
}

// 自转（engine spin）与涡流同时开：base 每 tick 被重新参数化，off 却被涡流按绝对位置改写，
// 两者不共享同一个旋转角 —— 这就是浏览器里螺旋 max 半径 8.99 -> 26.06 的来源。
function runSpinVortex(kind, n, radius, strength, seconds, spinSpeedDeg) {
  const g = buildShape(kind, n, radius);
  const px = new Float64Array(n), py = new Float64Array(n), pz = new Float64Array(n);
  const vx = new Float64Array(n), vy = new Float64Array(n), vz = new Float64Array(n);
  const offx = new Float64Array(n), offy = new Float64Array(n), offz = new Float64Array(n);
  const spin = new Float64Array(n);
  const f = defaultField();
  f.vortexOn = true; f.vortexStrength = strength; f.vortexRadius = radius * 0.7; f.drag = 1.0;
  const acc = new Float64Array(3), rot = new Float64Array(6);
  const ticks = Math.round(seconds * TICK);
  const ds = spinSpeedDeg * Math.PI / 180;
  let maxR = 0;
  for (let t = 0; t < ticks; t++) {
    for (let i = 0; i < n; i++) {
      // base 由形状参数重新生成（自转）
      spin[i] += ds;
      const sr = g.spinRadius[i], sa = g.spinAngle[i] + spin[i];
      const bx = Math.cos(sa) * sr, bz = Math.sin(sa) * sr;
      let x = bx + offx[i], y = g.base[i*3+1] + offy[i], z = bz + offz[i];
      vortexRotate(rot, x, y, z, vx[i], vy[i], vz[i], 0, 1, 0, f.vortexStrength, f.vortexRadius, 0, 0, 0);
      offx[i] += rot[0] - x; offy[i] += rot[1] - y; offz[i] += rot[2] - z;
      vx[i] = rot[3]; vy[i] = rot[4]; vz[i] = rot[5];
      accumulate(acc, rot[0], rot[1], rot[2], f);
      vx[i] = (vx[i] + acc[0]) * f.drag; vy[i] = (vy[i] + acc[1]) * f.drag; vz[i] = (vz[i] + acc[2]) * f.drag;
      offx[i] += vx[i]; offy[i] += vy[i]; offz[i] += vz[i];
      const r = Math.hypot(bx + offx[i], bz + offz[i]);
      if (r > maxR) maxR = r;
    }
  }
  return {maxR, baseR: Math.max(...g.spinRadius)};
}

console.log('--- 自转 + 涡流（当前实现）---');
for (const spd of [0, 2, 6, 18]) {
  const r = runSpinVortex('spiral', 600, 9, 0.9, 10, spd);
  console.log(`spin ${String(spd).padStart(2)}°/tick  最大半径 ${r.maxR.toFixed(2)}（基准最大 ${r.baseR.toFixed(2)}）`);
}

console.log('--- 螺旋/窄带：按各自基准半径归一 ---');
for (const [kind, s] of [['spiral', 0.5], ['ring', 0.5], ['nebula', 0.5]]) {
  const r = runSpread(kind, 600, 9, s, 20);
  console.log(`${kind.padEnd(8)} 平均偏离 ${r.meanDev.toFixed(4)}  最大 ${r.maxDev.toFixed(4)}（基准半径 ${r.worstR0.toFixed(2)}）`);
}

const cases = [
  ['shell', 600, 9, 0.5],
  ['shell', 600, 9, 0.9],
  ['shell', 600, 9, 0.25],
  ['shell', 600, 9, -0.8],
  ['ring', 700, 9, 0.5],
  ['heart', 600, 9, 0.5],
  ['nebula', 600, 9, 0.5],
];

console.log('case                  extent   radius    spin');
let sumExt = 0, sumR = 0, sumS = 0;
for (const [kind, n, r, s] of cases) {
  const res = runOnce(kind, n, r, s, 20);
  sumExt += Math.abs(res.extent - 1);
  sumR += Math.abs(res.radius - 1);
  sumS += res.spin;
  console.log(
    `${(kind + ' s=' + s).padEnd(20)} ${res.extent.toFixed(2)}x   ${res.radius.toFixed(3)}r  ${res.spin.toFixed(0)}°`);
}
console.log(`\n汇总：extent 偏离 ${(sumExt / cases.length).toFixed(3)}  radius 偏离 ${(sumR / cases.length).toFixed(4)}  转角平均 ${(sumS / cases.length).toFixed(0)}°`);

console.log('\n--- 与别的力共存 ---');
const g1 = runOnce('shell', 600, 9, 0.5, 20, { gravity: 0.0015 });
console.log(`涡流+重力(轴平行, 向下的 g)   extent ${g1.extent.toFixed(2)}x  radius ${g1.radius.toFixed(3)}r  下落 ${g1.drop.toFixed(1)}（无涡流理论值 -120）`);
const g2 = runOnce('shell', 600, 9, 0.5, 20, { windX: 0.002 });
console.log(`涡流+侧风           extent ${g2.extent.toFixed(2)}x  radius ${g2.radius.toFixed(3)}r  （整团被吹出作用范围是真实位移，不算扩散）`);
const g3 = runOnce('shell', 600, 9, 0.5, 20, { axisX: 0.7071, axisY: 0, axisZ: 0.7071 });
console.log(`涡流轴倾斜(1,1,0)   extent ${g3.extent.toFixed(2)}x  radius ${g3.radius.toFixed(3)}r  spin ${g3.spin.toFixed(0)}°`);
