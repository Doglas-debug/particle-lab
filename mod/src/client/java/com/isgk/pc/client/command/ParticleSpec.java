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

    /**
     * custom-* 系列的圆括号表达式：控制 size / light / gravity / friction / 颜色 / 速度 / 寿命。
     *
     * <p>custom-normal 与 custom-conditional 有<b>两个</b>表达式 —— 一个管形状
     * （即 {@link #expression}），一个管属性（本字段）。custom-parameter 只有一个，
     * 它同时充当两者，所以那边 {@code attrExpression} 保持 {@code null}。
     */
    public String attrExpression;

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

    // ---------------------------------------------------------------- 图像模式专用

    /** 图片路径，相对 {@code <gameDir>/particleImages/}。 */
    /**
     * {@code text} 模式要栅格化的文字。
     *
     * <p>与图像模式的区别只在像素来源：那边读文件，这边用 {@link TextRenderer}
     * 现画一张位图，之后的展开逻辑完全一样（逐像素、跳过全透明、按 dpb 换算间距）。
     */
    public String textContent;

    public String imagePath;

    /** 图片缩放比例：每个像素对应多少格（越小越密）。默认 0.1。 */
    public double scaling = 0.1;

    /** 绕各轴旋转了几个 90 度（由命令行角度除以 90 得到）。 */
    public int xRotate;
    public int yRotate;
    public int zRotate;

    /**
     * 翻转方式：{@code 0} = not、{@code 1} = horizontally、{@code 2} = vertical。
     *
     * <p>保留三态而不是布尔量，因为 {@code vertical} 在上游是「翻转矩阵 + 额外转 180 度」两步，
     * 压成布尔量就丢掉了其中一步。
     */
    public int flipMode;

    /** 每格多少粒子（1/dpb 是缩放的倒数）。默认 10.0。 */
    public double dpb = 10.0;

    /**
     * 可选的变换矩阵表达式（{@code image-matrix} 系列）。
     *
     * <p>{@code null} 表示不做二次变换。字符串由 {@code MatrixUtil.toMat} 解析：
     * {@code "E3"} 是 3 阶单位阵，{@code "(1,2,,3,4)"} 是字面矩阵。
     */
    public String imageMatrix;
}
