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
import { EXTRA_FIELDS, MATRIX_FIELDS } from '../engine/codegen.js';
import { JavaRandom } from './prng.js';
import { lookupParticleType, rollLifetime } from './particle_types.js';
import { ROOT } from '../command/spec.js';
import { readImage, pixelAt } from './image_source.js';
import { textToImage } from './text_source.js';
import { readVideoFirstFrame } from './video_source.js';
import { toMatString, matMulMat } from '../engine/matrix.js';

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

/** 对应 ParticleMixin.nanToZero：NaN 当 0 用，其余原样。 */
function nanToZero(v) {
  return Number.isNaN(v) ? 0.0 : v;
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
  constructor({ x, y, z, vx, vy, vz, r, g, b, a, center, lifetime, spec, exe, step,
                size, light, gravity, friction }) {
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
    // custom-* 系列才有的四个量。原版 26.3 的 Particle 上默认 friction=0.98、gravity=0，
    // SimpleAnimatedParticle 构造器把 friction 改成 0.91 并写入传入的 gravity。
    // size 在模组里是「相对缩放」，setCustomSize 内部再乘 0.125。
    this.size = size === undefined ? 1.0 : size;
    this.light = light === undefined ? 1.0 : light;
    this.gravity = gravity === undefined ? spec.gravity : gravity;
    this.friction = friction === undefined
      ? (spec.tick === 'simple_animated' ? FRICTION_SIMPLE : FRICTION_BASE)
      : friction;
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
      this.vy += this.gravity; // 加法：gravity 自带符号
      this.move(this.vx, this.vy, this.vz);
      // 摩擦读字段：custom-* 的 attr 可以改它，硬编码就白改了。
      this.vx *= this.friction;
      this.vy *= this.friction;
      this.vz *= this.friction;
    } else {
      this.age += 1;
      if (this.age >= this.lifetime) {
        this.dead = true;
        return;
      }
      this.vy -= 0.04 * this.gravity; // 减法：gravity 是"正数表示下坠"
      this.move(this.vx, this.vy, this.vz);
      this.vx *= this.friction;
      this.vy *= this.friction;
      this.vz *= this.friction;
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
    // 第一 tick 记录「相对中心的初始偏移」，之后每 tick 都要重写一遍：
    // 原版这些字段不在 if 里，只有 initialX/Y/Z 那组是首 tick 才算。
    if (this.moveT === 0) {
      this.initialX = this.x - this.cx;
      this.initialY = this.y - this.cy;
      this.initialZ = this.z - this.cz;
      this.initialDis = Math.sqrt(
        this.initialX * this.initialX + this.initialY * this.initialY + this.initialZ * this.initialZ,
      );
      this.initialS1 = Math.atan2(this.initialZ, this.initialX);
      this.initialS2 = Math.atan2(this.initialY, Math.hypot(this.initialX, this.initialZ));
    }
    d.vx = this.vx; d.vy = this.vy; d.vz = this.vz;
    d.x = this.x - this.cx;
    d.y = this.y - this.cy;
    d.z = this.z - this.cz;
    d.cx = this.cx; d.cy = this.cy; d.cz = this.cz;
    d.dx = this.initialX; d.dy = this.initialY; d.dz = this.initialZ;
    d.ddis = this.initialDis;
    d.ds1 = this.initialS1;
    d.ds2 = this.initialS2;
    d.size = this.size;
    d.light = this.light;
    d.cr = this.r; d.cg = this.g; d.cb = this.b; d.alpha = this.a;
    d.dis = Math.sqrt(d.x * d.x + d.y * d.y + d.z * d.z);
    d.s1 = Math.atan2(d.z, d.x);
    d.s2 = Math.atan2(d.y, Math.hypot(d.x, d.z));
    d.t = this.moveT;
    this.moveT += this.step;
    try {
      this.exe.invoke(this.data);
    } catch (e) {
      // 原版这里是 ClientMessages.error 之后 this.remove()：表达式抛异常的粒子**直接死**，
      // 不是留着用上一次的速度继续飞。
      this.lastError = errorText(e);
      this.dead = true;
      return;
    }
    // 26.3 把字段拼写修正成 destroy（1.16.5 是 destory）。两个都认：
    // 1.16.5 时代的表达式写 destory，26.3 之后写 destroy，行为应当一致。
    if ((d.destroy || 0) !== 0 || (d.destory || 0) !== 0) {
      this.dead = true;
      return;
    }
    if (!Number.isNaN(d.size) && d.size !== this.size) this.size = d.size;
    if (!Number.isNaN(d.light)) this.light = ((((d.light * 255.0) | 0) & 0xFF)) / 255.0;
    // 三个分量全是 NaN 才不动；只有部分 NaN 时按 nanToZero 抹成 0。
    if (!(Number.isNaN(d.vx) && Number.isNaN(d.vy) && Number.isNaN(d.vz))) {
      this.vx = d.vx; this.vy = d.vy; this.vz = d.vz;
      this.move(nanToZero(d.vx), nanToZero(d.vy), nanToZero(d.vz));
    }
    // 颜色回写是 float 强转（`(float)data.cr`），所以这里也要压一次精度。
    this.r = Math.fround(d.cr);
    this.g = Math.fround(d.cg);
    this.b = Math.fround(d.cb);
    this.a = Math.fround(d.alpha);
  }

  /**
   * 取出「下一步还会读到的」状态。
   *
   * 不取的东西分两类，都有理由：
   *   - spec / exe / data 是不可变的（粒子类型表、编译好的表达式）。存进快照会让它
   *     变成一份会过期的复制品：改了表达式源码，旧快照还在用旧的编译结果。还原时
   *     从同一指令新建出来的粒子上继承。
   *   - data.__locals 每次 invoke 都重置成 0（Java 每次调用是新栈帧），跨 tick 不保留。
   *     但 data 的其余字段（m00..m22 逐颗朝向矩阵、size/light/gravity/friction）是
   *     **跨 tick 持久**的：表达式写了 `m00=0.7` 之后每 tick 都该还在，漏拷就是静默
   *     错位。
   */
  snapshot() {
    const st = {
      x: this.x, y: this.y, z: this.z,
      vx: this.vx, vy: this.vy, vz: this.vz,
      r: this.r, g: this.g, b: this.b, a: this.a,
      age: this.age, lifetime: this.lifetime,
      size: this.size, light: this.light,
      gravity: this.gravity, friction: this.friction,
      moveT: this.moveT, stopped: this.stopped, dead: this.dead,
      lastError: this.lastError,
      // initial* 在 moveT===0 时会被重算，所以要么整组一起存，要么一个都不存
      initialX: this.initialX, initialY: this.initialY, initialZ: this.initialZ,
      initialDis: this.initialDis, initialS1: this.initialS1, initialS2: this.initialS2,
      targetColor: this.targetColor ? this.targetColor.slice() : null,
    };
    if (this.data) {
      const d = {};
      for (const f of EXTRA_FIELDS) d[f] = this.data[f];
      for (const f of MATRIX_FIELDS) d[f] = this.data[f];
      st.data = d;
    }
    return st;
  }

  /** 把 snapshot() 的结果写回来。template 提供不可变的 spec/exe/data 容器。 */
  restore(st, template) {
    Object.assign(this, st);
    this.targetColor = st.targetColor ? st.targetColor.slice() : null;
    // 不可变、且只由「指令 + 出生中心」决定的那些，直接从模板继承。
    // cx/cy/cz 漏了会让 customMove 的初始偏移变成 NaN（`this.x - undefined`），
    // 表现是位置每 tick 都飘、速度变 NaN——很快就全灭，但不会报错。
    this.spec = template.spec;
    this.exe = template.exe;
    this.step = template.step;
    this.cx = template.cx;
    this.cy = template.cy;
    this.cz = template.cz;
    if (template.data) {
      // 每颗粒子必须有自己的容器。原版 SimParticle 构造里就是 `new ParticleStruct()`，
      // 共用一份会让同一 tick 内的粒子互相覆盖：A 先写 m00、B 再读到的就是 B 自己刚写
      // 的值，位置/速度串味（实测表现为 vy 变成 NaN）。
      this.data = new template.data.constructor();
      if (st.data) {
        for (const f of EXTRA_FIELDS) if (st.data[f] !== undefined) this.data[f] = st.data[f];
        for (const f of MATRIX_FIELDS) if (st.data[f] !== undefined) this.data[f] = st.data[f];
      }
    } else {
      this.data = null;
    }
    return this;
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
    // 命令速度：image / text / normal 都用这个默认值，parameter 系列会各自覆盖。
    // 不给默认值的话 image/text 会拿到 undefined，`vel[0]` 直接抛 TypeError。
    this.vel = arg(c, 'speed', [0, 0, 0]);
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

    // 分派必须看**完整路径**而不是最后一段：`custom-parameter normal` 的末段是 `normal`，
    // 只看末段会把它当成普通的 normal 模式（参数表完全不同）。
    const seg = c.path[1];
    if (seg === 'normal') this._initNormal();
    else if (seg === 'conditional') this._initConditional();
    else if (seg === 'custom-parameter') this._initCustomParameter(c.path[2] || 'normal');
    else if (seg === 'custom-normal') this._initCustomNormal();
    else if (seg === 'custom-conditional') this._initCustomConditional();
    else if (seg === 'image' || seg === 'image-matrix'
             || seg === 'custom-image' || seg === 'custom-image-matrix') this._initImage(seg);
    else if (seg === 'text') this._initText();
    else if (seg === 'video' || seg === 'video-matrix'
             || seg === 'custom-video' || seg === 'custom-video-matrix') {
      this._initVideo(seg);
    } else if (seg === 'global-variable' || seg === 'user-function' || seg === 'stats') {
      this.done = true;
      this.warnings.push(`${seg} 是会话级状态，单条指令预览里没有可作用的对象，已跳过。`);
    } else if (/_?parameter$/.test(this.kind)) this._initParameter();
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

  /**
   * `image` / `image-matrix` / `custom-image` / `custom-image-matrix`。
   *
   * 与游戏内 `ParticleRunner.spawnImage` 逐行对应，唯一的差别是**读图是异步的**
   * （浏览器只能这样读像素），所以这里把生成过程挂成 `this.pending`，`step()` 在它
   * 落地之前不推进——否则会先渲染一帧空场景，看起来像「指令没生效」。
   */
  _initImage(seg) {
    if (typeof document === 'undefined') {
      this.done = true;
      this.warnings.push('图像模式要在浏览器里解码图片，命令行环境（node）下没有图片源。');
      return;
    }
    const c = this.cmd;
    const custom = seg.startsWith('custom-');
    const isMatrix = seg.endsWith('-matrix');
    const path = arg(c, 'path', '');
    const scaling = arg(c, 'scaling', 0.1);
    const dpb = arg(c, 'dpb', 10.0);
    // 旋转在解析阶段已经换算成 0/1/2/3（90 度的倍数），这里直接用。
    let xRotate = isMatrix ? 0 : arg(c, 'xRotate', 0);
    let yRotate = isMatrix ? 0 : arg(c, 'yRotate', 0);
    let zRotate = isMatrix ? 0 : arg(c, 'zRotate', 0);
    const flip = isMatrix ? 'not' : arg(c, 'flip', 'not');
    const flipMode = flip === 'horizontally' ? 1 : flip === 'vertical' ? 2 : 0;
    // vertical 在上游是「翻转矩阵 + 再转 180 度」两步，压成一个枚举值后在这里补第二步。
    if (flipMode === 2) zRotate += 2;

    const matrixStr = isMatrix ? arg(c, 'matrix', 'E3') : null;
    let matrix = null;
    if (matrixStr !== null) {
      try {
        matrix = toMatString(matrixStr);
      } catch (e) {
        this.done = true;
        this.errors.push(`矩阵解析失败：${errorText(e)}`);
        return;
      }
    }

    let attrExe = null;
    if (custom) {
      const attrText = arg(c, 'attr', 'null');
      if (attrText !== 'null') {
        try {
          attrExe = parseAndCompile(attrText);
        } catch (e) {
          this.done = true;
          this.errors.push(`attr 表达式编译失败：${errorText(e)}`);
          return;
        }
      }
    }

    this.pending = (async () => {
      let image;
      try {
        image = await readImage(path, scaling);
      } catch (e) {
        this.errors.push(errorText(e));
        this.done = true;
        return;
      }
      const rows = image.height;
      const cols = image.width;
      const rot = rotateFlipMat(xRotate, yRotate, zRotate, flipMode, rows, cols);
      const attrData = attrExe ? new ParticleStruct() : null;
      for (let row = 0; row < rows; row++) {
        for (let col = 0; col < cols; col++) {
          const [red, green, blue, alpha] = pixelAt(image, col, row);
          if (alpha === 0) continue; // 透明像素不生成粒子（上游同样如此）
          let pos = matMulMat(rot, [[col], [row], [0], [1]], false);
          // MatrixUtil.matDiv(int[][], double) → double[][]
          pos = pos.map((r) => r.map((v) => v / dpb));
          if (matrix !== null) pos = matMulMat(matrix, pos, false);
          const px = this.center[0] + pos[0][0];
          const py = this.center[1] + pos[1][0];
          const pz = this.center[2] + pos[2][0];
          if (custom) {
            if (attrExe) {
              try {
                attrExe.invoke(attrData);
              } catch (e) {
                this.errors.push(`attr 表达式求值失败：${errorText(e)}`);
                this.done = true;
                return;
              }
            }
            const d = attrData || new ParticleStruct();
            d.cr = red; d.cg = green; d.cb = blue; d.alpha = alpha;
            this._spawnCustom(d, px, py, pz);
          } else {
            this._spawn(px, py, pz, [red, green, blue, alpha], this.vel);
          }
        }
      }
      this.done = true;
    })();
  }

  /**
   * `text`：先把文字栅格化成位图，再逐像素铺粒子。
   *
   * 与 `spawnText` 一致的三点顺序：先写 data → 再 invoke → 最后判 alpha。
   * 这意味着表达式能读到像素坐标与颜色，也能改它（例如整体旋转整块字）。
   */
  _initText() {
    if (typeof document === 'undefined') {
      this.done = true;
      this.warnings.push('text 模式要在浏览器里栅格化文字，命令行环境（node）下没有画布。');
      return;
    }
    const c = this.cmd;
    const content = arg(c, 'text', '');
    const scaling = arg(c, 'scaling', 1.0);
    const dpb = arg(c, 'dpb', 10.0);
    const exprText = arg(c, 'expression', 'null');
    let block = null;
    if (exprText !== 'null') {
      try {
        block = parseAndCompile(exprText);
      } catch (e) {
        this.done = true;
        this.errors.push(`表达式编译失败：${errorText(e)}`);
        return;
      }
    }
    const image = textToImage(content, scaling);
    const data = block ? new ParticleStruct() : new ParticleStruct();
    for (let row = 0; row < image.height; row++) {
      for (let col = 0; col < image.width; col++) {
        const [red, green, blue, alpha] = pixelAt(image, col, row);
        // row 0 是图像顶部（canvas getImageData 的约定），而世界 +y 朝上，
        // 所以要翻转。上游用 glReadPixels 拿帧缓冲，它的 row 0 本来就是视觉底部，
        // 照抄代码不照抄坐标系就会得到一个上下颠倒的字。
        const wy = image.height - 1 - row;
        data.x = dpb === 0 ? col : col / dpb;
        data.y = dpb === 0 ? wy : wy / dpb;
        data.z = 0;
        data.cr = red; data.cg = green; data.cb = blue; data.alpha = alpha;
        data.vx = this.vel[0]; data.vy = this.vel[1]; data.vz = this.vel[2];
        data.age = this.age;
        if (block) {
          try {
            block.invoke(data);
          } catch (e) {
            this.errors.push(`表达式求值失败：${errorText(e)}`);
            this.done = true;
            return;
          }
        }
        if (alpha === 0) continue;
        this._spawnCustom(data, this.center[0] + data.x, this.center[1] + data.y,
          this.center[2] + data.z);
      }
    }
    this.done = true;
  }

  /**
   * `video` / `video-matrix` / `custom-video` / `custom-video-matrix`。
   *
   * 只铺**第一帧**：游戏内是「第一帧铺满粒子、之后每帧只改色」，而网页预览的时钟
   * 是"仿真 tick"而不是"视频帧率"，硬塞进来会让重播和时间轴都失真。这里明确只取第一帧，
   * 铺点规则与 image 完全一致（同一套 rotateFlipMat / dpb / matrix），差别只是像素来源。
   */
  _initVideo(seg) {
    if (typeof document === 'undefined') {
      this.done = true;
      this.warnings.push('视频模式要在浏览器里解码，命令行环境（node）下没有视频源。');
      return;
    }
    const c = this.cmd;
    const custom = seg.startsWith('custom-');
    const isMatrix = seg.endsWith('-matrix');
    const path = arg(c, 'path', '');
    const scaling = arg(c, 'scaling', 0.1);
    const dpb = arg(c, 'dpb', 10.0);
    let xRotate = isMatrix ? 0 : arg(c, 'xRotate', 0);
    let yRotate = isMatrix ? 0 : arg(c, 'yRotate', 0);
    let zRotate = isMatrix ? 0 : arg(c, 'zRotate', 0);
    const flip = isMatrix ? 'not' : arg(c, 'flip', 'not');
    const flipMode = flip === 'horizontally' ? 1 : flip === 'vertical' ? 2 : 0;
    if (flipMode === 2) zRotate += 2;

    const matrixStr = isMatrix ? arg(c, 'matrix', 'E3') : null;
    let matrix = null;
    if (matrixStr !== null) {
      try {
        matrix = toMatString(matrixStr);
      } catch (e) {
        this.done = true;
        this.errors.push(`矩阵解析失败：${errorText(e)}`);
        return;
      }
    }

    let attrExe = null;
    if (custom) {
      const attrText = arg(c, 'attr', 'null');
      if (attrText !== 'null') {
        try {
          attrExe = parseAndCompile(attrText);
        } catch (e) {
          this.done = true;
          this.errors.push(`attr 表达式编译失败：${errorText(e)}`);
          return;
        }
      }
    }

    this.warnings.push('视频模式在网页预览里只铺第一帧；逐帧改色要在游戏内看。');
    this.pending = (async () => {
      let image;
      try {
        image = await readVideoFirstFrame(path, scaling);
      } catch (e) {
        this.errors.push(errorText(e));
        this.done = true;
        return;
      }
      const rows = image.height;
      const cols = image.width;
      const rot = rotateFlipMat(xRotate, yRotate, zRotate, flipMode, rows, cols);
      const attrData = attrExe ? new ParticleStruct() : null;
      for (let row = 0; row < rows; row++) {
        for (let col = 0; col < cols; col++) {
          const [red, green, blue, alpha] = pixelAt(image, col, row);
          if (alpha === 0) continue;
          let pos = matMulMat(rot, [[col], [row], [0], [1]], false);
          pos = pos.map((r) => r.map((v) => v / dpb));
          if (matrix !== null) pos = matMulMat(matrix, pos, false);
          const px = this.center[0] + pos[0][0];
          const py = this.center[1] + pos[1][0];
          const pz = this.center[2] + pos[2][0];
          if (custom) {
            if (attrExe) {
              try {
                attrExe.invoke(attrData);
              } catch (e) {
                this.errors.push(`attr 表达式求值失败：${errorText(e)}`);
                this.done = true;
                return;
              }
            }
            const d = attrData || new ParticleStruct();
            d.cr = red; d.cg = green; d.cb = blue; d.alpha = alpha;
            this._spawnCustom(d, px, py, pz);
          } else {
            this._spawn(px, py, pz, [red, green, blue, alpha], this.vel);
          }
        }
      }
      this.done = true;
    })();
  }

  /**
   * `custom-parameter`：与 `parameter` 同一套循环，但颜色/速度/寿命/属性全部来自表达式。
   * 参数是 `normal` / `polar` / `tick` / `tick-polar` 四种之一（`c.path[2]`）。
   */
  _initCustomParameter(mode) {
    const c = this.cmd;
    const parts = String(mode).split('-');
    this.polar = parts.includes('polar');
    this.tickMode = parts.includes('tick');
    this.custom = true;
    this.rgba = true; // custom 系列没有 color 参数，颜色一律从 data 取
    this.begin = arg(c, 'begin', -10);
    this.end = arg(c, 'end', 10);
    this.stepV = arg(c, 'step', 0.1);
    this.cpt = this.tickMode ? arg(c, 'cpt', 10) : 0;
    this.color = [1, 1, 1, 1];
    this.vel = [0, 0, 0];
    const exprText = arg(c, 'expression', 'null');
    let block = null;
    if (exprText !== 'null') {
      try {
        block = parseAndCompile(exprText);
      } catch (e) {
        this.done = true;
        this.errors.push(`表达式编译失败：${errorText(e)}`);
        return;
      }
    }
    if (block === null) {
      // 上游：exe 为 null 时只生成一颗（属性取 ParticleStruct 的初值）。
      this._spawnCustom(new ParticleStruct(), this.center[0], this.center[1], this.center[2]);
      this.done = true;
      return;
    }
    if (!(this.stepV > 0)) {
      this.done = true;
      this.errors.push('step 必须大于 0，否则循环不前进（原版会卡死）。');
      return;
    }
    this.block = block;
    this.data = new ParticleStruct();
    this.t = this.begin;
    this.emitted = 0;
    if (!this.tickMode) {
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
      this._runTickBatch();
    }
  }

  /** `custom-normal`：高斯散布，属性全部来自 attr 表达式（每颗粒子跑一次）。 */
  _initCustomNormal() {
    const c = this.cmd;
    const count = arg(c, 'count', 1);
    const [dx, dy, dz] = arg(c, 'range', [0, 0, 0]);
    const attrText = arg(c, 'attr', 'null');
    let attrExe = null;
    if (attrText !== 'null') {
      try {
        attrExe = parseAndCompile(attrText);
      } catch (e) {
        this.done = true;
        this.errors.push(`attr 表达式编译失败：${errorText(e)}`);
        return;
      }
    }
    const data = attrExe ? new ParticleStruct() : new ParticleStruct();
    for (let i = 0; i < count; i++) {
      // 顺序照抄上游：先 invoke（可能用随机函数改属性），再取高斯。
      if (attrExe) {
        try {
          attrExe.invoke(data);
        } catch (e) {
          this.errors.push(`attr 表达式求值失败：${errorText(e)}`);
          this.done = true;
          return;
        }
      }
      const rx = this.scatterRng.nextGaussian() * dx;
      const ry = this.scatterRng.nextGaussian() * dy;
      const rz = this.scatterRng.nextGaussian() * dz;
      this._spawnCustom(data, this.center[0] + rx, this.center[1] + ry, this.center[2] + rz);
    }
    this.done = true;
  }

  /** `custom-conditional`：形状由 condition 判定，属性由 attr 给出（两份 struct）。 */
  _initCustomConditional() {
    const c = this.cmd;
    const [dx, dy, dz] = arg(c, 'range', [0, 0, 0]);
    const step = arg(c, 'step', 0.1);
    const condText = arg(c, 'condition', 'null');
    let exe = null;
    if (condText !== 'null') {
      try {
        exe = parseAndCompile(condText);
      } catch (e) {
        this.done = true;
        this.errors.push(`条件表达式编译失败：${errorText(e)}`);
        return;
      }
    }
    if (exe === null) {
      this.done = true;
      this.warnings.push('custom-conditional 必须给条件表达式。');
      return;
    }
    if (!(step > 0)) {
      this.done = true;
      this.errors.push('step 必须大于 0，否则循环不前进（原版会卡死）。');
      return;
    }
    const attrText = arg(c, 'attr', 'null');
    let attrExe = null;
    if (attrText !== 'null') {
      try {
        attrExe = parseAndCompile(attrText);
      } catch (e) {
        this.done = true;
        this.errors.push(`attr 表达式编译失败：${errorText(e)}`);
        return;
      }
    }
    const attrData = new ParticleStruct();
    const data = new ParticleStruct();
    let emitted = 0;
    for (let cx = -dx; cx <= dx; cx += step) {
      for (let cy = -dy; cy <= dy; cy += step) {
        for (let cz = -dz; cz <= dz; cz += step) {
          data.x = cx;
          data.y = cy;
          data.z = cz;
          data.s1 = Math.atan2(cz, cx);
          data.s2 = Math.atan2(cy, Math.hypot(cx, cz));
          data.dis = Math.sqrt(cx * cx + cy * cy + cz * cz);
          let ret;
          try {
            ret = exe.invoke(data);
            if (ret === 0) continue;
            if (attrExe) attrExe.invoke(attrData);
          } catch (e) {
            this.errors.push(`表达式求值失败：${errorText(e)}`);
            this.done = true;
            return;
          }
          this._spawnCustom(attrData, this.center[0] + cx, this.center[1] + cy, this.center[2] + cz);
          if (++emitted > 200000) {
            this.warnings.push('条件模式格点超过 20 万，已截断。');
            this.done = true;
            return;
          }
        }
      }
    }
    this.done = true;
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
    this.emitted++;
    if (this.custom) {
      // custom-parameter：颜色、速度、寿命、四个属性全部来自 data
      this._spawnCustom(data, this.center[0] + dx, this.center[1] + dy, this.center[2] + dz);
      return;
    }
    let color;
    if (this.rgba) {
      color = [data.cr, data.cg, data.cb, data.alpha];
    } else {
      color = this.color;
    }
    this._spawn(
      this.center[0] + dx,
      this.center[1] + dy,
      this.center[2] + dz,
      color,
      this.vel,
    );
  }

  /**
   * 对应 ParticleUtil.spawnParticle。
   *
   * @param attr 可选，`custom-*` 用：`{size, light, gravity, friction, age}`。
   *   给了 age 就用它决定寿命（对应上游 `spawnCustom` 里 `(int)data.age` 那段），
   *   否则退回命令行的 age 参数。
   */
  _spawn(x, y, z, color, vel, attr) {
    const idx = this.particleCounter++;
    // 原版每颗粒子 `new java.util.Random()`（无参 = 时间种子）。为了可复现，这里用
    // 派生种子：分布一致，序列不同。UI 上会说明这一点。
    const rng = new JavaRandom(this.seed ^ BigInt(idx) * 0x9e3779b97f4a7c15n);
    const age = attr && attr.age !== undefined ? attr.age : this.age;
    let lifetime;
    if (age > 0) lifetime = age;
    else if (age === -1) lifetime = 2147483647;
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
      size: attr ? attr.size : undefined,
      light: attr ? attr.light : undefined,
      gravity: attr ? attr.gravity : undefined,
      friction: attr ? attr.friction : undefined,
    });
    this.particles.push(p);
  }

  /**
   * 对应 ParticleRunner.spawnCustom：颜色/速度/寿命取自 data，另外四个属性也来自 data。
   * `age` 走 `(int)data.age`（Java 的截断，不是四舍五入）。
   */
  _spawnCustom(data, x, y, z) {
    this._spawn(
      x, y, z,
      [data.cr, data.cg, data.cb, data.alpha],
      [data.vx, data.vy, data.vz],
      {
        size: data.size,
        light: data.light,
        gravity: data.gravity,
        friction: data.friction,
        age: data.age | 0,
      },
    );
  }

  /** 推进一个游戏刻（1/20 秒）。 */
  step() {
    // 图片/文字还在异步铺点时不要推进：否则会先渲染一帧空场景。
    if (this.pending) return;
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

  /**
   * 取出这条仿真的进度快照。
   *
   * 只有这几个量会变，其余（cmd / spec / exe / 各种配置）都不可变，还原时用
   * `createSimulation` 按同一条指令重建即可。刻意**不**把 cmd 存进快照：那会让
   * 快照变成第二份指令真值，改指令之后旧快照还能跑，错得很隐蔽。
   *
   * `pending` 非空时返回 null：图片/文字还在异步铺点，那一刻的状态还没定，
   * 存下来就是个半成品。
   */
  snapshot() {
    if (this.pending) return null;
    return {
      tickIndex: this.tickIndex,
      t: this.t,
      emitted: this.emitted,
      particleCounter: this.particleCounter,
      batchFinished: this.batchFinished,
      done: this.done,
      rng: {
        seed: this.scatterRng.seed,
        haveNextNextGaussian: this.scatterRng.haveNextNextGaussian,
        nextNextGaussian: this.scatterRng.nextNextGaussian,
      },
      particles: this.particles.map((p) => p.snapshot()),
    };
  }

  /**
   * 把快照写回来。
   *
   * 调用方必须先 `createSimulation` 建一条同指令的仿真（那一步决定了 spec/exe/配置），
   * 再调这个。粒子的不可变部分从「新建出来的那些粒子」上继承——同一条指令铺出来的
   * 粒子，spec/exe 必然一样。
   */
  restore(snap) {
    if (!snap) return this;
    this.tickIndex = snap.tickIndex;
    this.t = snap.t;
    this.emitted = snap.emitted;
    this.particleCounter = snap.particleCounter;
    this.batchFinished = snap.batchFinished;
    this.done = snap.done;
    this.scatterRng.seed = snap.rng.seed;
    this.scatterRng.haveNextNextGaussian = snap.rng.haveNextNextGaussian;
    this.scatterRng.nextNextGaussian = snap.rng.nextNextGaussian;
    // 模板：新建时铺出来的第一颗。它带着 spec/exe/data 容器。
    const template = this.particles[0] || null;
    if (!template) {
      // 新建出来一颗都没有（比如表达式在首 tick 就 kill 光了）——那就没法还原
      // 粒子，只能把进度写回去。这种情况本身说明快照点选得不对，返回 false 让
      // 调用方退回「从头重跑」。
      this.particles = [];
      return this;
    }
    const restored = [];
    for (const st of snap.particles) {
      const p = Object.create(SimParticle.prototype);
      p.restore(st, template);
      restored.push(p);
    }
    this.particles = restored;
    return this;
  }
}

