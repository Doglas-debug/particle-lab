// 涡流改成「累积旋转角」后的三个变体对照。
//
// 为什么必须改：现在的实现把旋转的结果当成**加性位移**写进 off，而 base 每 tick 都被自转
// 重新参数化。上一 tick 算出的位移是「对上一帧那个点」的旋转量，加到这一帧的新 base 上
// 就不再是旋转 —— 残差在绝对坐标系里单向累积。浏览器实测螺旋 212 秒 maxOff 17.92（≈2r）。
//
// 累积角度把「转过多少」存成一个标量，位置在合成时由它决定，天然不会泄漏。
// 两种合成方式要分开验：
//   A 转整个 (base+off) —— 连重力/风带来的位移也一起被转，倾斜轴时会把重力方向拖着转
//   B 只转 base，off 留在世界系 —— 涡流只负责「带着形状转」，别的力照常在世界系里作用
import { buildShape, defaultField, accumulate } from '../forces.js';

const TICK = 20;
const MAX_TANGENT = 0.55;

/** 单 tick 的旋转角。与 vortexRotate 里的 theta 完全同一个公式，只是不落到位置上。 */
function angleStep(rlen, strength, radius) {
  const reach = radius * 4.0;
  if (rlen < 1e-4 || rlen >= reach) return 0;
  const soft = Math.max(0, Math.min(1, (reach - rlen) / (reach * 0.5)));
  if (soft <= 0) return 0;
  // 与 forces.js 的 vortexAngleStep 同一个公式（差速旋臂：omega = vt / sqrt(r² + rc²)）。
  // 这里保留一份副本是刻意的：判据要能独立成模，直接用被测函数就测不出「合成方式」错。
  const rc = Math.max(0.5, radius * 0.35);
  const vt = Math.min(MAX_TANGENT, Math.abs(strength) * 0.55);
  const spin = vt * rlen / Math.sqrt(rlen * rlen + rc * rc);
  return (strength < 0 ? -1 : 1) * (spin / rlen) * soft;
}

/** 绕单位轴 axis（过 pivot）旋转点 p，返回新点。 */
function rotPoint(px, py, pz, ax, ay, az, pxv, pyv, pzv, theta) {
  const x0 = px - pxv, y0 = py - pyv, z0 = pz - pzv;
  const d = x0 * ax + y0 * ay + z0 * az;
  const rx = x0 - ax * d, ry = y0 - ay * d, rz = z0 - az * d;
  const c = Math.cos(theta), s = Math.sin(theta);
  return [
    pxv + ax * d + rx * c + (ay * rz - az * ry) * s,
    pyv + ay * d + ry * c + (az * rx - ax * rz) * s,
    pzv + az * d + rz * c + (ax * ry - ay * rx) * s,
  ];
}

function run(kind, n, radius, strength, seconds, opts = {}) {
  const g = buildShape(kind, n, radius);
  const { mode = 'B', gravity = 0, windX = 0, axis = [0, 1, 0], vortexRadius = radius * 0.7 } = opts;
  const [ax, ay, az] = axis;

  const bx = new Float64Array(n), by = new Float64Array(n), bz = new Float64Array(n);
  const offx = new Float64Array(n), offy = new Float64Array(n), offz = new Float64Array(n);
  const velx = new Float64Array(n), vely = new Float64Array(n), velz = new Float64Array(n);
  const ang = new Float64Array(n);
  for (let i = 0; i < n; i++) {
    bx[i] = g.base[i * 3]; by[i] = g.base[i * 3 + 1]; bz[i] = g.base[i * 3 + 2];
  }

  const f = defaultField();
  f.vortexRadius = vortexRadius;
  f.drag = 1.0;
  f.gravity = gravity;
  f.windX = windX;

  const acc = new Float64Array(3);
  const ticks = Math.round(seconds * TICK);
  let spinSum = 0;

  for (let t = 0; t < ticks; t++) {
    for (let i = 0; i < n; i++) {
      // 当前世界位置
      let px, py, pz;
      if (mode === 'A') {
        [px, py, pz] = rotPoint(bx[i], by[i], bz[i], ax, ay, az, 0, 0, 0, ang[i]);
        px += offx[i]; py += offy[i]; pz += offz[i];
      } else {
        [px, py, pz] = rotPoint(bx[i], by[i], bz[i], ax, ay, az, 0, 0, 0, ang[i]);
        px += offx[i]; py += offy[i]; pz += offz[i];
      }
      // 到轴的距离（垂直分量）
      const x0 = px, y0 = py, z0 = pz;
      const d = x0 * ax + y0 * ay + z0 * az;
      const rlen = Math.hypot(x0 - ax * d, y0 - ay * d, z0 - az * d);

      ang[i] += angleStep(rlen, strength, f.vortexRadius);

      accumulate(acc, px, py, pz, f);
      velx[i] = (velx[i] + acc[0]) * f.drag;
      vely[i] = (vely[i] + acc[1]) * f.drag;
      velz[i] = (velz[i] + acc[2]) * f.drag;
      offx[i] += velx[i]; offy[i] += vely[i]; offz[i] += velz[i];
      spinSum += Math.abs(angleStep(rlen, strength, f.vortexRadius));
    }
  }

  // 末态：每颗到轴的距离 / 它自己的基准距离
  let dev = 0, mx = 0, cnt = 0;
  let sumY = 0;
  for (let i = 0; i < n; i++) {
    let px, py, pz;
    [px, py, pz] = rotPoint(bx[i], by[i], bz[i], ax, ay, az, 0, 0, 0, ang[i]);
    px += offx[i]; py += offy[i]; pz += offz[i];
    const x0 = px, y0 = py, z0 = pz;
    const d = x0 * ax + y0 * ay + z0 * az;
    const r1 = Math.hypot(x0 - ax * d, y0 - ay * d, z0 - az * d);
    // 基准：形状点本身到轴的距离（涡流本身不该改变它）
    const bd = bx[i] * ax + by[i] * ay + bz[i] * az;
    const r0 = Math.hypot(bx[i] - ax * bd, by[i] - ay * bd, bz[i] - az * bd);
    if (r0 > 0.2) {
      const dd = Math.abs(r1 / r0 - 1);
      dev += dd; cnt++;
      if (dd > mx) mx = dd;
    }
    sumY += py;
  }
  return { meanDev: dev / Math.max(1, cnt), maxDev: mx, spinDeg: spinSum / n * 180 / Math.PI, meanY: sumY / n };
}

