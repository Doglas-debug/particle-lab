// 仿真：把 EngineParticle 的 tick 逻辑搬到浏览器。
//
// 与 Java 端一致的三条结构，缺一条效果就不对：
//
// 1. **基准位置与力场偏移分离**（base / off）。自转写 base，重力与涡流写 off。
//    合成在一起的话，重力会把自转覆盖掉 —— 这是游戏里踩过的坑。
// 2. **波是位移不是加速度**，直接加在最终位置上，不参与速度积分。
// 3. **表达式写回速度增量**，不是绝对速度；给绝对值会把力场整个覆盖。

import {
  accumulate, vortexAngleStep, vortexRotatePoint, waveOffset, zoneWeight,
  collideGround, defaultField, TICK_RATE,
  rot4dCache, project4d, DEFAULT_PERSP4D,
} from './forces.js';
// 预览器直接复用 **网页端那套表达式引擎**（src/engine/），不另写一份：
// 它就是模组 Java 端 CodeGen 的 JS 移植，两侧语义已对拍十万条用例。
// 预览器里能跑通的表达式，复制到游戏里 `engine expr` 后面就是同一件事。
import { ParticleStruct, parseAndCompile } from '../src/engine/eval.js';

/**
 * 逐颗的确定伪随机，与 Java 的 {@code EngineParticles.noise(int i, int salt)} 逐位一致。
 *
 * <p>为什么必须要它：呼吸相位原本写的是黄金角 {@code i * 2.399963}，而球壳的方位角
 * 恰好是 {@code theta = pi*(1+sqrt5)*i} —— 两者对 2π 同余的反号（实测
 * {@code theta + phase ≡ 0}）。相位于是完全由方位角决定，{@code 1 + A*sin(wt + phase)}
 * 在任意时刻都是一条 {@code cos(theta)} 的余弦带：**一侧凸出来、正对面凹进去**，
 * 整颗球像被一只无形的手捏扁。这就是「一面突起一面凹陷」的来源。
 *
 * <p>Java 端用的是这张哈希表，与方位角无关，所以它是「整团此起彼伏地涌动」而不是
 * 「一侧鼓一侧瘪」。这里照抄。
 */
function hashNoise(i, salt) {
  let h = (Math.imul(i, 0x9E3779B1) + Math.imul(salt, 0x85EBCA6B)) | 0;
  h ^= h >>> 15;
  h = Math.imul(h, 0x2545F491);
  h ^= h >>> 13;
  return (h & 0xFFFFFF) / 0x1000000;
}

/**
 * 缓动函数：把线性进度 t 映射成曲线上的进度。
 *
 * <p>四条曲线都保证 ease(0)=0、ease(1)=1，只改中间形状 —— 与 Java
 * `EngineParticle.ease` 逐字对应。端点不动是为了让「切曲线」只改变过程，
 * 不连带改变首尾的尺寸与透明度。
 */
function easeCurve(curve, t) {
  const x = t < 0 ? 0 : t > 1 ? 1 : t;
  switch (curve) {
    case 'smooth':
      return x * x * (3 - 2 * x);
    case 'in':
      return x * x;
    case 'out':
      return 1 - (1 - x) * (1 - x);
    default:
      return x;
  }
}

/**
 * 色相旋转 + 饱和度倍率，写回 rgb[i3..i3+2]。
 *
 * 跟 Java 端 `EngineParticle.retint()` 同一套 HSV 公式，判据 `tint_test.mjs` 比的是
 * 「同一个基准色在两边算出同一个结果」，所以两处任何一边改了都要改另一边。
 */
export function tintPixel(rgb, i3, hueDegrees, saturation) {
  const r = rgb[i3], g = rgb[i3 + 1], b = rgb[i3 + 2];
  const max = Math.max(r, Math.max(g, b));
  const min = Math.min(r, Math.min(g, b));
  const delta = max - min;
  let h = 0;
  if (delta > 1e-6) {
    if (max === r) h = ((g - b) / delta + 6) % 6;
    else if (max === g) h = (b - r) / delta + 2;
    else h = (r - g) / delta + 4;
  }
  let s = max <= 1e-6 ? 0 : delta / max;
  const v = max;
  h = (h + hueDegrees / 60) % 6;
  if (h < 0) h += 6;
  s = Math.max(0, Math.min(1, s * saturation));
  const sector = Math.floor(h);
  const f = h - sector;
  const p = v * (1 - s);
  const q = v * (1 - s * f);
  const t = v * (1 - s * (1 - f));
  let rr, gg, bb;
  switch (sector) {
    case 0: rr = v; gg = t; bb = p; break;
    case 1: rr = q; gg = v; bb = p; break;
    case 2: rr = p; gg = v; bb = t; break;
    case 3: rr = p; gg = q; bb = v; break;
    case 4: rr = t; gg = p; bb = v; break;
    default: rr = v; gg = p; bb = q;
  }
  rgb[i3] = rr;
  rgb[i3 + 1] = gg;
  rgb[i3 + 2] = bb;
}

