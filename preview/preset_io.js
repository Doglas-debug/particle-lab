import { buildShape } from './forces.js';

// 参数的序列化、持久化与「导出成游戏命令」。
//
// 这个文件只搬数据，不碰 DOM、不碰渲染 —— 判据脚本要在 node 里直接跑它，
// 所以所有函数都收普通对象（sim / view 都是），不读 window。
//
// 三件事：
//   1. captureState / applyState：页面状态 ↔ 一份纯 JSON。自动保存和导入都走它。
//   2. toEngineCommands：同一份 JSON → 一串能直接粘进游戏聊天的 `particlex engine ...`。
//   3. parseEngineCommands：命令文本 → 部分 JSON（尽力而为，解不出的列进 warnings）。
//
// 为什么要有第 2 条：这个页面存在的理由就是「先在这里看清力场，再拿去游戏里用」。
// 在那之前参数只活在 40 个滑块里，关掉页面就没法带走。
//
// ---------------------------------------------------------------- 两引擎不可映射的地方
//
// 导出不是无损的，下面每一条都会变成一条 warning 摆在用户眼前，而不是静默丢掉：
//
//   · 涡流 reach：游戏端是独立参数（默认 12），这边写死 radius*4。
//   · 涡流轴心：游戏端用场上包围盒中心，这边可以是任意 vortexPivot。
//   · 引力点位置：游戏端固定在「眼位 + 视线方向 6 格」，命令里根本没有坐标参数。
//   · 作用域球心：游戏端是世界坐标，这边是相对原点的局部坐标。
//   · 半径：游戏端的 radius 是从 count 和 size 算出来的（shellRadius(count)·√size·1.6），
//     这边的 radius 是独立滑块。导出时只能反解 size 去凑，凑不上就夹取并警告。
//   · 呼吸速度：游戏端写死 0.05，命令改不了。
//   · 生命 startScale：游戏端恒 1.0，命令改不了（这边也没有这个参数，一致）。

import { defaultField, isShape4d } from './forces.js';

export const SCHEMA_VERSION = 1;

/** localStorage 的键。与 web/ 的 `particle-lab.scene.v1` 同一套命名。 */
export const STORAGE_KEY = 'particle-lab.preview.v1';

/** 半径反解的基准：与 Java 的 EngineParticles.shellRadius 同一条公式。 */
export function shellRadius(count) {
  return 3.5 + 0.9 * Math.sqrt(Math.max(1, count) / 500.0);
}

// ---------------------------------------------------------------- 采集 / 回填

/**
 * 把当前状态收成一份可 JSON 化的快照。
 *
 * 只收「配置」，不收仿真态。sim 里那十几份 Float32Array（每颗粒子的位置、速度、
 * 自转相位）是运行结果不是参数 —— 存下来几十万个数，下次载入还得重算，
 * 而重算一次 2600 颗只要 0.77 ms。
 *
 * @param {object} o
 * @param {object} o.sim    Sim 实例
 * @param {object} o.view   渲染参数（app.js 里那个 view）
 * @param {string} o.shapeKind
 * @param {number} o.count
 * @param {number} o.radius
 * @param {string} [o.exprText] 文本框里的内容。省略时用 sim 上已生效的那份。
 */
export function captureState({ sim, view, shapeKind, count, radius, exprText }) {
  return {
    version: SCHEMA_VERSION,
    shape: shapeKind,
    count,
    radius,
    field: { ...sim.field },
    motion: {
      spinEnabled: sim.spinEnabled,
      // 内部存弧度/tick，存盘用度/秒 —— 与界面上的滑块和游戏命令同一单位，
      // 人打开 JSON 能直接看懂，也能直接抄进 game。
      spinSpeedDeg: sim.spinSpeed * 20 * 180 / Math.PI,
      spinAxis: { ...sim.spinAxis },
      // 整团环绕是「看」的设置，游戏里没有对应命令（它不改粒子相对关系），
      // 所以只进退存档、不进导出命令。默认 false —— 开着会让人误以为形状在自转。
      worldSpinOn: Boolean(sim.worldSpinOn),
      worldSpinRate: sim.worldSpinRate,
      breatheAmp: sim.breathe.amp,
      breatheSpeed: sim.breathe.speed,
      pulseAmp: sim.pulse.amp,
      pulseSpeed: sim.pulse.speed,
      pulseWave: sim.pulse.wave,
      hue: sim.hue,
      sat: sim.sat,
    },
    expr: {
      text: exprText !== undefined ? exprText : sim.exprText,
      step: sim.exprStep,
    },
    life: sim.life ? { ...sim.life } : null,
    lifeCurve: sim.lifeCurve,
    view: {
      profile: view.profile,
      sizeMul: view.sizeMul,
      atten: view.atten,
      gain: view.gain,
      maxPixel: view.maxPixel,
    },
  };
}

