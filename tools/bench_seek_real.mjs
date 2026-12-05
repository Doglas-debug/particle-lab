// 真实规模的场景 seek 有多慢？前面的基准用的是 200 事件这种极端情况。
import { emptyScene, addLayer, addEvent } from '../src/scene/scene.js';
import { ScenePlayer } from '../src/scene/player.js';

const P = (n, age) => `particlex parameter minecraft:end_rod ~ ~3 ~ 1 1 1 1 0 0 0 -10 10 "s=${n}" 0.05 ${age} null`;

function bench(label, build, target) {
  const scene = emptyScene();
  build(scene);
  const t0 = performance.now();
  const player = new ScenePlayer(scene, { origin: [0, 0, 0], seed: 12345 });
  for (let t = 0; t < target; t++) {
    if (player.finished) break;
    player.step();
  }
  const ms = performance.now() - t0;
  console.log(`${label} → seek ${target}: ${ms.toFixed(1)} ms, ${player.particles.length} 颗, 跑到 tick ${player.tick}`);
}

// 典型：5 条事件、每条几十颗
bench('典型 5 事件 × 40 颗', (s) => {
  const l = addLayer(s);
  for (let i = 0; i < 5; i++) addEvent(l, i * 40, P(40, 120));
}, 300);

// 稍复杂：20 条事件
bench('20 事件 × 50 颗', (s) => {
  const l = addLayer(s);
  for (let i = 0; i < 20; i++) addEvent(l, i * 20, P(50, 120));
}, 400);

// 50 条
bench('50 事件 × 60 颗', (s) => {
  const l = addLayer(s);
  for (let i = 0; i < 50; i++) addEvent(l, i * 8, P(60, 150));
}, 400);

// 200 条（极端）
bench('200 事件 × 2 颗', (s) => {
  const l = addLayer(s);
  for (let i = 0; i < 200; i++) addEvent(l, i * 2, P(2, 20));
}, 400);

// 单条大粒子数
bench('1 事件 × 2000 颗', (s) => {
  const l = addLayer(s);
  addEvent(l, 0, P(2000, 200));
}, 400);
