// 力场与形状：与 mod/src/client/java/com/isgk/pc/client/engine/ 下的 Java 实现逐行对应。
//
// 这里重新实现一遍是有意的：预览页要在浏览器里跑同一套算术，两边公式一旦不一致，
// 预览看到的效果就说明不了游戏里的效果。凡是 Java 那边带注释「为什么这么写」的地方，
// 这里都保留同一段理由 —— 那些理由是实测逼出来的，不是推导出来的。
//
// 时间步固定 20Hz，与 Minecraft 的 tick 一致。所以「重力 0.05 格/tick²」这种参数
// 在两边的手感是同一个。

/** 切向线速度上限（格/tick）。约 0.55 格/tick 对应 9 格半径 5.5 秒一圈。 */
export const MAX_TANGENT = 0.55;
/** 一秒多少个仿真步，与 Minecraft 的 tick 一致。 */
export const TICK_RATE = 20;

/**
 * 正弦「波」的位移（格），沿世界上方。
 *
 * 它**不是加速度**，而是直接作用在位置上的往复位移。这一点在游戏里踩过坑：
 * 把 amp*sin(ωt+φ) 当加速度两次积分，位置会多出 (1/ω)·t 的线性漂移，
 * 10 秒里整圈粒子从 y≈-10 掉到 y≈-134，看着像在下坠而不是在波动。
 */
export function waveOffset(amp, speed, phase, age) {
  if (amp === 0) return 0;
  return amp * Math.sin(age * speed + phase);
}

/**
 * 撞到面之后的速度响应：法向按 bounce 反弹，切向按 scatter 散开。
 *
 * 与 Java 的 EngineForces.bounceVelocity 逐行对应。两个随机数由调用方传入，
 * 这样判据脚本能固定它复现（Math.random 不可固定）。
 *
 * 法向 n 指向「粒子所在的那一侧」：往地面砸（velY < 0）时 n = (0,1,0)。
 * 先判 vn >= 0 是因为那时粒子正在背离这个面，照做反射会把要飞走的速度硬拽回来。
 */
export function bounceVelocity(out, velX, velY, velZ, nx, ny, nz, bounce, scatter, contactFriction, minSlam, rnd0, rnd1) {
  const vn = velX * nx + velY * ny + velZ * nz;
  if (vn >= 0) {
    // 正在背离这个面 —— 原样透传，也不算撞击。
    out[0] = velX;
    out[1] = velY;
    out[2] = velZ;
    return 0;
  }
  const slam = -vn;
  if (slam < minSlam) {
    // 静止接触：吃掉法向分量（不弹），切向按地面摩擦衰减。
    // 不吃法向的话，停在地面上的粒子每 tick 都被算一次撞击，
    // 散开每 tick 叠一次 —— 实测 600 颗 6 秒散布从 2.43 涨到 34.88。
    // 不衰减切向的话，粒子会在平地上滑一分多钟 ——
    // 实测水平跨度 70 秒从 27 格涨到 120 格还没停（全局 drag 0.998 太弱）。
    const keep = 1 - contactFriction;
    out[0] = (velX - nx * vn) * keep;
    out[1] = (velY - ny * vn) * keep;
    out[2] = (velZ - nz * vn) * keep;
    return 0;
  }
  // 反射：v' = v - (1 + bounce) * (v·n) * n
  const k = (1 + bounce) * vn;
  let rx = velX - nx * k;
  let ry = velY - ny * k;
  let rz = velZ - nz * k;
  if (scatter > 0) {
    // 切平面上取一组正交基。辅助轴不能与 n 平行，否则叉积退化成零向量。
    let hx = 0;
    let hy = 1;
    let hz = 0;
    if (Math.abs(ny) > 0.9) {
      hx = 1;
      hy = 0;
    }
    let t1x = hy * nz - hz * ny;
    let t1y = hz * nx - hx * nz;
    let t1z = hx * ny - hy * nx;
    const t1len = Math.hypot(t1x, t1y, t1z);
    if (t1len > 1e-9) {
      t1x /= t1len;
      t1y /= t1len;
      t1z /= t1len;
      const t2x = ny * t1z - nz * t1y;
      const t2y = nz * t1x - nx * t1z;
      const t2z = nx * t1y - ny * t1x;
      const ang = rnd0 * Math.PI * 2;
      const ca = Math.cos(ang);
      const sa = Math.sin(ang);
      const mag = scatter * Math.abs(vn);
      rx += (t1x * ca + t2x * sa) * mag;
      ry += (t1y * ca + t2y * sa) * mag;
      rz += (t1z * ca + t2z * sa) * mag;
    }
  }
  out[0] = rx;
  out[1] = ry;
  out[2] = rz;
  return slam;
}

/**
 * 与地面碰撞：返回在 out 里裁好的位移（3 格），并把撞面后的速度写进 velOut（3 格）。
 *
 * 判据有两处与游戏端不同，都是「预览器只有一块平地」带来的：
 * ① 游戏端用 Entity.collideBoundingBox 扫真实方块，这里只判 y 平面；
 * ② 游戏端粒子有自己的碰撞盒高度 bbHeight（0.2），这里把粒子当成一个点 ——
 *    预览里的 sizes 是显示半径，用它当碰撞盒会显得颗粒在地面上方一截就停住。
 *
 * @returns 真正撞击时的 |v·n|（> 0）；静止接触或没撞到时返回 0
 */
export function collideGround(out, velOut, px, py, pz, velX, velY, velZ, f, rnd0, rnd1) {
  let nx = px + velX;
  let ny = py + velY;
  let nz = pz + velZ;
  let hit = false;
  const g = f.groundY;
  // 只要落到地面以下就夹回来，**不要求 velY < 0**。
  //
  // 原来的条件带了 velY < 0，是假设「地面以下的粒子一定在往下掉」。加了呼吸之后不成立：
  // 呼吸每 tick 重写形状基准，粒子停稳（velY≈0）之后基准往内一缩，py 就滑到地面以下，
  // 而那时 velY 不是负的，夹不回来 —— 实测落地后 minY 比地面低 0.012~0.35。
  // 区分仍然保留：只有真的在往下走才记一次撞击、才反弹；被基准带下去只是把位置扶正。
  if (ny < g) {
    ny = g;
    hit = velY < 0;
  }
  out[0] = nx - px;
  out[1] = ny - py;
  out[2] = nz - pz;
  if (hit) {
    // 静止门限：贴地的粒子每 tick 会被重力加上一个 gravity 的法向速度，
    // 取它的 2.5 倍就能把「停在地上抖动」与「真的砸下来」分开。
    const minSlam = Math.max(0.02, Math.abs(f.gravity) * 2.5);
    // 地面的法向恒为 +y。
    return bounceVelocity(velOut, velX, velY, velZ, 0, 1, 0,
      f.bounce, f.scatter, f.contactFriction, minSlam, rnd0, rnd1);
  }
  velOut[0] = velX;
  velOut[1] = velY;
  velOut[2] = velZ;
  return 0;
}

/**
 * 把当前所有力累加成加速度，写进 out。
 *
 * 全部是线性叠加 —— 这是构造出来的性质：每一项只往 out 上加，不覆盖。
 * 唯一例外是阻力，它在积分那一步乘系数，本来就不是可加的。
 */
// 引力点的软化长度（格）。小于它的距离上加速度不再随 1/d 增长。
const SOFT = 0.35;

export function accumulate(out, px, py, pz, f) {
  let ax = f.windX;
  let ay = f.windY - f.gravity;
  let az = f.windZ;

  if (f.attractorOn) {
    const dx = f.attractorX - px;
    const dy = f.attractorY - py;
    const dz = f.attractorZ - pz;
    const d2 = dx * dx + dy * dy + dz * dz;
    const d = Math.sqrt(d2);
    if (d > 1e-4) {
      // 1/r² 在大距离上趋近 0、在小距离上爆炸，两端都不可用。
      // 分母里的 SOFT² 是软化长度：d → 0 时加速度收敛到 strength/SOFT²，
      // 不再像原来那样按 2·strength/d 发散 —— 那是粒子被弹到一万格外的原因。
      const k = f.attractorStrength / (d2 + d * 0.5 + SOFT * SOFT);
      ax += (dx / d) * k;
      ay += (dy / d) * k;
      az += (dz / d) * k;
    }
  }

  out[0] = ax;
  out[1] = ay;
  out[2] = az;
}