function num(v, fallback) {
  const n = Number(v);
  return Number.isFinite(n) ? n : fallback;
}

function clamp(v, lo, hi) {
  return v < lo ? lo : (v > hi ? hi : v);
}

/**
 * 把一份快照收拾成「字段齐全、数值合法」的形式。
 *
 * 缺的字段一律补默认值，而不是整份作废：存档可能来自旧版本（加了新滑块），
 * 也可能是用户手改的 JSON。补默认值后至少还能打开，只是新参数是默认的。
 */
export function normalize(raw, warnings = []) {
  const src = (raw && typeof raw === 'object') ? raw : {};
  if (src.version !== undefined && src.version > SCHEMA_VERSION) {
    warnings.push(`存档版本 ${src.version} 比这个页面新（当前 ${SCHEMA_VERSION}），只认能认的字段`);
  }

  const base = defaultField();
  const field = { ...base };
  const rawField = (src.field && typeof src.field === 'object') ? src.field : {};
  for (const key of Object.keys(base)) {
    if (rawField[key] === undefined) continue;
    if (typeof base[key] === 'boolean') {
      field[key] = Boolean(rawField[key]);
    } else {
      field[key] = num(rawField[key], base[key]);
    }
  }

  const m = (src.motion && typeof src.motion === 'object') ? src.motion : {};
  const v = (src.view && typeof src.view === 'object') ? src.view : {};
  const e = (src.expr && typeof src.expr === 'object') ? src.expr : {};

  const life = src.life && typeof src.life === 'object'
    ? {
      ticks: Math.round(num(src.life.ticks, 120)),
      fadeIn: Math.round(num(src.life.fadeIn, 20)),
      fadeOut: Math.round(num(src.life.fadeOut, 50)),
      endScale: num(src.life.endScale, 0.35),
    }
    : null;

  return {
    version: SCHEMA_VERSION,
    shape: typeof src.shape === 'string' && src.shape ? src.shape : 'shell',
    count: Math.round(clamp(num(src.count, 2600), 200, 40000)),
    radius: clamp(num(src.radius, 9), 2, 30),
    field,
    motion: {
      spinEnabled: Boolean(m.spinEnabled),
      spinSpeedDeg: clamp(num(m.spinSpeedDeg, 12), -573, 573),
      spinAxis: {
        x: clamp(num(m.spinAxis && m.spinAxis.x, 0), -1, 1),
        y: clamp(num(m.spinAxis && m.spinAxis.y, 1), -1, 1),
        z: clamp(num(m.spinAxis && m.spinAxis.z, 0), -1, 1),
      },
      worldSpinOn: Boolean(m.worldSpinOn),
      worldSpinRate: clamp(num(m.worldSpinRate, 0.12), 0, 1),
      breatheAmp: clamp(num(m.breatheAmp, 0.12), 0, 0.5),
      breatheSpeed: clamp(num(m.breatheSpeed, 0.05), 0.01, 0.4),
      pulseAmp: clamp(num(m.pulseAmp, 0), 0, 0.5),
      pulseSpeed: clamp(num(m.pulseSpeed, 0.05), 0.01, 0.4),
      pulseWave: Boolean(m.pulseWave),
      // 色相与饱和度都夹到界面上滑块的量程：从游戏命令导进来可能是 ±720 / 400%，
      // 不夹的话滑块会自己截断，而 sim 里留着界面上显示不出来的值。
      hue: clamp(num(m.hue, 0), -180, 180),
      sat: clamp(num(m.sat, 1), 0, 2),
    },
    expr: {
      text: typeof e.text === 'string' ? e.text : '',
      step: clamp(num(e.step, 1), 0.01, 10),
    },
    life,
    lifeCurve: ['linear', 'smooth', 'in', 'out'].includes(src.lifeCurve) ? src.lifeCurve : 'linear',
    view: {
      profile: Math.round(clamp(num(v.profile, 10), 0, 10)),
      sizeMul: clamp(num(v.sizeMul, 2.6), 0.4, 4),
      atten: clamp(num(v.atten, 55), 0, 120),
      gain: clamp(num(v.gain, 1), 0.3, 3),
      maxPixel: clamp(num(v.maxPixel, 0), 0, 200),
    },
  };
}

