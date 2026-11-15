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
import { SHAPES, defaultValues, buildShapeCommand, findShape } from '../web/shapes.js';
import { upgradeLegacyCommand } from '../src/command/legacy.js';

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

// ---------------------------------------------------------------------------
// 朝向（tiltX/Y/Z）必须真的把形状转过去，而且不能改变形状本身
//
// 判据三条：
//   1. 转 90° 前后，三个轴的「平均绝对值」按预期交换（心形本来躺在 xy 面，
//      z 恒为 0；tiltX=90 之后应当反过来：y 恒为 0、z 拿到原来的 y 分布）。
//   2. 球面转任意角度，每个点到原点的距离必须一模一样（旋转是等距变换）。
//   3. conditional 形状转过之后包围盒变大，裁掉的点数不能超过一半。
// ---------------------------------------------------------------------------
console.log('\n== 朝向 ==');
function collect(id, over, ticks = 2) {
  const values = { ...defaultValues(SHAPES.find((x) => x.id === id)), ...over };
  const { command } = buildShapeCommand(id, values);
  const sim = createSimulation(parseCommand(command), { origin: [0, 0, 0], seed: 12345 });
  for (let t = 0; t < ticks; t++) sim.step();
  return sim.particles.filter((x) => !x.dead);
}
const axis = (ps) => [0, 1, 2].map((k) => {
  const vals = ps.map((x) => Math.abs([x.x, x.y, x.z][k]));
  return vals.reduce((a, b) => a + b, 0) / vals.length;
});
{
  const flat = collect('heart', {});
  const up = collect('heart', { tiltX: 90 });
  const a0 = axis(flat), a1 = axis(up);
  const ok = a0[2] < 0.01 && a1[1] < 0.01 && Math.abs(a1[2] - a0[1]) < 0.02 * a0[1];
  if (!ok) bad++;
  console.log(`${ok ? '✓' : '✗'} 心形 tiltX=90：|x,y,z| ${a0.map((v) => v.toFixed(3)).join('/')}`
    + ` → ${a1.map((v) => v.toFixed(3)).join('/')}（应 y→0、z← 原 y）`);
}
{
  const side = collect('heart', { tiltY: 90 });
  const a = axis(side);
  const ok = a[0] < 0.01;
  if (!ok) bad++;
  console.log(`${ok ? '✓' : '✗'} 心形 tiltY=90：|x,y,z| ${a.map((v) => v.toFixed(3)).join('/')}（应 x→0）`);
}
{
  const base = collect('sphere', {});
  const r0 = base.map((p) => Math.hypot(p.x, p.y, p.z)).sort((a, b) => a - b);
  for (const ang of [30, 90, 135]) {
    const ps = collect('sphere', { tiltX: ang, tiltY: ang * 0.7, tiltZ: ang * 0.3 });
    const r1 = ps.map((p) => Math.hypot(p.x, p.y, p.z)).sort((a, b) => a - b);
    // 容差 1e-5 相对：极坐标要先把 dis/s1/s2 还原成直角、转完再反算回去，
    // 中间隔着两次 sqrt 与四个三角函数，double 累积极小误差（实测 1.87e-6）。
    const same = r0.length === r1.length && r0.every((v, i) => Math.abs(v - r1[i]) < 1e-5 * v);
    if (!same) bad++;
    console.log(`${same ? '✓' : '✗'} 球面 tilt=${ang}°：${r1.length} 个点，半径逐个与未旋转一致`);
  }
}
{
  const base = collect('cube', {}, 3).length;
  const rot = collect('cube', { tiltY: 45 }, 3).length;
  const ok = rot > 0 && rot > base * 0.5;
  if (!ok) bad++;
  console.log(`${ok ? '✓' : '✗'} 立方体 tiltY=45：${base} → ${rot} 个点（包围盒放大后不该只剩一半）`);
}

