// seek 成本的基准：先量，再决定优化哪里。
//
// 两条假设要分开验：
//   1. 「事件多」时每 tick 都要 flatten + sort 一遍，成本是 O(tick × 事件数 log)；
//   2. 「粒子多」时每 tick 要 tick 每个粒子，成本是 O(tick × 粒子数)。
// 两种成本的解法完全不同：前者只需缓存扁平列表，后者才需要快照。

import { emptyScene, addLayer, addEvent } from '../src/scene/scene.js';
import { ScenePlayer } from '../src/scene/player.js';

const P = (n, age) => `particlex parameter minecraft:end_rod ~ ~3 ~ 1 1 1 1 0 0 0 -10 10 "s=${n}" 0.05 ${age} null`;

function timeSeek(scene, target) {
  const t0 = performance.now();
  const player = new ScenePlayer(scene, { origin: [0, 0, 0], seed: 12345 });
  for (let t = 0; t < target; t++) {
    if (player.finished) break;
    player.step();
  }
  return { ms: performance.now() - t0, particles: player.particles.length, tick: player.tick };
}

// A. 事件多、粒子少：200 条事件铺在 0..400 tick
{
  const scene = emptyScene();
  const layer = addLayer(scene);
  for (let i = 0; i < 200; i++) addEvent(layer, i * 2, P(2, 20));
  console.log('A 200 事件 / 每 tick 2 颗 → seek 400:', timeSeek(scene, 400));
}

// B. 事件少、粒子多：3 条事件各 300 颗，寿命 200
{
  const scene = emptyScene();
  const layer = addLayer(scene);
  addEvent(layer, 0, P(300, 200));
  addEvent(layer, 10, P(300, 200));
  addEvent(layer, 20, P(300, 200));
  console.log('B 3 事件 / 900 颗 → seek 400:', timeSeek(scene, 400));
}

// C. 两者都多：200 事件 × 每 tick 200 颗
{
  const scene = emptyScene();
  const layer = addLayer(scene);
  for (let i = 0; i < 200; i++) addEvent(layer, i * 2, P(50, 60));
  console.log('C 200 事件 / 每 tick 50 颗 → seek 400:', timeSeek(scene, 400));
}

// D. 空场景跑 400 tick（纯循环开销）
{
  const scene = emptyScene();
  addLayer(scene);
  console.log('D 空场景 → seek 400:', timeSeek(scene, 400));
}