/**
 * 把快照写回 sim / view。
 *
 * 只改配置对象，不重建形状、不重置仿真 —— 调用方决定什么时候 rebuild()。
 * 这样「导入一份参数」在面板上能看到所有滑块同步跳过去，而画面不会突然重生。
 *
 * @returns {string[]} normalize 期间收集到的警告
 */
export function applyState({ sim, view }, raw) {
  const warnings = [];
  const st = normalize(raw, warnings);

  // field 走 Object.assign 而不是换对象：app.js 里的 `const f = sim.field`
  // 抓的是引用，换对象会让所有滑块绑定读到旧值。
  Object.assign(sim.field, st.field);

  sim.spinEnabled = st.motion.spinEnabled;
  sim.spinSpeed = (st.motion.spinSpeedDeg * Math.PI / 180) / 20;
  sim.spinAxis = { ...st.motion.spinAxis };
  sim.worldSpinOn = st.motion.worldSpinOn;
  sim.worldSpinRate = st.motion.worldSpinRate;
  sim.breathe.amp = st.motion.breatheAmp;
  sim.breathe.speed = st.motion.breatheSpeed;
  sim.pulse.amp = st.motion.pulseAmp;
  sim.pulse.speed = st.motion.pulseSpeed;
  sim.pulse.wave = st.motion.pulseWave;
  sim.hue = st.motion.hue;
  sim.sat = st.motion.sat;
  sim.life = st.life ? { ...st.life } : null;
  sim.lifeCurve = st.lifeCurve;
  if (st.expr.text) sim.setExpression(st.expr.text, st.expr.step);
  else sim.setExpression('', st.expr.step);

  view.profile = st.view.profile;
  view.sizeMul = st.view.sizeMul;
  view.atten = st.view.atten;
  view.gain = st.view.gain;
  view.maxPixel = st.view.maxPixel;

  return warnings;
}

// ---------------------------------------------------------------- 导出成游戏命令

/**
 * 数字格式化：去掉浮点尾巴（0.30000000000000004 → 0.3），但保留有效位数。
 *
 * 直接用 toFixed 会把 0.96 写成 0.960，命令能读只是不好看；
 * 直接用 String 又会把 1.0 写成 "1"，而 Java 那边的 Double 参数照样接受。
 * 所以走「先 toFixed 再剥零」。
 */
function fmt(v, decimals = 4) {
  const s = Number(v).toFixed(decimals);
  return s.includes('.') ? s.replace(/0+$/, '').replace(/\.$/, '') : s;
}

/** 整数参数：夹取 + 取整。 */
function int(v, lo, hi) {
  return Math.round(clamp(Number(v), lo, hi));
}

/**
 * 反解 sizeScale：让 Java 端算出来的半径等于这边的 radius。
 *
 * 游戏端的半径不是参数，是推导出来的：
 *   spawn   ： radius = shellRadius(count) · √size
 *   形状/图元： radius = shellRadius(count) · √size · 1.6
 * 所以导出时只能反过来解 size = (radius / (shellRadius(count)·k))²。
 * 解不出来的情况（低于 0.05）会被夹取，调用方看见 warning 就知道半径对不上了。
 */
function solveSizeScale(radius, count, factor) {
  const base = shellRadius(count) * factor;
  const raw = (radius / base) ** 2;
  return raw;
}

const ENGINE_RANGE = {
  gravity: 20, wind: 20, waveAccel: 20, waveSpeed: [0.001, 20],
  attractStrength: 50, attractCapture: 64,
  vortexStrength: 50, vortexRadius: [0.1, 512], vortexReach: [0.1, 1024],
  zoneRadius: [0.1, 512], size: [0.05, 64], spawnSize: [0.1, 20],
};

/**
 * 生成可粘贴的命令序列，同时把「搬不过去的东西」列进 warnings。
 *
 * 顺序是有讲究的，不是随便排的：
 *   ① 只写静态字段的命令（breathe / pulse / pulsewave / axis）必须排在铺点**前面**,
 *      否则对已经在场的粒子不生效 —— 它们在 Java 侧只改静态字段，新生成的才继承。
 *   ② 铺点（形状命令）排在中间。
 *   ③ 逐颗重设的命令（重力、风、生命、表达式……）排在**后面**，它们会 forEachCurrent。
 * 渲染侧的（look / sprite / lum / atten ...）与粒子无关，放哪都行，这里统一放前面,
 * 这样粘贴后第一屏的观感就已经对了。
 *
 * @returns {{lines: string[], warnings: string[]}}
 */
