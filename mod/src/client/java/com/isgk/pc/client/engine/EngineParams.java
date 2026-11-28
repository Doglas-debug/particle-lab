package com.isgk.pc.client.engine;

/**
 * 面板自己的一份引擎参数：运动、力场、寿命、表达式、亮度与色调、显示距离。
 *
 * <p>不引用任何 Minecraft 类，方便在游戏外核对。滑杆读写这里；
 * {@link EngineDefaults#push} 才把它写进引擎，而且只在 {@link EngineDefaults#scope} 里写。
 *
 * <p>故意不放这里的：渲染外观（尺寸倍率 / 透明 / 白度 / 像素上限 / 距离衰减 / 拖影 / 贴图）
 * 和四维转速。它们是整个世界的渲染设置，改了全场粒子一起变，本来就不属于「一份效果」；
 * 写进参数行只会让重开面板、读预设这种事顺手改掉全世界的样子。
 * 各项默认值与引擎的初始默认值一致。
 */
public final class EngineParams {
    /** 呼吸幅度，0..0.5。 */
    public float breathe = 0.0f;
    /** 脉动幅度 0..0.6；脉动速度是弧度 / tick。 */
    public float pulse = 0.0f;
    public float pulseSpeed = 0.05f;
    /** 自转，度 / 秒。引擎内部用弧度 / tick，进引擎前换算。 */
    public double spin = 0.0;
    public double axisX = 0.0;
    public double axisY = 1.0;
    public double axisZ = 0.0;
    /** 平面图形的朝向：false 跟视线，true 钉住 {@code (orientX, orientY, orientZ)} 这个法线。 */
    public boolean orientFixed = false;
    public double orientX = 0.0;
    public double orientY = 0.0;
    public double orientZ = 1.0;
    /** 寿命，tick；不大于 0 = 不朽。淡入淡出是 tick 数，首尾是缩放。 */
    public int lifeTicks = -1;
    public float lifeFadeIn = 0.0f;
    public float lifeFadeOut = 0.0f;
    public float lifeStart = 1.0f;
    public float lifeEnd = 1.0f;
    public double gravity = 0.0;
    public double drag = 1.0;
    public double waveAccel = 0.0;
    public double waveSpeed = 0.15;
    public double vortexStrength = 0.0;
    public double vortexRadius = 0.6;
    public double attract = 0.0;
    /** 引力的捕获半径，0 = 不捕获。 */
    public double capture = 0.0;
    /** 表达式原文；空串 = 没有表达式。 */
    public String expression = "";
    /** 0 速度增量 / 1 位置偏移 / 2 绝对位置。 */
    public int expressionMode = 0;
    public double expressionStep = 1.0;
    public float luminance = 0.80f;
    public float hue = 0.0f;
    public float sat = 1.0f;
    /** 显示距离：近端之内满显，到远端全隐；远端不大于 0 = 不限。 */
    public double rangeNear = 0.0;
    public double rangeFar = 0.0;

    /** 自转换算成引擎用的弧度 / tick。 */
    public double spinRadPerTick() {
        return Math.toRadians(this.spin) / 20.0;
    }
}