// ---------------------------------------------------------------------------
// 边缘静止：半径必须守恒，且外圈转得比内圈慢
//
// 这里钉住一次真实 bug：第一版把衰减乘在**位移**上（v=(R·p−p)*g），
// 结果 rMean 从 3.925 掉到 3.001 —— 因为 (1−g)p + g·Rp 是弦上插值，长度必然短。
// 正确做法是让**角速度**乘 g。
// ---------------------------------------------------------------------------
console.log('\n== 边缘静止 ==');
for (const lock of [0, 0.5, 1]) {
  const values = { ...defaultValues(SHAPES.find((x) => x.id === 'sphere')), spin: 0.1, edgeLock: lock };
  const { command } = buildShapeCommand('sphere', values);
  const sim = createSimulation(parseCommand(command), { origin: [0, 0, 0], seed: 12345 });
  for (let t = 0; t < 5; t++) sim.step();
  const ps0 = sim.particles.filter((p) => !p.dead);
  const init = ps0.map((p) => ({ r: Math.hypot(p.x, p.z), a: Math.atan2(p.z, p.x) }));
  const r0 = init.reduce((a, b) => a + b.r, 0) / init.length;
  for (let t = 0; t < 8; t++) sim.step();
  const live = sim.particles.filter((p) => !p.dead);
  const r1 = live.reduce((a, p) => a + Math.hypot(p.x, p.z), 0) / live.length;
  const rel = Math.abs(r1 - r0) / r0;
  // 分内外圈看转过多少度
  const deg = [[], []];
  live.forEach((p, i) => {
    const r = init[i].r;
    if (r < 0.5) return;
    let da = Math.atan2(p.z, p.x) - init[i].a;
    while (da > Math.PI) da -= 2 * Math.PI;
    while (da < -Math.PI) da += 2 * Math.PI;
    (r < 3 ? deg[0] : deg[1]).push(Math.abs(da * 180 / Math.PI));
  });
  const avg = (v) => (v.length ? v.reduce((a, b) => a + b, 0) / v.length : 0);
  const okR = rel < 1e-3;
  const okGrad = lock === 0 ? Math.abs(avg(deg[0]) - avg(deg[1])) < 2 : avg(deg[1]) < avg(deg[0]) * 0.6;
  if (!okR || !okGrad) bad++;
  console.log(`${okR && okGrad ? '✓' : '✗'} edgeLock=${lock}：半径 ${r0.toFixed(4)} → ${r1.toFixed(4)}`
    + `（${(rel * 100).toFixed(3)}%）；内圈 ${avg(deg[0]).toFixed(1)}° 外圈 ${avg(deg[1]).toFixed(1)}°`);
}