/**
 * 哪些形状在游戏端真的会自转。
 *
 * 判据不是「有没有 spin 命令」，而是形状本身有没有公转半径：
 * 游戏端 EngineParticle.tick() 是 `if (spinning) ... else if (hasOrbit) ...`，
 * 只有调过 setSpin 的形状才有 spinning。预览器的 spinRadius 与它是同一个判据
 * （sim.step 里也是 `spinRadius === 0` 走呼吸分支），所以这里直接问 buildShape，
 * 不再抄一份名字清单 —— 抄一份就是两份真相，加一个形状必然漏一处。
 */
function shapeSpins(kind) {
  const key = String(kind);
  if (spinCache.has(key)) return spinCache.get(key);
  let spins = false;
  try {
    const shape = buildShape(key, 64, 9);
    for (let i = 0; i < 64; i++) {
      if (shape.spinRadius[i] !== 0) {
        spins = true;
        break;
      }
    }
  } catch (e) {
    // 未知形状名：当成会转，交给后续的铺点分支去报错，不要在这里静默吞掉。
    spins = true;
  }
  spinCache.set(key, spins);
  return spins;
}

const spinCache = new Map();

/**
 * 哪些形状不吃全局轴（engine axis）：它们各自带朝镜头的基。
 *
 * 游戏端 applySpinAxis 只在 spawnSpiral / spawnNebula / spawnPrim 里被调用；
 * ring 用 facingBasis()、heart / star 也是自带基，所以全局 axis 命令对它们无效。
 * 这条没法从数据判出来（buildShape 里没有「基」的概念），只能列名字。
 */
const OWN_BASIS_SHAPES = ['ring', 'heart', 'star', 'shell', 'wave',
  'circle', 'triangle', 'pentagon', 'sine'];