export class Sim {
  constructor() {
    this.count = 0;
    this.field = defaultField();
    this.age = 0;
    this.hits = 0;
    this.rndState = 0x9e3779b9;
    this.running = true;
    this.shapeKind = 'shell';
    this.radius = 9;
    // 默认不自转：形状先"站住"让人看清轮廓，要转再自己开。
    this.spinEnabled = false;
    // 自转角速度（弧度/tick），对应 Java 的 engine spin。0 就是不动。
    this.spinSpeed = 0;
    this.pulse = { amp: 0, speed: 0.05, wave: false };
    // 呼吸：每颗粒子沿自己那条半径进出，相位各不相同 —— 与脉动（整组按一个乘子胀缩）
    // 是两件事。默认给一点（12%），否则「一堆静止珠子」和「一团活的光」的差别看不出来。
    this.breathe = { amp: 0.12, speed: 0.05 };
    // 世界自转：整团绕 Y 轴（过原点）转。
    //
    // 相机环绕 ≠ 这个：相机一转，地面与坐标轴跟着转，「静止的东西在动」看着很怪。
    // 这里转的是形状本身，网格和轴向保持不动 —— 也是所有 3D 模型查看器的惯例。
    // 取 Y 轴过原点：绕 Y 转不改变 ||p||，所以不会干扰呼吸/涡流的半径判据。
    // 自转轴：默认世界 Y。改它就能让形状绕任意方向转（对应 Java 的 engine axis）。
    // 判据（axis_test.mjs）量的是「到轴的垂直距离守恒、沿轴分量不变」。
    this.spinAxis = { x: 0, y: 1, z: 0 };
    this.worldSpin = 0;
    this.worldSpinRate = 0.12;
    // 默认关。开着的时候整团一直在绕世界 Y 轴转，用户第一眼看到的「粒子在自己转」
    // 多半就是它 —— 而它跟面板里的「自转轴」毫无关系，是最大的误解源。
    // 想让它像展示台一样自动转，勾面板里的「整团环绕」。
    this.worldSpinOn = false;
    // 四维形状的转动。**不在三维里转**：绕 xw / yw / zw 三个平面转，扫过第四维，
    // 投到三维才看得出内部结构在翻。三个速度取互质感的小角度，否则会周期性地
    // 回到同一个姿势（两个同周期正弦叠出来的运动一眼能看出是程序在绕圈）。
    this.rot4d = { xw: 0, yw: 0, zw: 0 };
    this.rot4dSpeed = { xw: 0.0130, yw: 0.0091, zw: 0.0053 };
    this.rot4dOn = true;
    // 投影距离（单位：4D 半径）。越小透视越强、内外两层的大小差越大。
    this.persp4d = DEFAULT_PERSP4D;
    // 表达式：文本 + 编译产物 + 每个粒子共享的 struct（与 Java 端 ClassExpression 一致，
    // 一个表达式只编译一个类，所有粒子共用一个 MethodHandle，struct 各自一份）。
    this.exprText = '';
    this.exprStep = 1.0;
    this.exprBlock = null;
    this.exprError = '';
    this.life = null;
    // 生命曲线：淡入 / 淡出 / 尺寸插值共用一条形状，与 Java EngineParticle.ease 同一套。
    this.lifeCurve = 'linear';
    // 色调（对应游戏端 engine color）：色相旋转（度）与饱和度倍率。
    this.hue = 0;
    this.sat = 1;
    this._size = null;
  }

  /**
   * 按当前粒子数分配表达式缓冲。每颗粒子一份 ParticleStruct ——
   * Java 端也是每颗一份（ClassExpression 每次 getData() 拿到自己的）。
   * 编译、重建形状、换表达式都要调它，否则 step() 里会读到 null。
   */
  allocExpressionState(n) {
    // 每颗粒子一份 struct：不分配就拿不到跨 tick 的 t / age 累积。
    this.exprData = this.exprBlock ? Array.from({ length: n }, () => new ParticleStruct()) : null;
    this.exprT = new Float32Array(n);
  }

  /**
   * 编译成功但粒子已经存在时补一次分配，并把 t 清零。
   *
   * 单独一个方法是因为两条路径都要它：load() 建完形状、setExpression() 之后。
   * 少了这一步，用户在页面里选一个表达式就会在第一次 step() 里崩在 null 上
   * （这是本轮实际踩到的，不是假想）。
   */
  restoreExpressionState() {
    this.allocExpressionState(this.count);
    this.exprT.fill(0);
  }

  /**
   * 设置表达式文本（空串 = 不接）。编译失败把错误留在 exprError 里，不清空正在跑的那份。
   */
  setExpression(text, step) {
    this.exprText = text;
    this.exprStep = step ?? this.exprStep;
    this.exprError = '';
    if (!text) {
      this.exprBlock = null;
      return true;
    }
    try {
      this.exprBlock = parseAndCompile(text);
      // 形状先建好、表达式后接的场景：这里必须补分配一次。
      this.restoreExpressionState();
      return true;
    } catch (e) {
      this.exprBlock = null;
      this.exprError = (e && e.message) ? e.message : String(e);
      return false;
    }
  }

