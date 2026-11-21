// 验证：涡流改成「累积旋转角」后，长时间是否严格守恒。
// 现在的问题是位置按角度旋转、速度仍按直线积分 —— 一阶欧拉每 tick 多出 spin*theta/2 的半径，
// r=9 spin=0.315 时是 0.0055 格/tick，4000 tick 就是 +23 格。50 秒内看不出来，
// 于是前面 20 秒的测试全是 1.000r，浏览器跑到 212 秒才暴露。
import { buildShape, defaultField, accumulate } from '../forces.js';

const TICK = 20;
const MAX_TANGENT = 0.55;

/** 新方案：只累积角度，位置在合成时由角度决定。 */
function angleStep(rlen, strength, radius) {
  const reach = radius * 4.0;
  if (rlen < 1e-4 || rlen >= reach) return 0;
  const soft = Math.max(0, Math.min(1, (reach - rlen) / (reach * 0.5)));
  if (soft <= 0) return 0;
  const spin = Math.min(MAX_TANGENT, Math.abs(strength) * 0.07 * rlen);
  return (strength < 0 ? -1 : 1) * (spin / rlen) * soft;
}

function runAngle(kind, n, radius, strength, seconds) {
  const g = buildShape(kind, n, radius);
  const bx = new Float64Array(n), by = new Float64Array(n), bz = new Float64Array(n);
  const offx = new Float64Array(n), offy = new Float64Array(n), offz = new Float64Array(n);
  const ang = new Float64Array(n);
  const f = defaultField();
  f.vortexRadius = radius * 0.7;
  f.drag = 1.0;

  for (let i = 0; i < n; i++) {
    bx[i] = g.base[i * 3]; by[i] = g.base[i * 3 + 1]; bz[i] = g.base[i * 3 + 2];
  }

  const acc = new Float64Array(3);
  const ticks = Math.round(seconds * TICK);
  let maxR = 0;
  const devs = [];

  for (let t = 0; t < ticks; t++) {
    maxR = 0;
    for (let i = 0; i < n; i++) {
      const wx = bx[i] + offx[i], wz = bz[i] + offz[i];
      const rlen = Math.hypot(wx, wz);
      ang[i] += angleStep(rlen, strength, f.vortexRadius);
      const c = Math.cos(ang[i]), s = Math.sin(ang[i]);
      // 位置 = R(angle) * (base + off)，off 只装非涡流位移
      const px = wx * c - wz * s;
      const pz = wx * s + wz * c;
      const py = by[i] + offy[i];

      accumulate(acc, px, py, pz, f);
      offx[i] += acc[0]; offy[i] += acc[1]; offz[i] += acc[2];
      if (rlen > maxR) maxR = rlen;
      devs[i] = rlen / Math.max(1e-6, Math.hypot(bx[i], bz[i]));
    }
    if (!Number.isFinite(maxR)) return { maxR: NaN, tick: t, meanDev: NaN };
  }
  let sum = 0, mx = 0;
  for (let i = 0; i < n; i++) { sum += Math.abs(devs[i] - 1); if (Math.abs(devs[i] - 1) > mx) mx = Math.abs(devs[i] - 1); }
  return { maxR, meanDev: sum / n, maxDev: mx, turns: Math.abs(ang[0]) / (2 * Math.PI) };
}

console.log('== 新方案（累积角度）：长时间半径是否守恒 ==');
console.log('case          20s          60s          180s         360s');
for (const [kind, s] of [['shell', 0.5], ['shell', 0.9], ['spiral', 0.9], ['heart', 0.5], ['star', 0.5]]) {
  const row = [];
  for (const sec of [20, 60, 180, 360]) {
    const r = runAngle(kind, 600, 9, s, sec);
    row.push(`${r.meanDev.toFixed(4)}`);
  }
  console.log(`${(kind + ' s=' + s).padEnd(14)} ${row.map(x => x.padEnd(13)).join('')}`);
}

console.log('\n== 对照：旧写法（位置旋转 + 速度积分）在同样时长下的半径偏离 ==');
function runOld(kind, n, radius, strength, seconds) {
  const g = buildShape(kind, n, radius);
  const offx = new Float64Array(n), offy = new Float64Array(n), offz = new Float64Array(n);
  const vx = new Float64Array(n), vy = new Float64Array(n), vz = new Float64Array(n);
  const f = defaultField();
  f.vortexRadius = radius * 0.7;
  f.drag = 1.0;
  const acc = new Float64Array(3);
  const ticks = Math.round(seconds * TICK);
  for (let t = 0; t < ticks; t++) {
    for (let i = 0; i < n; i++) {
      const bx = g.base[i * 3], by = g.base[i * 3 + 1], bz = g.base[i * 3 + 2];
      let x = bx + offx[i], y = by + offy[i], z = bz + offz[i];
      const rlen = Math.hypot(x, z);
      const th = angleStep(rlen, strength, f.vortexRadius);
      const c = Math.cos(th), s = Math.sin(th);
      const nx = x * c - z * s, nz = x * s + z * c;
      offx[i] += nx - x; offz[i] += nz - z;
      vx[i] = -Math.sin(th) * vx[i] + Math.cos(th) * vz[i];
      vz[i] = Math.sin(th) * vx[i] + Math.cos(th) * vz[i];
      accumulate(acc, nx, y, nz, f);
      offx[i] += vx[i]; offy[i] += vy[i]; offz[i] += vz[i];
    }
  }
  let sum = 0;
  for (let i = 0; i < n; i++) {
    const r0 = Math.hypot(g.base[i * 3], g.base[i * 3 + 2]);
    if (r0 < 0.2) continue;
    const r1 = Math.hypot(g.base[i * 3] + offx[i], g.base[i * 3 + 2] + offz[i]);
    sum += Math.abs(r1 / r0 - 1);
  }
  return sum / n;
}
for (const sec of [20, 60, 180, 360]) {
  console.log(`shell s=0.5 ${String(sec).padStart(3)}s   旧 ${runOld('shell', 600, 9, 0.5, sec).toFixed(4)}`);
}