export function toEngineCommands(raw) {
  const warnings = [];
  const st = normalize(raw, warnings);
  const f = st.field;
  const m = st.motion;
  const out = [];
  const cmd = (s) => out.push(`particlex engine ${s}`);

  // ---- 渲染与观感（静态，顺序无关）
  cmd(`channel 0`);                                   // 原版 quad：光影下有光照
  cmd(`sprite ${st.view.profile}`);
  // sizeMul 是同一个量（两边都是「半边长 = size · sizeMul」那条公式），界面倍率 → 百分数。
  cmd(`look ${int(st.view.sizeMul * 100, 10, 400)} ${int(1.0 * 100, 1, 400)} 12`);
  cmd(`lum ${int(st.view.gain * 80, 1, 4000)}`);      // 游戏端 gain = targetLuminance / 0.8
  cmd(`atten ${fmt(st.view.atten)}`);
  cmd(`maxpx ${int(st.view.maxPixel, 0, 400)}`);
  cmd(`nodepth 1`);
  cmd(`sort 1`);

  // ---- 只写静态字段：必须在铺点之前
  const breathePercent = int(m.breatheAmp * 100, 0, 50);
  cmd(`breathe ${breathePercent}`);
  if (Math.abs(m.breatheSpeed - 0.05) > 1e-6) {
    warnings.push(`呼吸速度 ${fmt(m.breatheSpeed)} 带不过去：游戏端写死 0.05`);
  }
  const pulsePercent = int(m.pulseAmp * 100, 0, 60);
  if (pulsePercent > 0) {
    cmd(`pulse ${pulsePercent} ${int(m.pulseSpeed * 100, 0, 40)}`);
  }
  cmd(`pulsewave ${m.pulseWave ? 1 : 0}`);
  const canSpin = shapeSpins(st.shape);
  if (m.spinEnabled && !canSpin) {
    warnings.push(`${st.shape} 在游戏端不自转（它走的是「呼吸」那条分支），`
      + `spin / axis 都不会生效。想让它转：换一个有自转的形状`);
  }
  if (m.spinEnabled && canSpin) {
    const a = m.spinAxis;
    const isDefault = Math.abs(a.x) < 1e-9 && Math.abs(a.y - 1) < 1e-9 && Math.abs(a.z) < 1e-9;
    if (OWN_BASIS_SHAPES.includes(st.shape)) {
      warnings.push(`${st.shape} 用自己朝镜头的转轴，全局 axis 对它不起作用`
        + `（只影响以后生成的 spiral / nebula / 图元）`);
    }
    cmd(isDefault ? `axis reset` : `axis ${fmt(a.x)} ${fmt(a.y)} ${fmt(a.z)}`);
  }
  if (m.worldSpinOn && Math.abs(m.worldSpinRate) > 1e-6) {
    warnings.push(`「整团环绕」带不过去：游戏端没有让整团绕世界轴转的命令`
      + `（它改的是粒子之间的相对朝向，不是任何单个粒子的运动）`);
  }

  // ---- 铺点
  const legacy = ['shell', 'ring', 'spiral', 'nebula', 'heart', 'star'];
  if (legacy.includes(st.shape)) {
    // shell 用 spawn（半径因子 1.0），其余六种走 spawnShape（因子 1.6）。
    const factor = st.shape === 'shell' ? 1.0 : 1.6;
    const size = solveSizeScale(st.radius, st.count, factor);
    const sizeClamped = clamp(size, st.shape === 'shell' ? 0.1 : 0.05, 20);
    if (Math.abs(sizeClamped - size) > 1e-6) {
      warnings.push(`半径 ${fmt(st.radius)} 在游戏端表达不出来，size 夹到 ${fmt(sizeClamped)}`
        + `（按 count=${st.count} 反解应为 ${fmt(size)}）`);
    }
    if (st.shape === 'shell') {
      cmd(`spawn ${st.count} 0 ${fmt(sizeClamped)} 1`);
    } else if (st.shape === 'spiral') {
      cmd(`spiral ${st.count} ${fmt(sizeClamped)} 3`);
    } else if (st.shape === 'star') {
      cmd(`star ${st.count} ${fmt(sizeClamped)} 5`);
    } else {
      cmd(`${st.shape} ${st.count} ${fmt(sizeClamped)}`);
    }
  } else {
    const size = solveSizeScale(st.radius, st.count, 1.6);
    const sizeClamped = clamp(size, 0.05, 64);
    if (Math.abs(sizeClamped - size) > 1e-6) {
      warnings.push(`半径 ${fmt(st.radius)} 在游戏端表达不出来，size 夹到 ${fmt(sizeClamped)}`);
    }
    if (isShape4d(st.shape)) {
      // 游戏端没有四维顶点表，`prim tesseract` 会直接被拒（"未知的图元形状"），
      // 后面所有命令照跑但场上什么都没有 —— 那种沉默比报错更糟。
      // 用 cube 近似：4D 线框投影下来本来就是一个立方体轮廓，至少形状对得上。
      warnings.push(`${st.shape} 是四维形体，游戏端没有它 —— 这里用 cube 近似导出。`
        + '想看真正的四维转动只能在预览器里（它每 tick 在 4D 里转完再投影）');
      cmd(`prim cube ${st.count} ${fmt(clamp(size * 1.6, 0.05, 64))}`);
    } else {
      cmd(`prim ${st.shape} ${st.count} ${fmt(sizeClamped)}`);
    }
  }

  // ---- 逐颗重设的力场
  cmd(`gravity ${fmt(clamp(f.gravity, -ENGINE_RANGE.gravity, ENGINE_RANGE.gravity))}`);
  cmd(`drag ${fmt(f.drag)}`);
  if (f.windX !== 0 || f.windY !== 0 || f.windZ !== 0) {
    cmd(`wind ${fmt(f.windX)} ${fmt(f.windY)} ${fmt(f.windZ)}`);
  }
  if (f.waveAmp !== 0) {
    cmd(`wave ${fmt(f.waveAmp)} ${fmt(clamp(f.waveSpeed, 0.001, 20))}`);
  }
  if (f.attractorOn) {
    // 游戏端把吸引点钉在「眼位 + 视线方向 6 格」，命令里没有坐标参数。
    if (f.attractorX !== 0 || f.attractorY !== 0 || f.attractorZ !== 0) {
      warnings.push(`引力点位置 (${fmt(f.attractorX)}, ${fmt(f.attractorY)}, ${fmt(f.attractorZ)})`
        + ` 带不过去：游戏端固定在视线前方 6 格`);
    }
    cmd(`attract ${fmt(clamp(f.attractorStrength, -50, 50))} ${fmt(clamp(f.attractorCapture, 0, 64))}`);
  }
  if (f.vortexOn) {
    // 游戏端 reach 独立（默认 12），这边写死 radius*4；轴心用包围盒中心。
    if (f.vortexPivotX !== 0 || f.vortexPivotY !== 0 || f.vortexPivotZ !== 0) {
      warnings.push(`涡流轴心 (${fmt(f.vortexPivotX)}, ${fmt(f.vortexPivotY)}, ${fmt(f.vortexPivotZ)})`
        + ` 带不过去：游戏端用场上包围盒中心`);
    }
    cmd(`vortex ${fmt(clamp(f.vortexStrength, -50, 50))} ${fmt(f.vortexRadius)} ${fmt(f.vortexRadius * 4)}`);
  }
  if (f.zoneOn) {
    // 游戏端是世界坐标；这边的球心是相对原点的局部坐标。
    warnings.push(`作用域球心 (${fmt(f.zoneX)}, ${fmt(f.zoneY)}, ${fmt(f.zoneZ)}) 按世界坐标解释，`
      + `需要你自己加上站位偏移`);
    cmd(`zone at ${fmt(f.zoneX)} ${fmt(f.zoneY)} ${fmt(f.zoneZ)} ${fmt(clamp(f.zoneRadius, 0.1, 512))} ${fmt(f.zoneSoft)}`);
  }
  if (f.collideOn) {
    cmd(`collide 1 ${fmt(clamp(f.bounce, 0, 4))} ${fmt(clamp(f.scatter, 0, 20))} ${fmt(clamp(f.contactFriction, 0, 4))}`);
  }

  // ---- 运动与色调
  if (m.spinEnabled && Math.abs(m.spinSpeedDeg) > 1e-6 && canSpin) {
    cmd(`spin ${fmt(m.spinSpeedDeg)}`);
  }
  if (m.hue !== 0 || Math.abs(m.sat - 1) > 1e-6) {
    cmd(`color ${fmt(m.hue)} ${fmt(m.sat * 100)}`);
  }

  // ---- 生命周期
  if (st.life) {
    cmd(`life ${st.life.ticks} ${st.life.fadeIn} ${st.life.fadeOut} ${fmt(st.life.endScale)} ${st.lifeCurve}`);
  }

  // ---- 表达式（放最后：它会逐颗重设，且要压过形状自带的速度种子）
  if (st.expr.text.trim()) {
    // 游戏端 26.3 把字段改名成 destroy，这边（1.16.5 协议）还是 destory。
    // 两边写错都不报错，只是静默无效 —— 所以导出时直接替用户改掉。
    const fixed = st.expr.text.replace(/\bdestory\b/g, 'destroy');
    if (fixed !== st.expr.text) {
      warnings.push('表达式里的 destory 已改写成 destroy（游戏端 26.3 的字段名）');
    }
    cmd(`expr ${fmt(st.expr.step)} ${fixed}`);
  }

  return { lines: out, warnings };
}