  /** 重新生成粒子。位置长在 shape 里，速度与偏移清零。 */
  load(shape, kind, radius) {
    this.shape = shape;
    this.shapeKind = kind;
    this.radius = radius;
    this.count = shape.size.length;
    const n = this.count;

    // 仿真态：以 base 为原点、off 为累积位移
    this.base = shape.base.slice();
    this.off = new Float32Array(n * 3);
    this.vel = new Float32Array(n * 3);
    // 自转角：每个粒子各自转，速度来自 spinSpeed
    this.spin = new Float32Array(n);
    // 涡流累积旋转角（弧度，每颗一个）。位置不在 off 里累积 —— 见 step() 的注释。
    this.vortexAngle = new Float32Array(n);
    // 旋转后的形状基准：自转 + 涡流作用完之后的位置，渲染时再叠 off 与波
    this.rbase = shape.base.slice();
    // 渲染用的世界位置
    this.pos = new Float32Array(n * 3);
    // 表达式能改大小与颜色。这两份是"当前值"，从 shape 的初值开始，
    // 表达式不碰时保持原样（struct 里 d.size/d.cr 也是用它们做种子）。
    this.exprSize = Float32Array.from(shape.size);
    this.exprRgb = Float32Array.from(shape.color);
    // 基础不透明度（星云用）。表达式能改 alpha，所以它也要有"当前值"。
    // 形状没给时按 1（老调用方与自造 shape 的判据脚本都不受影响）。
    this.baseAlpha = shape.alpha ? shape.alpha.slice() : new Float32Array(n).fill(1);
    this.exprAlpha = Float32Array.from(this.baseAlpha);
    this.allocExpressionState(n);
    // destroy 非 0 的粒子被标记，渲染时 alpha 归零（游戏里是真的 remove）。
    this.dead = new Uint8Array(n);
    // 已捕获标记：捕获之后不再受力、不再积分（游戏端同一个语义）。
    // hasCaptured 只是为了让"解除捕获"的 fill(0) 不必每 tick 都跑。
    this.captured = new Uint8Array(n);
    // 捕获点存的是**世界坐标**：形状的呼吸/自转/脉动每个 tick 都在改 base，
    // 只在捕获那一刻算一次 off 的话，这团会跟着 base 一起漂（实测偏到 1.49 倍半径）。
    this.capPos = new Float32Array(n * 3);
    this.hasCaptured = false;
    // 呼吸相位必须用哈希噪声，与 Java 端 noise(i,4)*2π 逐位一致。
    //
    // 曾经用黄金角均分 i*2.399963，结果"一面突起、一面凹陷"：球壳的方位角是
    // theta = pi*(1+sqrt5)*i = i*5.0832，而黄金角是 i*2.4000，两者对 2π 恰好反号
    // （实测 theta + phase ≡ 0）。相位于是完全由方位角决定，1 + A*sin(wt+phase)
    // 在任意时刻都是一条 cos(theta) 的余弦带 —— 整颗球被捏成一侧鼓一侧瘪。
    // 哈希噪声与方位角无关，才是"各处此起彼伏地涌动"。也不用 Math.random：
    // 判据脚本每次要跑出同一画面。
    this.breathePhase = new Float32Array(n);
    for (let i = 0; i < n; i++) {
      this.breathePhase[i] = hashNoise(i, 4) * (Math.PI * 2);
    }
    // 表达式中心：Java 端只设一次（expressionCenterSet），取第一颗粒子的出生点。
    this.exprCenter = null;
    if (this.exprBlock) this.restoreExpressionState();
    // 生命周期（可选）
    this.birthAge = new Float32Array(n);
    this.age = 0;
    this.hits = 0;
    // 碰撞散开要用随机数，但判据脚本要能复现，所以用确定性 PRNG 而不是 Math.random。
    this.rndState = 0x9e3779b9;
    // 四维形体的 rbase 不能只靠 shape.base（那是生成时 0 转角下的静态投影），
    // 这里按当前转角重投一次 —— 第一帧就该是对的形状，而不是等第一次 step()。
    this.project4dBase();
    this.syncPositions();
  }

  /**
   * 确定性 0..1 随机数（mulberry32）。
   *
   * 为什么不用 Math.random：碰撞散开的方向是随机的，判据脚本要能固定这颗粒子的落点、
   * 反复跑出同一个数字。种子放在实例上，reset() 时复位。
   */
  rnd() {
    this.rndState = (this.rndState + 0x6d2b79f5) | 0;
    let t = this.rndState;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  }

  /**
   * 当前 tick 数。
   *
   * <p>Java 的 {@code Particle.age} 是 int，每 tick 加一；预览器的 {@code this.age} 是秒。
   * 所有照抄 Java 的 {@code sin(age * speed + phase)} 都必须用 tick 而不是秒，
   * 否则周期会被拉长 20 倍 —— 呼吸从 6.3 秒变成 126 秒，看上去就是「没有呼吸」。
   */
  get ticks() {
    return this.age * TICK_RATE;
  }

  /**
   * 把 4D 顶点按当前转角投成 rbase（只有四维形体用，其余形状直接返回 false）。
   *
   * 单独一个方法是因为三条路径都要它：load()（第一帧就得有位置）、
   * reset() 与 clearOffsets()（它们会把 rbase 重置成 base，而 base 是 0 转角
   * 那一帧的静态投影 —— 不重算的话按「重置偏移」会闪回一个歪的姿势）。
   */
  project4dBase() {
    const b4 = this.shape.base4;
    if (b4 === null || b4 === undefined) return false;
    const n = this.count;
    const c = rot4dCache(this.rot4d.xw, this.rot4d.yw, this.rot4d.zw);
    const out = this._proj4 || (this._proj4 = new Float64Array(4));
    for (let i = 0; i < n; i++) {
      const i4 = i * 4;
      project4d(b4[i4], b4[i4 + 1], b4[i4 + 2], b4[i4 + 3], c, this.persp4d, this.radius, out);
      const i3 = i * 3;
      this.rbase[i3] = out[0];
      this.rbase[i3 + 1] = out[1];
      this.rbase[i3 + 2] = out[2];
    }
    return true;
  }

