// Java `java.util.Random` 的忠实复刻（48 位 LCG）。
//
// 为什么不用 Math.random()：预览必须可复现——同一条指令每次打开看到同一张图，
// 否则「改一个参数看效果」这件事就没法做，因为你分不清差异来自改动还是随机。
// 用固定种子 + Java 同款算法，至少保证分布形态与原版一致。
//
// 注意：游戏内的 RNG 状态我们无从得知，所以「同一条指令在游戏里和在预览里粒子散点
// 完全一致」是做不到的，只能保证**同一分布**。这一点在 UI 里必须说明。

const MULT = 0x5deece66dn;
const ADD = 0xbn;
const MASK = (1n << 48n) - 1n;

export class JavaRandom {
  constructor(seed = 0n) {
    this.seed = (BigInt(seed) ^ MULT) & MASK;
    this.haveNextNextGaussian = false;
    this.nextNextGaussian = 0;
  }

  /** 对应 `protected int next(int bits)` */
  next(bits) {
    this.seed = (this.seed * MULT + ADD) & MASK;
    return Number(this.seed >> BigInt(48 - bits));
  }

  nextInt(bound) {
    if (bound === undefined) {
      // 无参版本返回 int32
      return this.next(32) | 0;
    }
    if (bound <= 0) throw new RangeError('bound must be positive');
    // 原版：若 bound 是 2 的幂则走快速路径
    if ((bound & -bound) === bound) {
      return Number((BigInt(bound) * BigInt(this.next(31))) >> 31n);
    }
    let bits;
    let val;
    do {
      bits = this.next(31);
      val = bits % bound;
    } while (bits - val + (bound - 1) < 0);
    return val;
  }

  nextFloat() {
    // 1 << 24 在 int32 内，安全；但为了与下一行风格一致仍用 2 ** n
    return this.next(24) / 2 ** 24;
  }

  nextDouble() {
    // 注意：必须写 2 ** 53，不能写 (1 << 53)——JS 的位移按 32 位取模，1 << 53 会
    // 变成 1 << 21 = 2097152，结果除以 2M 得到一个上亿的数，nextGaussian 的
    // 拒绝采样就永远退不出循环（表现为进程卡死，没有任何报错）。
    return ((this.next(26) * 2 ** 27) + this.next(27)) / 2 ** 53;
  }

  nextBoolean() {
    return this.next(1) !== 0;
  }

  /** 极坐标法的 nextGaussian，含缓存第二个值——与原版逐位一致。 */
  nextGaussian() {
    if (this.haveNextNextGaussian) {
      this.haveNextNextGaussian = false;
      return this.nextNextGaussian;
    }
    let v1;
    let v2;
    let s;
    do {
      v1 = 2 * this.nextDouble() - 1;
      v2 = 2 * this.nextDouble() - 1;
      s = v1 * v1 + v2 * v2;
    } while (s >= 1 || s === 0);
    const multiplier = Math.sqrt(-2 * Math.log(s) / s);
    this.nextNextGaussian = v2 * multiplier;
    this.haveNextNextGaussian = true;
    return v1 * multiplier;
  }
}