/**
 * 生成一个 `.mcfunction` 文件的内容。
 *
 * 与 {@link toEngineCommands} 的唯一差别是**行首不能有斜杠**：mcfunction 里写
 * `/particlex ...` 会整行报 `Unknown or invalid command (did you mean 'particlex'?
 * Do not use a preceding forwards slash.)`，那个文件随后被判为加载失败、整条函数
 * 不存在，调用时报「未知的函数」。所以聊天栏那份带 `/`，这份不带 —— 两边共用
 * 同一份命令文本，只在前缀上分叉。
 *
 * 与 `toEngineCommands` 的另一个差别：这里只有铺点和力的命令，没有 `channel` /
 * `sprite` / `look` 那些渲染命令 —— 数据包里的函数是**服务端**执行的，而
 * `particlex engine ...` 全部是客户端指令。函数里真正能跑的是
 * `particlexs run @p <command>` 这一层包装，所以这里每条都包成它。
 *
 * @returns {{name: string, body: string, warnings: string[]}}
 */
export function toMcfunctions(raw, { target = '@p' } = {}) {
  const { lines, warnings } = toEngineCommands(raw);
  const next = [...warnings];

  // 只有客户端指令，进服务端函数必须走 particlexs 桥。包装后每条多 21 字符左右，
  // 而命令方块/函数每行上限 32500，够用；但要提醒它需要层级 2 权限。
  const body = [
    '# 由粒子预览器导出',
    `# ${lines.length} 条 particlex 命令，全部经 particlexs 桥转发给 ${target}`,
    '# 需要权限等级 2（命令方块默认就是），且目标玩家装了这个模组',
    '# 坐标里的 ~ 按目标玩家位置解析，不是命令方块位置',
    '',
    ...lines.map((l) => `particlexs run ${target} ${l}`),
    '',
  ].join('\n');

  return { name: 'particlex_effect.mcfunction', body, warnings: next };
}

// ---------------------------------------------------------------- 反向导入命令

/**
 * 解析一段 `particlex engine ...`（`/particlex` 前缀和 `engine` 前缀都可省）。
 *
 * 这是尽力而为的导入，不是完整实现：能从命令反推的参数就写进 state，
 * 反推不了的（比如 spawn 的形状名）留在 warnings 里。
 *
 * @returns {{state: object, warnings: string[]}}
 */