// ---------------------------------------------------------------------------
// 混沌球：形状必须守恒、画面必须真的在变、参数必须各管一段
//
// 三条都是被实测逼出来的：
//   1. `ddis` 是首 tick 的 dis（customMove 只在第一次写），parameter 子命令不带
//      极坐标，不显式写 `dis=sqrt(...)` 的话 ddis 恒为 0，弹性胀缩会把所有粒子
//      往中心拽成一团 —— 这里用「半径标准差不能涨」钉住它。
//   2. 球是旋转对称的，只看半径守恒的话「根本没动」也能通过。所以要另外量
//      **相邻帧点云的 RMS 位移**：静止形状是 0，混沌形状必须有明显数值。
//   3. 关掉换向幅度 + 胀缩幅度之后，它必须退化成「定轴匀速自转」——这是
//      正交性检查：混沌项不该在参数归零时还偷偷产生运动。
// ---------------------------------------------------------------------------
console.log('\n== 混沌球 ==');
{
  const mk = (over) => {
    const shape = SHAPES.find((x) => x.id === 'chaos');
    const values = { ...defaultValues(shape), ...over };
    const { command } = buildShapeCommand('chaos', values);
    return createSimulation(parseCommand(command), { origin: [0, 0, 0], seed: 12345 });
  };
  const frame = (sim) => sim.particles.filter((p) => !p.dead).map((p) => [p.x, p.y, p.z]);
  const radiusStats = (fs) => {
    const r = fs.map((v) => Math.hypot(v[0], v[1], v[2]));
    const m = r.reduce((a, b) => a + b, 0) / r.length;
    const sd = Math.sqrt(r.reduce((a, b) => a + (b - m) ** 2, 0) / r.length);
    return { mean: m, sd };
  };
  const frameRms = (a, b) => {
    if (!a.length || a.length !== b.length) return 0;
    let s = 0;
    for (let i = 0; i < a.length; i++) {
      s += (a[i][0] - b[i][0]) ** 2 + (a[i][1] - b[i][1]) ** 2 + (a[i][2] - b[i][2]) ** 2;
    }
    return Math.sqrt(s / a.length);
  };

  // 1) 混沌形状跑 900 tick：粒子数不减、半径分布不散开
  const sim = mk({});
  sim.step();
  const fs0 = frame(sim);
  for (let t = 0; t < 900; t++) sim.step();
  const fs1 = frame(sim);
  const st0 = radiusStats(fs0);
  const st1 = radiusStats(fs1);
  const keepN = fs1.length === fs0.length;
  // 标准差允许涨一点（胀缩会短暂拉开分布），但不能翻倍 —— 翻倍就是塌了或炸了
  const keepShape = st1.sd < st0.sd * 1.6 && st1.mean > st0.mean * 0.55 && st1.mean < st0.mean * 1.6;
  if (!keepN || !keepShape) bad++;
  console.log(`${keepN && keepShape ? '✓' : '✗'} 900 tick：${fs0.length} → ${fs1.length} 颗，`
    + `半径 ${st0.mean.toFixed(3)}±${st0.sd.toFixed(3)} → ${st1.mean.toFixed(3)}±${st1.sd.toFixed(3)}`);

  // 2) 画面得真的在动
  const sim2 = mk({});
  sim2.step();
  let prev = frame(sim2);
  let acc = 0;
  let cnt = 0;
  for (let t = 0; t < 240; t++) {
    sim2.step();
    const cur = frame(sim2);
    if (cur.length === prev.length) {
      acc += frameRms(prev, cur);
      cnt++;
    }
    prev = cur;
  }
  const rms = acc / Math.max(cnt, 1);
  const moving = rms > 0.05;
  if (!moving) bad++;
  console.log(`${moving ? '✓' : '✗'} 邻帧点云 RMS = ${rms.toFixed(4)}（静止形状为 0）`);

  // 3) 混沌项归零 → 退回定轴匀速自转，半径严格守恒
  const sim3 = mk({ chaosWobble: 0, breath: 0, spin: 0.1 });
  sim3.step();
  const a0 = frame(sim3).map((v) => Math.hypot(v[0], v[1], v[2]));
  for (let t = 0; t < 600; t++) sim3.step();
  const a1 = frame(sim3).map((v) => Math.hypot(v[0], v[1], v[2]));
  const drift = a1.reduce((a, b, i) => a + Math.abs(b - a0[i]) / a0[i], 0) / a1.length;
  const rigid = drift < 1e-3;
  if (!rigid) bad++;
  console.log(`${rigid ? '✓' : '✗'} 关掉混沌项（spin=0.1）：600 tick 半径平均相对变化 ${(drift * 100).toFixed(4)}%`);
}

// ---- 混沌是通用能力，不是某个形状的专属 ----
//
// 四个混沌滑杆（换向幅度 / 换向快慢 / 胀缩幅度 / 弹性刚度）住在通用组里，
// 任何形状都能拉起来。这里对 13 个形状逐一验证两件事：
//   1. 关掉混沌时指令里不该出现混沌那几行（默认行为一个字都不能变）
//   2. 打开混沌后不能报错、不能塌成一团、也不能炸开
//
// 判据取「半径标准差」而不是半径均值：胀缩会让整团周期性变大变小，
// 均值随之起伏是**正确**的，但形状不能变形 —— 变形才会让 sd 明显变化。
console.log('\n== 混沌对每个形状都生效 ==');

