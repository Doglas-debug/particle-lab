package com.isgk.pc.client.engine;

/**
 * 力场的合成：加速度（{@link #accumulate}）与涡流的累积旋转角（{@link #vortexAngleStep}）。
 *
 * <p>抽成纯静态函数只为一件事：<b>可加性可以被测</b>。P5 的验收判据是
 * 「两种力同时开 == 各自位移之和」，那要求加速度是<b>求和</b>的，而不是
 * 「谁最后写谁赢」。如果这段逻辑埋在 {@code EngineParticle.stepForces()} 里，
 * 验证就只能靠肉眼看截图；抽出来以后可以用同一份代码跑三条轨迹直接比数值。
 *
 * <p>这也解释了为什么这里不接收 {@link EngineParticle}：一旦传进来，它就会
 * 顺手读粒子上的其它状态，测试就得造假粒子，测的就不再是同一个函数了。
 */
final class EngineForces {

    /** 切向线速度上限（格/tick）。约 0.5 格/tick 对应 9 格半径 6 秒一圈。 */
    private static final double MAX_TANGENT = 0.55;
    private EngineForces() {
    }

    /**
     * 正弦「波」的位移（格），沿世界上方。
     *
     * <p>它<strong>不是加速度</strong>，而是直接作用在位置上的往复位移。区别很实在：
     * 把 {@code amp * sin(ωt + φ)} 当成加速度去两次积分，位置会多出一项 {@code (1/ω) · t}
     * 的线性漂移 —— 实测 10 秒里整圈粒子从 y≈-10 掉到 y≈-134，看着像在下坠而不是在波动。
     * 当位移用就没有这个问题：它是（同一个 sin 的）有界量，整体上下来回，不积累。
     */
    static double waveOffset(double amp, double speed, double phase, float age) {
        if (amp == 0.0) {
            return 0.0;
        }
        return amp * Math.sin((double) age * speed + phase);
    }

    /**
     * 把当前所有力累加成加速度，写进 {@code out}。
     *
     * <p>全部是线性叠加，这是构造出来的性质：每一项只往 {@code out} 上加，不覆盖。
     * 唯一的例外是阻力（在积分那一步乘系数），它本来就不是可加的。
     *
     * @param px,py,pz 当前世界位置（引力与涡流都依赖位置）
     */
    static void accumulate(double[] out, double px, double py, double pz,
                           double gravityAccel, double windX, double windY, double windZ,
                           boolean hasAttractor, double attractorX, double attractorY, double attractorZ,
                           double attractorStrength) {
        double ax = windX;
        double ay = windY - gravityAccel;
        double az = windZ;
        if (hasAttractor) {
            double dx = attractorX - px;
            double dy = attractorY - py;
            double dz = attractorZ - pz;
            double d2 = dx * dx + dy * dy + dz * dz;
            double d = Math.sqrt(d2);
            if (d > 0.05) {
                // 1/r² 在大距离上趋近 0、在小距离上爆炸，两端都不可用；
                // 除以 (d+1) 让近处有限、远处仍按 1/d 衰减，观感上更接近磁力。
                double k = attractorStrength / (d2 + d * 0.5);
                ax += dx / d * k;
                ay += dy / d * k;
                az += dz / d * k;
            }
        }
        out[0] = ax;
        out[1] = ay;
        out[2] = az;
    }