export function parseEngineCommands(text) {
  const warnings = [];
  const state = { field: {}, motion: {}, expr: {}, view: {} };
  const lines = String(text || '').split(/\r?\n/);

  const numAt = (a, i) => {
    const v = Number(a[i]);
    return Number.isFinite(v) ? v : null;
  };

  for (const line of lines) {
    const raw = line.trim();
    if (!raw) continue;
    // 允许 `/particlex engine ...`、`particlex engine ...`、`engine ...` 三种写法。
    const m = raw.match(/^(?:\/)?(?:particlex\s+)?engine\s+([\s\S]+)$/);
    if (!m) {
      warnings.push(`跳过（不像 engine 命令）：${raw}`);
      continue;
    }
    const tokens = m[1].trim().split(/\s+/);
    const head = tokens[0];
    const a = tokens.slice(1);
    const f = state.field;
    const mo = state.motion;

    switch (head) {
      case 'gravity': { const v = numAt(a, 0); if (v !== null) f.gravity = v; break; }
      case 'drag': { const v = numAt(a, 0); if (v !== null) f.drag = v; break; }
      case 'wind':
        f.windX = numAt(a, 0) ?? 0;
        f.windY = numAt(a, 1) ?? 0;
        f.windZ = numAt(a, 2) ?? 0;
        break;
      case 'wave':
        f.waveAmp = numAt(a, 0) ?? 0;
        f.waveSpeed = numAt(a, 1) ?? 0.1;
        break;
      case 'attract':
        f.attractorOn = true;
        f.attractorStrength = numAt(a, 0) ?? 0.3;
        f.attractorCapture = numAt(a, 1) ?? 0;
        warnings.push('引力点位置游戏端不暴露，导入后固定在原点，需要自己在页面里挪');
        break;
      case 'vortex':
        f.vortexOn = true;
        f.vortexStrength = numAt(a, 0) ?? 0.4;
        f.vortexRadius = numAt(a, 1) ?? 4;
        if (a.length > 2) {
          const reach = numAt(a, 2);
          if (reach !== null && Math.abs(reach - f.vortexRadius * 4) > 1e-6) {
            warnings.push(`涡流 reach=${fmt(reach)} 带不过来：这边写死 radius*4=${fmt(f.vortexRadius * 4)}`);
          }
        }
        break;
      case 'zone':
        if (a[0] === 'off') {
          f.zoneOn = false;
        } else if (a[0] === 'at') {
          f.zoneOn = true;
          f.zoneX = numAt(a, 1) ?? 0;
          f.zoneY = numAt(a, 2) ?? 0;
          f.zoneZ = numAt(a, 3) ?? 0;
          f.zoneRadius = numAt(a, 4) ?? 8;
          f.zoneSoft = numAt(a, 5) ?? 0.35;
          warnings.push('作用域球心按原值搬进来，游戏里的世界坐标在这里被当成局部坐标');
        } else {
          f.zoneOn = true;
          f.zoneRadius = numAt(a, 0) ?? 8;
          f.zoneSoft = numAt(a, 1) ?? 0.35;
          warnings.push('zone 没写 at：球心位置反推不出来，留在原点');
        }
        break;
      case 'collide':
        f.collideOn = (numAt(a, 0) ?? 1) !== 0;
        f.bounce = numAt(a, 1) ?? 0.4;
        f.scatter = numAt(a, 2) ?? 0.6;
        f.contactFriction = numAt(a, 3) ?? 0.55;
        break;
      case 'breathe': {
        const v = numAt(a, 0);
        if (v !== null) mo.breatheAmp = clamp(v / 100, 0, 0.5);
        break;
      }
      case 'pulse': {
        const v = numAt(a, 0);
        if (v !== null) mo.pulseAmp = clamp(v / 100, 0, 0.5);
        const s = numAt(a, 1);
        if (s !== null) mo.pulseSpeed = clamp(s / 100, 0.01, 0.4);
        break;
      }
      case 'pulsewave': { const v = numAt(a, 0); if (v !== null) mo.pulseWave = v !== 0; break; }
      case 'spin':
        if (a[0] === 'off') {
          mo.spinEnabled = false;
          mo.spinSpeedDeg = 0;
        } else {
          const v = numAt(a, 0);
          if (v !== null) {
            mo.spinEnabled = true;
            mo.spinSpeedDeg = v;
          }
        }
        break;
      case 'axis':
        if (a.length === 0 || a[0] === 'reset') {
          mo.spinAxis = { x: 0, y: 1, z: 0 };
        } else {
          mo.spinAxis = { x: numAt(a, 0) ?? 0, y: numAt(a, 1) ?? 1, z: numAt(a, 2) ?? 0 };
        }
        break;
      case 'color':
        if (a.length === 0 || a[0] === 'reset') {
          mo.hue = 0;
          mo.sat = 1;
        } else {
          mo.hue = numAt(a, 0) ?? 0;
          mo.sat = (numAt(a, 1) ?? 100) / 100;
        }
        break;
      case 'life': {
        state.life = {
          ticks: numAt(a, 0) ?? 600,
          fadeIn: numAt(a, 1) ?? 40,
          fadeOut: numAt(a, 2) ?? 120,
          endScale: numAt(a, 3) ?? 0.35,
        };
        if (a[4] && ['linear', 'smooth', 'in', 'out'].includes(a[4])) state.lifeCurve = a[4];
        break;
      }
      case 'expr':
        if (a[0] === 'clear') {
          state.expr.text = '';
        } else {
          state.expr.step = numAt(a, 0) ?? 1;
          // source 是 greedyString，可能带空格：把剩下的原样接回去。
          state.expr.text = a.slice(1).join(' ').replace(/\bdestroy\b/g, 'destory');
        }
        break;
      case 'sprite': { const v = numAt(a, 0); if (v !== null) state.view.profile = v; break; }
      case 'look': {
        const size = numAt(a, 0);
        if (size !== null) state.view.sizeMul = size / 100;
        break;
      }
      case 'lum': { const v = numAt(a, 0); if (v !== null) state.view.gain = v / 80; break; }
      case 'atten': { const v = numAt(a, 0); if (v !== null) state.view.atten = v; break; }
      case 'maxpx': { const v = numAt(a, 0); if (v !== null) state.view.maxPixel = v; break; }
      case 'spawn': {
        // spawn 走的是 shell，半径因子 1.0。
        state.shape = 'shell';
        state.count = numAt(a, 0) ?? 200;
        const size = numAt(a, 2) ?? 3.0;
        state.radius = clamp(shellRadius(state.count) * Math.sqrt(size), 2, 30);
        break;
      }
      case 'ring': case 'spiral': case 'nebula': case 'heart': case 'star': {
        state.shape = head;
        state.count = numAt(a, 0) ?? 700;
        const size = numAt(a, 1) ?? 3.0;
        state.radius = clamp(shellRadius(state.count) * Math.sqrt(size) * 1.6, 2, 30);
        break;
      }
      case 'prim': {
        state.shape = a[0] || 'circle';
        state.count = numAt(a, 1) ?? 700;
        const size = numAt(a, 2) ?? 3.0;
        state.radius = clamp(shellRadius(state.count) * Math.sqrt(size) * 1.6, 2, 30);
        break;
      }
      case 'zone': case 'clear': case 'info': case 'bbox': case 'group':
      case 'gallery': case 'probe': case 'channel': case 'glow': case 'sort':
      case 'trail': case 'nodepth': case 'forces':
        // 这些不改变参数，或者这边没有对应概念，静默跳过。
        break;
      default:
        warnings.push(`这一条没有对应项，已跳过：${raw}`);
    }
  }

  return { state, warnings };
}

