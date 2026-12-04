// 事件寿命（时间轴生命线）的测试。
//
// 这一层只做「读」——把指令里已经写着的 age 读出来给 UI 画条。所以这里要钉住的是
// 三件容易错的事：
//   1. age 的三种语义（>0 / -1 / 0）不能混：0 不是「活 0 tick」，是「由粒子类型决定」；
//   2. 没有 age 参数的指令（clear-particle / engine *）必须返回 null，而不是瞎猜一个数；
//   3. 改寿命改的是指令本身（age 参数），不是另存字段。

import { test } from 'node:test';
import assert from 'node:assert/strict';

import { eventLifespan, withLifespan, sceneReach } from '../src/scene/lifespan.js';
import { emptyScene, addLayer, addEvent } from '../src/scene/scene.js';

const P = 'particlex parameter minecraft:end_rod ~ ~3 ~ 1 1 1 1 0 0 0 -10 10 "s=3" 0.05';
const N = 'particlex normal minecraft:end_rod ~ ~3 ~ 1 1 1 1 0 0 0 1 1 1 20';

test('age > 0：条长就是 age', () => {
  const s = eventLifespan(`${P} 40 null`);
  assert.equal(s.ticks, 40);
  assert.equal(s.age, 40);
  assert.equal(s.infinite, false);
  assert.equal(s.streaming, false);
});

test('age = -1 是无限，不是「活 -1」', () => {
  const s = eventLifespan(`${P} -1 null`);
  assert.equal(s.infinite, true);
  assert.equal(s.age, -1);
});

test('age = 0 交给粒子类型，不返回 0', () => {
  // end_rod 的寿命是 60..71（EndRodParticle 构造器），画条取上界
  const s = eventLifespan(`${P} 0 null`);
  assert.ok(s, 'age=0 也该有寿命信息');
  assert.equal(s.age, 0);
  assert.equal(s.ticks, 71, `end_rod 的上界应是 71，实际 ${s.ticks}`);
  assert.ok(s.source.includes('end_rod'), s.source);
});

test('没有 age 参数的指令返回 null（不猜）', () => {
  assert.equal(eventLifespan('particlex clear-particle'), null);
  assert.equal(eventLifespan('particlex engine ring 200 0.6'), null);
  assert.equal(eventLifespan('这不是一条指令'), null);
  assert.equal(eventLifespan(''), null);
});

test('逐刻家族标 streaming（边生成边活，不是同批粒子活那么久）', () => {
  const s = eventLifespan('particlex tick-parameter minecraft:end_rod ~ ~3 ~ 1 1 1 1 0 0 0 -10 10 "s=3" 0.05 10 30 null');
  assert.equal(s.streaming, true);
  assert.equal(s.ticks, 30);
});

test('withLifespan 改的是指令里的 age', () => {
  const out = withLifespan(`${P} 40 null`, 120);
  assert.ok(out.includes(' 120 null'), out);
  assert.equal(eventLifespan(out).ticks, 120);
});

test('withLifespan 支持 -1（无限）并夹住更小的负数', () => {
  assert.equal(eventLifespan(withLifespan(`${P} 40 null`, -1)).infinite, true);
  // -5 会被夹成 -1：模组只认 -1，-5 会被当成 0（走粒子类型默认），方向正好相反
  const clamped = withLifespan(`${P} 40 null`, -5);
  assert.equal(eventLifespan(clamped).age, -1);
});

test('withLifespan 对没有 age 的指令返回 null', () => {
  assert.equal(withLifespan('particlex clear-particle', 100), null);
});

test('sceneReach 把寿命算进轴长，但无限寿命不算', () => {
  const scene = emptyScene();
  const layer = addLayer(scene);
  addEvent(layer, 10, `${P} 50 null`);
  assert.equal(sceneReach(scene), 60);

  const s2 = emptyScene();
  const l2 = addLayer(s2);
  addEvent(l2, 0, `${P} -1 null`);
  assert.equal(sceneReach(s2), 0, '无限寿命不该把轴撑到无穷');
});

test('sceneReach 跳过静音图层（与预览一致）', () => {
  const scene = emptyScene();
  const layer = addLayer(scene);
  addEvent(layer, 0, `${P} 100 null`);
  layer.muted = true;
  assert.equal(sceneReach(scene), 0);
});

test('normal 家族带 age 时也能读出来', () => {
  const s = eventLifespan(`${N} 35`);
  assert.equal(s.ticks, 35);
  // 不写 age 时 normal 家族没有 age 参数，返回 null（不是 0）
  assert.equal(eventLifespan(N), null);
});