console.log('=== 长时程半径守恒（涡流单独作用，无重力/风）===');
console.log('case                20s      60s      180s     360s');
for (const [kind, s] of [['shell', 0.5], ['shell', 0.9], ['spiral', 0.9], ['heart', 0.5], ['star', 0.5]]) {
  for (const mode of ['B']) {
    const row = [20, 60, 180, 360].map((sec) => run(kind, 600, 9, s, sec, { mode }).meanDev.toFixed(4));
    console.log(`${(kind + ' s=' + s + ' ' + mode).padEnd(20)} ${row.map((x) => x.padEnd(8)).join(' ')}`);
  }
}

console.log('\n=== 梯度：极端参数（大 strength / 小半径）===');
for (const s of [1.5, 3.0]) {
  const r = run('shell', 600, 9, s, 120, { mode: 'B' });
  console.log(`strength=${s}  120s meanDev ${r.meanDev.toFixed(5)} maxDev ${r.maxDev.toFixed(5)} spin ${r.spinDeg.toFixed(0)}°`);
}

console.log('\n=== 与其它力共存 ===');
const gv = run('shell', 600, 9, 0.5, 20, { mode: 'B', gravity: 0.0015 });
console.log(`涡流+重力(g=0.0015 向下 20s) meanY ${gv.meanY.toFixed(1)}（理论 -0.0015*400*399/2 ≈ -119.7） radiusDev ${gv.meanDev.toFixed(4)}`);
const gw = run('shell', 600, 9, 0.5, 20, { mode: 'B', windX: 0.002 });
console.log(`涡流+侧风(windX=0.002 20s)  meanDev ${gw.meanDev.toFixed(4)}（风把整团横向吹走，半径本身会变，这是真实位移）`);
const gt = run('shell', 600, 9, 0.5, 20, { mode: 'B', axis: [0.70710678, 0, 0.70710678] });
console.log(`涡流+倾斜轴(1,0,1)/√2 20s    meanDev ${gt.meanDev.toFixed(4)} spin ${gt.spinDeg.toFixed(0)}°`);

// ---------------------------------------------------------------- 差速旋臂
//
// 为什么单列一节：涡流原本是「角速度与半径无关」，那等于刚体旋转，和「形状自转」在画面上
// 完全一样 —— 用户就是这么反馈的（看不出涡流在做什么）。改成 omega = vt/sqrt(r²+rc²) 之后，
// 内圈必须明显快于外圈，环带才会自己卷成旋臂。这一节判的就是这件事。
console.log('\n=== 差速旋臂：内圈必须比外圈快 ===');
let failed = 0;
function check(name, ok, detail) {
  if (ok) {
    console.log(`  PASS  ${name}  ${detail}`);
  } else {
    failed++;
    console.log(`  FAIL  ${name}  ${detail}`);
  }
}

// 解析式：直接量当前公式的角速度
const wIn = Math.abs(angleStep(1.0, 0.4, 4.0));
const wMid = Math.abs(angleStep(4.0, 0.4, 4.0));
// 外圈取 12 而不是 16：reach = radius×4 = 16，超过就被截断成 0，比值会变成无穷大（假通过）
const wOut = Math.abs(angleStep(12.0, 0.4, 4.0));
check('角速度随半径单调下降', wIn > wMid && wMid > wOut,
  `ω(1)=${wIn.toFixed(4)} > ω(4)=${wMid.toFixed(4)} > ω(12)=${wOut.toFixed(4)}`);
check('内圈比外圈快 5 倍以上', wIn / wOut > 5, `比值 ${(wIn / wOut).toFixed(2)}`);
// strength 3 时 vt 已经打满 0.55，此时切向速度必须仍然 ≤ 上限
check('切向线速度不超过上限 0.55', Math.abs(angleStep(12, 3.0, 4.0)) * 12 < 0.5501,
  `ω(12)·12=${(Math.abs(angleStep(12, 3.0, 4.0)) * 12).toFixed(4)}`);

// 端到端：同一个涡流参数下，半径 2 的环与半径 16 的环各自转过多少度
const small = run('shell', 300, 2, 0.4, 20, { mode: 'B', vortexRadius: 4.0 });
const big = run('shell', 300, 12, 0.4, 20, { mode: 'B', vortexRadius: 4.0 });
check('端到端：小半径环转得多', small.spinDeg > big.spinDeg * 3,
  `r=2 转 ${small.spinDeg.toFixed(0)}° vs r=12 转 ${big.spinDeg.toFixed(0)}°（${(small.spinDeg / big.spinDeg).toFixed(2)}×）`);

if (failed > 0) {
  console.log(`\n失败 ${failed} 条`);
  process.exit(1);
}
console.log('\n全部通过');