// ---------------------------------------------------------------- 本地存档

/**
 * 写一份到 localStorage。
 *
 * 与 web/ 的「每次改动即落盘、不防抖」不同：那边一次改动就是一次完整的场景重建，
 * 而这边 40 个滑块是连续拖的，一秒钟能触发上百次。所以调用方要防抖，
 * 这里只负责「写成功没有」。
 *
 * @returns {{ok: boolean, error?: string}}
 */
export function save(storage, state) {
  try {
    storage.setItem(STORAGE_KEY, JSON.stringify(state));
    return { ok: true };
  } catch (e) {
    // 配额满 / 隐私模式下 setItem 会抛。只回报，不动已有存档 ——
    // 用户可能正想从里面捞参数（同 web/scene_store.js 的取舍）。
    return { ok: false, error: (e && e.message) ? e.message : String(e) };
  }
}

/** 读存档。没有、或 JSON 坏了，都返回 null（坏档不自动删）。 */
export function load(storage) {
  let text;
  try {
    text = storage.getItem(STORAGE_KEY);
  } catch {
    return null;
  }
  if (!text) return null;
  try {
    const parsed = JSON.parse(text);
    return (parsed && typeof parsed === 'object') ? parsed : null;
  } catch {
    return null;
  }
}

/** 清掉存档。空场景删键，不留一个 `{}` 让下次启动以为有存档。 */
export function clear(storage) {
  try {
    storage.removeItem(STORAGE_KEY);
    return { ok: true };
  } catch (e) {
    return { ok: false, error: (e && e.message) ? e.message : String(e) };
  }
}