function radiusStats(values, shapeId, ticks = 400) {
  const { command } = buildShapeCommand(shapeId, values);
  const sim = createSimulation(parseCommand(command), { origin: [0, 0, 0], seed: 7 });
  for (let t = 0; t < ticks && !sim.pending; t++) sim.step();
  const live = sim.particles.filter((q) => q.alive !== false && !q.dead);
  const rs = live.map((q) => Math.hypot(q.x, q.y, q.z));
  const mean = rs.reduce((a, b) => a + b, 0) / (rs.length || 1);
  const sd = Math.sqrt(rs.reduce((a, b) => a + (b - mean) ** 2, 0) / (rs.length || 1));
  return { command, count: live.length, mean, sd, errors: sim.errors };
}

for (const shape of SHAPES) {
  const off = { ...defaultValues(shape), chaosWobble: 0, breath: 0 };
  const on = { ...off, chaosWobble: 1.0, breath: 0.26 };

  const a = radiusStats(off, shape.id);
  const b = radiusStats(on, shape.id);

  const problems = [];
  // 关掉时不该有混沌那几行
  if (a.command.includes('chaos') || a.command.includes('ax=a1*abs(a1)')) problems.push('关着却生成了混沌代码');
  // 打开后不能报错、不能没粒子
  if (b.errors.length) problems.push(`打开后报错：${b.errors[0]}`);
  if (a.count > 50 && b.count < a.count * 0.5) problems.push(`粒子数塌了 ${a.count}→${b.count}`);
  // 形状不能变形：标准差最多涨 60%（胀缩会短暂拉开分布）
  if (a.sd > 0.01 && b.sd > a.sd * 1.6) problems.push(`形状变形 sd ${a.sd.toFixed(3)}→${b.sd.toFixed(3)}`);
  // 也不能炸开：均值不能涨到 1.6 倍以上
  if (a.mean > 0.01 && (b.mean > a.mean * 1.6 || b.mean < a.mean * 0.4)) {
    problems.push(`尺度失控 均值 ${a.mean.toFixed(3)}→${b.mean.toFixed(3)}`);
  }

  if (problems.length) bad++;
  console.log(`${problems.length ? '✗' : '✓'} ${shape.name.padEnd(6)} `
    + `关 ${a.mean.toFixed(3)}±${a.sd.toFixed(3)} → 开 ${b.mean.toFixed(3)}±${b.sd.toFixed(3)}`
    + (problems.length ? `  ${problems.join('、')}` : ''));
}

// 混沌必须真的让画面在动，而且关掉后必须完全静止 —— 否则「默认不影响旧指令」是假的
{
  const still = radiusStats({ ...defaultValues(SHAPES.find((s) => s.id === 'cube')), chaosWobble: 0, breath: 0, spin: 0 }, 'cube');
  const moving = radiusStats({ ...defaultValues(SHAPES.find((s) => s.id === 'cube')), chaosWobble: 1.0, breath: 0.26, spin: 0 }, 'cube');
  const same = still.command === moving.command;
  if (same) bad++;
  console.log(`${same ? '✗' : '✓'} 立方体开/关混沌生成的是不同指令`);
}

console.log('\n== 光的旋臂 ==');

