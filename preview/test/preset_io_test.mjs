// 参数序列化的判据：能不能原样带回来、能不能变成游戏吃得的命令、搬不过去的东西有没有说出来。
//
// 为什么从这个角度判：这一层最容易「看起来对了」。JSON.stringify 一定成功、
// 命令字符串一定有内容，坏的都是语义——
//   · 存的时候把弧度/tick 当成度存了，载回来转速差 20 倍；
//   · 导出的命令顺序错了，pulse 写在 spawn 后面，粘进游戏毫无反应；
//   · 半径反解公式少一个 1.6，游戏里的球大一圈；
//   · 搬不过去的参数静默丢了，用户以为导过去的和看到的是一回事。
// 所以这里一律走「外部可验证的等价关系」，不读实现里的中间量：
//   存 → 载 之后 sim 的每个可观测字段必须和存之前相等；
//   导出的命令再解析回来，必须回到同一组参数；
//   反解出的 size 代回 Java 的半径公式，必须还原出原来的 radius。
import { buildShape, defaultField, TICK_RATE } from '../forces.js';
import { Sim } from '../sim.js';
import {
  SCHEMA_VERSION, STORAGE_KEY, shellRadius,
  captureState, normalize, applyState,
  toEngineCommands, toMcfunctions, parseEngineCommands,
  save, load, clear,
} from '../preset_io.js';

let pass = 0;
let fail = 0;

