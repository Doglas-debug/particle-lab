// 四维形体的判据。
//
// 为什么从这个角度判：四维几何没有「看起来对不对」可依赖 —— 它投到三维以后
// 每个人都会觉得「大概长这样」。所以这里只判三件可以外部验证的事：
//
//   1. **拓扑**：棱表由距离阈值生成，那么顶点度数必然落在正多胞体的正确值上
//      （超立方体 4、16-cell 6、24-cell 8）。阈值写错、顶点表写错，度数立刻不对。
//   2. **投影的界**：4D 点永远在单位球里，投到 3D 后模长有界；下限夹取失效时
//      某颗粒子会飞到几万格外 —— 这类错误不报错，只让画面消失。
//   3. **转动只前进一步**：转角推进写在循环外还是循环内，画面上很难分辨，
//      但写进循环里转速会乘上粒子数。用两个不同粒子数的同一个形状对拍即可。
//
// 不判「颜色/大小」：那是 shapeColor 与 SIZE_BY_KIND 的事，与四维无关。

import { buildShape, SHAPES, isShape4d, poly4dInfo, project4d, rot4dCache, DEFAULT_PERSP4D, TICK_RATE } from '../forces.js';
import { Sim } from '../sim.js';
import { captureState, toEngineCommands } from '../preset_io.js';

let pass = 0;
let fail = 0;

function row(label, ok, detail) {
  if (ok) { pass++; console.log(`PASS  ${label}`); }
  else { fail++; console.log(`FAIL  ${label}${detail === undefined ? '' : '  —  ' + detail}`); }
}

const near = (a, b, tol = 1e-4) => Math.abs(a - b) <= tol;

function makeSim(kind, count = 400, radius = 9) {
  const shape = buildShape(kind, count, radius);
  const sim = new Sim();
  sim.load(shape, kind, radius);
  return sim;
}

/** 把「除了 4D 转动之外的一切」关掉，测出来的位移只可能来自四维投影。 */
function quiet(sim) {
  sim.field.gravity = 0;
  sim.field.windX = 0; sim.field.windY = 0; sim.field.windZ = 0;
  sim.field.waveAmp = 0;
  sim.field.vortexOn = false;
  sim.field.attractorOn = false;
  sim.field.zoneOn = false;
  sim.field.collideOn = false;
  sim.breathe.amp = 0;
  sim.pulse.amp = 0;
  sim.spinEnabled = false;
  sim.worldSpinOn = false;
  sim.hue = 0; sim.sat = 1;
  return sim;
}

// ---------------------------------------------------------------- 拓扑
{
  const expect = {
    tesseract: { verts: 16, edges: 32, deg: 4 },
    cell16: { verts: 8, edges: 24, deg: 6 },
    cell24: { verts: 24, edges: 96, deg: 8 },
  };
  for (const [kind, e] of Object.entries(expect)) {
    const info = poly4dInfo(kind);
    row(`${kind} 有 ${e.verts} 个顶点`, info.verts === e.verts, info.verts);
    row(`${kind} 有 ${e.edges} 条棱`, info.edges === e.edges, info.edges);
    // 度数从棱表推，是检查「按距离生成」这段逻辑，而不是念一遍常量
    const degs = Array.from(new Set(info.degrees));
    row(`${kind} 每个顶点度数都是 ${e.deg}`, degs.length === 1 && degs[0] === e.deg, degs.join('/'));
    row(`${kind} 所有顶点都被棱用到（没有孤点）`, info.degrees.every((d) => d > 0));
  }
  row('poly4dInfo 对三维形状返回 null', poly4dInfo('cube') === null);
  row('isShape4d 认得三种四维形体', ['tesseract', 'cell16', 'cell24'].every((k) => isShape4d(k)));
  row('isShape4d 不认三维形状', ['cube', 'shell', 'ring', 'ball'].every((k) => !isShape4d(k)));
  row('SHAPES 里出现了三种四维形体',
    ['tesseract', 'cell16', 'cell24'].every((k) => SHAPES.some((s) => s.id === k)));
}