/**
 * 绕轴涡流：把「位置 + 速度」一起绕轴转一个小角度，写进 out 的前 6 个格。
 *
 * 为什么不是加速度 —— 前六版都写成加速度（切向加速度恒定 → 速度控制器 →
 * 速度控制器 + 补离心项），每版只能把扩散压到一个倍数：30 秒跨度 2.83 倍、
 * 补滞后项 2.32 倍、系数拉满 1.94 倍。根因是一阶控制器有稳态滞后：
 * 目标速度每 tick 转 θ=spin/rlen，速度矢量总落后 δ≈θ/gain，投影到径向就是
 * 恒定向外的 vr≈spin²/(rlen·gain)。代码里补的 spin²/(2rlen) 只是勾股弦项，
 * 量级差 1/gain 倍；按解析式补又会因为 gain 随半径衰减到 0 而发散
 * （实测半径 7.7 反缩到 4.8）。两条路都堵死。
 *
 * 旋转天然保持到轴的垂距，不靠控制也不需补偿 —— 实测半径偏离 1.09 → 0.0000，
 * 且转角与完全不衰减一致。
 *
 * 速度也一起转：只转位置会擦掉粒子在流场内的惯性（表达式/重力给的速度被每 tick 覆盖，
 * 粒子看起来"粘"住）；速度一起转保留 |v|（旋转不改长度），离开作用范围时还带着切向速度。
 *
 * soft 衰减：内圈全速、只在靠外一半距离内线性收到 0。线性 1-r/reach 会把内圈转速
 * 也压掉一半（同样 20 秒转角 802° → 579°）；soft 内圈与不衰减一致，到 reach 又是软边界，
 * 不会出现「越过 reach 突然停转」的圆环断层。
 *
 * @param out 6 个格：[x, y, z, vx, vy, vz]
 */
export function vortexAngleStep(px, py, pz, axisX, axisY, axisZ, strength, radius, pivotX, pivotY, pivotZ) {
  const x0 = px - pivotX, y0 = py - pivotY, z0 = pz - pivotZ;
  const d = x0 * axisX + y0 * axisY + z0 * axisZ;
  const rx = x0 - axisX * d, ry = y0 - axisY * d, rz = z0 - axisZ * d;
  const rlen = Math.sqrt(rx * rx + ry * ry + rz * rz);
  const reach = radius * 4.0;
  if (rlen < 1e-4 || rlen >= reach) return 0;
  const soft = Math.max(0, Math.min(1, (reach - rlen) / (reach * 0.5)));
  if (soft <= 0) return 0;
  // 差速旋臂：角速度 ω = vt / sqrt(r² + rc²)（平坦旋转曲线的「实心核 + 开普勒尾」）。
  //
  // 为什么不能沿用 ω = 常数：那是刚体旋转，与「形状自转」在画面上完全一样，
  // 用户看不出涡流在做什么（实测就是这么反馈的）。改成随半径下降之后，内圈跑得快、
  // 外圈慢，环带会自己卷成旋臂 —— 这才是涡流该有的样子。
  // rc 是实心核半径（核内 ω 近似常数、切向速度趋于 0），vt 是峰值切向速度。
  const rc = Math.max(0.5, radius * 0.35);
  const vt = Math.min(MAX_TANGENT, Math.abs(strength) * 0.55);
  const spin = vt * rlen / Math.sqrt(rlen * rlen + rc * rc);
  return (strength < 0 ? -1 : 1) * (spin / rlen) * soft;
}

/**
 * 绕轴把点旋转给定角度，写 3 个格到 out。
 * 与 vortexAngleStep 配对使用 —— 角是累积的，点由角算出，中间不产生位移残差。
 */
export function vortexRotatePoint(out, px, py, pz, axisX, axisY, axisZ, theta, pivotX, pivotY, pivotZ) {
  const x0 = px - pivotX, y0 = py - pivotY, z0 = pz - pivotZ;
  const d = x0 * axisX + y0 * axisY + z0 * axisZ;
  const rx = x0 - axisX * d, ry = y0 - axisY * d, rz = z0 - axisZ * d;
  const c = Math.cos(theta), s = Math.sin(theta);
  out[0] = pivotX + axisX * d + rx * c + (axisY * rz - axisZ * ry) * s;
  out[1] = pivotY + axisY * d + ry * c + (axisZ * rx - axisX * rz) * s;
  out[2] = pivotZ + axisZ * d + rz * c + (axisX * ry - axisY * rx) * s;
}

/** @deprecated 保留是为了让旧的对照脚本还能跑；新代码用 vortexAngleStep + vortexRotatePoint。 */
export function vortexRotate(out, px, py, pz, vx, vy, vz,
  axisX, axisY, axisZ, strength, radius, pivotX, pivotY, pivotZ) {
  out[0] = px; out[1] = py; out[2] = pz;
  out[3] = vx; out[4] = vy; out[5] = vz;
  // 轴必须过「涡流中心」，不是世界原点 —— 按过原点算的时候，
  // 摆在偏离原点位置的团会被拉到世界轴上，看起来像被甩飞。
  const x0 = px - pivotX;
  const y0 = py - pivotY;
  const z0 = pz - pivotZ;
  // 拆成「沿轴分量 d」+「垂直轴分量 r」，旋转只动后者 —— 这正是半径守恒的来源。
  const d = x0 * axisX + y0 * axisY + z0 * axisZ;
  const rx = x0 - axisX * d;
  const ry = y0 - axisY * d;
  const rz = z0 - axisZ * d;
  const rlen = Math.sqrt(rx * rx + ry * ry + rz * rz);
  const reach = radius * 4.0;
  if (rlen < 1e-4 || rlen >= reach) return;

  const soft = Math.max(0, Math.min(1, (reach - rlen) / (reach * 0.5)));
  if (soft <= 0) return;

  // 切向线速度必须与半径成正比：常量切向速度对心形这种"外缘 9.6 格、内层 0.5 格"
  // 的造型是灾难 —— 内层 0.55 格/tick 在半径 0.5 处是 63 度/tick，是原地被甩飞而不是绕圈。
  const spin = Math.min(MAX_TANGENT, Math.abs(strength) * 0.07 * rlen);
  const theta = (strength < 0 ? -1 : 1) * (spin / rlen) * soft;
  const c = Math.cos(theta);
  const s = Math.sin(theta);
  // Rodrigues：v' = axis·(axis·v) + (v − axis·(axis·v))·cosθ + (axis×v)·sinθ
  out[0] = pivotX + axisX * d + rx * c + (axisY * rz - axisZ * ry) * s;
  out[1] = pivotY + axisY * d + ry * c + (axisZ * rx - axisX * rz) * s;
  out[2] = pivotZ + axisZ * d + rz * c + (axisX * ry - axisY * rx) * s;
  const vd = vx * axisX + vy * axisY + vz * axisZ;
  const vrx = vx - axisX * vd;
  const vry = vy - axisY * vd;
  const vrz = vz - axisZ * vd;
  out[3] = axisX * vd + vrx * c + (axisY * vrz - axisZ * vry) * s;
  out[4] = axisY * vd + vry * c + (axisZ * vrx - axisX * vrz) * s;
  out[5] = axisZ * vd + vrz * c + (axisX * vry - axisY * vrx) * s;
}

