package com.isgk.pc.client.command;

import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.world.phys.Vec3;

/**
 * 一条粒子指令解析出来的全部参数。命令树的每个执行点最终都产出一个它，交给
 * {@link ParticleRunner} 去生成粒子。
 *
 * <p>把"解析"和"执行"分开，是因为同一个参数集在不同模式下要走完全不同的生成循环
 * （一次性铺点 / 每 tick 补一批 / 三重空间扫描），而参数本身是同一套。
 */
public final class ParticleSpec {
    public ParticleOptions particle;
    public Vec3 pos = Vec3.ZERO;

    /** 命令行给的颜色。{@code rgbaFromExpression} 为真时这四项不用。 */
    public float r = 1.0f;
    public float g = 1.0f;
    public float b = 1.0f;
    public float a = 1.0f;
    public boolean rgbaFromExpression;

    public double vx;
    public double vy;
    public double vz;

    /** normal 的高斯散布半径 / conditional 的扫描半宽。 */
    public double rx;
    public double ry;
    public double rz;

    public int count = 1;

    public String expression;
    public double begin = -10.0;
    public double end = 10.0;
    public double step = 0.1;

    /** 仅 tick 系有意义：每 tick 生成的粒子数。 */
    public int cpt;

    public int age;

    public String speedExpression;
    public double speedStep = 1.0;

    public String group;

    /** 表达式用的自变量是极坐标（s1/s2/dis）还是直角坐标（x/y/z）。 */
    public boolean polar;

    /** 是否跨 tick 分批生成。 */
    public boolean tick;
}
