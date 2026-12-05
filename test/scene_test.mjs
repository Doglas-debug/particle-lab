// Scene 文档与场景播放器的测试。
//
// 三件事必须成立，否则「多图层 + 时间轴」只是个说法：
//   1. 文档 ⇄ 指令 是双向的：存进去的指令经过 normalize 之后还能解析、还能打回同样文本；
//   2. 时间轴真的按 tick 触发：tick 0 的指令不能在 tick 20 才出现；
//   3. clear-particle 清的是全部组，不是只清自己那一层。

import { test } from 'node:test';
import assert from 'node:assert/strict';

import {
  emptyScene, addLayer, addEvent, normalizeScene, validateScene,
  sceneDuration, sceneStats, toMcfunctions, toPlaybackFunction, sceneToJSON, sceneFromJSON,
  setEventShape, eventShape,
} from '../src/scene/scene.js';
import { ScenePlayer, sceneBounds } from '../src/scene/player.js';

const CMD_BALL = 'particlex parameter minecraft:end_rod ~ ~3 ~ 1 1 1 1 0 0 0 -10.0 10.0 "s=3;x=s*sin(t)^3/100;y=s/3*cos(t)^3/100" 0.05 10 null';
const CMD_RING = 'particlex polar-parameter minecraft:end_rod ~ ~3 ~ 1 0 0 1 0 0 0 0 6.28 "x=3*cos(t);y=0;z=3*sin(t)" 0.2 10 null';
const CMD_NORMAL = 'particlex normal minecraft:end_rod ~ ~3 ~ 1 1 1 1 0 0 0 1 1 1 20 0 null 1.0 null';

test('空场景与图层增删', () => {
  const scene = emptyScene();
  assert.equal(scene.layers.length, 0);
  const a = addLayer(scene, { name: '背景' });
  const b = addLayer(scene, {});
  assert.equal(a.name, '背景');
  assert.equal(b.name, '图层 2');
  assert.notEqual(a.color, b.color);
  assert.equal(sceneStats(scene).layers, 2);
});

test('事件按 tick 升序插入，同 tick 保持插入顺序', () => {
  const scene = emptyScene();
  const layer = addLayer(scene);
  addEvent(layer, 40, CMD_NORMAL);
  addEvent(layer, 10, CMD_NORMAL);
  addEvent(layer, 10, CMD_RING);
  addEvent(layer, 0, CMD_BALL);
  assert.deepEqual(layer.events.map((e) => e.tick), [0, 10, 10, 40]);
  // 同 tick 的两条：先插的在前（tick 0 的那条插进来后把这对挤到了 1、2 位）
  assert.ok(layer.events[1].command.includes('normal'), `实际：${layer.events[1].command}`);
  assert.ok(layer.events[2].command.includes('polar-parameter'), `实际：${layer.events[2].command}`);
  assert.equal(sceneDuration(scene), 40);
});

test('normalizeScene 让指令规范化且仍可解析', () => {
  const scene = emptyScene();
  const layer = addLayer(scene);
  // 老指令 + 多余空格 + 0. 这种写法
  addEvent(layer, 0, 'particleex  normal  minecraft:end_rod ~ ~1 ~ 1 1 1 1 0 0 0 1 1 1 20 0 null 1.0 null');
  const out = normalizeScene(scene);
  const text = out.layers[0].events[0].command;
  assert.ok(text.startsWith('particlex normal'), `规范化后应以 particlex 开头，实际：${text}`);
  assert.ok(!text.includes('particleex'));
  const { ok, errors } = validateScene(out);
  assert.equal(ok, 1);
  assert.equal(errors.length, 0);
});

test('validateScene 能定位坏指令而不抛', () => {
  const scene = emptyScene();
  const layer = addLayer(scene, { name: '坏层' });
  addEvent(layer, 5, 'particlex normal minecraft:end_rod ~ ~1 ~ 1 1 1 1 0 0 0 1 1 1 20 0 null 1.0 null');
  addEvent(layer, 9, 'particlex 不存在的子命令');
  const { ok, errors } = validateScene(scene);
  assert.equal(ok, 1);
  assert.equal(errors.length, 1);
  assert.equal(errors[0].layerName, '坏层');
  assert.equal(errors[0].tick, 9);
});

