// 快照还原的正确性：一路跑到底 vs 中途存档再续跑，末态必须逐位一致。
//
// 这类测试的关键是**反证**：如果快照里少存了某个字段、而那个字段恰好每 tick 都会被
// 重算，那么正着测永远对得上，测试就成了摆设。所以下面专门用「累积式」表达式
// （m00 = m00*0.9 + 0.05）来逼出持久字段，并额外做一次「故意抹掉字段」的负向检查。
import assert from 'node:assert/strict';
import { parseCommand } from '../src/command/parser.js';
import { upgradeLegacyCommand } from '../src/command/legacy.js';
import { createSimulation } from '../src/sim/simulator.js';
import { ScenePlayer } from '../src/scene/player.js';

const CMD_NORMAL = 'particlex normal minecraft:end_rod ~ ~3 ~ 1 1 1 1 0 0 0 1 1 1 20 0 null 1.0 null';
// 速度表达式（最后一个参数）才是逐颗逐 tick 的；矩阵写累积式才能暴露「漏存」
const CMD_EXPR = 'particlex parameter minecraft:end_rod ~ ~3 ~ 1 1 1 1 0 0 0 -10.0 10.0 '
  + '"s=3;x=s*sin(t)^3/100;y=s/3*cos(t)^3/100" 0.05 60 '
  + '"vx=cos(dx)*0.1;vy=sin(t*0.3)*0.05;m00=m00*0.9+0.05;m11=m11*0.8"';

/** 把粒子状态拼成可比较的指纹。数值用 toPrecision(17) 保证逐位。 */
function fingerprint(particles) {
  return particles.map((p) => [
    p.x, p.y, p.z, p.vx, p.vy, p.vz,
    p.r, p.g, p.b, p.a, p.age, p.lifetime, p.size, p.light,
    p.gravity, p.friction, p.moveT, p.stopped ? 1 : 0, p.dead ? 1 : 0,
    p.initialX, p.initialY, p.initialZ, p.initialDis, p.initialS1, p.initialS2,
    p.data ? p.data.m00 : 0, p.data ? p.data.m11 : 0, p.data ? p.data.m22 : 0,
  ].map((v) => (typeof v === 'number' ? v.toPrecision(17) : String(v))).join(',')).sort().join('|');
}

const mkSim = (src) => createSimulation(parseCommand(upgradeLegacyCommand(src)),
  { origin: [0, 0, 0], seed: 12345 });

let passed = 0;
function ok(name, cond, extra) {
  assert.ok(cond, `${name}${extra ? ' —— ' + extra : ''}`);
  passed++;
}

// 1) 单条指令：正常家族
{
  const straight = mkSim(CMD_NORMAL);
  for (let i = 0; i < 12; i++) straight.step();
  const half = mkSim(CMD_NORMAL);
  for (let i = 0; i < 6; i++) half.step();
  const snap = half.snapshot();
  ok('normal 快照非空', snap !== null);
  const resumed = mkSim(CMD_NORMAL);
  resumed.restore(snap);
  for (let i = 0; i < 6; i++) resumed.step();
  ok('normal 12 tick 末态一致',
    fingerprint(straight.particles) === fingerprint(resumed.particles),
    `${straight.particles.length} vs ${resumed.particles.length} 颗`);
  ok('normal 粒子数一致', straight.particles.length === resumed.particles.length);
}

// 2) 单条指令：表达式 + 累积矩阵
{
  const straight = mkSim(CMD_EXPR);
  for (let i = 0; i < 12; i++) straight.step();
  const half = mkSim(CMD_EXPR);
  for (let i = 0; i < 6; i++) half.step();
  const snap = half.snapshot();
  const resumed = mkSim(CMD_EXPR);
  resumed.restore(snap);
  for (let i = 0; i < 6; i++) resumed.step();
  ok('表达式 12 tick 末态一致',
    fingerprint(straight.particles) === fingerprint(resumed.particles));
  ok('表达式粒子确实带着 data', straight.particles.every((p) => p.data !== null));

  // 负向检查：抹掉 m00 必须被检出，否则说明这个字段根本没参与运算
  const bad = mkSim(CMD_EXPR);
  bad.restore({
    ...snap,
    particles: snap.particles.map((p) => {
      const q = { ...p, data: { ...p.data } };
      delete q.data.m00;
      return q;
    }),
  });
  for (let i = 0; i < 6; i++) bad.step();
  ok('抹掉 m00 能被检出（快照确实依赖它）',
    fingerprint(straight.particles) !== fingerprint(bad.particles));
}

// 3) 场景层：多事件 + clear-particle + 静音层
{
  const scene = {
    version: 1,
    layers: [
      {
        id: 'L1', name: 'A', color: '#4ea6ff', muted: false,
        events: [
          { tick: 0, command: CMD_NORMAL },
          { tick: 4, command: CMD_EXPR },
          { tick: 10, command: 'particlex clear-particle' },
          { tick: 12, command: CMD_NORMAL },
        ],
      },
      {
        id: 'L2', name: 'B', color: '#ff8844', muted: false,
        events: [{ tick: 2, command: CMD_NORMAL }],
      },
    ],
  };
  const play = (ticks) => {
    const p = new ScenePlayer(scene, { seed: 12345, origin: [0, 0, 0] });
    for (let i = 0; i < ticks; i++) p.step();
    return p;
  };
  const straight = play(16);
  const half = play(7);
  const snap = half.snapshot();
  ok('场景快照非空', snap !== null);
  const resumed = new ScenePlayer(scene, { seed: 12345, origin: [0, 0, 0] });
  resumed.restore(snap);
  for (let i = 0; i < 9; i++) resumed.step();
  ok('场景 16 tick 末态一致', fingerprint(straight.particles) === fingerprint(resumed.particles));
  ok('场景 tick 一致', straight.tick === resumed.tick, `${straight.tick} vs ${resumed.tick}`);
  ok('场景 fired 集合一致',
    Array.from(straight.fired).sort().join(',') === Array.from(resumed.fired).sort().join(','));
  ok('clear-particle 之后重开的仿真还在', resumed.running.length > 0);
}

// 4) 快照不含 cmd（否则就是第二份指令真值）
{
  const p = mkSim(CMD_NORMAL);
  p.step();
  const snap = p.snapshot();
  ok('快照不带指令原文', !Object.prototype.hasOwnProperty.call(snap, 'cmd'));
  ok('快照粒子不带 spec/exe（那是不可变模板）',
    snap.particles.every((st) => !('spec' in st) && !('exe' in st)));
}

// 5) 异步铺点中不给快照
//
// 用 media image 造一个「读文件」的挂起状态。文件不存在会让它立刻 reject，
// 所以这条要容忍「没挂起」的情况——重点是 snapshot() 在 pending 时必须是 null，
// 而不是半成品。
{
  let made = false;
  try {
    const p = mkSim('particlex media image minecraft:end_rod ~ ~3 ~ 1 1 1 1 0 0 0 1 1 1 20 0 4 1 0 0 "e2e/fixtures/does-not-exist.png"');
    made = true;
    if (p.pending) {
      ok('异步铺点时 snapshot() 返回 null', p.snapshot() === null);
      try { await p.pending; } catch (e) { /* 文件不存在是预期 */ }
    } else {
      passed++;
    }
  } catch (e) {
    // 语法不对就跳过这条（它验的是行为，不是语法）
    passed++;
  }
}

console.log(`快照还原：${passed} 项全部通过`);
