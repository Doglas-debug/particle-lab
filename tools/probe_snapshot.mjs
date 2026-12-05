// 验证快照还原：一路跑到底 vs 中途存档再续跑，末态必须逐位相同。
//
// 判据不是"看起来差不多"，而是把每颗粒子的全部可观测状态拼成一个指纹串比对。
// 只要有一条粒子对不上，就说明快照漏拷了某个跨 tick 持久的字段。
import { parseCommand } from '../src/command/parser.js';
import { upgradeLegacyCommand } from '../src/command/legacy.js';
import { createSimulation } from '../src/sim/simulator.js';
import { ScenePlayer } from '../src/scene/player.js';

function fingerprint(particles) {
  const parts = [];
  for (const p of particles) {
    parts.push([
      p.x, p.y, p.z, p.vx, p.vy, p.vz,
      p.r, p.g, p.b, p.a, p.age, p.lifetime, p.size, p.light,
      p.gravity, p.friction, p.moveT, p.stopped ? 1 : 0, p.dead ? 1 : 0,
      p.initialX, p.initialY, p.initialZ, p.initialDis, p.initialS1, p.initialS2,
      p.data ? p.data.m00 : 0, p.data ? p.data.m11 : 0, p.data ? p.data.m22 : 0,
    ].map((v) => (typeof v === 'number' ? v.toPrecision(17) : String(v))).join(','));
  }
  parts.sort();
  return parts.join('|');
}

// 两条形状不同的指令，覆盖「无表达式」与「表达式 + 逐颗矩阵」两种持久状态
const CMD = 'particlex normal minecraft:end_rod ~ ~3 ~ 1 1 1 1 0 0 0 1 1 1 20 0 null 1.0 null';
// 速度表达式（最后一个参数）才是逐颗、逐 tick 的：它让每颗粒子带 exe/data，
// customMove 每 tick 跑一次，m00..m22 因此跨 tick 持久。生成段那个表达式只在
// 出生时算一次，不验证快照的持久字段。
const EXPR = 'particlex parameter minecraft:end_rod ~ ~3 ~ 1 1 1 1 0 0 0 -10.0 10.0 '
  + '"s=3;x=s*sin(t)^3/100;y=s/3*cos(t)^3/100" 0.05 60 '
  // 矩阵字段写**累积式**（m00=m00*0.9+0.05）：只靠当前 tick 算出来的值是不可观测的，
  // 快照漏存也看不出来。累积式必须读上一 tick 的值，漏存必然对不上。
  + '"vx=cos(dx)*0.1;vy=sin(t*0.3)*0.05;m00=m00*0.9+0.05;m11=m11*0.8"';

/**
 * 推进 n 个 tick。
 *
 * 注意 `Simulation.step()` 在「已结束且没有活粒子」时是**空操作**（连 tickIndex 都不加），
 * 所以不能用 `while (tickIndex < n)` 循环——会死等。按调用次数推进才是对的语义。
 */
function run(seed, ticks) {
  const cmd = parseCommand(upgradeLegacyCommand(seed));
  const sim = createSimulation(cmd, { origin: [0, 0, 0], seed: 12345 });
  for (let i = 0; i < ticks; i++) sim.step();
  return sim;
}

let failed = 0;
function check(name, a, b) {
  const ok = a === b;
  if (!ok) failed++;
  console.log(`${ok ? 'ok  ' : 'FAIL'} ${name}${ok ? '' : '\n  直跑: ' + a.slice(0, 120) + '\n  续跑: ' + b.slice(0, 120)}`);
}

for (const [name, src] of [['normal', CMD], ['parameter+矩阵', EXPR]]) {
  // 一路跑到底
  const straight = run(src, 12);
  // 跑到 6 存档，再建一条新的还原后接着跑
  const half = run(src, 6);
  const snap = half.snapshot();
  if (!snap) { console.log(`FAIL ${name}: snapshot() 返回 null`); failed++; continue; }
  const resumed = createSimulation(parseCommand(upgradeLegacyCommand(src)), { origin: [0, 0, 0], seed: 12345 });
  resumed.restore(snap);
  for (let i = 0; i < 6; i++) resumed.step();
  check(`${name} 12 tick 末态`, fingerprint(straight.particles), fingerprint(resumed.particles));
  console.log(`     ${name}: 直跑 ${straight.particles.length} 颗 / 续跑 ${resumed.particles.length} 颗`);
}

// 场景层：跨多个事件、含 clear-particle
const scene = {
  version: 1,
  layers: [
    { id: 'L1', name: 'A', color: '#4ea6ff', muted: false, events: [
      { tick: 0, command: CMD },
      { tick: 10, command: EXPR },
      { tick: 25, command: 'particlex clear-particle' },
      { tick: 30, command: CMD },
    ] },
  ],
};

function playScene(ticks) {
  const pl = new ScenePlayer(scene, { seed: 12345, origin: [0, 0, 0] });
  for (let i = 0; i < ticks; i++) pl.step();
  return pl;
}

const s1 = playScene(16);
const s2half = playScene(7);
const sceneSnap = s2half.snapshot();
if (!sceneSnap) { console.log('FAIL 场景: snapshot() 返回 null'); failed++; }
else {
  const s2 = new ScenePlayer(scene, { seed: 12345, origin: [0, 0, 0] });
  s2.restore(sceneSnap);
  for (let i = 0; i < 9; i++) s2.step();
  check('场景 16 tick 末态', fingerprint(s1.particles), fingerprint(s2.particles));
  console.log(`     场景: 直跑 ${s1.particles.length} 颗 / 续跑 ${s2.particles.length} 颗 / tick ${s1.tick} vs ${s2.tick}`);
  check('场景 fired 集合', Array.from(s1.fired).sort().join(','), Array.from(s2.fired).sort().join(','));
}

console.log(failed === 0 ? '\n全部通过' : `\n${failed} 项失败`);
process.exit(failed === 0 ? 0 : 1);