test('时间轴按 tick 触发：tick 0 的指令在第一步就出现', () => {
  const scene = emptyScene();
  const layer = addLayer(scene);
  addEvent(layer, 0, CMD_NORMAL);
  addEvent(layer, 5, CMD_NORMAL);

  const player = new ScenePlayer(scene);
  assert.equal(player.running.length, 0, '还没推进时不该有任何仿真');

  player.step(); // tick 0 → 触发第一条
  assert.equal(player.running.length, 1, 'tick 0 的指令应当已经触发');
  assert.equal(player.fired.size, 1);

  for (let i = 0; i < 4; i++) player.step(); // tick 1..4
  assert.equal(player.running.length, 1, 'tick 5 之前不该有第二条');

  player.step(); // tick 5 → 触发第二条
  assert.equal(player.fired.size, 2);
  assert.ok(player.running.length >= 1);
});

test('clear-particle 清掉所有图层已跑起来的仿真', () => {
  const scene = emptyScene();
  const a = addLayer(scene, { name: 'A' });
  const b = addLayer(scene, { name: 'B' });
  addEvent(a, 0, CMD_NORMAL);
  addEvent(b, 0, CMD_RING);
  addEvent(a, 2, 'particlex clear-particle');

  const player = new ScenePlayer(scene);
  player.step(); // tick 0：两个仿真起来
  assert.equal(player.running.length, 2);
  player.step(); // tick 1
  player.step(); // tick 2：清除
  assert.equal(player.running.length, 0, 'clear-particle 必须清掉全部，而不是只清自己那层');
  assert.equal(player.control, 'clearParticle');
});

test('group remove 只清那个组名的仿真，别的组不受影响', () => {
  // 建筑装饰的编排里「同一个组名重新生成一次」是最常见的写法：先清掉旧的一层，
  // 再换新参数。以前这条指令落到 createSimulation 里被当成空指令吞掉，预览里
  // 旧粒子还在、与新的一层叠在一起——不报错，只是画面和游戏里对不上。
  const scene = emptyScene();
  const a = addLayer(scene, { name: 'A' });
  // 注意：CMD_RING 原文末尾只有 speedExpression，缺 speedStep 与 group 两个参数。
  // 直接接 ' core' 会被当成 speedStep 去解析而报 Expected double，
  // 所以这里把两个都补上。
  addEvent(a, 0, CMD_RING + ' 1.0 core');
  // CMD_NORMAL 已经是完整的（末尾那个 null 就是 group），只需把组名换掉。
  addEvent(a, 0, CMD_NORMAL.replace(/ null$/, ' glow'));
  addEvent(a, 2, 'particlex group remove core');

  const player = new ScenePlayer(scene);
  player.step(); // tick 0：两个仿真起来
  assert.equal(player.running.length, 2);
  player.step(); // tick 1
  player.step(); // tick 2：清 core
  assert.equal(player.running.length, 1, 'group remove core 只该清掉 core，glow 要留着');
  assert.ok(String(player.running[0].command).includes('glow'), '留下的应该是 glow 那条');
});

test('group remove 能清掉挂在多个组名上的仿真', () => {
  // `engine_core|engine_all` 这种写法是「部件挂独立组名 + 公共组名」的实现方式，
  // 一键清整栋楼就靠它。语义照抄模组：按 `|` 拆开，任一命中即清。
  const scene = emptyScene();
  const a = addLayer(scene, { name: 'A' });
  addEvent(a, 0, CMD_RING + ' 1.0 "engine_core|engine_all"');
  addEvent(a, 0, CMD_NORMAL.replace(/ null$/, ' engine_all'));
  addEvent(a, 2, 'particlex group remove engine_all');

  const player = new ScenePlayer(scene);
  player.step();
  assert.equal(player.running.length, 2);
  player.step();
  player.step();
  assert.equal(player.running.length, 0, '两个都挂了 engine_all，都该被清掉');
});

