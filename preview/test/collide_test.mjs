// 碰撞判据（第三版）：把「漏底」和「无限滑行」都纳入判据。
//
// 用法：node preview/test/collide_test.mjs
//
// 六条判据：
//   1. 关碰撞时 y 会一直往下穿（对照，证明重力真的在作用）
//   2. 开碰撞时最低点不低于 groundY（不穿地）
//   3. 开碰撞时 hits > 0（真的撞了）
//   4. scatter 越大、撞后的水平散布越大（散开确实由 scatter 控制）
//   5. 落地后水平跨度会停下来（不无限滑行）—— 120 秒与 60 秒的跨度差 < 5%
//   6. friction 越大越早停 —— friction 0 会一直滑
//
// 注意：spread 一律取「运行结束那一刻」的值，不要只取 20/60/120 秒的采样点，
// 否则短时长的运行（6 秒）会取不到采样而返回 0（第一版就是这么错的）。
import { Sim } from '../sim.js';
import { buildShape, defaultField } from '../forces.js';

const TICK = 20;

function spreadOf(sim) {
  let sx = 0;
  let sz = 0;
  for (let i = 0; i < sim.count; i++) {
    sx += sim.pos[i * 3] * sim.pos[i * 3];
    sz += sim.pos[i * 3 + 2] * sim.pos[i * 3 + 2];
  }
  return Math.sqrt(sx / sim.count + sz / sim.count);
}

function run(overrides, seconds, count = 600, radius = 3, sampleAt = null) {
  const sim = new Sim();
  sim.load(buildShape('shell', count, radius), 'shell', radius);
  sim.spinEnabled = false;
  Object.assign(sim.field, defaultField(), {
    gravity: 0.02,
    drag: 0.998,
    groundY: -6,
    bounce: 0.45,
    scatter: 0.35,
    contactFriction: 0.55,
  }, overrides);
  const ticks = Math.round(seconds * TICK);
  const marks = {};
  let minY = Infinity;
  for (let t = 0; t < ticks; t++) {
    sim.step();
    for (let i = 0; i < sim.count; i++) {
      const v = sim.pos[i * 3 + 1];
      if (v < minY) minY = v;
    }
    const sec = (t + 1) / TICK;
    if (sampleAt && sampleAt.includes(sec)) {
      marks[sec] = spreadOf(sim);
    }
  }
  return { minY, hits: sim.hits, spread: spreadOf(sim), marks };
}

const off = run({ collideOn: false }, 6);
const on = run({ collideOn: true }, 6);
const noScatter = run({ collideOn: true, scatter: 0 }, 6);
const long = run({ collideOn: true }, 120, 600, 3, [20, 60, 120]);
const ice = run({ collideOn: true, contactFriction: 0 }, 60, 600, 3, [20, 60]);

const pass1 = off.minY < -10;
const pass2 = on.minY >= -6.001;
const pass3 = on.hits > 0;
const pass4 = on.spread > noScatter.spread * 1.05;
const stopRatio = long.marks[120] / long.marks[60];
const pass5 = stopRatio < 1.05;
const iceRatio = ice.marks[60] / ice.marks[20];
const pass6 = iceRatio > stopRatio * 1.2;

console.log('=== 碰撞判据 ===');
console.log(`1 关碰撞会穿地      minY=${off.minY.toFixed(2)}  hits=${off.hits}                ${pass1 ? 'PASS' : 'FAIL'}`);
console.log(`2 开碰撞不穿地      minY=${on.minY.toFixed(3)}  (地面 -6)                  ${pass2 ? 'PASS' : 'FAIL'}`);
console.log(`3 开碰撞真撞了      hits=${on.hits}                                    ${pass3 ? 'PASS' : 'FAIL'}`);
console.log(`4 散开随 scatter    scatter0.35 spread=${on.spread.toFixed(2)}  scatter0 spread=${noScatter.spread.toFixed(2)}  ${pass4 ? 'PASS' : 'FAIL'}`);
console.log(`5 落地会停下来      20s=${long.marks[20].toFixed(2)} 60s=${long.marks[60].toFixed(2)} 120s=${long.marks[120].toFixed(2)}  比值=${stopRatio.toFixed(4)}  ${pass5 ? 'PASS' : 'FAIL'}`);
console.log(`6 摩擦参数起作用    friction0: 20s=${ice.marks[20].toFixed(2)} 60s=${ice.marks[60].toFixed(2)} 比值=${iceRatio.toFixed(3)}   ${pass6 ? 'PASS' : 'FAIL'}`);

const allPass = pass1 && pass2 && pass3 && pass4 && pass5 && pass6;
console.log(allPass ? '\n全部通过' : '\n有判据未通过');
process.exit(allPass ? 0 : 1);
