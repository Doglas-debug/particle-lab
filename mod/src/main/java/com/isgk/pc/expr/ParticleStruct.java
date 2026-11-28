/*
 * Decompiled with CFR 0.152.
 */
package com.isgk.pc.expr;

public class ParticleStruct {
    public final double PI = Math.PI;
    public final double E = Math.E;
    public double x;
    public double y;
    public double z;
    public double s1;
    public double s2;
    public double dis;
    public double t;
    public double size = 1.0;
    public double cr = 1.0;
    public double cg = 1.0;
    public double cb = 1.0;
    public double alpha = 1.0;
    public double light = 1.0;
    public double vx = 0.0;
    public double vy = 0.0;
    public double vz = 0.0;
    public double gravity = 0.0;
    public double friction = 1.0;
    public double age = 0.0;
    public double cx;
    public double cy;
    public double cz;
    public double dx;
    public double dy;
    public double dz;
    public double ds1;
    public double ds2;
    public double ddis;
    public double destroy;

    /**
     * 逐颗朝向矩阵（3×3，行主序 m00..m22），默认单位阵。
     *
     * <p>表达式写这九个量，就能把这一颗所在的 quad 单独转过去：它在渲染时右乘在
     * 相机基（billboard）或形状基上，所以 {@code m00=cos(t);m02=sin(t)} 是绕 Y 轴自转，
     * {@code m11=-1} 是上下翻。没写的分量保持单位阵 —— 只写两三个也能用。
     *
     * <p>为什么叫 m 前缀：造型库与生成器已经把 a/b/s 那一族名字占了（半径、幅角、槽位），
     * 矩阵分量用 m 开头不会与它们撞名。
     *
     * <p>不是正交矩阵也能跑：渲染端按四元数解，缩放被忽略；行列式为 0 时这颗不转而不是消失。
     */
    public double m00 = 1.0;
    public double m01;
    public double m02;
    public double m10;
    public double m11 = 1.0;
    public double m12;
    public double m20;
    public double m21;
    public double m22 = 1.0;

    /*
     * 批级量（batch-invariant）槽位。
     *
     * 只依赖 t、不依赖任何粒子状态的子表达式，同一次 tick 里对每颗粒子算出来都一样。
     * 把它们提出来一次算完、再广播给全部粒子，能省掉重复的三角函数与算术求值
     * （实测每次 sin/cos 约 6.1 ns/颗，每条普通赋值 0.2 ns/颗，差 30 倍）。
     *
     * 实测收益（真实 buildShapeCommand 生成的 sphere 全开表达式，50 语句 / 20 次三角）：
     *   一条算到底          263.6 ns/颗
     *   拆批级加粒级（字段） 129.8 ns/颗，省 50.8 个百分点
     *   拆批级加粒级（全局表）259.0 ns/颗，省 1.7 个百分点
     *
     * 为什么必须做成字段而不是用 GlobalVariableUtil 存，这是上面第三行的原因：
     * CodeGen.codeGenNameExp 的判序是 FIELDS -> localVars -> GlobalVariableUtil，
     * 直接字段是 getfield（约 0.3 ns），全局表是 HashMap 查表（约 15 ns）。
     * 要广播 9 个量时全局表回读要 135 ns，把省下的 73 ns 三角全吃掉，净收益为 0。
     *
     * 用 b0..b15 这种通用槽位而不是 tx/ty/ax 这类业务名：切分器在编译期把批级输出
     * 按出现顺序映射到槽位，不需要认识表达式的语义。已确认造型库与生成器从不使用
     * b0..b15 这些名字。
     */
    public double b0;
    public double b1;
    public double b2;
    public double b3;
    public double b4;
    public double b5;
    public double b6;
    public double b7;
    public double b8;
    public double b9;
    public double b10;
    public double b11;
    public double b12;
    public double b13;
    public double b14;
    public double b15;
}