test('静音图层不参与播放', () => {  const scene = emptyScene();
  const a = addLayer(scene, { name: 'A' });
  const b = addLayer(scene, { name: 'B' });
  addEvent(a, 0, CMD_NORMAL);
  addEvent(b, 0, CMD_NORMAL);
  b.muted = true;
  const player = new ScenePlayer(scene);
  player.step();
  assert.equal(player.running.length, 1);
  assert.equal(player.running[0].layerName, 'A');
});

test('多图层粒子会合并到同一个粒子列表里', () => {
  const scene = emptyScene();
  const a = addLayer(scene);
  const b = addLayer(scene);
  addEvent(a, 0, CMD_NORMAL);
  addEvent(b, 0, CMD_NORMAL);
  const player = new ScenePlayer(scene);
  player.step();
  const total = player.running.reduce((n, r) => n + r.particles.length, 0);
  assert.ok(total > 0, '两条 normal 应该都有粒子');
  assert.equal(player.particles.length, total, '合并列表的长度应等于各仿真之和');
});

test('sceneBounds 给出整条时间线的包围盒', async () => {
  const scene = emptyScene();
  const layer = addLayer(scene);
  addEvent(layer, 0, CMD_NORMAL);
  const box = await sceneBounds(scene, { maxTicks: 60 });
  assert.ok(box, '应当算出包围盒');
  assert.ok(box.min[0] <= box.max[0]);
  assert.ok(Number.isFinite(box.min[0]));
});