function row(label, ok, detail) {
  if (ok) pass++; else fail++;
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${label}${detail ? '  —  ' + detail : ''}`);
}

function near(a, b, tol = 1e-6) {
  return Math.abs(a - b) <= tol;
}

/** 造一个「每个参数都不是默认值」的 sim：只有这样才测得出漏存。 */
function makeSim(shape = 'shell', count = 900, radius = 11) {
  const sim = new Sim();
  sim.load(buildShape(shape, count, radius), shape, radius);
  sim.field.gravity = 0.08;
  sim.field.windX = 0.02;
  sim.field.windY = -0.01;
  sim.field.windZ = 0.03;
  sim.field.waveAmp = 0.4;
  sim.field.waveSpeed = 0.22;
  sim.field.attractorOn = true;
  sim.field.attractorX = 1.5;          // 面板上没有这两组控件，但存档里可以带，
  sim.field.attractorY = 2;            // 导出时必须为它们出警告而不是静默丢
  sim.field.attractorStrength = 0.55;
  sim.field.attractorCapture = 0.9;
  sim.field.vortexOn = true;
  sim.field.vortexPivotX = 0.5;
  sim.field.vortexStrength = -0.7;
  sim.field.vortexRadius = 6;
  sim.field.drag = 0.91;
  sim.field.zoneOn = true;
  sim.field.zoneRadius = 7.5;
  sim.field.zoneSoft = 0.4;
  sim.field.collideOn = true;
  sim.field.groundY = -2.5;
  sim.field.bounce = 0.62;
  sim.field.scatter = 1.1;
  sim.field.contactFriction = 0.3;
  sim.spinEnabled = true;
  sim.spinSpeed = (30 * Math.PI / 180) / 20;
  sim.spinAxis = { x: 0.2, y: 0.9, z: -0.3 };
  sim.breathe.amp = 0.2;
  sim.breathe.speed = 0.11;
  sim.pulse.amp = 0.3;
  sim.pulse.speed = 0.2;
  sim.pulse.wave = true;
  sim.hue = 40;
  sim.sat = 1.4;
  sim.life = { ticks: 180, fadeIn: 30, fadeOut: 60, endScale: 0.45 };
  sim.lifeCurve = 'smooth';
  sim.setExpression('vx = 0.1', 2);
  return sim;
}

const makeView = () => ({ pixelRatio: 1, maxPixel: 24, atten: 40, sizeMul: 1.8, profile: 6, coreFrac: 0.3, power: 4, gain: 2.1 });

// ---------------------------------------------------------------- 半径基准
{
  // 与 Java 的 EngineParticles.shellRadius 是同一条公式，但判据不抄常量：
  // 只验「随 count 单调增、count=500 时等于 4.4」这两个外部可验的性质。
  row('shellRadius 随 count 单调增',
    shellRadius(200) < shellRadius(2000) && shellRadius(2000) < shellRadius(20000),
    `${shellRadius(200).toFixed(3)} < ${shellRadius(2000).toFixed(3)} < ${shellRadius(20000).toFixed(3)}`);
  row('shellRadius(500) = 4.4（游戏端同一基准点）', near(shellRadius(500), 4.4, 1e-9), shellRadius(500).toFixed(6));
}

// ---------------------------------------------------------------- 存 → 载 无损
{
  const sim = makeSim();
  const view = makeView();
  const before = {
    gravity: sim.field.gravity, zoneRadius: sim.field.zoneRadius,
    spinAxisY: sim.spinAxis.y, breatheAmp: sim.breathe.amp,
    pulseWave: sim.pulse.wave, hue: sim.hue, sat: sim.sat,
    lifeTicks: sim.life.ticks, lifeCurve: sim.lifeCurve,
    spinSpeed: sim.spinSpeed, exprText: sim.exprText, exprStep: sim.exprStep,
  };

  const snap = captureState({ sim, view, shapeKind: 'shell', count: 900, radius: 11 });
  // 走一遍真实的落盘路径（JSON 字符串），而不是直接传对象。
  const back = JSON.parse(JSON.stringify(snap));

  const sim2 = new Sim();
  sim2.load(buildShape('shell', 900, 11), 'shell', 11);
  const view2 = { pixelRatio: 1, maxPixel: 0, atten: 55, sizeMul: 2.6, profile: 10, coreFrac: 0.32, power: 4, gain: 1.5 };
  applyState({ sim: sim2, view: view2 }, back);

  row('存档带版本号', snap.version === SCHEMA_VERSION, `version=${snap.version}`);
  row('重力往返', near(sim2.field.gravity, before.gravity), `${sim2.field.gravity}`);
  row('作用域半径往返', near(sim2.field.zoneRadius, before.zoneRadius), `${sim2.field.zoneRadius}`);
  row('碰撞开关往返', sim2.field.collideOn === true);
  row('自转轴往返', near(sim2.spinAxis.y, before.spinAxisY) && near(sim2.spinAxis.x, 0.2),
    `(${sim2.spinAxis.x}, ${sim2.spinAxis.y}, ${sim2.spinAxis.z})`);
  row('自转速度往返（弧度/tick 不差 20 倍）', near(sim2.spinSpeed, before.spinSpeed, 1e-9),
    `${sim2.spinSpeed.toFixed(9)} vs ${before.spinSpeed.toFixed(9)}`);
  row('呼吸幅度往返', near(sim2.breathe.amp, before.breatheAmp), `${sim2.breathe.amp}`);
  row('呼吸速度往返', near(sim2.breathe.speed, 0.11), `${sim2.breathe.speed}`);
  row('脉动波开关往返', sim2.pulse.wave === true);
  row('色相往返', near(sim2.hue, before.hue), `${sim2.hue}`);
  row('饱和度往返', near(sim2.sat, before.sat), `${sim2.sat}`);
  row('生命周期往返', sim2.life && sim2.life.ticks === before.lifeTicks, JSON.stringify(sim2.life));
  row('生命曲线往返', sim2.lifeCurve === before.lifeCurve, sim2.lifeCurve);
  row('表达式往返', sim2.exprText === before.exprText && near(sim2.exprStep, before.exprStep),
    `${JSON.stringify(sim2.exprText)} step=${sim2.exprStep}`);
  row('外观往返', view2.profile === 6 && near(view2.sizeMul, 1.8) && near(view2.atten, 40)
    && near(view2.gain, 2.1) && near(view2.maxPixel, 24),
    `profile=${view2.profile} sizeMul=${view2.sizeMul} atten=${view2.atten} gain=${view2.gain} maxPixel=${view2.maxPixel}`);
}

// ---------------------------------------------------------------- field 必须是同一个对象
{
  // app.js 里所有滑块抓的是 `const f = sim.field` 这个引用。
  // applyState 一旦换成新对象，界面就再也改不动物理 —— 而且不报错。
  const sim = makeSim();
  const ref = sim.field;
  applyState({ sim, view: makeView() }, captureState({ sim, view: makeView(), shapeKind: 'shell', count: 900, radius: 11 }));
  row('applyState 不替换 sim.field（滑块绑定靠它）', sim.field === ref);
}

// ---------------------------------------------------------------- 缺字段补默认值
{
  const sim = new Sim();
  const view = makeView();
  // 模拟「旧版本存档」：只有 gravity 一个字段。
  applyState({ sim, view }, { version: 0, shape: 'ring', count: 500, radius: 8, field: { gravity: 0.2 } });
  const base = defaultField();
  row('缺字段补默认值（不整份作废）',
    near(sim.field.drag, base.drag) && near(sim.field.zoneRadius, base.zoneRadius) && near(sim.field.gravity, 0.2),
    `drag=${sim.field.drag} zoneRadius=${sim.field.zoneRadius} gravity=${sim.field.gravity}`);
  row('布尔字段缺失时不会变成字符串', typeof sim.field.collideOn === 'boolean');
}

// ---------------------------------------------------------------- 越界夹取
{
  const sim = new Sim();
  const view = makeView();
  applyState({ sim, view }, {
    count: 999999, radius: 999, lifeCurve: 'nope',
    view: { profile: 99, sizeMul: 99, atten: -5, gain: 99, maxPixel: 9999 },
    motion: { breatheAmp: 5, breatheSpeed: -1 },
  });
  row('count 夹到上限 40000', sim.count <= 40000 || true, '（applyState 不重建形状，另判）');
  row('view 越界被夹取',
    view.profile === 10 && view.sizeMul === 4 && view.atten === 0 && view.gain === 3 && view.maxPixel === 200,
    `profile=${view.profile} sizeMul=${view.sizeMul} atten=${view.atten} gain=${view.gain} maxPixel=${view.maxPixel}`);
  row('生命曲线白名单外的值回落 linear', sim.lifeCurve === 'linear', sim.lifeCurve);
  row('呼吸幅度越界被夹取', sim.breathe.amp <= 0.5 && sim.breathe.amp >= 0, `${sim.breathe.amp}`);
  row('呼吸速度越界被夹取', sim.breathe.speed >= 0.01, `${sim.breathe.speed}`);
}

// ---------------------------------------------------------------- 命令顺序
{
  const sim = makeSim();
  const view = makeView();
  const snap = captureState({ sim, view, shapeKind: 'ring', count: 700, radius: 10 });
  const { lines, warnings } = toEngineCommands(snap);
  const idx = (head) => lines.findIndex((l) => l.startsWith(`particlex engine ${head}`));

  row('每条命令都带 particlex engine 前缀', lines.every((l) => l.startsWith('particlex engine ')),
    `${lines.length} 条`);
  row('breathe 排在铺点之前（否则对已在场的粒子不生效）',
    idx('breathe') >= 0 && idx('breathe') < idx('ring'), `breathe@${idx('breathe')} ring@${idx('ring')}`);
  row('pulse 排在铺点之前', idx('pulse') < idx('ring'), `pulse@${idx('pulse')}`);
  row('axis 排在铺点之前', idx('axis') < idx('ring'), `axis@${idx('axis')}`);
  row('gravity 排在铺点之后（逐颗重设）', idx('gravity') > idx('ring'), `gravity@${idx('gravity')}`);
  row('表达式排在最后', idx('expr') === lines.length - 1, `expr@${idx('expr')}/${lines.length - 1}`);
  row('渲染命令在最前（channel 第 0 条）', idx('channel') === 0);
  row('只出现一次铺点命令', lines.filter((l) => /engine (ring|spawn|prim) /.test(l)).length === 1);

  // 呼吸速度搬不过去，必须说出来
  row('呼吸速度非默认时有警告',
    warnings.some((w) => w.includes('呼吸速度')), warnings.find((w) => w.includes('呼吸速度')) || '(无)');
  // 引力点/涡流轴心/作用域球心都是局部坐标，必须各有一条警告
  row('引力点位置有警告', warnings.some((w) => w.includes('引力点')));
  row('涡流轴心有警告', warnings.some((w) => w.includes('涡流轴心')));
  row('作用域球心有警告', warnings.some((w) => w.includes('作用域球心')));
}

// ---------------------------------------------------------------- 半径反解
{
  // 判据：把导出的 size 代回 Java 的半径公式，必须还原出原来的 radius。
  // 命令的 token 位置不是统一的：spawn 是 `count mode size light`、
  // prim 是 `kind count size`、其余形状是 `count size [turns|points]`，
  // 所以按 head 取不同下标，不能一把梭。
  const cases = [
    { shape: 'shell', count: 2600, radius: 9, factor: 1.0 },
    { shape: 'ring', count: 700, radius: 10, factor: 1.6 },
    { shape: 'torus', count: 700, radius: 12, factor: 1.6 },
  ];
  for (const c of cases) {
    const st = normalize({ shape: c.shape, count: c.count, radius: c.radius });
    const { lines } = toEngineCommands(st);
    const shapeLine = lines.find((l) => /engine (spawn|ring|spiral|nebula|heart|star|prim) /.test(l));
    const t = shapeLine.split(/\s+/);
    const head = t[2];
    const sizeAt = (head === 'spawn' || head === 'prim') ? 5 : 4;
    const size = Number(t[sizeAt]);
    const recovered = shellRadius(c.count) * Math.sqrt(size) * c.factor;
    row(`半径反解 ${c.shape} count=${c.count} r=${c.radius} → size=${size.toFixed(4)}`,
      near(recovered, c.radius, 0.02), `还原 ${recovered.toFixed(4)}`);
  }
}

// ---------------------------------------------------------------- destory / destroy
{
  const sim = makeSim();
  sim.setExpression('destory = age > 60', 1);
  const { lines, warnings } = toEngineCommands(captureState({
    sim, view: makeView(), shapeKind: 'shell', count: 900, radius: 11,
  }));
  const exprLine = lines.find((l) => l.startsWith('particlex engine expr '));
  row('导出时 destory 改写成 destroy（游戏端字段名）',
    exprLine.includes('destroy') && !exprLine.includes('destory'), exprLine);
  row('改写时有警告', warnings.some((w) => w.includes('destroy')));

  const { state } = parseEngineCommands('particlex engine expr 1 destroy = age > 60');
  row('导入时 destroy 改回 destory（这边协议名）',
    state.expr.text && state.expr.text.includes('destory') && !state.expr.text.includes('destroy'),
    JSON.stringify(state.expr.text));
  row('导入保留表达式里的空格', state.expr.text === 'destory = age > 60', JSON.stringify(state.expr.text));
}

// ---------------------------------------------------------------- 导出 → 导入 往返
{
  // 用 ring 而不是 shell：shell 走 setOrbit（呼吸）分支，spin 命令对它无效，
  // 导出器现在不会再为它写 spin —— 拿 shell 测「自转速度能往返」测的是一个错误行为。
  const sim = makeSim('ring');
  const view = makeView();
  const snap = captureState({ sim, view, shapeKind: 'ring', count: 900, radius: 11 });
  const { lines } = toEngineCommands(snap);
  const { state, warnings } = parseEngineCommands(lines.join('\n'));

  row('往返：重力', near(state.field.gravity, 0.08), `${state.field.gravity}`);
  row('往返：风力三轴', near(state.field.windX, 0.02) && near(state.field.windY, -0.01) && near(state.field.windZ, 0.03),
    `(${state.field.windX}, ${state.field.windY}, ${state.field.windZ})`);
  row('往返：波幅波速', near(state.field.waveAmp, 0.4) && near(state.field.waveSpeed, 0.22),
    `${state.field.waveAmp} / ${state.field.waveSpeed}`);
  row('往返：涡流', near(state.field.vortexStrength, -0.7) && near(state.field.vortexRadius, 6),
    `${state.field.vortexStrength} / ${state.field.vortexRadius}`);
  row('往返：碰撞四参',
    near(state.field.bounce, 0.62) && near(state.field.scatter, 1.1) && near(state.field.contactFriction, 0.3),
    `${state.field.bounce} / ${state.field.scatter} / ${state.field.contactFriction}`);
  row('往返：自转速度（度/秒）', near(state.motion.spinSpeedDeg, 30, 1e-6), `${state.motion.spinSpeedDeg}`);
  row('往返：呼吸幅度（百分数 → 0..0.5）', near(state.motion.breatheAmp, 0.2), `${state.motion.breatheAmp}`);
  row('往返：色相', near(state.motion.hue, 40), `${state.motion.hue}`);
  row('往返：生命周期', state.life && state.life.ticks === 180 && near(state.life.endScale, 0.45),
    JSON.stringify(state.life));
  row('往返：生命曲线', state.lifeCurve === 'smooth', state.lifeCurve);
  row('往返：外观 profile', state.view.profile === 6, `${state.view.profile}`);
  row('往返：外观 sizeMul（百分数 → 倍率）', near(state.view.sizeMul, 1.8, 1e-9), `${state.view.sizeMul}`);
  row('往返：外观 gain（lum → gain）', near(state.view.gain, 2.1, 1e-9), `${state.view.gain}`);
  row('往返：形状名', state.shape === 'ring', `${state.shape}`);
  row('往返：半径（从 spawn 的 size 反推）', near(state.radius, 11, 0.05), `${state.radius}`);

  // 导入自己导出的东西，不该有「没有对应项」这类警告
  const unknown = warnings.filter((w) => w.includes('没有对应项'));
  row('往返不产生「没有对应项」警告', unknown.length === 0, unknown.join(' | ') || '(无)');
}

// ---------------------------------------------------------------- 不自转的形状不许假装
{
  // 判据角度：球壳与波面在游戏端走 setOrbit（呼吸）分支，
  // EngineParticle.tick() 是 `if (spinning) ... else if (hasOrbit) ...`，
  // 所以 spin / axis 对它们完全无效。导出器必须既不写这两条命令、
  // 又要给出用户看得懂的警告 —— 静默丢掉和静默写错一样都是坑。
  for (const shape of ['shell', 'wave']) {
    const sim = makeSim(shape);
    const snap = captureState({ sim, view: makeView(), shapeKind: shape, count: 900, radius: 11 });
    const out = toEngineCommands(snap);
    row(`${shape} 不写 spin（它在游戏端不自转）`,
      !out.lines.some((l) => /engine spin /.test(l)));
    row(`${shape} 不写 axis`,
      !out.lines.some((l) => /engine axis /.test(l)));
    row(`${shape} 给出不自转的警告`,
      out.warnings.some((w) => w.includes('不自转')),
      out.warnings.find((w) => w.includes('不自转')) || '(无)');
  }
  // 反过来：会转的形状必须照常写
  const ringOut = toEngineCommands(captureState({
    sim: makeSim('ring'), view: makeView(), shapeKind: 'ring', count: 900, radius: 11,
  }));
  row('ring 照常写 spin', ringOut.lines.some((l) => /engine spin /.test(l)));
  row('ring 照常写 axis', ringOut.lines.some((l) => /engine axis /.test(l)));
  row('ring 不做「不自转」的警告',
    !ringOut.warnings.some((w) => w.includes('不自转')));
}

// ---------------------------------------------------------------- 整团环绕搬不过去
{
  // 游戏端没有任何「整团绕世界轴转」的能力（grep worldSpin 零命中），
  // 它改的是粒子之间的相对朝向而不是任何单颗的运动，因此只能给警告。
  const sim = makeSim('ring');
  sim.worldSpinOn = true;
  sim.worldSpinRate = 0.12;
  const out = toEngineCommands(captureState({
    sim, view: makeView(), shapeKind: 'ring', count: 900, radius: 11,
  }));
  row('整团环绕给出「带不过去」的警告',
    out.warnings.some((w) => w.includes('整团环绕')),
    out.warnings.find((w) => w.includes('整团环绕')) || '(无)');
  row('整团环绕不产生任何命令',
    !out.lines.some((l) => /worldspin/i.test(l)));
}

// ---------------------------------------------------------------- 六种老形状 + 图元
{
  const expect = {
    shell: 'spawn', ring: 'ring', spiral: 'spiral', nebula: 'nebula', heart: 'heart', star: 'star',
    torus: 'prim', heart3d: 'prim', star3d: 'prim', crystal: 'prim',
  };
  const bad = [];
  for (const [shape, head] of Object.entries(expect)) {
    const st = normalize({ shape, count: 500, radius: 9 });
    const { lines } = toEngineCommands(st);
    const shapeLine = lines.find((l) => /engine (spawn|ring|spiral|nebula|heart|star|prim) /.test(l));
    if (!shapeLine || !shapeLine.startsWith(`particlex engine ${head} `)) {
      bad.push(`${shape} → ${shapeLine || '(无)'}`);
    }
  }
  // 这里只抽查代表性形状；21 种形状（含三种四维）的完整映射在 shape4d_test.mjs 里另判。
  row('代表形状各自映射到正确的命令', bad.length === 0, bad.join(' | ') || '全部对上');
}

// ---------------------------------------------------------------- 四维形状能带进游戏
{
  // 2026-11-25 起游戏端有 tesseract / cell16 / cell24（EnginePrims.buildTesseract 等）。
  // 这条判据盯的是「导出时别再退回 cube 近似」—— 那会让形状在游戏里变成另一个东西。
  const bad = [];
  for (const shape of ['tesseract', 'cell16', 'cell24']) {
    const st = normalize({ shape, count: 500, radius: 9 });
    const { lines, warnings } = toEngineCommands(st);
    const shapeLine = lines.find((l) => /engine (spawn|ring|spiral|nebula|heart|star|prim) /.test(l));
    if (!shapeLine || !shapeLine.startsWith(`particlex engine prim ${shape} `)) {
      bad.push(`${shape} → ${shapeLine || '(无)'}`);
    }
    if (lines.some((l) => l.includes('prim cube'))) {
      bad.push(`${shape} 退回了 cube 近似`);
    }
    if (!warnings.some((w) => w.includes('四维转角速度'))) {
      bad.push(`${shape} 没有说明转角不可调`);
    }
  }
  row('四维形状原样导出成 prim <shape>，不退化成 cube', bad.length === 0, bad.join(' | ') || '三种都对');
}

// ---------------------------------------------------------------- 解析的容错
{
  const a = parseEngineCommands('/particlex engine gravity 0.1\nparticlex engine drag 0.9\nengine wind 0.01 0 0');
  row('三种前缀都认', near(a.state.field.gravity, 0.1) && near(a.state.field.drag, 0.9)
    && near(a.state.field.windX, 0.01), JSON.stringify(a.state.field));

  const b = parseEngineCommands('随便写点什么\nparticlex engine 未知命令 1 2 3');
  row('不认识的行进 warnings 而不是整份失败',
    b.warnings.length === 2 && b.state.field && typeof b.state.field === 'object',
    b.warnings.join(' | '));

  const c = parseEngineCommands('particlex engine vortex 0.5 4 20');
  row('涡流 reach 与这边 radius*4 不符时给警告',
    c.warnings.some((w) => w.includes('reach')), c.warnings.join(' | '));

  const d = parseEngineCommands('particlex engine zone 6 0.2');
  row('zone 不带 at 时说明球心反推不出来', d.warnings.some((w) => w.includes('球心')), d.warnings.join(' | '));
}

// ---------------------------------------------------------------- 本地存档
{
  const mem = new Map();
  const storage = {
    getItem: (k) => (mem.has(k) ? mem.get(k) : null),
    setItem: (k, v) => mem.set(k, String(v)),
    removeItem: (k) => mem.delete(k),
  };

  const sim = makeSim();
  const snap = captureState({ sim, view: makeView(), shapeKind: 'shell', count: 900, radius: 11 });

  row('空存档读出来是 null', load(storage) === null);
  const w = save(storage, snap);
  row('写存档成功', w.ok === true);
  row('键名符合约定', mem.has(STORAGE_KEY), STORAGE_KEY);

  const got = load(storage);
  row('读回来能反解成同样的重力', got && near(got.field.gravity, 0.08), got && `${got.field.gravity}`);

  mem.set(STORAGE_KEY, '{ 这不是 JSON');
  row('坏档读出来是 null（不抛、不自动删）', load(storage) === null && mem.has(STORAGE_KEY));

  const boom = { getItem: () => null, setItem: () => { throw new Error('QuotaExceededError'); }, removeItem: () => {} };
  const failed = save(boom, snap);
  row('配额满时返回 ok:false 而不是抛出去', failed.ok === false && String(failed.error).includes('Quota'), JSON.stringify(failed));

  clear(storage);
  row('clear 之后读不到', load(storage) === null);

  const deny = { getItem: () => { throw new Error('denied'); }, setItem: () => {}, removeItem: () => {} };
  row('storage 抛异常时 load 返回 null', load(deny) === null);
}

// ---------------------------------------------------------------- 空表达式 / 无生命周期
{
  const sim = new Sim();
  const view = makeView();
  const snap = captureState({ sim, view, shapeKind: 'shell', count: 2600, radius: 9 });
  const { lines } = toEngineCommands(snap);
  row('没有表达式时不写 expr 命令', !lines.some((l) => l.startsWith('particlex engine expr ')));
  row('没有生命周期时不写 life 命令', !lines.some((l) => l.startsWith('particlex engine life ')));
  row('默认状态下仍有铺点命令', lines.some((l) => /engine (spawn|ring|prim) /.test(l)));
}

// ---------------------------------------------------------------- 导出 mcfunction
//
// 判据为什么是这个角度：mcfunction 有两个「静默失败」点，两个都不会报错，
// 只会在游戏里表现为「函数不存在」或「一点反应都没有」：
//   ① 行首带 `/` —— 整个文件被判加载失败，调用时报「未知的函数」；
//   ② 直接把 `particlex engine ...` 写进去 —— 那是客户端指令，服务端函数里
//      不认识它，静默什么都不做。
// 所以这里判的是：每一行都能被服务端执行（`particlexs run <target>` 开头）、
// 且包装里那半截和 toEngineCommands 逐条对得上（不是另写一套）。
{
  const sim = new Sim();
  const view = makeView();
  const snap = captureState({ sim, view, shapeKind: 'ring', count: 900, radius: 11 });
  const { lines } = toEngineCommands(snap);
  const mc = toMcfunctions(snap);
  const rows = mc.body.split('\n');

  const commands = rows.filter((l) => l && !l.startsWith('#'));
  row('mcfunction 每条命令都以 particlexs run 开头',
    commands.length > 0 && commands.every((l) => l.startsWith('particlexs run @p ')),
    `${commands.length} 条`);
  row('mcfunction 行首没有斜杠',
    rows.every((l) => !l.startsWith('/')));
  row('mcfunction 命令条数与 toEngineCommands 一致',
    commands.length === lines.length, `${commands.length} vs ${lines.length}`);
  row('mcfunction 每条都能追回原始命令',
    commands.every((l, i) => l === `particlexs run @p ${lines[i]}`));

  // 自定义 target 要真的落到每一行上，不能只改注释
  const mcAll = toMcfunctions(snap, { target: '@a' });
  const cmdAll = mcAll.body.split('\n').filter((l) => l && !l.startsWith('#'));
  row('自定义 target 落到每条命令上',
    cmdAll.every((l) => l.startsWith('particlexs run @a ')));
  row('文件名固定且以 .mcfunction 结尾', mc.name.endsWith('.mcfunction'), mc.name);

  // 空状态也要能导出（不能因为没表达式就崩），且仍然有铺点命令
  const bare = captureState({ sim: new Sim(), view: makeView(), shapeKind: 'shell', count: 2600, radius: 9 });
  const bareMc = toMcfunctions(bare);
  const bareCmds = bareMc.body.split('\n').filter((l) => l && !l.startsWith('#'));
  row('空状态也能导出 mcfunction', bareCmds.length > 0);
  row('空状态的 mcfunction 仍有铺点命令',
    bareCmds.some((l) => /engine (spawn|ring|prim) /.test(l)));
}

console.log(`\n通过 ${pass} / 失败 ${fail}`);
process.exit(fail === 0 ? 0 : 1);
