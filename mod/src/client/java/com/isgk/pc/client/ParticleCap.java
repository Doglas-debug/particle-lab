package com.isgk.pc.client;

/**
 * 每个渲染组的粒子数上限。
 *
 * <p>26.3 的 {@code ParticleGroup.add} 把两个常量写死在字节码里：
 * 到达 16384 就整颗丢弃，从 12288 起按 {@code ((16384-n)/4096)²} 的概率二次衰减。
 * 两个都是 {@code sipush} 立即数，没有字段可读、没有方法可拦，
 * 所以放开限制只能改写 {@code add} 的判定本身（见 {@code ParticleCapMixin}）。
 *
 * <h2>为什么默认不改</h2>
 * 16384 是原版给"整台机器所有单面片粒子"共享的额度——火药爆炸、烟、火、
 * 挖掘碎屑都在里面。调大之后这些原版粒子也会一起变多，那才是卡顿的真实来源。
 * 所以默认保持原样，只有用户明确要求时才抬。
 */
public final class ParticleCap {
    /** 原版硬上限，同时是 {@link #DEFAULT}。 */
    public static final int DEFAULT = 16384;

    /**
     * 允许抬到的最大值。
     *
     * <p>不是拍脑袋：单面片粒子每颗是一次双面片绘制，131072 颗在集成显卡上
     * 已经会掉到个位数帧率。再往上没有实用价值，只会让人误以为"调大就好"。
     */
    public static final int MAX = 131072;

    private static volatile int current = DEFAULT;

    private ParticleCap() {
    }

    public static int get() {
        return current;
    }

    /** @return 实际生效的值（已夹到 1..{@link #MAX}）；0 或负数表示恢复默认。 */
    public static int set(int value) {
        if (value <= 0) {
            current = DEFAULT;
        } else {
            current = Math.min(value, MAX);
        }
        return current;
    }

    /**
     * 把真实容量换算成 {@code add} 眼里应该看到的数字。
     *
     * <p>{@code add} 拿 {@code particles.size()} 去和 16384 / 12288 比。
     * 我们不改那两个常量，而是把 size <b>缩小</b>后交回去：
     * 容量抬到 32768 时，实际 32768 颗看起来是 16384 颗，于是判定正好在
     * 真实容量处触发，衰减区也自动等比例挪到 75%。
     */
    public static int scaleForVanilla(int actual) {
        int cap = current;
        if (cap == DEFAULT) return actual;
        long scaled = (long) actual * DEFAULT / cap;
        return scaled > DEFAULT ? DEFAULT : (int) scaled;
    }
}
