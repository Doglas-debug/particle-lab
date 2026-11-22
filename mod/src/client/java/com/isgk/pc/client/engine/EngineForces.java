package com.isgk.pc.client.engine;

/**
 * 力场的合成：加速度（{@link #accumulate}）、涡流的累积旋转角（{@link #vortexAngleStep}）
 * 与撞面后的速度响应（{@link #bounceVelocity}）。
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
    /** 引力点的软化长度（格）：小于它的距离上加速度不再随 1/d 增长。 */
    private static final double SOFT = 0.35;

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
    /**
     * 力场作用域权重：球心处 1、软边内按 smoothstep 降到 0、球外 0。
     *
     * <p>为什么要软边：硬边界上力会突然出现或消失，粒子跨过时速度不连续，
     * 看起来像凭空被"撞"了一下；涡流更糟 —— 转速在边界处跳变会留下一道可见接缝。
     *
     * @return 0..1；{@code on} 为假或 {@code radius <= 0} 时恒为 1（不限范围）
     */
    static double zoneWeight(double px, double py, double pz,
                             boolean on, double cx, double cy, double cz,
                             double radius, double soft) {
        if (!on || radius <= 0.0) {
            return 1.0;
        }
        double dx = px - cx;
        double dy = py - cy;
        double dz = pz - cz;
        double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (d >= radius) {
            return 0.0;
        }
        double s = Math.max(0.0, Math.min(1.0, soft));
        double inner = radius * (1.0 - s);
        if (d <= inner) {
            return 1.0;
        }
        double t = (radius - d) / (radius - inner);
        return t * t * (3.0 - 2.0 * t);
    }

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
            if (d > 1.0E-4) {
                // 1/r² 在大距离上趋近 0、在小距离上爆炸，两端都不可用。
                // 分母里的 SOFT² 是软化长度：d → 0 时加速度收敛到 strength/SOFT²，
                // 不再像原来那样按 2·strength/d 发散 —— 那是粒子被弹到一万格外的原因。
                double k = attractorStrength / (d2 + d * 0.5 + SOFT * SOFT);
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
        // 差速旋臂：omega = vt / sqrt(r^2 + rc^2)。恒定 omega 是刚体旋转，与「形状自转」
        // 在画面上完全一样，看不出涡流做了什么；随半径下降之后内圈快外圈慢，环带会自己卷成旋臂。
        // rc 是实心核半径（核内 omega 近似恒定、切向速度趋 0），vt 是峰值切向速度。
        double rc = Math.max(0.5, radius * 0.35);
        double vt = Math.min(MAX_TANGENT, Math.abs(strength) * 0.55);
        double spin = vt * rlen / Math.sqrt(rlen * rlen + rc * rc);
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


    /**
     * 撞到面之后的速度响应：法向按 {@code bounce} 反弹，切向按 {@code scatter} 散开。
     *
     * <p><b>为什么这条是纯函数</b>：碰撞检测必须拿到 {@code Level} 与 {@code AABB}，那是
     * {@link EngineParticle} 的事；而「撞了之后速度变成什么」是纯算术，抽出来才能像
     * {@link #accumulate} 一样直接跑数值判据。两个随机数由调用方传入，也是为了这里不依赖
     * 任何 {@code Random} 实现 —— 测试能固定它复现。
     *
     * <p><b>法向怎么定</b>：{@code n} 指向「粒子所在的那一侧」，即被挡住的方向的反向。
     * 往地面砸（{@code velY < 0}）时 {@code n = (0,1,0)}。
     *
     * <p><b>为什么先判 {@code vn >= 0}</b>：{@code vn = v·n > 0} 表示粒子正在背离这个面。
     * 这时如果照样做反射，会把一个本来要飞走的速度硬拽回来 —— 贴地滑动时会看到粒子
     * 反复被吸在地面上。
     *
     * <p><b>散开的量级</b>：切向随机速度取 {@code scatter * |vn|}，即<b>与入射的法向速度成正比</b>。
     * 常数幅度的散开在慢速落点看着像「被风吹」，在高速落点又完全没有砸开的感觉。
     *
     * <p><b>为什么要 {@code minSlam}</b>：粒子落地后会一直贴着地面，每 tick 都被重力推着
     * 往下走一点点。如果把这种接触也算作撞击，散开就会每 tick 叠一次切向速度 ——
     * 实测 600 颗跑 6 秒，水平散布从基准 2.43 涨到 34.88，看起来是「地面上被持续吹跑」
     * 而不是「砸地四散」。低于门限时按静止接触处理：只吸收法向、不弹不散。
     * 调用方按当前重力算这个门限（静止粒子每 tick 恰好被加上一个 gravityAccel）。
     *
     * @param bounce    法向反弹系数，0 表示完全不弹（贴住），1 表示完全弹性
     * @param scatter   切向散开幅度（相对入射法向速度的倍数），0 表示不散开
     * @param minSlam   多慢算静止接触：{@code |v·n|} 低于它就只吸收法向、不计撞击
     * @param rnd0,rnd1 两个 [0,1) 随机数，决定切平面上的散开方向
     * @return 真正撞击时的 {@code |v·n|}；静止接触或正在背离时返回 0
     */
    static double bounceVelocity(double[] out, double velX, double velY, double velZ,
                                 double nx, double ny, double nz,
                                 double bounce, double scatter, double contactFriction,
                                 double minSlam, float rnd0, float rnd1) {
        double vn = velX * nx + velY * ny + velZ * nz;
        if (vn >= 0.0) {
            // 正在背离这个面 —— 原样透传，也不算撞击。
            out[0] = velX;
            out[1] = velY;
            out[2] = velZ;
            return 0.0;
        }
        double slam = -vn;
        if (slam < minSlam) {
            // 静止接触：吃掉法向分量（不弹），切向按地面摩擦衰减。
            // 不吃法向的话，停在地面上的粒子每 tick 都被算一次撞击，
            // 散开每 tick 叠一次 —— 实测 600 颗 6 秒散布从 2.43 涨到 34.88。
            // 不衰减切向的话，粒子会在平地上滑一分多钟 ——
            // 实测水平跨度 70 秒从 27 格涨到 120 格还没停（全局 drag 0.998 太弱）。
            double keep = 1.0 - contactFriction;
            out[0] = (velX - nx * vn) * keep;
            out[1] = (velY - ny * vn) * keep;
            out[2] = (velZ - nz * vn) * keep;
            return 0.0;
        }
        // 反射：v' = v - (1 + bounce) * (v·n) * n
        double k = (1.0 + bounce) * vn;
        double rx = velX - nx * k;
        double ry = velY - ny * k;
        double rz = velZ - nz * k;
        if (scatter > 0.0) {
            // 切平面上取一组正交基。辅助轴不能与 n 平行，否则叉积退化成零向量。
            double hx = 0.0;
            double hy = 1.0;
            double hz = 0.0;
            if (Math.abs(ny) > 0.9) {
                hx = 1.0;
                hy = 0.0;
            }
            double t1x = hy * nz - hz * ny;
            double t1y = hz * nx - hx * nz;
            double t1z = hx * ny - hy * nx;
            double t1len = Math.sqrt(t1x * t1x + t1y * t1y + t1z * t1z);
            if (t1len > 1.0E-9) {
                t1x /= t1len;
                t1y /= t1len;
                t1z /= t1len;
                double t2x = ny * t1z - nz * t1y;
                double t2y = nz * t1x - nx * t1z;
                double t2z = nx * t1y - ny * t1x;
                double ang = (double) rnd0 * Math.PI * 2.0;
                double ca = Math.cos(ang);
                double sa = Math.sin(ang);
                double mag = scatter * Math.abs(vn);
                rx += (t1x * ca + t2x * sa) * mag;
                ry += (t1y * ca + t2y * sa) * mag;
                rz += (t1z * ca + t2z * sa) * mag;
            }
        }
        out[0] = rx;
        out[1] = ry;
        out[2] = rz;
        return slam;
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
