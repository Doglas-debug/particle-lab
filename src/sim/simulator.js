// 粒子仿真器：把一条已解析的 `particleex` 指令变成「每 tick 推进一次」的状态机。
//
// 这里不做「漂亮的近似」——每一条规则都能指回原版的一段代码：
//
//   ClientNetworkHandler.normal / conditional / parameter   → 怎么一次性铺点
//   ParticleUtil.TickParticleTask.run()                     → tick 模式怎么分批补点
//   ParticleUtil.spawnParticle()                            → 每颗粒子的初始状态
//   ParticleMixin.customTick() / customMove()               → 表达式接管运动的那条路
//   SimpleAnimatedParticle.tick() / Particle.tick()         → 没人接管时怎么动、怎么死
//
// 三个在移植时最容易搞错、这里都照抄了的地方：
//
// 1. 表达式结构体是**复用的**。`exe.getData()` 每次都返回同一个 ParticleStruct，
//    所以 parameter 模式的循环里 `s1/s2/dis` 这些字段会从上一次迭代漏下来。
//    官网案例「心形曲线」的 `s2` 不赋值，靠的就是这个行为。
// 2. 带 speedExpression 的粒子**依然按原版寿命死**。customTick 先跑原版 tick（含
//    ++age 与 markDead），再回滚位置速度。所以不能因为"自定义运动"就让粒子永生。
// 3. 命令速度全 0 时 `setStop(true)`，粒子原地不动；否则速度被命令值**覆盖**，
//    ParticleEngine 自己那套 ±0.4 随机抖动被抹掉了，不需要建模。

import { ParticleStruct, parseAndCompile, errorText } from '../engine/eval.js';
import { JavaRandom } from './prng.js';
import { lookupParticleType, rollLifetime } from './particle_types.js';
import { ROOT } from '../command/spec.js';

/** SimpleAnimatedParticle 用的空气摩擦（注意不是基类的 0.98）。 */
const FRICTION_SIMPLE = 0.91;
/** 基类 Particle 用的空气摩擦。 */
const FRICTION_BASE = 0.98;

/** 解析 vec3 参数：`~` 相对玩家、`^` 局部坐标、裸数字绝对坐标。 */
export function resolveVec3(v, origin = [0, 0, 0]) {
  const out = [0, 0, 0];
  for (let i = 0; i < 3; i++) {
    const part = v[i] || { rel: '+', value: 0 };
    if (part.rel === '~') out[i] = origin[i] + part.value;
    else if (part.rel === '^') out[i] = origin[i] + part.value; // 局部坐标需要实体朝向，P0 按原点处理
    else out[i] = part.value;
  }
  return out;
}

/** 取参数值，没有就返回默认值。 */
function arg(cmd, name, dflt) {
  const found = cmd.args.find((a) => a.name === name);
  return found === undefined ? dflt : found.value;
}

/**
 * 一颗粒子的仿真态。
 *
 * 字段命名尽量贴近原版 Particle，方便对照：
 *   x/y/z, vx/vy/vz  —— 位置与速度
 *   age, lifetime    —— 寿命
 *   r/g/b/a          —— 当前颜色（原版是 float，这里用 double，回写时再压 float）
 */
export class SimParticle {
  constructor({ x, y, z, vx, vy, vz, r, g, b, a, center, lifetime, spec, exe, step }) {
    this.x = x;
    this.y = y;
    this.z = z;
    this.vx = vx;
    this.vy = vy;
    this.vz = vz;
    this.r = r;
    this.g = g;
    this.b = b;
    this.a = a;
    this.cx = center[0];
    this.cy = center[1];
    this.cz = center[2];
    this.age = 0;
    this.lifetime = lifetime;
    this.spec = spec;
    this.exe = exe; // 编译好的速度表达式（或 null）
    this.step = step; // speedStep
    this.moveT = 0; // customMove 里的 data.t
    this.stopped = vx === 0 && vy === 0 && vz === 0;
    this.dead = false;
    // 目标色：SimpleAnimatedParticle 有 `setColor(int)` 时会把颜色往后半程渐变过去。
    // 官网用法里没人调 setColor，所以这里留 null 表示不渐变。
    this.targetColor = null;
    this.data = exe ? new ParticleStruct() : null;
  }