  /** 把 rbase（已含自转与涡流旋转）+ off + 波 写进 pos。 */
  syncPositions() {
    const n = this.count;
    const { rbase, off, pos } = this;
    const waveAmp = this.field.waveAmp;
    const waveSpeed = this.field.waveSpeed;
    const a = this.ticks;

    for (let i = 0; i < n; i++) {
      const i3 = i * 3;
      const bx = rbase[i3];
      const by = rbase[i3 + 1];
      const bz = rbase[i3 + 2];

      // 呼吸与脉动已经在 step() 里写进 rbase 了 —— 它们改的是真实位置（Java 的 setOrbit
      // 是重写 baseX/baseY/baseZ），不是渲染时的缩放。放在这里当缩放会让碰撞、
      // 表达式读到的位置与画面对不上（实测落地后 y 比地面低 0.35）。

      // 波是位移，只作用在世界 Y 上，逐粒子错相位 —— 同相位的话整团会像电梯一样升降。
      const phase = (i % 13) * 0.48;
      const wy = waveAmp !== 0 ? waveOffset(waveAmp, waveSpeed, phase, a) : 0;

      pos[i3] = bx + off[i3];
      pos[i3 + 1] = by + off[i3 + 1] + wy;
      pos[i3 + 2] = bz + off[i3 + 2];
    }
  }