/**
 * 对应 ParticleRunner.rotateFlipMat：4x4 int 矩阵，把「列/行」像素坐标转成三维偏移。
 *
 * 三个角度都是 90 度的倍数（解析阶段已经除以 90），所以三角函数退化成查表：
 *   dSin: 0,2 -> 0   1 -> 1   3 -> -1
 *   dCos: 0 -> 1     1,3 -> 0 2 -> -1
 * 平移量取决于旋转后的图像占位（xMove 用 rows，yMove 用 cols），这是上游的写法，
 * 照抄即可 —— 它保证旋转 90 度后图像仍然落在正象限。
 */
export function rotateFlipMat(xRotate, yRotate, zRotate, flipMode, rows, cols) {
  const flip = flipMode !== 0;
  const dSin = (n) => [0, 1, 0, -1][((n % 4) + 4) % 4];
  const dCos = (n) => [1, 0, -1, 0][((n % 4) + 4) % 4];
  const xMove = (n) => [0, rows - 1, cols - 1, 0][((n % 4) + 4) % 4];
  const yMove = (n) => [0, 0, rows - 1, cols - 1][((n % 4) + 4) % 4];

  const flipMat = [
    [flip ? -1 : 1, 0, 0, flip ? cols - 1 : 0],
    [0, -1, 0, rows - 1],
    [0, 0, 1, 0],
    [0, 0, 0, 1],
  ];
  const z = ((zRotate % 4) + 4) % 4;
  const zMat = [
    [dCos(z), -dSin(z), 0, xMove(z)],
    [dSin(z), dCos(z), 0, yMove(z)],
    [0, 0, 1, 0],
    [0, 0, 0, 1],
  ];
  const y = ((yRotate % 4) + 4) % 4;
  const yMat = [
    [dCos(y), 0, dSin(y), 0],
    [0, 1, 0, 0],
    [-dSin(y), 0, dCos(y), 0],
    [0, 0, 0, 1],
  ];
  const x = ((xRotate % 4) + 4) % 4;
  const xMat = [
    [1, 0, 0, 0],
    [0, dCos(x), dSin(x), 0],
    [0, -dSin(x), dCos(x), 0],
    [0, 0, 0, 1],
  ];
  return matMulMat(xMat, matMulMat(yMat, matMulMat(zMat, flipMat, true), true), true);
}

export function createSimulation(parsed, opts) {
  return new Simulation(parsed, opts);
}