  /** 对应 ParticleMixin.customTick()：先快照、跑原版 tick、回滚、再自定义。 */
  tick() {
    if (this.dead) return;
    const custom = this.exe !== null;
    let preX = 0, preY = 0, preZ = 0, preVx = 0, preVy = 0, preVz = 0;
    if (custom || this.stopped) {
      preX = this.x; preY = this.y; preZ = this.z;
      preVx = this.vx; preVy = this.vy; preVz = this.vz;
    }

    this.vanillaTick();
    if (this.dead) return; // 原版 tick 里已经 markDead，回滚也没意义

    if (custom || this.stopped) {
      this.x = preX; this.y = preY; this.z = preZ;
      this.vx = preVx; this.vy = preVy; this.vz = preVz;
      if (custom) this.customMove();
    }
  }

  /** 原版 tick。两种 tick 形态的差别见 particle_types.js 顶部注释。 */
  vanillaTick() {
    const simple = this.spec.tick === 'simple_animated';
    if (simple) {
      this.age += 1;
      if (this.age >= this.lifetime) {
        this.dead = true;
        return;
      }
      if (this.age > this.lifetime / 2) {
        this.a = 1 - (this.age - this.lifetime / 2) / this.lifetime;
        if (this.targetColor) {
          this.r += (this.targetColor[0] - this.r) * 0.2;
          this.g += (this.targetColor[1] - this.g) * 0.2;
          this.b += (this.targetColor[2] - this.b) * 0.2;
        }
      }
      this.vy += this.spec.gravity; // 加法：gravity 自带符号
      this.move(this.vx, this.vy, this.vz);
      this.vx *= FRICTION_SIMPLE;
      this.vy *= FRICTION_SIMPLE;
      this.vz *= FRICTION_SIMPLE;
    } else {
      this.age += 1;
      if (this.age >= this.lifetime) {
        this.dead = true;
        return;
      }
      this.vy -= 0.04 * this.spec.gravity; // 减法：gravity 是"正数表示下坠"
      this.move(this.vx, this.vy, this.vz);
      this.vx *= FRICTION_BASE;
      this.vy *= FRICTION_BASE;
      this.vz *= FRICTION_BASE;
    }
  }

  /**
   * 对应 Particle.move(dx,dy,dz)。EndRodParticle 覆写了它做纯平移，所以 P0 不建模碰撞：
   * 官网 30 条指令里 28 条用 end_rod，这些粒子本来就不碰壁。
   */
  move(dx, dy, dz) {
    this.x += dx;
    this.y += dy;
    this.z += dz;
  }

  /** 对应 ParticleMixin.customMove()。 */
  customMove() {
    const d = this.data;
    if (this.moveT === 0) {
      d.vx = this.vx; d.vy = this.vy; d.vz = this.vz;
      d.cx = this.cx; d.cy = this.cy; d.cz = this.cz;
      d.dx = this.x - this.cx;
      d.dy = this.y - this.cy;
      d.dz = this.z - this.cz;
      d.ddis = Math.sqrt(d.dx * d.dx + d.dy * d.dy + d.dz * d.dz);
      d.ds1 = Math.atan2(d.dz, d.dx);
      d.ds2 = Math.atan2(d.dy, Math.hypot(d.dx, d.dz));
      d.cr = this.r; d.cg = this.g; d.cb = this.b; d.alpha = this.a;
    }
    d.x = this.x - this.cx;
    d.y = this.y - this.cy;
    d.z = this.z - this.cz;
    d.dis = Math.sqrt(d.x * d.x + d.y * d.y + d.z * d.z);
    d.s1 = Math.atan2(d.z, d.x);
    d.s2 = Math.atan2(d.y, Math.hypot(d.x, d.z));
    d.t = this.moveT;
    this.moveT += this.step;
    try {
      this.exe.invoke(this.data);
    } catch (e) {
      // 原版这里是 ClientMessageUtil.addChatMessage(e)，粒子继续用上一次的速度走。
      this.lastError = errorText(e);
    }
    if (d.destory !== 0) {
      this.dead = true;
      return;
    }
    this.move(d.vx, d.vy, d.vz);
    // 颜色回写是 float 强转（`(float)data.cr`），所以这里也要压一次精度。
    this.r = Math.fround(d.cr);
    this.g = Math.fround(d.cg);
    this.b = Math.fround(d.cb);
    this.a = Math.fround(d.alpha);
  }
}

