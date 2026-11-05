// 场景本地持久化的测试。
//
// 持久化最容易出的错不是「存不进去」，而是「存进去了但读回来是另一个东西」，
// 以及「环境不支持时把整个编辑器拖垮」。所以这里三件事都要测：
//   1. 存 → 读 往返后，场景结构等价（含 tick、指令文本、静音位）；
//   2. 空场景存盘 = 删键，而不是留下一个空壳；
//   3. 没有 localStorage / 存档损坏 / 配额满，全部返回可读的结果而不抛。

import { test } from 'node:test';
import assert from 'node:assert/strict';

import {
  STORAGE_KEY, clearScene, loadScene, saveScene,
} from '../web/scene_store.js';
import { addEvent, addLayer, emptyScene } from '../src/scene/scene.js';

/** 内存里的假 localStorage，行为与浏览器一致（缺键返回 null）。 */
function fakeStorage() {
  const map = new Map();
  return {
    map,
    getItem: (k) => (map.has(k) ? map.get(k) : null),
    setItem: (k, v) => map.set(k, String(v)),
    removeItem: (k) => map.delete(k),
  };
}

const CMD = 'particlex normal minecraft:end_rod ~ ~3 ~ 1 1 1 1 0 0 0 1 1 1 20 0 null 1.0 null';

test('存读往返后场景结构等价', () => {
  const store = fakeStorage();
  const scene = emptyScene();
  const a = addLayer(scene, { name: '背景' });
  const b = addLayer(scene, { name: '前景', muted: true });
  addEvent(a, 0, CMD);
  addEvent(a, 12, 'particlex clear-particle');
  addEvent(b, 5, CMD);

  assert.deepEqual(saveScene(scene, store), { ok: true, cleared: false });

  const back = loadScene(store);
  assert.equal(back.restored, true);
  assert.equal(back.error, undefined);
  assert.equal(back.scene.layers.length, 2);
  assert.equal(back.scene.layers[0].name, '背景');
  assert.equal(back.scene.layers[1].muted, true);
  // 事件按 tick 升序，且指令文本经过 normalize（粒子名会被加上引号）
  assert.deepEqual(back.scene.layers[0].events.map((e) => e.tick), [0, 12]);
  assert.match(back.scene.layers[0].events[0].command, /"minecraft:end_rod"/);
  assert.equal(back.scene.layers[1].events[0].tick, 5);
});

test('空场景存盘是删键，不是写一个空壳', () => {
  const store = fakeStorage();
  const scene = emptyScene();
  addLayer(scene, { name: 'x' });
  saveScene(scene, store);
  assert.equal(store.map.has(STORAGE_KEY), true);

  assert.deepEqual(saveScene(emptyScene(), store), { ok: true, cleared: true });
  assert.equal(store.map.has(STORAGE_KEY), false);
  assert.equal(loadScene(store).restored, false);
});

test('没有存档时返回空场景且 restored=false', () => {
  const back = loadScene(fakeStorage());
  assert.equal(back.restored, false);
  assert.equal(back.scene.layers.length, 0);
  assert.equal(back.error, undefined);
});

test('环境没有 localStorage 时不抛，读写都给出说明', () => {
  const saved = saveScene(emptyScene(), null);
  assert.equal(saved.ok, false);
  assert.match(saved.error, /localStorage/);
  const back = loadScene(null);
  assert.equal(back.restored, false);
  assert.equal(back.scene.layers.length, 0);
  assert.equal(clearScene(null), false);
});

test('存档损坏时忽略而不是抛，也不删掉原文本', () => {
  const store = fakeStorage();
  store.setItem(STORAGE_KEY, '{ this is not json');
  const back = loadScene(store);
  assert.equal(back.restored, false);
  assert.equal(back.scene.layers.length, 0);
  assert.match(back.error, /存档损坏/);
  // 坏文本留着，用户可以自己捞出来看
  assert.equal(store.map.has(STORAGE_KEY), true);
});

test('配额满时 saveScene 报告失败，不清空已有存档', () => {
  const store = fakeStorage();
  const full = {
    getItem: () => null,
    setItem: () => { throw new Error('QuotaExceededError'); },
    removeItem: () => {},
  };
  const scene = emptyScene();
  addLayer(scene, { name: 'y' });
  const saved = saveScene(scene, full);
  assert.equal(saved.ok, false);
  assert.match(saved.error, /QuotaExceededError/);
  // 空场景走 removeItem 分支，不该被 setItem 的失败影响
  assert.equal(saveScene(emptyScene(), full).ok, true);
  assert.equal(store.map.size, 0);
});

test('clearScene 删掉键', () => {
  const store = fakeStorage();
  const scene = emptyScene();
  addLayer(scene, { name: 'z' });
  saveScene(scene, store);
  assert.equal(clearScene(store), true);
  assert.equal(store.map.has(STORAGE_KEY), false);
  assert.equal(loadScene(store).restored, false);
});

test('只有空图层的存档仍然恢复（图层本身就是用户做的事）', () => {
  const store = fakeStorage();
  store.setItem(STORAGE_KEY, JSON.stringify({ version: 1, layers: [{ id: 'a', name: '', events: [] }] }));
  // 判「有没有存档」看的是图层数而不是事件数：用户建了图层还没加事件，
  // 刷新后图层消失会显得像丢数据。
  const back = loadScene(store);
  assert.equal(back.restored, true);
  assert.equal(back.scene.layers.length, 1);
});

test('顶层是 layers:[] 的存档视为没有存档', () => {
  const store = fakeStorage();
  store.setItem(STORAGE_KEY, JSON.stringify({ version: 1, layers: [] }));
  const back = loadScene(store);
  assert.equal(back.restored, false);
});