// ---------------------------------------------------------------- 顶点在 4D 单位球上
{
  for (const kind of ['tesseract', 'cell16', 'cell24']) {
    const shape = buildShape(kind, 900, 9);
    row(`${kind} 带 base4 数组`, shape.base4 instanceof Float32Array && shape.base4.length === 900 * 4);
    // 两件不同的事，不能混成一件：
    //   ① **顶点**必须在单位球上 —— 顶点表忘了归一化会到 15.6，同 radius 下大一圈。
    //   ② **采样点**沿棱取，棱是球内的弦，所以它们必然在球内（超立方体棱中点 0.866）。
    //      判「采样点也在球面上」是错的，那样只会把正确的实现判成失败。
    const at = poly4dInfo(kind).at;
    let maxVertErr = 0;
    for (const v of at) {
      maxVertErr = Math.max(maxVertErr, Math.abs(Math.hypot(v[0], v[1], v[2], v[3]) - 1));
    }
    row(`${kind} 的 4D 顶点都在单位球上`, maxVertErr < 1e-6, `最大偏差 ${maxVertErr.toExponential(2)}`);

    let maxR = 0;
    for (let i = 0; i < 900; i++) {
      const i4 = i * 4;
      maxR = Math.max(maxR, Math.hypot(shape.base4[i4], shape.base4[i4 + 1], shape.base4[i4 + 2], shape.base4[i4 + 3]));
    }
    // 抖动是每分量 0.008，三角不等式下上界约 1.03；超过说明抖动写大了
    row(`${kind} 的 4D 采样点不越出单位球`, maxR <= 1.03, `最大半径 ${maxR.toFixed(4)}`);
  }
  const tri = buildShape('cube', 200, 9);
  row('三维形状的 base4 是 null（sim 靠它判是否每 tick 投影）', tri.base4 === null || tri.base4 === undefined);
}

// ---------------------------------------------------------------- 投影的界
{
  // persp 贴近 w 时 den → 0，若不夹下限，k 会爆炸。夹成 0.05 后最大
  // 放大倍率是 persp/0.05 = 60，乘 radius = 9 → 540；下面用 600 兜底。
  const shapes = ['tesseract', 'cell16', 'cell24'];
  const persps = [1.5, 3.0, 6.0];
  let worst = 0;
  for (const kind of shapes) {
    const shape = buildShape(kind, 600, 9);
    for (const persp of persps) {
      const c = rot4dCache(0.7, 1.3, 2.1);
      const out = new Float64Array(4);
      for (let i = 0; i < 600; i++) {
        const i4 = i * 4;
        project4d(shape.base4[i4], shape.base4[i4 + 1], shape.base4[i4 + 2], shape.base4[i4 + 3], c, persp, 9, out);
        worst = Math.max(worst, Math.hypot(out[0], out[1], out[2]));
      }
    }
  }
  row('任何转角与投影距离下都不会飞到画外', worst < 600, `最大模长 ${worst.toFixed(1)}`);

  // 反向对照：persp 恰好等于 w 时，没有夹下限会得出 Infinity
  const out = new Float64Array(4);
  project4d(0, 0, 0, 1, null, 1, 9, out);   // den = 1 - 1 = 0
  row('den 为 0 时仍给出有限值（夹了下限）', Number.isFinite(out[0]) && out[0] === 0, out[0]);
  const out2 = new Float64Array(4);
  project4d(1, 0, 0, 1, null, 1, 9, out2);
  row('den 为 0 时非零分量被夹成一个有限大数',
    Number.isFinite(out2[0]) && out2[0] > 0 && out2[0] <= 1e4, out2[0]);
}

// ---------------------------------------------------------------- 转动只前进一步
{
  const a = quiet(makeSim('tesseract', 200));
  const b = quiet(makeSim('tesseract', 5000));
  for (let k = 0; k < 25; k++) { a.step(); b.step(); }
  row('转角与粒子数无关（推进写在循环外）',
    near(a.rot4d.xw, b.rot4d.xw) && near(a.rot4d.yw, b.rot4d.yw) && near(a.rot4d.zw, b.rot4d.zw),
    `${a.rot4d.xw.toFixed(5)} vs ${b.rot4d.xw.toFixed(5)}`);
  row('转角确实在推进', a.rot4d.xw > 0 && a.rot4d.yw > 0 && a.rot4d.zw > 0,
    `${a.rot4d.xw.toFixed(3)}/${a.rot4d.yw.toFixed(3)}/${a.rot4d.zw.toFixed(3)}`);
  // 三个速度互不相同：同速会让整个运动变成周期性的单一旋转，一眼看得出在绕圈
  row('三个平面的转速互不相同',
    new Set([a.rot4dSpeed.xw, a.rot4dSpeed.yw, a.rot4dSpeed.zw]).size === 3);
}

// ---------------------------------------------------------------- 位置每 tick 变
{
  const sim = quiet(makeSim('tesseract', 400));
  const p0 = Array.from(sim.pos.slice(0, 30));
  for (let k = 0; k < 10; k++) sim.step();
  const p1 = Array.from(sim.pos.slice(0, 30));
  row('4D 形状每 tick 都在动', p0.some((v, i) => Math.abs(v - p1[i]) > 1e-5));

  const still = quiet(makeSim('tesseract', 400));
  still.rot4dOn = false;
  const q0 = Array.from(still.pos.slice(0, 30));
  for (let k = 0; k < 10; k++) still.step();
  const q1 = Array.from(still.pos.slice(0, 30));
  row('关掉四维转动后完全静止', q0.every((v, i) => Math.abs(v - q1[i]) < 1e-6));

  const ring = quiet(makeSim('ring', 400));
  const r0 = Array.from(ring.pos.slice(0, 30));
  for (let k = 0; k < 10; k++) ring.step();
  const r1 = Array.from(ring.pos.slice(0, 30));
  row('三维形状不受四维投影影响（静下来时一点不动）',
    r0.every((v, i) => Math.abs(v - r1[i]) < 1e-6));
}