/**
 * 一条指令的仿真。
 *
 * 用法：
 *   const sim = createSimulation(parseCommand(text), { origin: [0,0,0], seed: 1 });
 *   while (!sim.done) sim.step();
 *   // 每步之后读 sim.particles 拿当前所有活着的粒子
 */
export class Simulation {
  constructor(cmd, opts = {}) {
    this.cmd = cmd;
    this.origin = opts.origin || [0, 0, 0];
    this.seed = BigInt(opts.seed === undefined ? 1 : opts.seed);
    // ClientNetworkHandler 用的是 `private static final Random RANDOM`，只有 normal
    // 模式的高斯散布用它。用一个独立实例复刻这一点。
    this.scatterRng = new JavaRandom(this.seed);
    this.particleCounter = 0;
    this.particles = [];
    this.tickIndex = 0;
    this.done = false;
    this.errors = [];
    this.warnings = [];

    this.kind = cmd.path[cmd.path.length - 1];
    this.state = null; // 各模式自己的进度（tick 模式的 t 等）
    this._init();
  }

  _init() {
    const c = this.cmd;
    const path = c.path.join(' ');
    if (path === `${ROOT} functions`) {
      this.done = true;
      return;
    }
    if (path === `${ROOT} clear-particle` || path === `${ROOT} clear-cache`) {
      this.done = true;
      this.control = path === `${ROOT} clear-particle` ? 'clearParticle' : 'clearCache';
      return;
    }
    if (path.startsWith(`${ROOT} group`)) {
      // 分组操作作用在「已经存在的粒子」上，单条指令预览没有对象可作用。
      this.done = true;
      this.warnings.push('group 子命令操作的是运行中的粒子集合，单指令预览里没有可作用的对象，已跳过。');
      return;
    }
    this.particleId = arg(c, 'name', 'minecraft:end_rod');
    this.spec = lookupParticleType(this.particleId);
    if (!this.spec.verified) {
      this.warnings.push(
        `粒子类型 ${this.particleId} 的寿命/重力未从客户端字节码核对过，按基类默认值估算（4~44 tick）。`,
      );
    }
    this.center = resolveVec3(arg(c, 'pos', []), this.origin);
    this.age = arg(c, 'age', 0);
    const speedExpr = arg(c, 'speedExpression', null);
    this.speedStep = arg(c, 'speedStep', 1.0);
    this.speedExprText = speedExpr !== null && speedExpr !== 'null' ? speedExpr : null;
    this.speedBlock = null;
    if (this.speedExprText !== null) {
      try {
        this.speedBlock = parseAndCompile(this.speedExprText);
      } catch (e) {
        this.errors.push(`速度表达式编译失败：${errorText(e)}`);
        this.speedExprText = null;
      }
    }

    if (this.kind === 'normal') this._initNormal();
    else if (this.kind === 'conditional') this._initConditional();
    else if (this.kind === 'image' || this.kind === 'image-matrix') this._initImage();
    else if (/_?parameter$/.test(this.kind)) this._initParameter();
    else {
      this.done = true;
      this.warnings.push(`暂不支持的子命令：${this.kind}`);
    }
  }

  // -------------------------------------------------------------------------
  // 各模式的「铺点」规则
  // -------------------------------------------------------------------------

  _initNormal() {
    const c = this.cmd;
    const count = arg(c, 'count', 1);
    const [dx, dy, dz] = arg(c, 'range', [0, 0, 0]);
    const color = arg(c, 'color', [1, 1, 1, 1]);
    const vel = arg(c, 'speed', [0, 0, 0]);
    for (let i = 0; i < count; i++) {
      // ClientNetworkHandler.normal: `RANDOM.nextGaussian() * dx`
      const rx = this.scatterRng.nextGaussian() * dx;
      const ry = this.scatterRng.nextGaussian() * dy;
      const rz = this.scatterRng.nextGaussian() * dz;
      this._spawn(this.center[0] + rx, this.center[1] + ry, this.center[2] + rz, color, vel);
    }
    // 一次性铺完，之后没有新粒子了；后面的 tick 只是让它们运动、衰老。
    this.done = true;
  }