  /**
   * 推进一个 tick。
   *
   * 顺序与 EngineParticle.tick() 一致：先自转 → 表达式 → 力场积分 → 合成位置。
   */
  step() {
    if (!this.running) return;
    const n = this.count;
    const f = this.field;
    const dt = 1;
    // 这两个缓冲每个 tick 各建一次，**不在粒子循环里建** —— 循环内 new 会让
    // 两万颗粒子每秒分配四十万次。位置同 Java 侧 EngineParticle.acc。
    const acc = new Float64Array(3);
    const rot = new Float64Array(3);
    // 碰撞的两个输出缓冲：裁过的位移、撞面后的速度。同样每 tick 建一次，不在粒子循环里。
    const clipped = new Float64Array(3);
    const rebound = new Float64Array(3);

    // 捕获开关：整个 tick 只算一次，循环里只读。
    const capOn = f.attractorOn && f.attractorCapture > 0;
    // 四维转角每 tick 推进一次（**不能放进逐颗循环**，那样转速会乘上粒子数）。
    const is4d = this.shape.base4 !== null && this.shape.base4 !== undefined;
    let rot4 = null;
    if (is4d) {
      if (this.rot4dOn) {
        this.rot4d.xw += this.rot4dSpeed.xw * dt;
        this.rot4d.yw += this.rot4dSpeed.yw * dt;
        this.rot4d.zw += this.rot4dSpeed.zw * dt;
      }
      rot4 = rot4dCache(this.rot4d.xw, this.rot4d.yw, this.rot4d.zw);
    }
    const proj4 = is4d ? (this._proj4 || (this._proj4 = new Float64Array(4))) : null;

    for (let i = 0; i < n; i++) {
      const i3 = i * 3;

      // 1) 自转
      if (this.spinEnabled) {
        this.spin[i] += this.spinSpeed * dt;
      }

      // 2) 表达式：跑的是 src/engine/ 那套真引擎，语义逐条照抄 EngineParticle.applyExpression。
      //    关键一条：表达式写的是**速度增量**（data.vx 与当前 velX 的差），不是绝对速度。
      if (this.exprBlock) {
        const d = this.exprData[i];
        // 中心只设一次：Java 端 expressionCenterSet 只在地一颗上生效，
        // 所以表达式里的 x/y/z 是相对出生点的，不是相对世界原点。
        if (this.exprCenter === null) {
          this.exprCenter = [this.base[i3], this.base[i3 + 1], this.base[i3 + 2]];
        }
        const [cx, cy, cz] = this.exprCenter;
        const worldX = this.rbase[i3] + this.off[i3];
        const worldY = this.rbase[i3 + 1] + this.off[i3 + 1];
        const worldZ = this.rbase[i3 + 2] + this.off[i3 + 2];
        d.vx = this.vel[i3];
        d.vy = this.vel[i3 + 1];
        d.vz = this.vel[i3 + 2];
        d.x = worldX - cx;
        d.y = worldY - cy;
        d.z = worldZ - cz;
        d.dx = d.x;
        d.dy = d.y;
        d.dz = d.z;
        d.dis = Math.sqrt(d.x * d.x + d.y * d.y + d.z * d.z);
        d.s1 = Math.atan2(d.z, d.x);
        d.s2 = Math.atan2(d.y, Math.hypot(d.x, d.z));
        d.size = this.shape.size[i];
        d.cr = this.exprRgb ? this.exprRgb[i3] : 1;
        d.cg = this.exprRgb ? this.exprRgb[i3 + 1] : 1;
        d.cb = this.exprRgb ? this.exprRgb[i3 + 2] : 1;
        d.alpha = this.exprAlpha ? this.exprAlpha[i] : 1;
        d.light = 1;
        d.age = this.ticks;
        d.t = this.exprT[i];
        this.exprT[i] += this.exprStep;
        this.exprBlock.invoke(d);
        // 字段名是 destory（原版就这么拼，ParticleStruct.java:37），不是 destroy。
        if (d.destory !== 0) {
          this.dead[i] = 1;
        } else {
          // Java 写的是 `velX += (data.vx - velX)`，把它化简就是 `velX = data.vx` ——
          // **表达式写的是绝对速度**，不是增量。之所以看起来像增量，是因为 struct 事先
          // 用当前速度做了种子：表达式不碰 vx 时 data.vx 原样等于 velX，等于没改。
          // 力场在同一 tick 之后才把加速度叠上去（stepForces），所以两者仍能共存。
          this.vel[i3] = d.vx;
          this.vel[i3 + 1] = d.vy;
          this.vel[i3 + 2] = d.vz;
          // 表达式也能改大小与颜色（size / cr / cg / cb），这是它比力场多出来的能力。
          if (this.exprSize) this.exprSize[i] = d.size;
          if (this.exprRgb) {
            this.exprRgb[i3] = d.cr;
            this.exprRgb[i3 + 1] = d.cg;
            this.exprRgb[i3 + 2] = d.cb;
            // alpha 与颜色一路：游戏端 applyExpression 里也是
            // this.alpha = clamp01(data.alpha)，所以两者必须一起写。
            if (this.exprAlpha) this.exprAlpha[i] = d.alpha;
          }
        }
      }

      // 3) 形状基准：4D 投影 → 世界自转 → 形状自转/呼吸
      //
      // 四维形体的基准位置**每 tick 都不一样**：4D 顶点绕 xw/yw/zw 转完再投到三维。
      // 这是它和所有三维形状的根本区别 —— 那些形状的 base 在生成时写一次就不动了，
      // 想让它动只能靠自转/呼吸。4D 的「动」发生在投影之前，所以必须在这里算。
      let bx;
      let by;
      let bz;
      if (is4d) {
        const i4 = i * 4;
        const b4 = this.shape.base4;
        project4d(b4[i4], b4[i4 + 1], b4[i4 + 2], b4[i4 + 3], rot4, this.persp4d, this.radius, proj4);
        bx = proj4[0];
        by = proj4[1];
        bz = proj4[2];
      } else {
        bx = this.base[i3];
        by = this.base[i3 + 1];
        bz = this.base[i3 + 2];
      }
      // 世界自转：整团绕 Y 轴转，轴过原点（所以 ||p|| 不变）。
      // 放在最前面：它只是换观察面，不改变形状内部任何相对关系。
      if (this.worldSpin !== 0) {
        const wc = Math.cos(this.worldSpin);
        const ws = Math.sin(this.worldSpin);
        const rx = bx * wc + bz * ws;
        const rz = -bx * ws + bz * wc;
        bx = rx;
        bz = rz;
      }
      // 呼吸与脉动只在「没有公转半径」的形状上生效，也就是只有球壳。
      //
      // 对应 Java 的 `if (spinning) { spinAngle += ...; applySpin(); }
      // else if (hasOrbit) { ...呼吸与脉动... }`（EngineParticle.java:925-947）：
      // 那里是 `else if`，且 setOrbit 只在 spawnShell 里调过一次（EngineParticles.java:467），
      // 所以环带/螺旋/星云/心形/星形即使调了 setPulse 也不会被应用 —— 只有球壳会呼吸。
      // 这里照着来，判据才和游戏一致。注意用的是 spinRadius 判据、不看 spinEnabled：
      // Java 侧那不是开关，是形状本身有没有公转半径。
      const hasOrbitThis = this.shape.spinRadius[i] === 0;
      // 脉动：两条分支都要乘。Java 侧就是这样 —— applySpin() 乘半径，
      // hasOrbit 分支乘 scale；只写在一个分支里会让另一类形状完全没脉动。
      //
      // 相位：pulseWave 开时取形状上的角度（波纹沿形状跑），关时全取 0（整体胀缩）。
      // 与 Java 的 pulsePhaseFor(angle) 同一套语义。旧实现用 (i % 7) * 0.9，
      // 既不是整体也不是角度波，是七组各转各的 —— 看着像抖动而不是脉动。
      let pulseScale = 1;
      if (this.pulse.amp > 0) {
        const phase = this.pulse.wave
          ? (hasOrbitThis ? Math.atan2(bz, bx) : this.shape.spinAngle[i])
          : 0;
        pulseScale += this.pulse.amp * Math.sin(this.ticks * this.pulse.speed + phase);
      }
      // 注意：这里**不**判 spinEnabled。Java 侧 spinning 恒为真、速度可以是 0，
      // pulse 是在 applySpin 里乘的；如果这里因为「关了自转」整段跳过，
      // 这类形状的脉动就会一起消失（实测脉动偏移 0.0000）。
      if (!hasOrbitThis) {
        // 绕任意轴自转：把基准向量分解成「沿轴 + 垂直轴」两段，只转垂直段并乘脉动。
        // 轴是 Y 时与旧实现逐位等价（沿 = by、垂直 = (bx, bz)、by 不动）。
        // 转向取 −spin：Java 侧是 spinAngle += speed，方位角在 (U,V) 平面里增加，
        // 而绕 +A 用右手法则转 +θ 是让方位角减少，所以这里取负号才能同向。
        const A = this.spinAxis;
        const la = Math.hypot(A.x, A.y, A.z) || 1;
        const ax = A.x / la, ay = A.y / la, az = A.z / la;
        const along = bx * ax + by * ay + bz * az;
        const px = bx - ax * along, py = by - ay * along, pz = bz - az * along;
        const sp = Math.sin(this.spin[i]);
        const cp = Math.cos(this.spin[i]);
        const qx = ay * pz - az * py, qy = az * px - ax * pz, qz = ax * py - ay * px;
        bx = ax * along + (px * cp - qx * sp) * pulseScale;
        by = ay * along + (py * cp - qy * sp) * pulseScale;
        bz = az * along + (pz * cp - qz * sp) * pulseScale;
      } else if (hasOrbitThis) {
        // 位置乘在基准上（= center + dir * shellRadius * scale），不是渲染时缩放：
        // 缩放只改画面，碰撞与表达式读到的还是原位置 —— 实测那样落地后会比地面低 0.35。
        let scale = pulseScale;
        if (this.breathe.amp > 0) {
          scale += this.breathe.amp * Math.sin(this.ticks * this.breathe.speed + this.breathePhase[i]);
        }
        if (scale !== 1) {
          bx *= scale;
          by *= scale;
          bz *= scale;
        }
      }

      // 捕获开关每 tick 只算一次（循环外）：关掉引力点或把 capture 改回 0，
      // 就一次性解除所有捕获标记 —— 不清标记的话粒子会永远停在原地看着像「引力点还在」。
      if (!capOn && this.hasCaptured) {
        this.captured.fill(0);
        this.hasCaptured = false;
      }

      // 4) 涡流：累积一个旋转角，不往 off 里写位移。
      //
      //    写成位移会在长时间后炸开：off 是加在**当前这一帧**的 base 上的，
      //    而下一帧自转又把 base 重排了，上一帧的旋转残差就变成一个方向固定的
      //    绝对位移挂着不走 —— 浏览器实测螺旋 212 秒后 maxOff 17.92（≈2r）。
      //    累积角度没有这个问题：角是标量，位置永远等于 R(角)·base + off。
      if (f.vortexOn) {
        const wx = this.rbase[i3] + this.off[i3];
        const wy = this.rbase[i3 + 1] + this.off[i3 + 1];
        const wz = this.rbase[i3 + 2] + this.off[i3 + 2];
        // 涡流也受作用域限制：球外的粒子角度冻结（不重置 —— 回到球内接着转）。
        this.vortexAngle[i] += zoneWeight(wx, wy, wz, f) * vortexAngleStep(wx, wy, wz,
          f.vortexAxisX, f.vortexAxisY, f.vortexAxisZ,
          f.vortexStrength, f.vortexRadius,
          f.vortexPivotX, f.vortexPivotY, f.vortexPivotZ);
        if (this.vortexAngle[i] !== 0) {
          vortexRotatePoint(rot, bx, by, bz,
            f.vortexAxisX, f.vortexAxisY, f.vortexAxisZ,
            this.vortexAngle[i],
            f.vortexPivotX, f.vortexPivotY, f.vortexPivotZ);
          bx = rot[0]; bz = rot[2];
        }
      }
      this.rbase[i3] = bx;
      this.rbase[i3 + 1] = by;
      this.rbase[i3 + 2] = bz;

      const px = bx + this.off[i3];
      const py = by + this.off[i3 + 1];
      const pz = bz + this.off[i3 + 2];

      // 已捕获的粒子：不再算受力、不再积分。它们的位置已经是「捕获球里的目标点」，
      // 再让重力/风把 off 推走就白捕了。上千颗时这一条也省掉每 tick 的 accumulate。
      if (this.captured[i]) {
        if (capOn) {
          // 每 tick 按世界坐标重算 offset，抵消 base 的移动。
          this.off[i3] = this.capPos[i3] - bx;
          this.off[i3 + 1] = this.capPos[i3 + 1] - by;
          this.off[i3 + 2] = this.capPos[i3 + 2] - bz;
          continue;
        }
        this.captured[i] = 0;
      }

      // 作用域权重：球外整组力场都不作用，球内的最外圈按软边衰减。
      const zoneW = zoneWeight(px, py, pz, f);
      accumulate(acc, px, py, pz, f);
      if (zoneW !== 1) {
        acc[0] *= zoneW;
        acc[1] *= zoneW;
        acc[2] *= zoneW;
      }

      const drag = f.drag;
      this.vel[i3] = (this.vel[i3] + acc[0] * drag) * drag;
      this.vel[i3 + 1] = (this.vel[i3 + 1] + acc[1] * drag) * drag;
      this.vel[i3 + 2] = (this.vel[i3 + 2] + acc[2] * drag) * drag;

      // 捕获：这一 tick 的位移段如果穿过捕获球，就把粒子钉到中心并停住。
      //
      // 为什么必须做「扫掠」而不是只判「当前是否在球内」：粒子靠近核心时
      // 速度可以到 9 格/tick，捕获球半径才 1 格 —— 它一步就跨过去了，
      // 逐帧判距离永远判不到。这不修的话，粒子会被中心加速加到极高速度、
      // 穿心而过飞到几千格以外，那就是用户看到的「吸进去又飞出去」。
      let captured = false;
      if (capOn && zoneW > 0) {
        const cdx = f.attractorX - px;
        const cdy = f.attractorY - py;
        const cdz = f.attractorZ - pz;
        const vx = this.vel[i3];
        const vy = this.vel[i3 + 1];
        const vz = this.vel[i3 + 2];
        const vv = vx * vx + vy * vy + vz * vz;
        if (vv > 1e-12) {
          let t = -(cdx * vx + cdy * vy + cdz * vz) / vv;
          if (t < 0) t = 0;
          else if (t > 1) t = 1;
          const qx = cdx + vx * t;
          const qy = cdy + vy * t;
          const qz = cdz + vz * t;
          if (qx * qx + qy * qy + qz * qz < f.attractorCapture * f.attractorCapture) {
            // 捕获终态是「球内体积」，不是「球心一点」。
            //
            // 全钉在一点时 400 颗会叠成一个过曝的圆点，形状信息全丢 —— 这比"没吸住"
            // 更难看。半径按 cbrt(u) 撒才体积均匀；线性取半径会把粒子全挤到球心附近，
            // 外圈只剩零星几颗。
            const cr = f.attractorCapture * Math.cbrt(this.rnd());
            const cc = 1 - 2 * this.rnd();
            const ss = Math.sqrt(Math.max(0, 1 - cc * cc));
            const ph = 2 * Math.PI * this.rnd();
            this.capPos[i3] = f.attractorX + cr * ss * Math.cos(ph);
            this.capPos[i3 + 1] = f.attractorY + cr * cc;
            this.capPos[i3 + 2] = f.attractorZ + cr * ss * Math.sin(ph);
            this.off[i3] = this.capPos[i3] - bx;
            this.off[i3 + 1] = this.capPos[i3 + 1] - by;
            this.off[i3 + 2] = this.capPos[i3 + 2] - bz;
            this.vel[i3] = 0;
            this.vel[i3 + 1] = 0;
            this.vel[i3 + 2] = 0;
            captured = true;
            this.captured[i] = 1;
            this.hasCaptured = true;
          }
        }
      }

      if (captured) {
        // 已钉在中心，本 tick 不再积分
      } else if (f.collideOn) {
        // 用裁过的位移代替裸加法；撞到地面就把速度换成反弹后的值。
        const slam = collideGround(clipped, rebound,
          px, py, pz, this.vel[i3], this.vel[i3 + 1], this.vel[i3 + 2], f,
          this.rnd(), this.rnd());
        this.off[i3] += clipped[0];
        this.off[i3 + 1] += clipped[1];
        this.off[i3 + 2] += clipped[2];
        this.vel[i3] = rebound[0];
        this.vel[i3 + 1] = rebound[1];
        this.vel[i3 + 2] = rebound[2];
        // slam > 0 才是真的砸下来；贴地抖动返回 0，不计次也不散开。
        if (slam > 0) this.hits++;
      } else {
        this.off[i3] += this.vel[i3];
        this.off[i3 + 1] += this.vel[i3 + 1];
        this.off[i3 + 2] += this.vel[i3 + 2];
      }
    }

    this.age += 1 / TICK_RATE;

    // 生命周期：到期的粒子重生（预览需要持续可见，游戏里是 n 秒后消失）
    if (this.life && this.life.ticks > 0) {
      const ticks = this.age * TICK_RATE;
      if (ticks > this.life.ticks) {
        this.reset();
        return;
      }
    }

    this.syncPositions();
  }