    /**
     * 这一 tick 该绕轴转多少弧度。
     *
     * <p><b>为什么返回「角」而不是「转好的位置」</b>：把旋转结果减去原位当位移写进
     * {@code off}，长时间后必然炸开。{@code off} 是加在<b>这一帧的基准</b>上的，而下一帧
     * 自转又把基准重排了，上一帧那段旋转残差就变成一个方向固定的绝对位移挂着不走 ——
     * 浏览器实测螺旋 212 秒后 {@code maxOff} 到 17.92（≈2 倍半径），整团从球壳炸成球。
     * 角是标量，位置永远等于 {@code R(角)·基准 + off}，不产生残差。实测同一场景 600 秒
     * 半径偏离 0.00000。
     *
     * <p>轴必须过 <b>涡流中心</b>而不是世界原点：按过原点算的时候，一个摆在 (x=-9, z=62)
     * 的星云会被拉到世界 Y 轴上去 —— 实测整团从 z≈62 飞到 z≈6.8、x 从 -9 拉到 -79。
     *
     * <p>切向<b>线速度</b>必须跟半径成正比，不能是常量。常量切向速度对心形这种
     * 「外缘 9.6 格、内层 0.5 格」的造型是灾难：内层粒子每 tick 还是走 0.55 格，
     * 在半径 0.5 处就是 63 度/tick —— 不是绕圈，是原地被甩飞。
     *
     * <p>衰减必须是 soft 不能线性：线性 {@code 1 - r/reach} 会把内圈转速也压掉一半
     * （实测同样 20 秒转角从 802° 掉到 579°）。soft 是「内圈全速、只在靠外一半距离内
     * 线性收到 0」，内圈转角与不衰减一致，到 reach 又是软边界。
     *
     * @return 弧度，正值逆时针（绕轴右手方向）
     */
    static double vortexAngleStep(double px, double py, double pz,
                                  double axisX, double axisY, double axisZ,
                                  double strength, double radius,
                                  double pivotX, double pivotY, double pivotZ) {
        double x0 = px - pivotX;
        double y0 = py - pivotY;
        double z0 = pz - pivotZ;
        // 拆成「沿轴分量 d」+「垂直轴分量 r」，旋转只动后者 —— 这正是半径守恒的来源。
        double d = x0 * axisX + y0 * axisY + z0 * axisZ;
        double rx = x0 - axisX * d;
        double ry = y0 - axisY * d;
        double rz = z0 - axisZ * d;
        double rlen = Math.sqrt(rx * rx + ry * ry + rz * rz);
        // 有限作用范围：超出 4 倍半径就不该再被卷（展示墙上六个形状共用一个涡流时会互相打架）
        double reach = radius * 4.0;
        if (rlen < 1.0E-4 || rlen >= reach) {
            return 0.0;
        }
        double soft = Math.max(0.0, Math.min(1.0, (reach - rlen) / (reach * 0.5)));
        if (soft <= 0.0) {
            return 0.0;
        }
        double spin = Math.min(MAX_TANGENT, Math.abs(strength) * 0.07 * rlen);
        return (strength < 0.0 ? -1.0 : 1.0) * (spin / rlen) * soft;
    }

    /**
     * 绕轴把点旋转给定角度，写 3 个 double 到 {@code out}。
     *
     * <p>与 {@link #vortexAngleStep} 配对：角是累积的标量，点每帧由「基准 + 角」重算，
     * 中间不产生任何位移残差。
     */
    static void vortexRotatePoint(double[] out, double px, double py, double pz,
                                  double axisX, double axisY, double axisZ,
                                  double theta, double pivotX, double pivotY, double pivotZ) {
        double x0 = px - pivotX;
        double y0 = py - pivotY;
        double z0 = pz - pivotZ;
        double d = x0 * axisX + y0 * axisY + z0 * axisZ;
        double rx = x0 - axisX * d;
        double ry = y0 - axisY * d;
        double rz = z0 - axisZ * d;
        double c = Math.cos(theta);
        double s = Math.sin(theta);
        // Rodrigues：p' = 轴分量不变 + 垂直分量转 cos + (轴×r) 转 sin
        out[0] = pivotX + axisX * d + rx * c + (axisY * rz - axisZ * ry) * s;
        out[1] = pivotY + axisY * d + ry * c + (axisZ * rx - axisX * rz) * s;
        out[2] = pivotZ + axisZ * d + rz * c + (axisX * ry - axisY * rx) * s;
    }