  _initConditional() {
    const c = this.cmd;
    const color = arg(c, 'color', [1, 1, 1, 1]);
    const vel = arg(c, 'speed', [0, 0, 0]);
    const [dx, dy, dz] = arg(c, 'range', [0, 0, 0]);
    const step = arg(c, 'step', 0.1);
    const exprText = arg(c, 'expression', 'null');
    let block;
    try {
      block = exprText === 'null' ? null : parseAndCompile(exprText);
    } catch (e) {
      this.done = true;
      this.errors.push(`条件表达式编译失败：${errorText(e)}`);
      return;
    }
    if (block === null) {
      this.done = true;
      this.errors.push('条件表达式为 null，原版会抛空指针，这里按无粒子处理。');
      return;
    }
    // 原版整个循环共用一个 ParticleStruct（`exe.getData()` 只取一次）。
    const data = new ParticleStruct();
    let spawned = 0;
    for (let cx = -dx; cx <= dx; cx += step) {
      for (let cy = -dy; cy <= dy; cy += step) {
        for (let cz = -dz; cz <= dz; cz += step) {
          data.x = cx;
          data.y = cy;
          data.z = cz;
          data.s1 = Math.atan2(cz, cx);
          data.s2 = Math.atan2(cy, Math.hypot(cx, cz));
          data.dis = Math.sqrt(cx * cx + cy * cy + cz * cz);
          // 注意条件模式**从不给 data.t 赋值**，它一直是 0。
          let ret;
          try {
            ret = block.invoke(data);
          } catch (e) {
            this.errors.push(`条件表达式求值失败：${errorText(e)}`);
            this.done = true;
            return;
          }
          if (ret === 0) continue;
          this._spawn(this.center[0] + cx, this.center[1] + cy, this.center[2] + cz, color, vel);
          spawned++;
          if (spawned > 200000) {
            this.warnings.push('条件模式生成点数超过 20 万，已截断（原版会直接卡死客户端）。');
            this.done = true;
            return;
          }
        }
      }
    }
    this.done = true;
  }

  _initParameter() {
    const c = this.cmd;
    // kind 形如 `parameter` / `polar-parameter` / `rgba-tick-polar-parameter`，
    // 三段互相独立，用 `-` 切分后逐个判断，比拼字符串前缀可靠。
    const parts = this.kind.split('-');
    this.polar = parts.includes('polar');
    this.rgba = parts.includes('rgba');
    this.tickMode = parts.includes('tick');
    this.begin = arg(c, 'begin', -10);
    this.end = arg(c, 'end', 10);
    this.stepV = arg(c, 'step', 0.1);
    this.cpt = this.tickMode ? arg(c, 'cpt', 10) : 0;
    this.color = arg(c, 'color', [0, 0, 0, 0]); // rgb* 模式没有 color 参数，客户端里默认 0,0,0,0
    this.vel = arg(c, 'speed', [0, 0, 0]);
    const exprText = arg(c, 'expression', 'null');
    try {
      this.block = exprText === 'null' ? null : parseAndCompile(exprText);
    } catch (e) {
      this.done = true;
      this.errors.push(`表达式编译失败：${errorText(e)}`);
      return;
    }
    if (this.block === null) {
      this.done = true;
      this.errors.push('表达式为 null。');
      return;
    }
    // 与 conditional 一样：整个任务共用一个 ParticleStruct。
    this.data = new ParticleStruct();
    this.t = this.begin;
    this.emitted = 0;
    if (this.stepV <= 0) {
      this.done = true;
      this.errors.push('step 必须大于 0，否则循环不前进（原版会卡死）。');
      return;
    }
    if (!this.tickMode) {
      // 非 tick：一次性把 [begin, end] 全跑完。
      while (this.t <= this.end) {
        this._emitOne(this.t);
        this.t += this.stepV;
        if (this.emitted > 200000) {
          this.warnings.push('生成点数超过 20 万，已截断。');
          break;
        }
      }
      this.done = true;
    } else {
      // tick：第一轮在指令执行时同步跑，之后每 tick 一轮。见下面 step()。
      this._runTickBatch();
    }
  }

  _initImage() {
    this.done = true;
    this.warnings.push(
      '图像模式需要 particleImages 目录下的实际图片文件，P0 预览没有图片源，渲染层会显示占位提示。',
    );
  }

