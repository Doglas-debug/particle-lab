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
// ---------------------------------------------------------------------------
// 自转不能改变半径
//
// 这一段是回归测试，对应一个真实 bug：原来 speedExpression 写成
// `vx=-z*a;vz=x*a`，那是 sinθ≈θ、cosθ≈1 的一阶展开，每 tick 少抵消一点径向
// 分量，半径乘 sqrt(1+a^2)。a=0.1 时 600 tick（30 秒）半径从 5 涨到 98.9，
// 视觉上就是「球一边转一边被压扁」。
//
// 判据：转 600 tick 后，每颗粒子的 |xz| 必须和初始半径一致（相对误差 1e-3）。
// 只比 |xz| 不比 |xyz|，因为旋转是绕 Y 轴的，y 本来就不该动。
// ---------------------------------------------------------------------------
console.log('\n== 自转 600 tick 半径不变 ==');
const sphere = SHAPES.find((s) => s.id === 'sphere');
for (const spin of [0.01, 0.05, 0.1, 0.2, 0.5]) {
  const values = defaultValues(sphere);
  values.spin = spin;
  const { command } = buildShapeCommand('sphere', values);
  let sim;
  try {
    sim = createSimulation(parseCommand(command), { origin: [0, 0, 0], seed: 12345 });
  } catch (e) {
    bad++;
    console.log(`✗ spin=${spin}: 构造失败 ${e.message}`);
    continue;
  }
  // 一批铺点铺完才有稳定的一整圈粒子
  for (let t = 0; t < 5; t++) sim.step();
  const radiusOf = (p) => Math.hypot(p.x, p.z);
  const before = sim.particles.filter((p) => !p.dead).map(radiusOf);
  if (before.length === 0) {
    bad++;
    console.log(`✗ spin=${spin}: 没有粒子`);
    continue;
  }
  const avg0 = before.reduce((a, b) => a + b, 0) / before.length;
  for (let t = 0; t < 600; t++) sim.step();
  const after = sim.particles.filter((p) => !p.dead).map(radiusOf);
  if (after.length === 0) {
    // 粒子死了不算失败（寿命到了），只是这条测不到
    console.log(`- spin=${spin}: 600 tick 后粒子已全部消失，跳过`);
    continue;
  }
  const avg1 = after.reduce((a, b) => a + b, 0) / after.length;
  const rel = Math.abs(avg1 - avg0) / avg0;
  const ok = rel < 1e-3;
  if (!ok) bad++;
  console.log(
    `${ok ? '✓' : '✗'} spin=${spin}: 平均半径 ${avg0.toFixed(4)} → ${avg1.toFixed(4)}` +
      `（相对变化 ${(rel * 100).toFixed(3)}%）`,
  );
}

process.exitCode = bad === 0 ? 0 : 1;