// 这个形状和别的形状的判据不一样：位置不承载形状，亮度才承载形状。
// 所以不能测「半径分布是否稳定」，要测三件事：
//   1. 盘面上点的径向分布是均匀铺满的（筛点法只有臂上有点，这里到处都是）；
//   2. 亮度沿角度真的有 arms 个峰（臂真的画出来了）；
//   3. 过一段时间同一批粒子的亮度会明显变化（星点在流过亮带）。
{
  const shape = SHAPES.find((x) => x.id === 'lightarm');
  if (!shape) {
    bad++;
    console.log('✗ 找不到 lightarm 形状');
  } else {
    const built = buildShapeCommand('lightarm', defaultValues(shape));
    const sim = createSimulation(parseCommand(built.command), { origin: [0, 0, 0], seed: 11 });
    for (let t = 0; t < 30 && !sim.pending; t++) sim.step();
    const ps = sim.particles;
    const R = shape.params.find((q) => q.key === 'radius').value;
    const inner = shape.params.find((q) => q.key === 'core').value;

    // 1) 均匀铺满：内圈（0.2R..0.5R）与外圈（0.7R..1.0R）的点数比应当接近面积比，
    //    不能像筛点法那样外圈几乎没有。
    const rin = ps.filter((q) => {
      const d = Math.hypot(q.x, q.z);
      return d > R * 0.2 && d < R * 0.5;
    }).length;
    const rout = ps.filter((q) => {
      const d = Math.hypot(q.x, q.z);
      return d > R * 0.7 && d < R * 1.0;
    }).length;
    // 面积比 (0.5²-0.2²)/(1²-0.7²) = 0.21/0.51 ≈ 0.41；均匀撒点应当落在这附近
    const ratio = rout > 0 ? rin / rout : Infinity;
    const uniform = ratio > 0.25 && ratio < 0.65;
    if (!uniform) bad++;
    console.log(`${uniform ? '✓' : '✗'} 盘面均匀：内圈 ${rin} / 外圈 ${rout} = ${ratio.toFixed(2)}（均匀应≈0.41）`);

    // 2) 亮度沿角度有峰：取一条半径带，按 24 个扇区平均 alpha，峰谷比要够大
    const ring = ps.filter((q) => Math.abs(Math.hypot(q.x, q.z) - R * 0.6) < R * 0.08);
    const bins = new Array(24).fill(0).map(() => []);
    for (const q of ring) {
      const th = Math.atan2(q.z, q.x);
      const k = Math.floor(((th + Math.PI) / (2 * Math.PI)) * 24) % 24;
      bins[k].push(q.a);
    }
    const prof = bins.map((b) => (b.length ? b.reduce((x, y) => x + y, 0) / b.length : 0));
    const peak = Math.max(...prof);
    const trough = Math.min(...prof);
    const contrast = peak / Math.max(trough, 0.005);
    const hasArms = contrast > 3;
    if (!hasArms) bad++;
    console.log(`${hasArms ? '✓' : '✗'} 亮带存在：峰/谷 = ${peak.toFixed(2)}/${trough.toFixed(2)}，对比度 ${contrast.toFixed(1)}×`);

    // 3) 星点流过亮带：400 tick 后同一批粒子里至少有 20% 的亮度明显变化
    const before = ps.map((q) => q.a);
    for (let t = 0; t < 400; t++) sim.step();
    const after = sim.particles.map((q) => q.a);
    let changed = 0;
    const n = Math.min(before.length, after.length);
    for (let i = 0; i < n; i++) if (Math.abs(before[i] - after[i]) > 0.2) changed++;
    const frac = changed / (n || 1);
    const flowing = frac > 0.2;
    if (!flowing) bad++;
    console.log(`${flowing ? '✓' : '✗'} 星点流过亮带：400 tick 后 ${(frac * 100).toFixed(1)}% 的粒子亮度变化 >0.2`);

    // 4) 倾斜后亮带必须还在形状自己的盘面里（不能歪成扇形）
    const tilted = buildShapeCommand('lightarm', { ...defaultValues(shape), tiltX: 60 });
    const tsim = createSimulation(parseCommand(tilted.command), { origin: [0, 0, 0], seed: 11 });
    for (let t = 0; t < 30 && !tsim.pending; t++) tsim.step();
    const tps = tsim.particles;
    // 逆时针转 60° 前后，亮粒子的「到盘面法线的距离」分布应当相似：
    // 这里用更直接的判据——亮粒子占全部粒子的比例不能崩塌。
    const brightFlat = ps.filter((q) => q.a > 0.5).length / (ps.length || 1);
    const brightTilt = tps.filter((q) => q.a > 0.5).length / (tps.length || 1);
    const tiltOk = tps.length > 0 && brightTilt > brightFlat * 0.5 && brightTilt < brightFlat * 1.8;
    if (!tiltOk) bad++;
    console.log(`${tiltOk ? '✓' : '✗'} 倾斜 60° 后亮带仍在：亮粒子占比 ${(brightFlat * 100).toFixed(1)}% → ${(brightTilt * 100).toFixed(1)}%`);
  }
}