/**
 * 力场作用域权重：球心处 1、软边内按 smoothstep 降到 0、球外 0。
 *
 * 为什么要软边：硬边界上力会突然出现或消失，粒子跨过时速度不连续，
 * 看起来像凭空被"撞"了一下；涡流更糟 —— 转速在边界处跳变会留下一道可见接缝。
 *
 * @returns 0..1；zoneOn 为假或 radius <= 0 时恒为 1（不限范围，保持原行为）
 */
export function zoneWeight(px, py, pz, f) {
  if (!f.zoneOn || f.zoneRadius <= 0) return 1;
  const dx = px - f.zoneX;
  const dy = py - f.zoneY;
  const dz = pz - f.zoneZ;
  const d = Math.sqrt(dx * dx + dy * dy + dz * dz);
  if (d >= f.zoneRadius) return 0;
  const soft = Math.max(0, Math.min(1, f.zoneSoft));
  const inner = f.zoneRadius * (1 - soft);
  if (d <= inner) return 1;
  const t = (f.zoneRadius - d) / (f.zoneRadius - inner);
  return t * t * (3 - 2 * t);
}

/** 一套力场参数的默认值。字段名与 Java 里的 Config 对应。 */
export function defaultField() {
  return {
    gravity: 0,
    windX: 0, windY: 0, windZ: 0,
    waveAmp: 0, waveSpeed: 0.10,
    attractorOn: false,
    attractorX: 0, attractorY: 0, attractorZ: 0, attractorStrength: 0.3,
    // 捕获半径（格）：0 = 关。粒子进到这个球里会被额外阻尼，最终停在中心，
    // 而不是加速穿过再弹飞出去。
    attractorCapture: 0,
    vortexOn: false,
    vortexAxisX: 0, vortexAxisY: 1, vortexAxisZ: 0,
    vortexStrength: 0.4, vortexRadius: 4,
    vortexPivotX: 0, vortexPivotY: 0, vortexPivotZ: 0,
    drag: 0.96,

    // 力场作用域：整组力场（重力、风、引力点、涡流）只在这个球里生效，球外不受力。
    // zoneOn 为假或 zoneRadius <= 0 = 不限范围，也就是原来的全场行为。
    zoneOn: false,
    zoneX: 0, zoneY: 0, zoneZ: 0,
    zoneRadius: 8,
    /** 软边占半径的比例：0 = 硬边界，0.35 = 最外圈 35% 从满强度渐变到 0。 */
    zoneSoft: 0.35,

    // 碰撞：向上是 y+，所以地面在 groundY。预览器只有一块平地（没有方块地形），
    // 这一点与游戏端不同 —— 游戏端用的是 Entity.collideBoundingBox 扫真实方块。
    collideOn: false,
    groundY: 0,
    bounce: 0.4,
    scatter: 0.6,
    /** 贴地时切向速度每 tick 保留多少（0 = 冰面，1 = 撞上就停）。 */
    contactFriction: 0.55,
  };
}

// ------------------------------------------------------------------ 形状生成

