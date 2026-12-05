// 对比：每次 seek 都从 0 重跑 vs 从最近存档接着跑。
import { ScenePlayer } from '../src/scene/player.js';

const CMD = 'particlex normal minecraft:end_rod ~ ~3 ~ 1 1 1 1 0 0 0 1 1 1 20 0 null 1.0 null';

function makeScene(nEvents, perEvent) {
  const events = [];
  for (let i = 0; i < nEvents; i++) {
    events.push({ tick: i * 2, command: CMD.replace('1 1 1 20', `${perEvent} ${perEvent} ${perEvent} 20`) });
  }
  return { version: 1, layers: [{ id: 'L1', name: 'A', color: '#4ea6ff', muted: false, events }] };
}

function seekCold(scene, target) {
  const p = new ScenePlayer(scene, { seed: 12345, origin: [0, 0, 0] });
  let n = 0;
  while (p.tick < target) {
    if (p.pending) break;
    if (p.finished) break;
    p.step(); n++;
  }
  return { player: p, steps: n };
}

function seekWarm(scene, target, step = 30) {
  const p = new ScenePlayer(scene, { seed: 12345, origin: [0, 0, 0] });
  const keys = new Map();
  let n = 0;
  // 第一次冷跑到目标，沿途存档
  while (p.tick < target) {
    if (p.finished) break;
    p.step(); n++;
    if (p.tick % step === 0) { const s = p.snapshot(); if (s) keys.set(p.tick, s); }
  }
  const first = n;
  // 第二次：用存档
  let hit = null;
  for (const [t, s] of keys) if (t <= target && (hit === null || t > hit[0])) hit = [t, s];
  const q = new ScenePlayer(scene, { seed: 12345, origin: [0, 0, 0] });
  let m = 0;
  if (hit) { q.restore(hit[1]); }
  while (q.tick < target) { if (q.finished) break; q.step(); m++; }
  return { first, second: m, hitAt: hit ? hit[0] : null, particles: q.particles.length };
}

const cases = [[50, 60], [200, 2], [200, 40]];
for (const [nEv, per] of cases) {
  const scene = makeScene(nEv, per);
  const t0 = performance.now();
  const cold = seekCold(scene, 400);
  const t1 = performance.now();
  const warm = seekWarm(scene, 400);
  // 末态粒子数会是 0：age=20 的粒子跑到 tick 400 早死光了。基准只关心耗时，
  // 正确性由 test/snapshot_test.mjs 保证（那里用逐位指纹比对）。
  console.log(`${nEv} 事件×每批 ${per} 颗 | 冷跑 ${cold.steps} 步 ${(t1 - t0).toFixed(1)}ms `
    + `| 存档续跑 ${warm.second} 步（命中 t${warm.hitAt}）`);
}
