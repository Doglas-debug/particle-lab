// custom-* 四种铺点在 node 下能跑（image/text 需要浏览器，这里只测纯计算的三种）
//
// 参数序以 spec.generated.json 为准（从 mod/src 提取出来的真实签名）：
//   custom-parameter <mode> name pos begin end expression step [cpt] speedExpression speedStep group
//   custom-normal          name pos attr range count speedExpression speedStep group
//   custom-conditional     name pos attr range condition step speedExpression speedStep group
// 注意 custom-* 系列**没有 age 参数**（寿命来自表达式里的 age 字段），也不接受 color/speed。
import { parseCommand } from '../src/command/parser.js';
import { createSimulation } from '../src/sim/simulator.js';

const cases = [
  ['custom-parameter normal', 'particlex custom-parameter normal minecraft:end_rod ~ ~ ~ -3 3 "x=t;y=t^2;size=1.5;age=200" 1 "null" 1.0 g'],
  ['custom-parameter polar', 'particlex custom-parameter polar minecraft:end_rod ~ ~ ~ 0 6 "s1=t;dis=3;age=200" 0.5 "null" 1.0 g'],
  ['custom-parameter tick', 'particlex custom-parameter tick minecraft:end_rod ~ ~ ~ -3 3 "x=t;age=200" 0.5 5 "null" 1.0 g'],
  ['custom-normal', 'particlex custom-normal minecraft:end_rod ~ ~ ~ "size=2.0;light=0.5;age=200" 1 1 1 20 "null" 1.0 g'],
  ['custom-conditional', 'particlex custom-conditional minecraft:end_rod ~ ~ ~ "size=1.5;age=200" 3 3 3 "dis<2.5" 1 "null" 1.0 g'],
];

let bad = 0;
for (const [label, text] of cases) {
  let sim;
  try {
    sim = createSimulation(parseCommand(text), { origin: [0, 0, 0], seed: 12345 });
  } catch (e) {
    console.log(`✗ ${label}: 抛异常 ${e.message}`);
    bad++;
    continue;
  }
  let peak = 0;
  let ticks = 0;
  let sample = null;
  while (ticks < 300 && (!sim.done || sim.particles.length > 0)) {
    peak = Math.max(peak, sim.particles.length);
    if (!sample && sim.particles.length) sample = sim.particles[0];
    sim.step();
    ticks++;
  }
  peak = Math.max(peak, sim.particles.length);
  const err = sim.errors.length ? ` 错误: ${sim.errors[0]}` : '';
  const warn = sim.warnings.length ? ` 警告: ${sim.warnings[0]}` : '';
  const ok = peak > 0 && !sim.errors.length;
  if (!ok) bad++;
  console.log(`${ok ? '✓' : '✗'} ${label}: 峰值 ${peak} 粒子 / ${ticks} tick${err}${warn}`);
  if (sample) {
    console.log(`    样本: size=${sample.size} light=${sample.light} gravity=${sample.gravity} `
      + `friction=${sample.friction} lifetime=${sample.lifetime}`);
  }
}
console.log(bad === 0 ? '\n全部通过' : `\n${bad} 条失败`);
process.exitCode = bad === 0 ? 0 : 1;