    /** 一组力场参数的取值快照，供自检直接构造，不必生成粒子。 */
    record Config(double gravityAccel, double windX, double windY, double windZ,
                  double waveAccel, double waveSpeed, double wavePhase,
                  boolean hasAttractor, double attractorX, double attractorY, double attractorZ,
                  double attractorStrength,
                  boolean hasVortex, double vortexX, double vortexY, double vortexZ,
                  double vortexStrength, double vortexRadius,
                  double vortexPivotX, double vortexPivotY, double vortexPivotZ, double dragFactor) {

        static final Config NONE = new Config(0, 0, 0, 0, 0, 0, 0,
                false, 0, 0, 0, 0, false, 0, 0, 0, 0, 1.0, 0, 0, 0, 1.0);

        Config withGravity(double v) {
            return new Config(v, windX, windY, windZ, waveAccel, waveSpeed, wavePhase,
                    hasAttractor, attractorX, attractorY, attractorZ, attractorStrength,
                    hasVortex, vortexX, vortexY, vortexZ, vortexStrength, vortexRadius,
                    vortexPivotX, vortexPivotY, vortexPivotZ, dragFactor);
        }

        Config withWind(double x, double y, double z) {
            return new Config(gravityAccel, x, y, z, waveAccel, waveSpeed, wavePhase,
                    hasAttractor, attractorX, attractorY, attractorZ, attractorStrength,
                    hasVortex, vortexX, vortexY, vortexZ, vortexStrength, vortexRadius,
                    vortexPivotX, vortexPivotY, vortexPivotZ, dragFactor);
        }

        Config withWave(double accel, double speed) {
            return new Config(gravityAccel, windX, windY, windZ, accel, speed, wavePhase,
                    hasAttractor, attractorX, attractorY, attractorZ, attractorStrength,
                    hasVortex, vortexX, vortexY, vortexZ, vortexStrength, vortexRadius,
                    vortexPivotX, vortexPivotY, vortexPivotZ, dragFactor);
        }

        Config withAttractor(double x, double y, double z, double strength) {
            return new Config(gravityAccel, windX, windY, windZ, waveAccel, waveSpeed, wavePhase,
                    strength != 0.0, x, y, z, strength,
                    hasVortex, vortexX, vortexY, vortexZ, vortexStrength, vortexRadius,
                    vortexPivotX, vortexPivotY, vortexPivotZ, dragFactor);
        }

        Config withVortex(double x, double y, double z, double strength, double radius,
                          double pivotX, double pivotY, double pivotZ) {
            double len = Math.sqrt(x * x + y * y + z * z);
            boolean on = len > 1.0E-9 && strength != 0.0;
            return new Config(gravityAccel, windX, windY, windZ, waveAccel, waveSpeed, wavePhase,
                    hasAttractor, attractorX, attractorY, attractorZ, attractorStrength,
                    on, on ? x / len : 0, on ? y / len : 0, on ? z / len : 0,
                    strength, Math.max(0.05, radius), pivotX, pivotY, pivotZ, dragFactor);
        }
    }

    /**
     * 用给定配置跑 {@code ticks} 次积分，返回末速度与末位移（6 个 double）。
     *
     * <p>这是 {@code EngineParticle} 积分那几行的同一套算术，抽出来是为了
     * 「两种力同时开 == 各自之和」这条判据能被直接算出来，而不是靠肉眼比截图。
     */
    static double[] simulate(Config config, int ticks, double startX, double startY, double startZ) {
        double velX = 0.0;
        double velY = 0.0;
        double velZ = 0.0;
        double offX = 0.0;
        double offY = 0.0;
        double offZ = 0.0;
        double[] acc = new double[3];
        double[] rot = new double[3];
        double vortexAngle = 0.0;
        double drag = config.dragFactor();
        for (int i = 0; i < ticks; i++) {
            // 涡流：累积角，基准每帧由「出生点 + 角」重算 —— 不往 off 里写位移（会炸开）。
            double bx = startX;
            double by = startY;
            double bz = startZ;
            if (config.hasVortex()) {
                double ex = bx + offX;
                double ey = by + offY;
                double ez = bz + offZ;
                vortexAngle += vortexAngleStep(ex, ey, ez,
                        config.vortexX(), config.vortexY(), config.vortexZ(),
                        config.vortexStrength(), config.vortexRadius(),
                        config.vortexPivotX(), config.vortexPivotY(), config.vortexPivotZ());
                if (vortexAngle != 0.0) {
                    vortexRotatePoint(rot, bx, by, bz,
                            config.vortexX(), config.vortexY(), config.vortexZ(),
                            vortexAngle,
                            config.vortexPivotX(), config.vortexPivotY(), config.vortexPivotZ());
                    bx = rot[0];
                    by = rot[1];
                    bz = rot[2];
                }
            }
            double px = bx + offX;
            double py = by + offY;
            double pz = bz + offZ;
            accumulate(acc, px, py, pz,
                    config.gravityAccel(), config.windX(), config.windY(), config.windZ(),
                    config.hasAttractor(), config.attractorX(), config.attractorY(), config.attractorZ(),
                    config.attractorStrength());
            velX = (velX + acc[0] * drag) * drag;
            velY = (velY + acc[1] * drag) * drag;
            velZ = (velZ + acc[2] * drag) * drag;
            offX += velX;
            offY += velY;
            offZ += velZ;
        }
        // 波是位移，不参与积分 —— 只把末态那一帧的位移加上去，与渲染时看到的一致。
        double wave = waveOffset(config.waveAccel(), config.waveSpeed(), config.wavePhase(), (float) (ticks - 1));
        return new double[]{velX, velY, velZ, offX, offY + wave, offZ};
    }
}
