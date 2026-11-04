// 原版粒子类型的「会影响到预览形态」的那几个参数。
//
// 为什么需要这张表：colorBlock 的 `age` 参数为 0 时（官网 18 条案例里绝大多数如此），
// 粒子寿命不吃命令里的值，而是由粒子类型自己的构造器决定。不还原这个，
// tick 模式下持续补粒子的效果、以及 non-tick 模式下粒子何时消失，全都不对。
//
// 数据来源一律是 1.16.5 客户端 jar 的字节码（`javap -p -c`），不是猜的。没查过的
// 类型标 unverified，UI 上会提示「该粒子寿命未核对，按基类默认值估算」。

/**
 * 基类 Particle 的默认构造器（`_research/tools/dyg.class` 里 `protected dyg(...)` 尾部）：
 *
 *   lifeTime = (int)(4.0f / (random.nextFloat() * 0.9f + 0.1f));
 *
 * 结果是 4..44 tick 的倒数分布。绝大多数简单粒子（crit、poof、smoke……）
 * 走这条路径，但 end_rod / firework 这类会在子类构造器里覆盖掉。
 */
export const BASE_LIFETIME = { min: 4, max: 44, kind: 'base' };

/**
 * 形态相关的 tick 行为。实测两类：
 *
 *   'simple_animated' —— SimpleAnimatedParticle.tick()（`dyg/dyp.class` 的 `public void a()`）：
 *        age++ → age>=lifetime 就 markDead
 *        setSpriteFromAge(sprites)
 *        if (age > lifetime/2) setAlpha(1 - (age - lifetime/2) / lifetime)   ← 后半程淡出
 *        yd += baseGravity
 *        move(xd, yd, zd)
 *        xd,yd,zd *= baseAirFriction(0.91)
 *        if (onGround) xd,zd *= 0.7
 *
 *   'basic' —— 基类 Particle.tick()（`dyg/dyg.class` 的 `public void a()`）：
 *        if (++age >= lifetime) markDead
 *        yd -= 0.04 * gravity
 *        move(xd, yd, zd)
 *        xd,yd,zd *= 0.98
 *        if (onGround) xd,zd *= 0.7
 */
export const TICK_KINDS = ['simple_animated', 'basic'];

/**
 * 已核对过的粒子。key 是不带命名空间的 id。
 *
 * 每条都标了出处类名，重核对时直接 `unzip client-1.16.5.jar <混淆名>.class`。
 */
export const PARTICLE_TYPES = {
  end_rod: {
    // EndRodParticle（混淆 dxs，extends dyp/SimpleAnimatedParticle）
    // 构造器尾部：this.lifetime = 60 + this.random.nextInt(12);
    lifetime: [60, 71],
    gravity: -5.0e-4,
    tick: 'simple_animated',
    quadScale: 0.75, // 构造器里 this.quadSize *= 0.75f，只影响贴图大小
    verified: true,
  },
  firework: {
    // FireworkParticles$SparkParticle（混淆 dxv$c，extends dyp）
    // 构造器尾部：this.lifetime = 48 + this.random.nextInt(12);
    lifetime: [48, 59],
    gravity: -0.004,
    tick: 'simple_animated',
    quadScale: 0.75,
    verified: true,
  },
  flame: { lifetime: BASE_LIFETIME, gravity: 0, tick: 'basic', verified: false },
  smoke: { lifetime: BASE_LIFETIME, gravity: 0, tick: 'basic', verified: false },
  large_smoke: { lifetime: BASE_LIFETIME, gravity: 0, tick: 'basic', verified: false },
  crit: { lifetime: BASE_LIFETIME, gravity: 0, tick: 'basic', verified: false },
  enchant: { lifetime: BASE_LIFETIME, gravity: 0, tick: 'basic', verified: false },
  end_rod_spark: { lifetime: BASE_LIFETIME, gravity: 0, tick: 'basic', verified: false },
  portal: { lifetime: BASE_LIFETIME, gravity: 0, tick: 'basic', verified: false },
  totem_of_undying: { lifetime: BASE_LIFETIME, gravity: 0, tick: 'basic', verified: false },
  soul_fire_flame: { lifetime: BASE_LIFETIME, gravity: 0, tick: 'basic', verified: false },
  electric_spark: { lifetime: BASE_LIFETIME, gravity: 0, tick: 'basic', verified: false },
};

/** 去掉 `minecraft:` 前缀和多余引号。 */
export function normalizeParticleId(raw) {
  if (raw == null) return '';
  let s = String(raw).trim();
  if ((s.startsWith('"') && s.endsWith('"')) || (s.startsWith("'") && s.endsWith("'"))) {
    s = s.slice(1, -1);
  }
  const colon = s.indexOf(':');
  return colon >= 0 ? s.slice(colon + 1) : s;
}

/**
 * 查一个粒子类型的元数据。没查过的返回「基类默认 + 标记未核对」，
 * 而不是抛错——预览要能画任何粒子，只是要如实告诉用户这是估算。
 */
export function lookupParticleType(raw) {
  const id = normalizeParticleId(raw);
  const found = PARTICLE_TYPES[id];
  if (found) return { id, ...found };
  return { id, lifetime: BASE_LIFETIME, gravity: 0, tick: 'basic', verified: false };
}

/**
 * 抽一次寿命，语义与各构造器一致：`min + random.nextInt(max - min + 1)`。
 * 注意用的是**粒子实例自己的** Random（原版每粒子 new 一个），这里由调用方传入。
 */
export function rollLifetime(spec, rng) {
  if (Array.isArray(spec.lifetime)) {
    const [lo, hi] = spec.lifetime;
    return lo + rng.nextInt(hi - lo + 1);
  }
  // 基类公式：4.0f / (nextFloat() * 0.9f + 0.1f)，向下取整
  const f = 4.0 / (rng.nextFloat() * 0.9 + 0.1);
  return Math.floor(f);
}
