package com.isgk.pc.client;

/**
 * 读写粒子的 RGBA。
 *
 * <p>26.3 里颜色字段 {@code rCol/gCol/bCol/alpha} 声明在 {@code SingleQuadParticle}
 * 而不是 {@code Particle} 上，且都是 {@code protected}；能跨包用的只有 public 的
 * {@code setColor(FFF)}，没有读颜色的公开方法，也没有写 alpha 的公开方法。
 *
 * <p>所以由 {@code SingleQuadParticleMixin} 实现本接口，用 {@code @Shadow} 把四个字段
 * 直接暴露出来。取不到时（粒子不是 SingleQuadParticle 系）调用方应当安静跳过：
 * 粒子照常生成，只是颜色/不透明度按原版默认，好过整条指令抛异常。
 */
public interface IColorAccess {
    float red();

    float green();

    float blue();

    float alphaValue();

    void writeColor(float red, float green, float blue, float alpha);
}
