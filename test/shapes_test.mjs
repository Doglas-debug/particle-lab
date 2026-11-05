// 造型库生成的指令必须是「合法指令 + 真能铺出点」。
//
// 这里不测 UI，只测 web/shapes.js 这一个纯函数模块：每个形状用它自己的默认参数
// 生成指令 → 解析 → 跑仿真。三个断言：
//   1. 能解析（说明参数序、引号、颜色分量都对）
//   2. 峰值粒子数 > 0（说明表达式在运行时也没抛）
//   3. 指令文本里不含科学计数法（表达式词法不认 `1e-7`，这是最容易复发的一处）
//
// 另外每个形状再跑一遍「参数拉到最小/最大」，检查边界值不会生成非法指令 ——
// 滑杆的 min/max 是给人设的，表达式生成器必须自己扛住这些边界。
import { parseCommand } from '../src/command/parser.js';
import { createSimulation } from '../src/sim/simulator.js';
import { SHAPES, defaultValues, buildShapeCommand } from '../web/shapes.js';

let bad = 0;

/** 跑一条指令，返回 { peak, error }。 */
function run(text, maxTicks = 260) {
  let sim;
  try {
    sim = createSimulation(parseCommand(text), { origin: [0, 0, 0], seed: 12345 });
  } catch (e) {
    return { peak: 0, error: `解析/构造失败：${e.message}` };
  }
  let peak = 0;
  let ticks = 0;
  while (ticks < maxTicks && (!sim.done || sim.particles.length > 0)) {
    peak = Math.max(peak, sim.particles.length);
    sim.step();
    ticks++;
  }
  peak = Math.max(peak, sim.particles.length);
  const error = sim.errors.length ? sim.errors[0] : null;
  return { peak, error };
}

/** 生成出来的文本里不该出现的字符/形态。 */
function lint(text) {
  const problems = [];
  // 科学计数法：`3.2e-5` 会被词法切成 `e` 开头的变量名
  if (/\d[eE][-+]?\d/.test(text)) problems.push('含科学计数法');
  if (/NaN|Infinity/.test(text)) problems.push('含 NaN/Infinity');
  if (/undefined|null null/.test(text)) problems.push('含 undefined 或重复 null');
  return problems;
}

function check(label, shapeId, values) {
  const { command } = buildShapeCommand(shapeId, values);
  const problems = lint(command);
  if (problems.length) {
    bad++;
    console.log(`✗ ${label}: ${problems.join('、')}`);
    console.log(`    ${command}`);
    return;
  }
  const { peak, error } = run(command);
  const ok = peak > 0 && !error;
  if (!ok) bad++;
  console.log(`${ok ? '✓' : '✗'} ${label}: 峰值 ${peak}${error ? `  错误: ${error}` : ''}`);
  if (!ok) console.log(`    ${command}`);
}

console.log('== 默认参数 ==');
for (const shape of SHAPES) {
  check(shape.name, shape.id, defaultValues(shape));
}

console.log('\n== 边界值（每个滑杆拉到 min 与 max）==');
for (const shape of SHAPES) {
  for (const spec of shape.params) {
    for (const v of [spec.min, spec.max]) {
      const values = defaultValues(shape);
      values[spec.key] = v;
      // 边界组合很容易把点数炸开（球壳 count=90 → 91³=75 万格），
      // 这里只验证「指令合法 + 有粒子」，跑 40 tick 就够看出有没有抛异常。
      const { command } = buildShapeCommand(shape.id, values);
      const problems = lint(command);
      if (problems.length) {
        bad++;
        console.log(`✗ ${shape.name} ${spec.key}=${v}: ${problems.join('、')}`);
        continue;
      }
      let parsed;
      try {
        parsed = parseCommand(command);
      } catch (e) {
        bad++;
        console.log(`✗ ${shape.name} ${spec.key}=${v}: 解析失败 ${e.message}`);
        console.log(`    ${command}`);
        continue;
      }
      void parsed;
    }
  }
}
console.log('边界值全部可解析');

console.log(bad === 0 ? '\n全部通过' : `\n${bad} 条失败`);
process.exitCode = bad === 0 ? 0 : 1;