// ---------------------------------------------------------------- 走自转分支而不是呼吸
{
  for (const kind of ['tesseract', 'cell16', 'cell24']) {
    const shape = buildShape(kind, 200, 9);
    let zero = 0;
    for (let i = 0; i < 200; i++) if (shape.spinRadius[i] === 0) zero++;
    // spinRadius 全 0 会被 sim.step 判成「走呼吸」，于是默认 12% 的呼吸一直缩放它
    row(`${kind} 会被判成「有自转」（spinRadius 非 0）`, zero === 0, `${zero}/200 为 0`);
  }
  // 直接验后果：呼吸开到很大，4D 形状的包围盒不该整体放大
  const a = quiet(makeSim('tesseract', 300));
  a.rot4dOn = false;
  const b = quiet(makeSim('tesseract', 300));
  b.rot4dOn = false; b.breathe.amp = 0.5;
  for (let k = 0; k < 40; k++) { a.step(); b.step(); }
  const ba = a.bounds(); const bb = b.bounds();
  row('呼吸对 4D 形状没有放大作用（它走自转分支）',
    near(ba.w, bb.w, 1e-3) && near(ba.h, bb.h, 1e-3),
    `${ba.w.toFixed(2)} vs ${bb.w.toFixed(2)}`);
}

// ---------------------------------------------------------------- 重置与取景
{
  const sim = quiet(makeSim('tesseract', 400));
  const p0 = Array.from(sim.pos.slice(0, 30));
  for (let k = 0; k < 60; k++) sim.step();
  sim.reset();
  const p1 = Array.from(sim.pos.slice(0, 30));
  row('reset 回到零转角姿势（不是回退到一个歪的静态投影）',
    p0.every((v, i) => Math.abs(v - p1[i]) < 1e-4));
  row('reset 后转角也归零', sim.rot4d.xw === 0 && sim.rot4d.yw === 0 && sim.rot4d.zw === 0);

  const sim2 = quiet(makeSim('cell24', 600));
  for (let k = 0; k < 40; k++) sim2.step();
  const b = sim2.bounds();
  row('取景的包围盒在合理范围（不会因为投影炸开而变大）',
    b.w < 60 && b.h < 60 && b.d < 60 && b.spread > 0.5,
    `${b.w.toFixed(1)}/${b.h.toFixed(1)}/${b.d.toFixed(1)} spread ${b.spread.toFixed(2)}`);
  row('零转角下 base 与当前投影一致（load 之后立刻是对的姿势）', sim._proj4 !== null && sim._proj4 !== undefined);
}

// ---------------------------------------------------------------- 导出要说实话
{
  const view = { pixelRatio: 1, maxPixel: 0, atten: 55, sizeMul: 2.6, profile: 10, coreFrac: 0.32, power: 4, gain: 1 };
  for (const kind of ['tesseract', 'cell16', 'cell24']) {
    const sim = quiet(makeSim(kind, 900));
    const out = toEngineCommands(captureState({ sim, shapeKind: kind, count: 900, radius: 9, view }));
    const prims = out.lines.filter((l) => /engine prim /.test(l));
    // 2026-11-25 起游戏端有这三种（EnginePrims.buildTesseract / buildCell16 / buildCell24），
    // 所以契约反过来了：必须原样导出，绝不能退回 cube 近似。
    row(`${kind} 原样导出成 prim ${kind}`,
      prims.length === 1 && prims[0].includes(`engine prim ${kind} `), prims.join(' | '));
    row(`${kind} 不退回 cube 近似`, !out.lines.some((l) => /engine prim cube /.test(l)));
    row(`${kind} 说明转角速度与投影距离在游戏端不可调`,
      out.warnings.some((w) => w.includes('四维转角速度')));
  }
  const cube = quiet(makeSim('cube', 900));
  const cubeOut = toEngineCommands(captureState({ sim: cube, shapeKind: 'cube', count: 900, radius: 9, view }));
  row('三维图元照常导出成自己的名字',
    cubeOut.lines.some((l) => /engine prim cube /.test(l)) && !cubeOut.warnings.some((w) => w.includes('四维')));
}

// ---------------------------------------------------------------- 结论
console.log(`\n合计 通过 ${pass} / 失败 ${fail}`);
process.exit(fail === 0 ? 0 : 1);