  // -------------------------------------------------------------------------
  // 生成与推进
  // -------------------------------------------------------------------------

  /** 跑一轮 tick 批：最多 cpt 个点，每组之间 t += step。 */
  _runTickBatch() {
    let i = 0;
    while (i < this.cpt && this.t <= this.end) {
      this._emitOne(this.t);
      i++;
      this.t += this.stepV;
      if (this.emitted > 200000) {
        this.warnings.push('生成点数超过 20 万，已截断。');
        this.t = this.end + 1;
        break;
      }
    }
    if (this.t > this.end) this.batchFinished = true;
  }

  /** 求值一次表达式并按 polar 换算，然后生成一颗粒子。 */
  _emitOne(t) {
    const data = this.data;
    data.t = t;
    try {
      this.block.invoke(data);
    } catch (e) {
      this.errors.push(`表达式求值失败（t=${t}）：${errorText(e)}`);
      return;
    }
    let dx, dy, dz;
    if (this.polar) {
      dx = data.dis * Math.cos(data.s2) * Math.cos(data.s1);
      dy = data.dis * Math.sin(data.s2);
      dz = data.dis * Math.cos(data.s2) * Math.sin(data.s1);
    } else {
      dx = data.x; dy = data.y; dz = data.z;
    }
    let color;
    if (this.rgba) {
      color = [data.cr, data.cg, data.cb, data.alpha];
    } else {
      color = this.color;
    }
    this.emitted++;
    this._spawn(
      this.center[0] + dx,
      this.center[1] + dy,
      this.center[2] + dz,
      color,
      this.vel,
    );
  }

  /** 对应 ParticleUtil.spawnParticle。 */
  _spawn(x, y, z, color, vel) {
    const idx = this.particleCounter++;
    // 原版每颗粒子 `new java.util.Random()`（无参 = 时间种子）。为了可复现，这里用
    // 派生种子：分布一致，序列不同。UI 上会说明这一点。
    const rng = new JavaRandom(this.seed ^ BigInt(idx) * 0x9e3779b97f4a7c15n);
    let lifetime;
    if (this.age > 0) lifetime = this.age;
    else if (this.age === -1) lifetime = 2147483647;
    else lifetime = rollLifetime(this.spec, rng);

    const p = new SimParticle({
      x, y, z,
      vx: vel[0], vy: vel[1], vz: vel[2],
      r: color[0], g: color[1], b: color[2], a: color[3],
      center: this.center,
      lifetime,
      spec: this.spec,
      exe: this.speedBlock,
      step: this.speedStep,
    });
    this.particles.push(p);
  }

  /** 推进一个游戏刻（1/20 秒）。 */
  step() {
    if (this.done && this.particles.length === 0) return;

    if (this.tickMode && !this.batchFinished) {
      // 第一轮已经由 _initParameter 在「指令执行时」同步跑掉了。之后每一轮都由
      // 上一 tick 的 END 阶段挂到下一 tick 的 START 阶段，所以本 tick 开头就该跑。
      this._runTickBatch();
    }

    for (const p of this.particles) p.tick();
    this.particles = this.particles.filter((p) => !p.dead);
    this.tickIndex++;

    if (this.done && this.particles.length === 0) this.done = true;
    if (this.tickMode && this.batchFinished && this.particles.length === 0) this.done = true;
  }

  /** 预览需要跑多少 tick（估算上界：生成阶段 + 最长寿命）。 */
  estimateTicks() {
    if (this.done && this.particles.length === 0) return 0;
    let gen = 0;
    if (this.tickMode && !this.batchFinished) {
      const groups = Math.ceil((this.end - this.begin) / this.stepV);
      gen = Math.ceil(groups / Math.max(1, this.cpt));
    }
    const maxLife = Array.isArray(this.spec.lifetime)
      ? this.spec.lifetime[1]
      : this.age > 0
        ? this.age
        : 44;
    return gen + (this.age > 0 ? this.age : maxLife) + 2;
  }

  /** 当前所有活着的粒子（渲染层直接用）。 */
  get liveParticles() {
    return this.particles;
  }
}

export function createSimulation(parsed, opts) {
  return new Simulation(parsed, opts);
}