/** 确定性随机：同一份配置每次重生成形状完全一样，方便反复对比。 */
function mulberry32(seed) {
  let a = seed >>> 0;
  return function () {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/** 按感知亮度把三通道拉回同一档，只留色相差（对应 Java 两个 ramp 末尾那段）。 */
function normalizeLuminance(r, g, b) {
  const lum = 0.299 * r + 0.587 * g + 0.114 * b;
  if (lum <= 0.01) return [r, g, b];
  const k = TARGET_LUMINANCE / lum;
  return [Math.min(1.0, r * k), Math.min(1.0, g * k), Math.min(1.0, b * k)];
}

/** 8 位量化：游戏端颜色最终落到 ARGB 的 8 位通道（Math.round(c*255)），这里提前对齐。 */
function pack255(v) {
  return Math.round(Math.max(0.0, Math.min(1.0, v)) * 255.0) / 255.0;
}

/** 逐颗亮度抖动（对应 Java 的 dim(argb, factor)）：乘完按 255 截顶。 */
function dim(rgb, factor) {
  return [pack255(rgb[0] * factor), pack255(rgb[1] * factor), pack255(rgb[2] * factor)];
}

/**
 * 逐颗确定性伪随机，与 Java 的 EngineParticles.noise(int i, int salt) 逐位一致。
 *
 * 配色里的 dim 抖动要用它。用哈希而不是顺序随机流：形状按 i 铺点、彼此无关，
 * 顺序流必须按调用次序才可复现，换个形状就全错位。
 */
export function noise(i, salt) {
  let h = (Math.imul(i, 0x9E3779B1) + Math.imul(salt, 0x85EBCA6B)) | 0;
  h ^= h >>> 15;
  h = Math.imul(h, 0x2545F491);
  h ^= h >>> 13;
  return (h & 0xFFFFFF) / 0x1000000;
}

/** 目标感知亮度：与游戏端 EngineParticles.targetLuminance 的默认值一致。 */
const TARGET_LUMINANCE = 0.80;

function lerp(from, to, t) {
  return from + (to - from) * t;
}

/**
 * 暖色渐变：暖白 → 金 → 橙红。**只有球壳用**。
 *
 * 球壳是几百颗前后叠在一起的体积，用整条色相环时前后两层一混，读起来是
 * 「一把彩纸」；收成暖色才像「一团光」。轮廓分明的形状走 rampColor。
 */
function warmRamp(t) {
  const u = Math.max(0.0, Math.min(1.0, t));
  let r;
  let g;
  let b;
  if (u < 0.5) {
    const w = u * 2.0;
    r = 1.00;
    g = lerp(0.96, 0.80, w);
    b = lerp(0.88, 0.26, w);
  } else {
    const w = (u - 0.5) * 2.0;
    r = 1.00;
    g = lerp(0.80, 0.48, w);
    b = lerp(0.26, 0.16, w);
  }
  const n = normalizeLuminance(r, g, b);
  return [pack255(n[0]), pack255(n[1]), pack255(n[2])];
}

/**
 * 整条色相环：青蓝 → 金橙 → 品红。球壳以外的形状都用它。
 *
 * whiten 是向白混的比例：颜色越接近白，光影的泛光越容易把它当成发光体。
 * 原版 end_rod 的自发光感不是靠「亮」，是靠 near-white + 全亮光照图 + 小尺寸光点。
 */
function rampColor(polar, whiten) {
  const t = Math.max(0.0, Math.min(1.0, polar));
  let r;
  let g;
  let b;
  if (t < 0.5) {
    const u = t * 2.0;
    r = lerp(0.16, 1.00, u);
    g = lerp(0.78, 0.66, u);
    b = lerp(1.00, 0.10, u);
  } else {
    const u = (t - 0.5) * 2.0;
    r = lerp(1.00, 1.00, u);
    g = lerp(0.66, 0.18, u);
    b = lerp(0.10, 0.58, u);
  }
  const w = Math.max(0.0, Math.min(1.0, whiten));
  r = lerp(r, 1.0, w);
  g = lerp(g, 1.0, w);
  b = lerp(b, 1.0, w);
  const n = normalizeLuminance(r, g, b);
  return [pack255(n[0]), pack255(n[1]), pack255(n[2])];
}

export const SHAPES = [
  { id: 'shell', label: '球壳', hint: '斐波那契球，分布均匀' },
  { id: 'ring', label: '环带', hint: '绕 Y 轴的圆，带厚度' },
  { id: 'spiral', label: '螺旋', hint: '双臂，差速旋转' },
  { id: 'nebula', label: '星云', hint: '高斯团块，中心密' },
  { id: 'heart', label: '心形', hint: '参数曲线，压轮廓' },
  { id: 'star', label: '星形', hint: '直边取点，中心留空' },
  // 下面十个走图元通路（PRIMS + SHAPE_DEFS），不走硬编码分支。
  { id: 'circle', label: '圆形', hint: '正 48 边形，压轮廓' },
  { id: 'triangle', label: '三角形', hint: '正三角形，直边取点' },
  { id: 'pentagon', label: '五边形', hint: '正五边形，直边取点' },
  { id: 'sine', label: '正弦', hint: '两个周期，沿曲线均分' },
  { id: 'cube', label: '正方体', hint: '12 条棱，绕 Y 自转' },
  { id: 'tetra', label: '三棱锥', hint: '6 条棱，正四面体' },
  { id: 'torus', label: '圆环', hint: '大圆 × 小圆，参数化组合' },
  { id: 'ball', label: '实心球', hint: '体积均匀，不是壳' },
  { id: 'wave', label: '波面', hint: '网格 × 正弦，参数化组合' },
  { id: 'crystal', label: '水晶', hint: '立方体 60% + 三棱锥 40%，份额组合' },
  { id: 'heart3d', label: '立体心形', hint: '心形绕 Y 轴旋转，侧视压扁 0.55' },
  { id: 'star3d', label: '立体星形', hint: '五角星挤出成宝石，中部厚尖部薄' },
  // 四维：投影由 sim.step() 每 tick 按 4D 旋转重算，不走图元通路（PRIMS 是纯 3D 的）。
  { id: 'tesseract', label: '超立方体', hint: '16 顶点 / 32 棱，4D 旋转投到 3D' },
  { id: 'cell16', label: '十六胞体', hint: '8 顶点 / 24 棱，正 16-cell' },
  { id: 'cell24', label: '二十四胞体', hint: '24 顶点 / 96 棱，自对偶' },
];

// ---------------------------------------------------------------- 图元
//
// 老六种形状是硬编码分支：每种一套内联公式，加一种就得改 buildShape。
// 图元把它拆成两层 ——
//
//   PRIMS：一个纯函数，(i, n, radius, rnd, out) 决定第 i 颗落在哪。
//          纯函数是刻意的：同一组参数永远给同一个点，判据脚本才能复现，
//          也才能在不改粒子数的前提下比较"排布对不对"。
//   SHAPE_DEFS：图元 + 份额 + 自转。加一种形状只是加一行表项。
//
// 组合有两种，这里都能表达：
//   **参数化组合**：一个图元的参数由另一个给出。"波面" = 网格 × 正弦、
//                   "圆环" = 大圆 × 小圆，都是一个函数里两层参数相乘。
//   **份额组合**：N 颗粒子按比例分给几个图元。"水晶" = 立方体 60% +
//                 三棱锥 40%，共用同一个中心。

const TAU = Math.PI * 2;

/** 正多边形上的点（局部坐标，外接圆半径 1）。沿**直边**插值，不是按角度撒点。 */
function polygonAt(sides, pick, shrink, out) {
  const s2 = TAU / sides;
  const p = pick * sides;
  const e = Math.floor(p) % sides;
  const t = p - Math.floor(p);
  const a1 = e * s2;
  const a2 = a1 + s2;
  const c1 = Math.cos(a1);
  const v1 = Math.sin(a1);
  const c2 = Math.cos(a2);
  const v2 = Math.sin(a2);
  out[0] = (c1 + (c2 - c1) * t) * shrink;
  out[1] = (v1 + (v2 - v1) * t) * shrink;
  return out;
}

/** 线框上的点：沿 edges[e] 这条棱走 t。verts 已归一化到外接球半径 1。 */
function frameAt(verts, edges, pick, out) {
  const m = edges.length;
  const p = pick * m;
  const e = Math.floor(p) % m;
  const t = p - Math.floor(p);
  const a = verts[edges[e][0]];
  const b = verts[edges[e][1]];
  out[0] = a[0] + (b[0] - a[0]) * t;
  out[1] = a[1] + (b[1] - a[1]) * t;
  out[2] = a[2] + (b[2] - a[2]) * t;
  return out;
}

// 立方体八个顶点按位编码：k 的第 0/1/2 位对 x/y/z 的正负。
// 棱表只连"差一位"的两点，正好 12 条。
// 顶点再除以 √3 归一化到外接球半径 1 —— 不归一化的话棱上点会到 15.6，
// 比同样 radius 的球壳大一圈，摆在一起大小对不上。
const CUBE_VERTS = [];
for (let k = 0; k < 8; k++) {
  CUBE_VERTS.push([
    (k & 1 ? 1 : -1) / Math.sqrt(3),
    (k & 2 ? 1 : -1) / Math.sqrt(3),
    (k & 4 ? 1 : -1) / Math.sqrt(3),
  ]);
}
const CUBE_EDGES = [
  [0, 1], [0, 2], [0, 4], [1, 3], [1, 5], [2, 3], [2, 6],
  [3, 7], [4, 5], [4, 6], [5, 7], [6, 7],
];

// 正四面体：(1,1,1) 那四个符号组合，模长 √3，除以 √3 归一化。
const TETRA_VERTS = [
  [1, 1, 1], [1, -1, -1], [-1, 1, -1], [-1, -1, 1],
].map((v) => [v[0] / Math.sqrt(3), v[1] / Math.sqrt(3), v[2] / Math.sqrt(3)]);
const TETRA_EDGES = [[0, 1], [0, 2], [0, 3], [1, 2], [1, 3], [2, 3]];

// ---------------------------------------------------------------- 四维形体
//
// 4D 点先绕三个正交平面转（XW / YW / ZW），再用透视除法投到 3D：
//
//   k = persp / (persp - w)
//
// 与 3D 自转最大的不同：4D 里没有「不动的轴」——绕 XW 平面转时 x 与 w 一起转，
// 所以一个立方体的截面会在 3D 里依次涨大、翻面、缩回。超立方体那个「由内向外翻」
// 的观感是投影的几何后果，不是动画特效。这也是它必须每 tick 重算 base、
// 不能像 3D 图元那样只在生成时定一次的原因。
//
// 顶点表全部归一到 4D 单位球（|p| = 1），radius 在 3D 与 4D 里才是同一个含义 ——
// 不归一化的话同 radius 的超立方体会比球壳大一圈，摆在一起大小对不上。
//
// 棱表按「平方距离阈值」生成，不手写：32 条手写最容易漏，而多一条棱在投影后
// 就是一条横穿内部的线，看得出不对但极难定位是哪条。

/** 把所有 4D 顶点归一到单位球。 */
function normalize4d(verts) {
  const out = [];
  for (const v of verts) {
    const len = Math.hypot(v[0], v[1], v[2], v[3]) || 1;
    out.push([v[0] / len, v[1] / len, v[2] / len, v[3] / len]);
  }
  return out;
}

/**
 * 按平方距离生成棱表。
 *
 * 三种正多胞体的棱长都等于「归一化后相邻顶点的距离」：
 *   超立方体  顶点 ±1/2 四维全填，差一位 → d2 = 1
 *   16-cell   单位基向量，任意两点   → d2 = 2（对面那个 d2 = 4，被阈值挡掉）
 *   24-cell   (±1,±1,0,0)/√2，最近邻 → d2 = 1（8 个邻居，共 96 条棱）
 * 阈值多给 0.01 是浮点余量：顶点经过一次除法，比较不能用 ==。
 */
function edges4dByDistance(verts, maxDistSq) {
  const edges = [];
  for (let a = 0; a < verts.length; a++) {
    for (let b = a + 1; b < verts.length; b++) {
      const dx = verts[a][0] - verts[b][0];
      const dy = verts[a][1] - verts[b][1];
      const dz = verts[a][2] - verts[b][2];
      const dw = verts[a][3] - verts[b][3];
      if (dx * dx + dy * dy + dz * dz + dw * dw <= maxDistSq) edges.push([a, b]);
    }
  }
  return edges;
}

// 超立方体：16 个顶点，第 k 个的四位坐标就是 k 的四个 bit 的正负。
// 归一化后每个顶点是 (±1,±1,±1,±1)/2，模长 1。
const TESSERACT_VERTS = normalize4d(
  Array.from({ length: 16 }, (_, k) => [
    (k & 1 ? 1 : -1), (k & 2 ? 1 : -1), (k & 4 ? 1 : -1), (k & 8 ? 1 : -1),
  ]),
);
const TESSERACT_EDGES = edges4dByDistance(TESSERACT_VERTS, 1.01);

// 16-cell：八个坐标轴顶点。
const CELL16_VERTS = normalize4d([
  [1, 0, 0, 0], [-1, 0, 0, 0], [0, 1, 0, 0], [0, -1, 0, 0],
  [0, 0, 1, 0], [0, 0, -1, 0], [0, 0, 0, 1], [0, 0, 0, -1],
]);
const CELL16_EDGES = edges4dByDistance(CELL16_VERTS, 2.01);

// 24-cell：全部 (±1,±1,0,0) 的排列 —— 六个坐标平面对，每对四个符号组合。
// 用循环生成而不是手写 24 行，符号写错一个就会缺一个顶点、棱表跟着少一片。
const CELL24_VERTS = normalize4d((() => {
  const out = [];
  const planes = [[0, 1], [0, 2], [0, 3], [1, 2], [1, 3], [2, 3]];
  for (const [a, b] of planes) {
    for (const sa of [1, -1]) {
      for (const sb of [1, -1]) {
        const v = [0, 0, 0, 0];
        v[a] = sa;
        v[b] = sb;
        out.push(v);
      }
    }
  }
  return out;
})());
const CELL24_EDGES = edges4dByDistance(CELL24_VERTS, 1.01);

// 默认投影距离（单位：4D 半径）。3 时 k 落在 0.75..1.5，透视够强又不至于把
// 内层立方体缩成一个点。`persp4d` 滑杆就是这个值，改它整团投影跟着变。
export const DEFAULT_PERSP4D = 3.0;

const POLY4D = {
  tesseract: { verts: TESSERACT_VERTS, edges: TESSERACT_EDGES },
  cell16: { verts: CELL16_VERTS, edges: CELL16_EDGES },
  cell24: { verts: CELL24_VERTS, edges: CELL24_EDGES },
};

/** 这个形状是不是四维形体（sim.js 与 preset_io.js 都靠它判断，别各自抄一份清单）。 */
export function isShape4d(kind) {
  return POLY4D[kind] !== undefined;
}

/**
 * 判据用：4D 形体的顶点数、棱数与每个顶点的度数。
 *
 * 度数是从棱表推算的，而棱表由「平方距离阈值」生成 —— 所以
 * 「超立方体每个顶点度数为 4、24-cell 为 8」是对**生成逻辑**的检查，
 * 不是把表里的数字再念一遍。阈值写错时度数一定不对。
 */
export function poly4dInfo(kind) {
  const d = POLY4D[kind];
  if (d === undefined) return null;
  const deg = new Array(d.verts.length).fill(0);
  /* 顶点坐标也一并给出：判据要验「顶点落在单位球上」，而外部的采样点
     是沿棱取的、落在球内的弦上，看不见顶点本身。 */
  for (const [a, b] of d.edges) {
    deg[a]++;
    deg[b]++;
  }
  return { verts: d.verts.length, edges: d.edges.length, degrees: deg, at: d.verts };
}

/**
 * 4D 旋转的三角缓存：每 tick 只算一次，循环里只做乘法。
 *
 * 三个平面各一个角，顺序固定 XW → YW → ZW。4D 旋转不可交换，换顺序就是另一条
 * 轨迹 —— sim.js 累积角度时必须按同一个顺序套。
 */
export function rot4dCache(xw, yw, zw) {
  return {
    cxw: Math.cos(xw), sxw: Math.sin(xw),
    cyw: Math.cos(yw), syw: Math.sin(yw),
    czw: Math.cos(zw), szw: Math.sin(zw),
  };
}

/**
 * 把 4D 点转一次再透视投到 3D。out 写 [x, y, z, w] ——
 * w 是**旋转后**的第四维坐标，保留给「w 编码进大小/颜色」用。
 *
 * persp 是投影距离（单位：4D 半径）。w ∈ [-1,1]，所以 k 落在
 * persp/(persp+1) 与 persp/(persp-1) 之间；persp 越小透视越强。
 * 夹一个下限是因为 persp 贴近 w 时除到 0 附近，一颗粒子会瞬间飞到几万格外。
 */
export function project4d(x, y, z, w, c, persp, radius, out) {
  let px = x;
  let py = y;
  let pz = z;
  let pw = w;
  if (c !== null) {
    const x1 = px * c.cxw - pw * c.sxw;
    pw = px * c.sxw + pw * c.cxw;
    px = x1;
    const y1 = py * c.cyw - pw * c.syw;
    pw = py * c.syw + pw * c.cyw;
    py = y1;
    const z1 = pz * c.czw - pw * c.szw;
    pw = pz * c.szw + pw * c.czw;
    pz = z1;
  }
  const den = persp - pw;
  const k = (den > 0.05 ? persp / den : persp / 0.05) * radius;
  out[0] = px * k;
  out[1] = py * k;
  out[2] = pz * k;
  out[3] = pw;
  return out;
}

/** 4D 线框上取点：沿 edges[e] 走 t，再叠一点 4D 抖动（否则一条棱会看出串珠）。 */
function wire4dAt(verts, edges, i, n, rnd, out) {
  const m = edges.length;
  const p = (i / n) * m;
  const e = Math.floor(p) % m;
  const t = p - Math.floor(p);
  const a = verts[edges[e][0]];
  const b = verts[edges[e][1]];
  const j = 0.008 * (rnd() - 0.5);
  out[0] = a[0] + (b[0] - a[0]) * t + j;
  out[1] = a[1] + (b[1] - a[1]) * t + j;
  out[2] = a[2] + (b[2] - a[2]) * t + j;
  out[3] = a[3] + (b[3] - a[3]) * t + j;
  return out;
}

/** 平面图形：x-y 平面上，z 只有一点点厚。七成五压轮廓、两成五铺面内。 */
function flatPolygon(sides, i, n, radius, rnd, out) {
  const onEdge = i % 100 < 75;
  const s = onEdge ? 0.97 + 0.03 * rnd() : 0.45 + 0.50 * Math.sqrt(rnd());
  polygonAt(sides, i / n, s, out);
  out[0] *= radius;
  out[1] *= radius;
  out[2] = (rnd() - 0.5) * radius * 0.04;
  return Math.min(1, s);
}

/** 线框：沿所有棱均匀分点。棱上再抖一点，否则一条棱只有几十颗会看出串珠。 */
function wireAt(verts, edges, i, n, radius, rnd, out) {
  frameAt(verts, edges, i / n, out);
  const j = radius * 0.008 * (rnd() - 0.5);
  out[0] = out[0] * radius + j;
  out[1] = out[1] * radius + j;
  out[2] = out[2] * radius + j;
  return Math.min(1, Math.hypot(out[0], out[1], out[2]) / radius);
}

const PRIMS = {
  // 圆 / 三角 / 五边形是同一个正多边形采样，只差边数。
  circle: (i, n, radius, rnd, out) => flatPolygon(48, i, n, radius, rnd, out),
  triangle: (i, n, radius, rnd, out) => flatPolygon(3, i, n, radius, rnd, out),
  pentagon: (i, n, radius, rnd, out) => flatPolygon(5, i, n, radius, rnd, out),

  sine: (i, n, radius, rnd, out) => {
    // 用 i/n 沿曲线均分，不用随机 —— 随机会在拐点处扎堆、在平缓段稀疏。
    const u = i / n;
    const x = (u * 2 - 1) * radius;
    const y = Math.sin(u * Math.PI * 4) * radius * 0.42;
    out[0] = x;
    out[1] = y + (rnd() - 0.5) * radius * 0.025;
    out[2] = (rnd() - 0.5) * radius * 0.04;
    return Math.min(1, Math.abs(y) / (radius * 0.42));
  },

  heart3d: (i, n, radius, rnd, out) => {
    // 心形垫：在平面心形上沿 z 鼓起，厚度随「离轮廓的远近」收成 0。
    // 注意**不能**用绕 Y 轴旋转 —— 旋转体做出来正视图是水滴：顶部凹口在 y 方向上
    // 被 phi 抹平了（每个 y 只剩「最大半径」这一个宽度）。要让凹口留着，只能鼓起。
    const t = (i / n) * Math.PI * 2;
    const hx = 16 * Math.pow(Math.sin(t), 3);
    const hy = 13 * Math.cos(t) - 5 * Math.cos(2 * t) - 2 * Math.cos(3 * t) - Math.cos(4 * t);
    const nx = hx / 16;
    const ny = (hy + 2.4) / 16;
    // 七成五压轮廓、两成五铺面内；s 既是「离轮廓多远」，也是厚度的自变量。
    const s = i % 100 < 75 ? 0.97 + 0.03 * rnd() : 0.45 + 0.50 * Math.sqrt(rnd());
    const cx = 0.0, cy = -0.22;
    const lx = (cx + (nx - cx) * s) * radius;
    const ly = (cy + (ny - cy) * s) * radius;
    const thick = radius * 0.40 * Math.sqrt(Math.max(0, 1 - s * s));
    out[0] = lx;
    out[1] = ly;
    out[2] = i % 100 < 75 ? (rnd() < 0.5 ? -1 : 1) * thick : (rnd() * 2 - 1) * thick;
    return Math.min(1, Math.hypot(lx, ly) / radius);
  },

  star3d: (i, n, radius, rnd, out) => {
    // 五角星沿 z 挤出成宝石：中部厚、五个尖收到 0（厚度按 sqrt(1-r²) 收）。
    const k = 5;
    const s2 = (Math.PI * 2) / k;
    const h = s2 / 2;
    const inner = 0.30;
    const pick = rnd() * 2 * k;
    const edgeIdx = Math.floor(pick);
    const u = pick - edgeIdx;
    const outwardFirst = edgeIdx % 2 === 0;
    const a1 = Math.floor(edgeIdx / 2) * s2 + (outwardFirst ? 0 : h);
    const a2 = a1 + h;
    const r1 = outwardFirst ? 1 : inner;
    const r2 = outwardFirst ? inner : 1;
    const bx = r1 * Math.cos(a1) + u * (r2 * Math.cos(a2) - r1 * Math.cos(a1));
    const by = r1 * Math.sin(a1) + u * (r2 * Math.sin(a2) - r1 * Math.sin(a1));
    const rr0 = Math.hypot(bx, by);
    const a = Math.atan2(by, bx);
    const thick = radius * 0.26 * Math.sqrt(Math.max(0, 1 - rr0 * rr0));
    let rr, zz;
    if (i % 10 < 7) {
      rr = radius * rr0 * (0.97 + 0.03 * rnd());
      zz = (rnd() < 0.5 ? -1 : 1) * thick * (0.9 + 0.1 * rnd());
    } else {
      const f = 0.35 + 0.65 * Math.cbrt(rnd());
      rr = radius * rr0 * f;
      zz = (rnd() * 2 - 1) * thick * f;
    }
    out[0] = Math.cos(a) * rr;
    out[1] = Math.sin(a) * rr;
    out[2] = zz;
    return Math.min(1, rr0);
  },

  cube: (i, n, radius, rnd, out) => wireAt(CUBE_VERTS, CUBE_EDGES, i, n, radius, rnd, out),
  tetra: (i, n, radius, rnd, out) => wireAt(TETRA_VERTS, TETRA_EDGES, i, n, radius, rnd, out),

  torus: (i, n, radius, rnd, out) => {
    const major = radius * 0.74;
    const minor = radius * 0.17;
    const th = (i / n) * TAU;
    const ph = rnd() * TAU;
    const cr = major + minor * Math.cos(ph);
    out[0] = Math.cos(th) * cr;
    out[1] = minor * Math.sin(ph);
    out[2] = Math.sin(th) * cr;
    return Math.min(1, Math.hypot(out[0], out[1], out[2]) / radius) * 0.6 + 0.2;
  },

  ball: (i, n, radius, rnd, out) => {
    // 体积均匀要 r ∝ cbrt(u)，不是 r ∝ u —— 后者会把点全挤到球心附近。
    const r = radius * Math.cbrt((i + 0.5) / n);
    const cosPhi = 1 - 2 * rnd();
    const phi = Math.acos(cosPhi);
    const theta = rnd() * TAU;
    const sp = Math.sin(phi);
    out[0] = r * sp * Math.cos(theta);
    out[1] = r * cosPhi;
    out[2] = r * sp * Math.sin(theta);
    return Math.min(1, r / radius);
  },

  wave: (i, n, radius, rnd, out) => {
    // 网格 × 正弦：一维参数当行、一维当列，高度由到中心的距离决定。
    const g = Math.max(2, Math.ceil(Math.sqrt(n)));
    const ix = i % g;
    const iz = Math.floor(i / g) % g;
    const x = (ix / (g - 1) - 0.5) * 2 * radius;
    const z = (iz / (g - 1) - 0.5) * 2 * radius;
    out[0] = x;
    out[1] = Math.sin((Math.hypot(x, z) / radius) * Math.PI * 2) * radius * 0.22
      + (rnd() - 0.5) * radius * 0.012;
    out[2] = z;
    return Math.min(1, Math.hypot(x, z) / radius);
  },
};

// spin = 0 的走"呼吸/脉动"分支（与球壳同一条路），> 0 的走"绕 Y 轴自转"。
// 平面图形给 0：它们的 z 只有 2% 直径，转起来只是原地晃。
const SHAPE_DEFS = {
  circle: { prims: [['circle', 1]], spin: 0 },
  triangle: { prims: [['triangle', 1]], spin: 0 },
  pentagon: { prims: [['pentagon', 1]], spin: 0 },
  sine: { prims: [['sine', 1]], spin: 0 },
  cube: { prims: [['cube', 1]], spin: 0.012 },
  tetra: { prims: [['tetra', 1]], spin: 0.012 },
  torus: { prims: [['torus', 1]], spin: 0.010 },
  ball: { prims: [['ball', 1]], spin: 0.008 },
  wave: { prims: [['wave', 1]], spin: 0 },
  crystal: { prims: [['cube', 0.6], ['tetra', 0.4]], spin: 0.012 },
  // 立体版：绕世界 Y 自转（图元分支会自动把 (x,z) 换成 (半径, 角度)）。
  heart3d: { prims: [['heart3d', 1]], spin: 0.006 },
  star3d: { prims: [['star3d', 1]], spin: 0.008 },
};

// 图元的随机盐：加在 noise(i, salt) 的 salt 上。与游戏端 PRIM_SALTS 逐个同值 ——
// 配色抖动（dim 的 factor）用它，两侧必须同盐才是同一张图。
const PRIM_SALTS = {
  circle: 300, triangle: 310, pentagon: 320, sine: 330,
  cube: 340, tetra: 350, torus: 360, ball: 370,
  wave: 380, crystal: 390, heart3d: 400, star3d: 410,
  tesseract: 420, cell16: 430, cell24: 440,
};

// 每个新形状一个独立种子，否则十种形状共用同一条随机序列，
// 抖动与厚度会一模一样（几何不同不明显，但组合形状会看出同源）。
const KIND_SEED = {
  circle: 0, triangle: 1, pentagon: 2, sine: 3, cube: 4,
  tetra: 5, torus: 6, ball: 7, wave: 8, crystal: 9,
  heart3d: 10, star3d: 11,
  tesseract: 12, cell16: 13, cell24: 14,
};

// 单颗世界半径。线状形状点要更小，否则轮廓被点本身糊成粗带。
const SIZE_BY_KIND = {
  heart: 0.055, star: 0.055, nebula: 0.050,
  circle: 0.055, triangle: 0.055, pentagon: 0.055, sine: 0.050,
  cube: 0.050, tetra: 0.050, torus: 0.045, ball: 0.060, wave: 0.055, crystal: 0.050,
  heart3d: 0.050, star3d: 0.050,
  // 四维线框密度更高（24-cell 96 条棱），点再小一点才不糊成实心。
  tesseract: 0.048, cell16: 0.048, cell24: 0.042,
};

/**
 * 份额切片：第 i 颗归哪个图元、在它里面是第几颗。
 *
 * 用 round 累计而不是 floor：末位图元拿剩下的全部，不会因为浮点截断少一颗。
 */
function primSlice(def, i, n) {
  const prims = def.prims;
  if (prims.length === 1) return { id: prims[0][0], i, n, s: 0 };
  let start = 0;
  let acc = 0;
  for (let k = 0; k < prims.length; k++) {
    acc += prims[k][1];
    const end = k === prims.length - 1 ? n : Math.round(acc * n);
    if (i < end) return { id: prims[k][0], i: i - start, n: end - start, s: k };
    start = end;
  }
  return { id: prims[prims.length - 1][0], i: 0, n: 1 };
}

/**
 * 生成形状的基准位置。
 *
 * 返回的每个粒子带四样东西：base（基准位置）、size（世界半径）、rgb（颜色）、
 * spin（是否参与形状自转）与 roll（朝向）。基准位置与力场偏移在仿真里是分开的
 * —— 这与 Java 端 EngineParticle 的 base/off 分离是同一个设计，否则重力会覆盖掉自转。
 */
/**
 * 一个形状里第 i 颗粒子该是什么颜色。
 *
 * 逐条对应游戏端 EngineParticles 里各 spawn 方法的 setColor 调用 ——
 * 抖动幅度与噪声 salt 都照抄，否则同一个形状在两边是两张不同的图。
 * frag 只有图元形状用得上（拿它的切片序号算 salt）。
 */
function shapeColor(kind, i, n, polar, frag) {
  if (kind === 'shell') {
    // 暖色 + 逐颗亮度抖动：壳层不加抖动时前后两层完全重合，看着像一层塑料膜。
    return dim(warmRamp(polar), 0.78 + 0.44 * noise(i, 7));
  }
  if (kind === 'ring') {
    return rampColor(polar + (noise(i, 14) - 0.5) * 0.05, 0.10);
  }
  if (kind === 'spiral') {
    return rampColor(polar + (noise(i, 24) - 0.5) * 0.05, 0.10);
  }
  if (kind === 'nebula') {
    return rampColor(polar * 0.85 + (noise(i, 61) - 0.5) * 0.10, 0.10);
  }
  if (kind === 'heart') {
    return dim(rampColor(polar * 0.9 + (noise(i, 74) - 0.5) * 0.08, 0.10),
      0.80 + 0.40 * noise(i, 75));
  }
  if (kind === 'star') {
    return dim(rampColor(polar, 0.10), 0.82 + 0.36 * noise(i, 83));
  }
  // 图元：salt 是 PRIM_SALTS[kind] + 切片序号*7（与 Java 的 baseSalt + s*7 同）。
  const baseSalt = PRIM_SALTS[kind] !== undefined ? PRIM_SALTS[kind] : 300;
  const salt = baseSalt + (frag ? frag.s * 7 : 0);
  return dim(rampColor(polar, 0.10), 0.82 + 0.36 * noise(i, salt + 90));
}

export function buildShape(kind, count, radius) {
  const rnd = mulberry32(
    kind === 'shell' ? 11 : kind === 'ring' ? 22 : kind === 'spiral' ? 33
      : kind === 'nebula' ? 44 : kind === 'heart' ? 55
        : kind === 'star' ? 66 : 77 + (KIND_SEED[kind] || 0),
  );
  const n = count;
  const base = new Float32Array(n * 3);
  const size = new Float32Array(n);
  const color = new Float32Array(n * 3);
  // 逐颗基础不透明度。只有星云不是 1（中心亮、外缘淡）——
  // 与游戏端的 alpha = 0.30 + 0.65*(1-fraction) 同一条式子。
  // 其余形状在游戏里 setColor 传的也是 0.95/1.0 附近的常数，这里按 1 处理，
  // 常数差由 look 的 alpha 统一表达，不必逐形状抄。
  const alpha = new Float32Array(n).fill(1);
  const spinRadius = new Float32Array(n);
  const spinAngle = new Float32Array(n);
  const spinSpeed = new Float32Array(n);
  // 四维形状的原始 4D 坐标（单位球）。只有 4D 形状分配，其余形状保持 null，
  // sim.step() 靠它是否为 null 决定走不走每 tick 投影那条路。
  const base4 = POLY4D[kind] !== undefined ? new Float32Array(n * 4) : null;

  const pt = new Float64Array(3);
  const pt4 = new Float64Array(4);
  for (let i = 0; i < n; i++) {
    let x = 0, y = 0, z = 0;
    let polar = 0.5;
    let sr = 0, sa = 0, ss = 0;
    let frag = null;

    if (kind === 'shell') {
      // 斐波那契球：点分布均匀，不会在两极挤成一坨。
      const k = i + 0.5;
      const phi = Math.acos(1 - (2 * k) / n);
      const theta = Math.PI * (1 + Math.sqrt(5)) * k;
      // 色相喂的是「第几颗」而不是纬度角 —— 游戏端是 k = i/(count-1)。
      // 用纬度（acos 分布）时上下半球各堆一大片同色，接缝处还会跳一下；
      // 按序号走才是游戏里那条从底到顶连续过渡的暖色带。
      polar = n === 1 ? 0 : i / (n - 1);
      const r = radius * (0.985 + 0.015 * rnd());
      x = r * Math.sin(phi) * Math.cos(theta);
      y = r * Math.cos(phi);
      z = r * Math.sin(phi) * Math.sin(theta);
    } else if (kind === 'ring') {
      const t = (i / n) * Math.PI * 2;
      const jitter = 1 + (rnd() - 0.5) * 0.06;
      const thick = (rnd() - 0.5) * radius * 0.10;
      // 整圈渐变：与游戏端一样按 i/n 走色相环。
      // 原来恒 0.5 会让整圈同色 —— 环带是「一圈」而不是「一团」，
      // 同色时完全读不出它是一圈，只能看出一个空心圆环轮廓。
      polar = i / n;
      x = Math.cos(t) * radius * jitter;
      y = thick;
      z = Math.sin(t) * radius * jitter;
      sr = Math.hypot(x, z);
      sa = Math.atan2(z, x);
      ss = 0.030 * (1 + 0.10 * (rnd() - 0.5));
    } else if (kind === 'spiral') {
      // 双臂，差速：每条臂的角速度略有不同，转起来会错开。
      const arms = 2;
      const turns = 3;
      const arm = i % arms;
      const t = Math.floor(i / arms) / Math.max(1, Math.floor(n / arms));
      const angle = t * turns * Math.PI * 2 + (arm * Math.PI * 2) / arms;
      const r = radius * (0.18 + 0.82 * t);
      const thick = (rnd() - 0.5) * radius * 0.06;
      polar = t;
      x = Math.cos(angle) * r;
      y = thick;
      z = Math.sin(angle) * r;
      sr = r;
      sa = angle;
      ss = 0.022 * (1.0 + 0.18 * arm);
    } else if (kind === 'nebula') {
      // 高斯团块：四段均匀和减二，近似正态。
      const g = () => (rnd() + rnd() + rnd() + rnd() - 2) * 0.5;
      const s = radius * 0.62;
      x = g() * s * 1.6;
      y = g() * s;
      z = g() * s * 1.6;
      // 游戏端 fraction = rr/radius，rr 是**平面**半径（不含高度）；
      // 原来用 hypot(x,y,z) 且除 radius*1.1，把纵向厚度也算进了色相 → 中心那团偏白。
      polar = Math.min(1, Math.hypot(x, z) / radius);
      // 中心亮、外缘淡：游戏端用同一个 fraction 同时算色相与 alpha。
      alpha[i] = 0.30 + 0.65 * (1 - polar);
      sr = Math.hypot(x, z);
      sa = Math.atan2(z, x);
      // 差速：内圈转得快、外圈慢，团块才会被拧出旋臂感。
      ss = 0.012 * (1.6 - 1.2 * Math.min(1, sr / radius));
    } else if (kind === 'heart') {
      // 经典心形曲线。归一化后再以**重心**为中心径向填充 ——
      // 原点落在顶部凹口上，从那儿放射填充会把右下留空，读成"带洞的偏块"。
      const t = (i / n) * Math.PI * 2;
      const hx = 16 * Math.pow(Math.sin(t), 3);
      const hy = 13 * Math.cos(t) - 5 * Math.cos(2 * t) - 2 * Math.cos(3 * t) - Math.cos(4 * t);
      const nx = hx / 16;
      const ny = (hy + 2.4) / 16;
      // 七成五压轮廓、两成五铺面内，面内那部分往边缘挤。
      const s = i % 100 < 75 ? 0.97 + 0.03 * rnd() : 0.45 + 0.50 * Math.sqrt(rnd());
      const cx = 0.0, cy = -0.22;
      const lx = (cx + (nx - cx) * s) * radius;
      const ly = (cy + (ny - cy) * s) * radius;
      x = lx;
      y = ly;
      z = (rnd() - 0.5) * radius * 0.04;
      // 游戏端喂的是填充系数 s（七成五压轮廓、两成五铺面内），不是半径比。
      // 半径比会把「轮廓上不同高度」和「面内不同深度」混成一个值，
      // 心形的两个圆弧瓣因此跟尖端同色，读不出轮廓。
      // 这里只给 s 本身：shapeColor 里已经乘过 0.9 并加了噪声抖动，
      // 与游戏端的 `s*0.9 + (noise(i,74)-0.5)*0.08` 是同一条式子。
      polar = Math.min(1, s);
      sr = Math.hypot(lx, ly);
      sa = Math.atan2(ly, lx);
      ss = 0.006;
    } else if (POLY4D[kind] !== undefined) {
      // 四维：顶点在 4D 单位球里，投影由 sim.step() 每 tick 重算。
      // 这里只把 4D 坐标存进 base4，base 存一份「角度全 0」的投影当占位 ——
      // sim.load() 会用当前 persp4d 把它重算一遍，所以这一份只在极端情况下可见。
      const def4 = POLY4D[kind];
      wire4dAt(def4.verts, def4.edges, i, n, rnd, pt4);
      base4[i * 4] = pt4[0];
      base4[i * 4 + 1] = pt4[1];
      base4[i * 4 + 2] = pt4[2];
      base4[i * 4 + 3] = pt4[3];
      project4d(pt4[0], pt4[1], pt4[2], pt4[3], null, DEFAULT_PERSP4D, radius, pt);
      x = pt[0];
      y = pt[1];
      z = pt[2];
      // 色相按**静态** w 分（不是旋转后的）：超立方体的两个立方体因此一眼能分开，
      // 内外同色时整个线框读不出结构，只剩一团方的乱线。
      polar = 0.5 + 0.5 * pt4[3];
      // 给一个真实的 spinRadius，让 sim.step() 把它归到「自转」分支而不是「呼吸」。
      //
      // 填 0 的后果实测过：hasOrbitThis 会为真，于是这个形状吃到球壳专属的呼吸
      // （默认 12%），表现为「什么都没开，形状自己在一胀一缩」；而且面板上的
      // 「形状自转」对它整个是禁用的 —— 判形状能不能转用的就是 spinRadius。
      // 四维顶点投影后到 Y 轴确实有距离，与 cube 这类线框图元同构，转速也一样。
      sr = Math.hypot(x, z);
      sa = Math.atan2(z, x);
      ss = 0.012;
    } else if (SHAPE_DEFS[kind] !== undefined) {
      // 图元分支：几何由 PRIMS 给，份额与自转由 SHAPE_DEFS 给。
      const def = SHAPE_DEFS[kind];
      frag = primSlice(def, i, n);
      polar = PRIMS[frag.id](frag.i, frag.n, radius, rnd, pt);
      x = pt[0];
      y = pt[1];
      z = pt[2];
      if (def.spin > 0) {
        // 绕 Y 轴自转：只要 (半径, 角度) 就能复现 x/z，y 原样留着。
        sr = Math.hypot(x, z);
        sa = Math.atan2(z, x);
        ss = def.spin * (1 + 0.10 * (rnd() - 0.5));
      }
    } else {
      // 星形：必须在直角坐标里按 2k 条**直边**取点。
      // 按角度撒点再乘边界半径得到的是花瓣（角上被摊薄、宽段被堆厚）。
      const k = 5;
      const s2 = (Math.PI * 2) / k;
      const h = s2 / 2;
      const inner = 0.30;
      const pick = rnd() * 2 * k;
      const edgeIdx = Math.floor(pick);
      const u = pick - edgeIdx;
      const outwardFirst = edgeIdx % 2 === 0;
      const a1 = Math.floor(edgeIdx / 2) * s2 + (outwardFirst ? 0 : h);
      const a2 = a1 + h;
      const r1 = outwardFirst ? 1 : inner;
      const r2 = outwardFirst ? inner : 1;
      const bx = r1 * Math.cos(a1) + u * (r2 * Math.cos(a2) - r1 * Math.cos(a1));
      const by = r1 * Math.sin(a1) + u * (r2 * Math.sin(a2) - r1 * Math.sin(a1));
      // 七成压边、中心留空：均匀铺满时中间那团会把五个尖淹掉，读成五瓣花。
      const fill = i % 10 < 7 ? 0.92 + 0.08 * rnd() : 0.55 + 0.45 * Math.sqrt(rnd());
      const rr = radius * Math.hypot(bx, by) * fill;
      const a = Math.atan2(by, bx);
      x = Math.cos(a) * rr;
      y = Math.sin(a) * rr;
      z = (rnd() - 0.5) * radius * 0.04;
      // 游戏端喂给 rampColor 的是 1-lp[2]（lp[2] 是轮廓半径比）：
      // 越靠尖（半径比大）越靠色环前端，中心留空那部分落在尾端。
      polar = 1 - Math.min(1, Math.hypot(bx, by));
      sr = rr;
      sa = a;
      ss = 0.006;
    }

    base[i * 3] = x;
    base[i * 3 + 1] = y;
    base[i * 3 + 2] = z;

    // 配色与游戏端逐形状对齐（EngineParticles 的各 spawn 方法）。
    // 三处差异曾经让两边判若两色：
    //   1) 游戏端有两条配色 —— 球壳走暖色（几百颗前后叠一起，整条色环会混成「一把彩纸」），
    //      其余形状走整条色相环；预览器只有一条暖色，所以除球壳外全部偏橙红、缺青蓝段。
    //   2) 每个形状喂给配色的 polar 不一样，且带自己的抖动噪声（下面按 Java 的 salt 抄）。
    //   3) 壳层/心形/星形/图元还要叠一层逐颗亮度抖动（dim），否则同色相的粒子亮度完全一样。
    const c = shapeColor(kind, i, n, polar, frag);
    color[i * 3] = c[0];
    color[i * 3 + 1] = c[1];
    color[i * 3 + 2] = c[2];

    // 单颗世界半径（格）。心形/星形是"线"，点要更小，否则轮廓被点本身糊成粗带。
    size[i] = SIZE_BY_KIND[kind] !== undefined ? SIZE_BY_KIND[kind] : 0.070;

    spinRadius[i] = sr;
    spinAngle[i] = sa;
    spinSpeed[i] = ss;
  }

  return { base, base4, size, color, alpha, spinRadius, spinAngle, spinSpeed };
}