  /** 清零所有累积状态，回到初始形状。 */
  reset() {
    const n = this.count;
    this.off.fill(0);
    this.vel.fill(0);
    this.spin.fill(0);
    this.vortexAngle.fill(0);
    this.rbase.set(this.base);
    // 四维形体没有「静止的 base」可回退：base 是 0 转角那一帧的投影，
    // 直接把 rbase 设成它等于把形状摆成一个歪姿势，必须按当前转角重投。
    this.rot4d.xw = 0;
    this.rot4d.yw = 0;
    this.rot4d.zw = 0;
    this.project4dBase();
    this.age = 0;
    this.hits = 0;
    this.worldSpin = 0;
    this.exprT.fill(0);
    this.dead.fill(0);
    this.exprCenter = null;
    this.syncPositions();
  }

  /** 只清零力场累积，保留自转角度。改力场参数时用它，避免整团跳一下。 */
  clearOffsets() {
    this.off.fill(0);
    this.vel.fill(0);
    this.vortexAngle.fill(0);
    this.rbase.set(this.base);
    // 同 reset()：四维形体的姿势由转角决定，不从 base 来。
    this.project4dBase();
    this.syncPositions();
  }

  /**
   * 粒子状态打包给渲染器。
   *
   * alpha 现在是常量 1.0：游戏端 `lookAlpha` 从 0.6 提到 1.0 是整个"发光感"修复的关键
   * —— alpha 混合下屏幕最亮只能到 alpha 本身（0.6 → 153/255），够不到 bloom 的阈值。
   * 这里走加法混合，alpha 表示"这一颗贡献多少光"。
   */
  toRenderState() {
    const n = this.count;
    if (!this._rgb || this._rgb.length !== n * 3) {
      this._rgb = this.shape.color.slice();
      this._alpha = new Float32Array(n);
    }
    // 打底：逐颗基础不透明度（星云中心亮、外缘淡）。
    // 生命周期在后面**乘**上去，不是替换 —— 游戏端是
    // a = lookAlpha * p.alphaValue(); a *= p.lifeAlpha(); 两层相乘。
    this._alpha.set(this.exprBlock ? this.exprAlpha : this.baseAlpha);
    // 生命周期曲线：淡入 / 淡出 + 尺寸插值，两者共用同一条缓动形状（与游戏端一致）。
    // 预览里所有粒子同龄，所以一帧只有一个 t；游戏端是逐颗算的，形状相同。
    if (this.life && this.life.ticks > 0) {
      const t = Math.min(1, (this.age * TICK_RATE) / this.life.ticks);
      const fi = this.life.fadeIn / this.life.ticks;
      const fo = this.life.fadeOut / this.life.ticks;
      let a = 1;
      if (t < fi && fi > 0) a = easeCurve(this.lifeCurve, t / fi);
      if (t > 1 - fo && fo > 0) a = easeCurve(this.lifeCurve, (1 - t) / fo);
      const lifeA = Math.max(0, Math.min(1, a));
      for (let i = 0; i < n; i++) this._alpha[i] *= lifeA;
      const end = this.life.endScale === undefined ? 1 : this.life.endScale;
      const scale = 1 + (end - 1) * easeCurve(this.lifeCurve, t);
      if (this._size === null || this._size.length !== n) this._size = new Float32Array(n);
      const src = this.exprBlock ? this.exprSize : this.shape.size;
      for (let i = 0; i < n; i++) this._size[i] = src[i] * scale;
    }
    // 关掉生命周期时不再 fill(1)：基础 alpha 已经在上面打过底了。
    // 基准色：表达式改过的色优先（与游戏端一样：表达式有最终话语权），否则是形状自带的 ramp。
    //
    // 必须每帧从**基准色**重新写一遍，不能在上一帧的结果上继续 tint ——
    // 色相旋转是 "h += hue/60"，原地叠下去等于每帧都再转一次：
    // 60fps 下 hue=30 的光点一秒能转过整圈（实测连取五次 toRenderState 就绕着色环走了
    // 30° → 60° → 90° → 120° → 150°，表现为"太闪了"）；而把 hue 拖回 0 时
    // 分支 `hue !== 0 || sat !== 1` 不再成立，颜色就永远停在被污染的那一格，表现为
    // "调整没变化"。Java 端 `EngineParticle.retint()` 每次都从 `baseRed/baseGreen/baseBlue`
    // 重算，所以那边没有这个问题 —— 两边算出同一个结果这条契约也要求照它的做法。
    const srcRgb = this.exprBlock ? this.exprRgb : this.shape.color;
    this._rgb.set(srcRgb);
    if (this.exprBlock) {
      for (let i = 0; i < n; i++) if (this.dead[i]) this._alpha[i] = 0;
    }
    // 色调放在最后：不管颜色来自 ramp 还是表达式，色相/饱和度都作用在最终色上。
    if (this.hue !== 0 || this.sat !== 1) {
      for (let i = 0; i < n; i++) tintPixel(this._rgb, i * 3, this.hue, this.sat);
    }
    return {
      positions: this.pos,
      rgb: this._rgb,
      size: this._size !== null && this.life && this.life.ticks > 0
        ? this._size
        : (this.exprBlock ? this.exprSize : this.shape.size),
      alpha: this._alpha,
      count: n,
    };
  }