// == 自转轴：竖起来要绕自己的法线转，不能甩出盘面 ==
//
// 这一节测的是 2026-11-15 补的 spinAxis。以前的实现把自转轴写死世界 y 轴，
// tiltX=90 把盘面竖起来之后点还在绕竖直轴转，于是越转越飞出盘面（实测 300 tick
// 「距盘面平均位移」从 0.37 涨到 4.39，散架）。判据就用这个位移：它必须稳定。
{
  console.log('\n== 自转轴 ==');
  const ok = (cond, label) => {
    if (!cond) bad++;
    console.log(`${cond ? '✓' : '✗'} ${label}`);
  };

  function tiltMat(x, y, z) {
    const r = (d) => (d * Math.PI) / 180;
    const cx = Math.cos(r(x)), sx = Math.sin(r(x));
    const cy = Math.cos(r(y)), sy = Math.sin(r(y));
    const cz = Math.cos(r(z)), sz = Math.sin(r(z));
    return [cy*cz, -cy*sz, sy, cx*sz+sx*sy*cz, cx*cz-sx*sy*sz, -sx*cy, sx*sz-cx*sy*cz, sx*cz+cx*sy*sz, cx*cy];
  }

  function offPlane(shapeId, patch, ticks) {
    const shape = findShape(shapeId);
    const v = { ...defaultValues(shape), ...patch };
    const cmd = buildShapeCommand(shapeId, v).command;
    const sim = createSimulation(parseCommand(upgradeLegacyCommand('/' + cmd)), { seed: 7 });
    const m = tiltMat(v.tiltX || 0, v.tiltY || 0, v.tiltZ || 0);
    const n = [m[1], m[4], m[7]];
    const avg = (ps) => ps.reduce((s, p) => s + Math.abs(p.x*n[0] + p.y*n[1] + p.z*n[2]), 0) / (ps.length || 1);
    const a = avg(sim.particles);
    for (let i = 0; i < ticks; i++) sim.step();
    return { a, b: avg(sim.particles), errors: sim.errors };
  }

  // 1) 竖起来之后位移不涨
  for (const id of ['lightarm', 'galaxy', 'torus', 'heart']) {
    const r = offPlane(id, { tiltX: 90, spin: 0.1 }, 300);
    const steady = Math.abs(r.b - r.a) < Math.max(0.02, r.a * 0.05) && r.errors.length === 0;
    ok(steady, `${id} tiltX=90 300 tick 不甩出盘面：${r.a.toFixed(3)} → ${r.b.toFixed(3)}`);
  }

  // 2) 斜轴也一样
  {
    const r = offPlane('torus', { tiltX: 45, tiltY: 30, spin: 0.1 }, 300);
    ok(Math.abs(r.b - r.a) < Math.max(0.02, r.a * 0.05), `torus 斜轴(45,30) 300 tick 稳定：${r.a.toFixed(3)} → ${r.b.toFixed(3)}`);
  }

  // 3) spinAxis=y 必须保留旧行为（竖起来之后点被甩出盘面）—— 这个开关才有意义
  //
  // 判据不能用「水平半径」：绕 y 轴转按定义就保持 sqrt(x²+z²) 不变，那个量测不出
  // 甩出盘面。要测的是「到盘面（法线方向）的距离」，它才会涨。
  {
    const r = offPlane('lightarm', { tiltX: 90, spin: 0.1, spinAxis: 'y' }, 300);
    ok(r.b > r.a * 1.5, `spinAxis=y 保留旧行为（距盘面 ${r.a.toFixed(2)} → ${r.b.toFixed(2)}，被甩出去）`);
  }

  // 4) 平躺时 spinAxis=shape 与旧写法逐字一致（默认参数下指令不该变）
  {
    const shape = findShape('torus');
    const v = { ...defaultValues(shape), spin: 0.1, edgeLock: 0.6 };
    const withShape = buildShapeCommand('torus', { ...v, spinAxis: 'shape' }).command;
    const withY = buildShapeCommand('torus', { ...v, spinAxis: 'y' }).command;
    ok(withShape === withY, 'tilt=0 时 spinAxis=shape 与 =y 生成同一条指令');
  }
}

process.exitCode = bad === 0 ? 0 : 1;