test('toMcfunctions 一个图层一个文件，按 tick 分组', () => {
  const scene = emptyScene();
  const a = addLayer(scene, { name: '开场' });
  addEvent(a, 0, CMD_NORMAL);
  addEvent(a, 0, CMD_RING);
  addEvent(a, 20, CMD_BALL);
  const files = toMcfunctions(scene);
  assert.equal(files.length, 1);
  assert.equal(files[0].name, '开场.mcfunction');
  const body = files[0].body;
  assert.ok(body.includes('# tick 0'));
  assert.ok(body.includes('# tick 20'));
  // 两条 tick 0 的指令都要在，且**不带前导斜杠** —— mcfunction 的行首不认 `/`，
  // 带了会整行「Unknown or invalid command」，那个函数文件直接加载失败。
  assert.equal((body.match(/^particlex /gm) || []).length, 3);
  assert.equal((body.match(/^\//gm) || []).length, 0, 'mcfunction 行首不能有斜杠');
});

test('事件里写了斜杠也会被去掉', () => {
  const scene = emptyScene();
  const a = addLayer(scene, { name: 'L' });
  addEvent(a, 0, '/particlex normal minecraft:end_rod ~ ~ ~ 1 1 1 1 0 0 0 0.5 0.5 0.5 10 40 "null" 1.0 null');
  const body = toMcfunctions(scene)[0].body;
  assert.ok(body.includes('\nparticlex normal '), '应当去掉前导斜杠');
  assert.equal((body.match(/^\//gm) || []).length, 0);
});

test('文件名里的非法字符会被替换', () => {
  const scene = emptyScene();
  const a = addLayer(scene, { name: 'a/b:c*d' });
  addEvent(a, 0, CMD_NORMAL);
  const files = toMcfunctions(scene);
  assert.equal(files[0].name, 'a_b_c_d.mcfunction');
});

test('sceneToJSON / sceneFromJSON 往返不丢东西', () => {
  const scene = emptyScene();
  const a = addLayer(scene, { name: 'A', color: '#123456' });
  addEvent(a, 3, CMD_NORMAL);
  addEvent(a, 7, CMD_RING);
  const json = sceneToJSON(scene);
  const back = sceneFromJSON(JSON.parse(json));
  assert.equal(back.layers.length, 1);
  assert.equal(back.layers[0].name, 'A');
  assert.equal(back.layers[0].color, '#123456');
  assert.deepEqual(back.layers[0].events.map((e) => e.tick), [3, 7]);
  // 再存一次应该逐字相同（稳定）
  assert.equal(sceneToJSON(back), json);
});

test('sceneFromJSON 对坏数据宽容', () => {
  const back = sceneFromJSON({ layers: [{ name: 'X', events: [{ tick: -5, command: '  ' }, null, 'nope'] }] });
  assert.equal(back.layers.length, 1);
  assert.equal(back.layers[0].events.length, 1, '只有带 command 的对象才保留');
  assert.equal(back.layers[0].events[0].tick, 0, '负 tick 会被夹到 0');
});

test('场景里编译失败的表达式不会让播放器抛异常', () => {
  const scene = emptyScene();
  const layer = addLayer(scene);
  addEvent(layer, 0, 'particlex parameter minecraft:end_rod ~ ~1 ~ 1 1 1 1 0 0 0 -1 1 "这不是表达式" 0.1 10 null');
  const player = new ScenePlayer(scene);
  assert.doesNotThrow(() => player.step());
  assert.ok(player.errors.length > 0 || player.running.length === 1);
});

test('toPlaybackFunction 按帧守卫，同帧按图层顺序执行', () => {
  const scene = emptyScene();
  const a = addLayer(scene, { name: 'A' });
  const b = addLayer(scene, { name: 'B' });
  addEvent(a, 0, CMD_NORMAL);
  addEvent(b, 0, '/particlex pop minecraft:end_rod ~ ~3 ~ 10');
  addEvent(a, 20, CMD_BALL);
  const { name, body } = toPlaybackFunction(scene);
  assert.equal(name, 'playback.mcfunction');
  // 每条指令都带守卫，且帧号对得上
  assert.ok(body.includes('execute if score #frame pl_scene matches 0 run particlexs run @a particlex normal'));
  assert.ok(body.includes('execute if score #frame pl_scene matches 20 run particlexs run @a particlex parameter'));
  // 客户端指令必须过 particlexs 桥，否则挂进 tick.json 在服务端是「未知指令」
  assert.equal((body.match(/run particlex /g) || []).length, 0, '不能裸调 particlex');
  assert.ok(toPlaybackFunction(scene, { target: '@p' }).body.includes('particlexs run @p particlex'));
  // 同帧顺序 = 图层顺序（A 在 B 前面），且前导斜杠被去掉
  const zero = body.split('# tick 0')[1].split('# tick 20')[0];
  assert.ok(zero.indexOf('particlex normal') < zero.indexOf('particlex pop'));
  assert.equal((body.match(/^\//gm) || []).length, 0, 'mcfunction 行首不能有斜杠');
  // 循环：放完最后一帧复位到 0
  assert.ok(body.includes('scoreboard objectives add pl_scene dummy'));
  assert.ok(body.includes('execute if score #frame pl_scene matches 21.. run scoreboard players set #frame pl_scene 0'));
});

test('toPlaybackFunction 只播一次时走到最后一帧后停住', () => {
  const scene = emptyScene();
  const a = addLayer(scene);
  addEvent(a, 0, CMD_NORMAL);
  addEvent(a, 20, CMD_BALL);
  const body = toPlaybackFunction(scene, { loop: false }).body;
  assert.equal(body.includes('matches 21..'), false, '只播一次不能有循环复位');
  // 计数器在 20 之后加一变成 21，不再命中任何 `matches <tick>`，于是自然停住
  assert.ok(body.includes('matches ..20 run scoreboard players add #frame pl_scene 1'));
});

test('toPlaybackFunction 跳过静音图层，与预览一致', () => {
  const scene = emptyScene();
  const a = addLayer(scene, { name: '响的' });
  const b = addLayer(scene, { name: '静音的' });
  addEvent(a, 0, CMD_NORMAL);
  addEvent(b, 0, CMD_BALL);
  b.muted = true;
  const body = toPlaybackFunction(scene).body;
  assert.ok(body.includes('particlex normal'));
  assert.equal(body.includes('particlex parameter'), false, '静音层的指令不该进回放');
});

test('toPlaybackFunction 对空场景与自定义 objective 宽容', () => {
  const scene = emptyScene();
  const body = toPlaybackFunction(scene, { objective: 'pl_act2', holder: '#t' }).body;
  assert.ok(body.includes('scoreboard objectives add pl_act2 dummy'));
  assert.ok(body.includes('scoreboard players add #t pl_act2 0'));
  assert.equal((body.match(/# tick /g) || []).length, 0, '没有事件就没有帧');
  assert.equal((body.match(/run particlex/g) || []).length, 0);
  assert.equal((body.match(/^\/+/gm) || []).length, 0);
});

// ── 事件旁注：形状 + 参数快照 ────────────────────────────────────────
//
// 为什么要有这一块：参数没法从指令反解（数字被 fmt 六位小数、点数是
// quantizedPoints 定点迭代出来的，70% 的参数根本不以字面出现），所以想
// 「点中一条事件就调它的参数」，只能在生成时把参数留一份旁注。
// 旁注不是第二份真值：command 一旦被改（手改指令、拖条尾改寿命），stamp
// 对不上就整块作废，宁可回落到默认值也不显示一组错的数值。

test('旁注：写进去能原样读出来', () => {
  const scene = emptyScene();
  const layer = addLayer(scene, { name: 'A' });
  const ev = addEvent(layer, 0, CMD_BALL);
  assert.equal(setEventShape(ev, { id: 'sphere', values: { radius: 5, count: 2000 } }), true);

  const side = eventShape(ev);
  assert.equal(side.id, 'sphere');
  assert.deepEqual(side.values, { radius: 5, count: 2000 });
  assert.equal(typeof side.stamp, 'string');
  assert.ok(side.stamp.length > 0);
});

test('旁注：command 被改过就作废', () => {
  const scene = emptyScene();
  const layer = addLayer(scene, { name: 'A' });
  const ev = addEvent(layer, 0, CMD_BALL);
  setEventShape(ev, { id: 'sphere', values: { radius: 5 } });
  assert.ok(eventShape(ev), '没改之前应该还在');

  ev.command = CMD_RING;
  assert.equal(eventShape(ev), null, 'command 换了，旁注必须失效');
});

test('旁注：只是数值格式不同不算改（规范化幂等）', () => {
  const scene = emptyScene();
  const layer = addLayer(scene, { name: 'A' });
  const ev = addEvent(layer, 0, CMD_BALL);
  setEventShape(ev, { id: 'sphere', values: { radius: 5 } });

  // 同一个命令换个写法（多空格、整数写成 1.0）经规范化后文本相同。
  ev.command = CMD_BALL.replace(/ 1 /g, ' 1.0 ');
  assert.ok(eventShape(ev), '规范化后文本没变，旁注不该失效');
});

test('旁注：null 是删除', () => {
  const scene = emptyScene();
  const layer = addLayer(scene, { name: 'A' });
  const ev = addEvent(layer, 0, CMD_BALL);
  setEventShape(ev, { id: 'sphere', values: {} });
  assert.equal(setEventShape(ev, null), false);
  assert.equal(ev.shape, undefined);
  assert.equal(eventShape(ev), null);
});

test('旁注：values 只留能存 JSON 的标量', () => {
  const scene = emptyScene();
  const layer = addLayer(scene, { name: 'A' });
  const ev = addEvent(layer, 0, CMD_BALL);
  setEventShape(ev, {
    id: 'sphere',
    values: { a: 1, b: 'x', c: true, d: NaN, e: Infinity, f: { nested: 1 }, g: null },
  });
  assert.deepEqual(eventShape(ev).values, { a: 1, b: 'x', c: true });
});

test('旁注：没有 id 就不写', () => {
  const scene = emptyScene();
  const layer = addLayer(scene, { name: 'A' });
  const ev = addEvent(layer, 0, CMD_BALL);
  assert.equal(setEventShape(ev, { values: { radius: 5 } }), false);
  assert.equal(ev.shape, undefined);
});

test('旁注：跟着场景存档一起往返，序列化稳定', () => {
  const scene = emptyScene();
  const layer = addLayer(scene, { name: 'A' });
  const ev = addEvent(layer, 10, CMD_BALL);
  setEventShape(ev, { id: 'sphere', values: { radius: 5, count: 2000 } });

  const json = sceneToJSON(scene);
  const back = sceneFromJSON(JSON.parse(json));
  const side = eventShape(back.layers[0].events[0]);
  assert.ok(side, '存档读回来旁注还得在');
  assert.equal(side.id, 'sphere');
  assert.deepEqual(side.values, { radius: 5, count: 2000 });
  assert.equal(sceneToJSON(back), json, '第二次序列化必须逐字相同');
});