  /**
   * 诊断：包围盒与质心半径。
   *
   * 与游戏端 `/particlex engine bbox` 同一个判据 —— 那里用它证明了涡流"原地打转"
   * （质心半径 61.02 → 60.54 不动），这里也用同一套数字。
   */
  bounds() {
    const n = this.count;
    if (n === 0) return null;
    let minX = Infinity, maxX = -Infinity;
    let minY = Infinity, maxY = -Infinity;
    let minZ = Infinity, maxZ = -Infinity;
    let cx = 0, cy = 0, cz = 0;
    for (let i = 0; i < n; i++) {
      const x = this.pos[i * 3], y = this.pos[i * 3 + 1], z = this.pos[i * 3 + 2];
      if (x < minX) minX = x; if (x > maxX) maxX = x;
      if (y < minY) minY = y; if (y > maxY) maxY = y;
      if (z < minZ) minZ = z; if (z > maxZ) maxZ = z;
      cx += x; cy += y; cz += z;
    }
    cx /= n; cy /= n; cz /= n;
    let spread = 0;
    for (let i = 0; i < n; i++) {
      const dx = this.pos[i * 3] - cx;
      const dy = this.pos[i * 3 + 1] - cy;
      const dz = this.pos[i * 3 + 2] - cz;
      spread += Math.hypot(dx, dy, dz);
    }
    return {
      w: maxX - minX, h: maxY - minY, d: maxZ - minZ,
      center: [cx, cy, cz],
      spread: spread / n,
    };
  }
}
