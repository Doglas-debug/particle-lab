package com.isgk.pc.client.engine;

/**
 * 力场的加速度合成。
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
    /** 径向回拉速度上限（格/tick），超过就会把涡流拉成径向收缩。 */
    private static final double MAX_RADIAL = 0.20;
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
                           double velX, double velY, double velZ,
                           double gravityAccel, double windX, double windY, double windZ,
                           boolean hasAttractor, double attractorX, double attractorY, double attractorZ,
                           double attractorStrength,
                           boolean hasVortex, double vortexX, double vortexY, double vortexZ,
                           double vortexStrength, double vortexRadius,
                           double vortexPivotX, double vortexPivotY, double vortexPivotZ) {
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
        if (hasVortex) {
            // 轴必须过 **涡流中心**，不是世界原点。
            // 按过原点算的时候，一个摆在 (x=-9, z=62) 的星云会被拉到世界 Y 轴上去 ——
            // 实测整团从 z≈62 飞到 z≈6.8、x 从 -9 拉到 -79。
            // 那不是"被甩飞"，只是因为它离世界原点有 60 多格，切向半径就等于 60 多格。
            double px0 = px - vortexPivotX;
            double py0 = py - vortexPivotY;
            double pz0 = pz - vortexPivotZ;

            // 涡流是**速度控制器**，不是加速度。
            //
            // 这一条是被实测逼出来的：一开始写成"切向加速度恒为 strength"，
            // 加速度天天往同一个方向加、又没有阻尼，速度就线性增长到几百格/tick，
            // 整团星云从 21 格跨度炸到 507 格（8 秒）。涡流要的是"绕起来"，
            // 不是"越转越快"，所以这里改成把速度朝目标速度拉。
            double axisDot = px0 * vortexX + py0 * vortexY + pz0 * vortexZ;
            double rx = px0 - vortexX * axisDot;
            double ry = py0 - vortexY * axisDot;
            double rz = pz0 - vortexZ * axisDot;
            double rlen = Math.sqrt(rx * rx + ry * ry + rz * rz);
            // 有限作用范围：超出 4 倍半径就不该再被卷（展示墙上六个形状共用一个涡流时会互相打架）
            double reach = vortexRadius * 4.0;
            if (rlen > 1.0E-4 && rlen < reach) {
                double weight = 1.0 - rlen / reach;
                double tx = vortexY * rz - vortexZ * ry;
                double ty = vortexZ * rx - vortexX * rz;
                double tz = vortexX * ry - vortexY * rx;
                double tlen = Math.sqrt(tx * tx + ty * ty + tz * tz);
                if (tlen > 1.0E-9) {
                    // 切向**线速度**必须跟半径成正比，不能是常量。
                    //
                    // 这一条是第四次改才想明白的。前几版都写成 spin = min(常量, MAX_TANGENT)，
                    // 对心形这种"既有外缘 9.6 格、又有内层 0.5 格"的扁平造型是灾难：
                    // 内层粒子每 tick 还是走 0.55 格，而在半径 0.5 处那就是 63 度/tick ——
                    // 不是绕圈，是原地被甩飞。实测心形 30 秒 sqrt(w²+d²) 从 24 涨到 68。
                    //
                    // 正确形式：先给角速度 omega（弧度/tick），乘半径得线速度，再按
                    // MAX_TANGENT 封顶。这样外层 9.6 格得 0.55 格/tick（约 5.5 秒一圈），
                    // 内层 0.5 格只得 0.03 格/tick（同样约 5.5 秒一圈）—— 整块一起转。
                    double omega = Math.abs(vortexStrength) * 0.07;
                    double spin = Math.min(MAX_TANGENT, omega * rlen);
                    // 径向项：抵消"沿切向走一步"带来的离心漂移，再阻尼掉实测的径向分量。
                    //
                    // 只补几何离心项（spin²/2r）不够 —— 速度控制器有滞后，切向方向每 tick
                    // 转 spin/r 弧度，速度矢量总落后一点点，投影到径向就是恒定向外的分量。
                    // 所以额外读当前速度的实际径向分量按 0.85 抵掉。
                    double vr = velX * rx / rlen + velY * ry / rlen + velZ * rz / rlen;
                    double drift = spin * spin / (2.0 * Math.max(0.5, rlen));
                    double inward = -Math.max(-MAX_RADIAL, Math.min(MAX_RADIAL, drift + vr * 0.85));
                    double txN = tx / tlen;
                    double tyN = ty / tlen;
                    double tzN = tz / tlen;
                    double wantX = txN * spin + rx / rlen * inward;
                    double wantY = tyN * spin + ry / rlen * inward;
                    double wantZ = tzN * spin + rz / rlen * inward;
                    // 一阶收敛：gain 越大越"硬"，0.5 是能跟住又不抖的上限
                    double gain = Math.min(0.5, Math.abs(vortexStrength)) * weight;
                    ax += (wantX - velX) * gain;
                    ay += (wantY - velY) * gain;
                    az += (wantZ - velZ) * gain;
                }
            }
        }
        out[0] = ax;
        out[1] = ay;
        out[2] = az;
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
        double drag = config.dragFactor();
        for (int i = 0; i < ticks; i++) {
            accumulate(acc, startX + offX, startY + offY, startZ + offZ, velX, velY, velZ,
                    config.gravityAccel(), config.windX(), config.windY(), config.windZ(),
                    config.hasAttractor(), config.attractorX(), config.attractorY(), config.attractorZ(),
                    config.attractorStrength(),
                    config.hasVortex(), config.vortexX(), config.vortexY(), config.vortexZ(),
                    config.vortexStrength(), config.vortexRadius(),
                    config.vortexPivotX(), config.vortexPivotY(), config.vortexPivotZ());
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
