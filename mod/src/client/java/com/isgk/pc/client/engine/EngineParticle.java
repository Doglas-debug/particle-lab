package com.isgk.pc.client.engine;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleRenderType;

/**
 * 自研引擎的粒子对象。薄而全：位置 + 朝向模式 + 自转 + 尺寸 + 颜色 + UV + 光照策略，
 * 不接表达式、不做物理 —— P2″ 要验证的是「数据能不能原样喂进原版粒子管线」。
 *
 * <p>{@code getGroup()} 返回 {@link EngineParticles#RENDER_TYPE}，这是整条链的开关：
 * {@code ParticleEngine.add} 把它丢进 {@code particlesToAdd}，下一个 tick 用
 * {@code createParticleGroup(RENDER_TYPE)} 建出 {@link EngineParticleGroup}，之后由我们自己接管。
 *
 * <p><b>为什么这些字段不直接加在 {@code SingleQuadParticle} 上</b>：那个类的 {@code quadSize}
 * 是单个 float、{@code FacingCameraMode} 只有两个常量、颜色与光照都有各自的写入口径。
 * 在本类里全部平铺成独立字段，{@link EngineParticleRenderState} 每帧一次性翻译成
 * {@code QuadParticleRenderState.add} 的参数，中间不做任何推断。
 */
public class EngineParticle extends Particle {

    /** 拖影最多保留几段历史位置。比这更长的尾巴在 20 tick 的尺度上已经没有信息量。 */
    public static final int TRAIL_MAX = 4;

    private final double[] trailX = new double[TRAIL_MAX];
    private final double[] trailY = new double[TRAIL_MAX];
    private final double[] trailZ = new double[TRAIL_MAX];
    private int trailCount = 0;

    private final int mode;
    private float roll;
    private float rollSpeed;
    private float size;

    /**
     * 自带颜色，不用父类的 —— {@code Particle} 本身没有颜色字段（rCol/gCol/bCol/alpha 在
     * {@code SingleQuadParticle} 上，是 protected 的），而我们的渲染路径直接用 ARGB 打包值。
     */
    private float red = 1.0f;
    private float green = 1.0f;
    private float blue = 1.0f;
    private float alpha = 1.0f;

    /**
     * 已经打包好的 ARGB，{@link #setColor(int)} 时算一次。
     *
     * <p>{@code QuadParticleRenderState.add} 收的就是一个 int，每帧每颗再打包一次
     * 是几十万次浮点乘加，而颜色在两帧之间通常完全不变 —— 存一份比每帧重算便宜。
     */
    private int packed = 0xFFFFFFFF;

    /** 图集上的 UV 矩形。原版每颗 quad 都是同一个 sprite，我们保留逐颗独立。 */
    private float u0 = 0.0f;
    private float u1 = 1.0f;
    private float v0 = 0.0f;
    private float v1 = 1.0f;

    /** 跟随世界光照：交给父类按位置查光照图。 */
    public static final int LIGHT_WORLD = 0;
    /** 自发光：永远写满亮度 {@code 0xF000F0}，不受时间/位置/阴影影响。 */
    public static final int LIGHT_FULL = 1;
    private static final int FULL_BRIGHT = 0xF000F0;

    private int lightMode = LIGHT_WORLD;

    /**
     * 用 public 的六参构造器：{@code Particle} 还有一个 protected 的三参构造器，
     * 但 protected 的只能在同包或子类构造器里调，public 这个能直接传速度。
     * 速度给 0，位置由我们每 tick 自己推进（这一版干脆让它静止）。
     */
    public EngineParticle(ClientLevel level, double x, double y, double z, int mode) {
        super(level, x, y, z, 0.0, 0.0, 0.0);
        this.mode = mode;
        this.size = 0.06f;
        // 无限寿命：验证要给粒子稳定停在视野里，`Particle.tick` 里 age>=lifetime 会 remove()
        this.lifetime = Integer.MAX_VALUE;
        // 关掉原版的一切运动来源，避免它们干扰我们要观察的外观
        this.gravity = 0.0f;
        this.friction = 1.0f;
        this.hasPhysics = false;
        this.xd = 0.0;
        this.yd = 0.0;
        this.zd = 0.0;
    }

    /** 呼吸：绕中心点的归一化方向，长度 1。{x,y,z} 与 {@link #shellRadius} 一起决定位置。 */
    private double dirX;
    private double dirY;
    private double dirZ;
    private double shellRadius;
    private float phase;
    private float breatheAmplitude;
    private float breatheSpeed;

    /**
     * 让粒子绕 {@code center} 呼吸：位置 = center + dir * radius * (1 + amp*sin(age*speed + phase))。
     *
     * <p>每颗粒子有各自的 phase，所以整颗球不是整体缩放，而是各处此起彼伏地涌动 ——
     * 这是「一堆静止珠子」和「一团活的光」之间的差别。原版粒子做不到这一点：它只有一个
     * 全局的 quadSize，改不了每颗各自的尺寸/位置。
     */
    public void setOrbit(double centerX, double centerY, double centerZ,
                         double dirX, double dirY, double dirZ,
                         double radius, float phase, float amplitude, float speed) {
        this.orbitCenterX = centerX;
        this.orbitCenterY = centerY;
        this.orbitCenterZ = centerZ;
        this.dirX = dirX;
        this.dirY = dirY;
        this.dirZ = dirZ;
        this.shellRadius = radius;
        this.phase = phase;
        this.breatheAmplitude = amplitude;
        this.breatheSpeed = speed;
        this.hasOrbit = true;
    }

    private double orbitCenterX;
    private double orbitCenterY;
    private double orbitCenterZ;

    /** 绕 Y 轴公转：位置 = center + (cos(angle)*radius, height, sin(angle)*radius)。 */
    private boolean spinning;
    private double spinCenterX;
    private double spinCenterY;
    private double spinCenterZ;
    private double spinRadius;
    private double spinAngle;
    private double spinSpeed;
    private double spinHeight;
    // 公转所在平面的两个基向量。默认 u=(1,0,0)、v=(0,0,1) 是水平圆环；
    // 环带要"正对镜头"就必须能换基，否则站在地面平视时它是侧着的一条线，等于看不见。
    private double spinUX = 1.0;
    private double spinUY = 0.0;
    private double spinUZ = 0.0;
    private double spinVX = 0.0;
    private double spinVY = 0.0;
    private double spinVZ = 1.0;
    private float pulseAmp;
    private float pulseSpeed;
    /** setOrbit 是否设过；没设过就不该每 tick 去算半径。 */
    private boolean hasOrbit;
    private float pulsePhase;

    /**
     * 让粒子绕 {@code center} 以恒定角速度公转，竖直偏移固定。
     *
     * <p>这是原版给不了的第二件事：原版粒子只有一条直线速度，做圆周运动得每 tick 在表达式里
     * 自己算 sine/cosine。这里把「半径 + 相位 + 角速度 + 高度」存成四个数，每 tick 只做一次
     * 旋转，环带、星云、螺旋臂全都由它搭出来。
     */
    /** 设定公转平面的两个基向量（会被归一化，正交性由调用方保证）。 */
    public void setSpinBasis(double ux, double uy, double uz, double vx, double vy, double vz) {
        double lu = Math.sqrt(ux * ux + uy * uy + uz * uz);
        if (lu > 1.0E-9) {
            this.spinUX = ux / lu;
            this.spinUY = uy / lu;
            this.spinUZ = uz / lu;
        }
        double lv = Math.sqrt(vx * vx + vy * vy + vz * vz);
        if (lv > 1.0E-9) {
            this.spinVX = vx / lv;
            this.spinVY = vy / lv;
            this.spinVZ = vz / lv;
        }
    }

    public void setSpin(double centerX, double centerY, double centerZ,
                        double radius, double angle, double speed, double height) {
        this.spinning = true;
        this.spinCenterX = centerX;
        this.spinCenterY = centerY;
        this.spinCenterZ = centerZ;
        this.spinRadius = radius;
        this.spinAngle = angle;
        this.spinSpeed = speed;
        this.spinHeight = height;
        this.applySpin();
    }

    private void applySpin() {
        double radius = this.spinRadius;
        if (this.pulseAmp > 0.0f) {
            // 相位沿角度错开 = 一圈波纹在形状上跑，而不是整个形状一起胀缩
            double wave = Math.sin(this.age * (double) this.pulseSpeed + this.pulsePhase);
            radius *= 1.0 + (double) this.pulseAmp * wave;
        }
        double c = Math.cos(this.spinAngle) * radius;
        double s = Math.sin(this.spinAngle) * radius;
        this.setPos(this.spinCenterX + this.spinUX * c + this.spinVX * s,
                this.spinCenterY + this.spinUY * c + this.spinVY * s + this.spinHeight,
                this.spinCenterZ + this.spinUZ * c + this.spinVZ * s);
    }

    /** 给公转加脉动：半径按正弦起伏，相位由形状自己给，做出「波纹一圈圈跑」的感觉。 */
    public void setPulse(float amplitude, float speed, float phase) {
        this.pulseAmp = amplitude;
        this.pulseSpeed = speed;
        this.pulsePhase = phase;
    }

    /** 公转是否启用，渲染端据此判断形状中心。 */
    public boolean isSpinning() {
        return this.spinning;
    }

    /**
     * 原版在这个类上是走不通的：{@code ParticleGroupMixin} 把
     * {@code ParticleGroup.tickParticle} 里那次 {@code Particle.tick()} 换成了
     * {@code IParticle.customTick()}，而所有粒子都被 {@code ParticleMixin} 补上了这个接口。
     * 于是 {@link #tick()} 对自研粒子<b>根本不会被调用</b> —— 运动逻辑写在那里等于没写。
     * 这里转一手，保证每 tick 走的还是本类的那套位置更新。
     */
    public void customTick() {
        this.pushTrail();
        this.tick();
    }

    /**
     * 把当前世界坐标压进拖影历史。
     *
     * <p>在 {@link #tick()} 之前记录，所以 {@code trail(0)} 就是这一帧开始时粒子所在处，
     * 和渲染用的插值位置只差一个 tick，用来做 1~4 tick 的短尾足够了。
     */
    private void pushTrail() {
        for (int i = TRAIL_MAX - 1; i > 0; i--) {
            this.trailX[i] = this.trailX[i - 1];
            this.trailY[i] = this.trailY[i - 1];
            this.trailZ[i] = this.trailZ[i - 1];
        }
        this.trailX[0] = this.xPos();
        this.trailY[0] = this.yPos();
        this.trailZ[0] = this.zPos();
        if (this.trailCount < TRAIL_MAX) {
            this.trailCount++;
        }
    }

    /** 目前攒了几段历史位置（刚生成时是 0，之后每 tick 加一，封顶 {@link #TRAIL_MAX}）。 */
    public int trailCount() {
        return this.trailCount;
    }

    public double trailX(int index) {
        return this.trailX[clampTrail(index)];
    }

    public double trailY(int index) {
        return this.trailY[clampTrail(index)];
    }

    public double trailZ(int index) {
        return this.trailZ[clampTrail(index)];
    }

    private static int clampTrail(int index) {
        return Math.max(0, Math.min(TRAIL_MAX - 1, index));
    }

    @Override
    public void tick() {
        // 先让原版 tick 跑（它会 xo=x、age++、按 gravity/friction 动位置、判寿命），
        // 但我们把速度全置 0 且 lifetime 顶到 MAX_VALUE，所以它实际上什么都不做。
        super.tick();
        this.roll += this.rollSpeed;
        if (this.spinning) {
            this.spinAngle += this.spinSpeed;
            this.applySpin();
        } else if (this.hasOrbit) {
            // 呼吸与脉动共用一条半径：呼吸是"整壳一起进出"，脉动是"每颗按自己的相位胀缩"。
            // 两者都没有时不做任何位置写入（否则每 tick 白算一次，还会跟服务端位置打架）。
            double scale = 1.0;
            if (this.breatheAmplitude > 0.0f) {
                scale += (double) this.breatheAmplitude
                        * Math.sin(this.age * (double) this.breatheSpeed + (double) this.phase);
            }
            if (this.pulseAmp > 0.0f) {
                scale += (double) this.pulseAmp
                        * Math.sin(this.age * (double) this.pulseSpeed + (double) this.pulsePhase);
            }
            if (scale != 1.0) {
                double r = this.shellRadius * scale;
                this.setPos(this.orbitCenterX + this.dirX * r,
                        this.orbitCenterY + this.dirY * r,
                        this.orbitCenterZ + this.dirZ * r);
            }
        }
    }

    @Override
    public ParticleRenderType getGroup() {
        return EngineParticles.RENDER_TYPE;
    }

    /**
     * 光照图坐标。
     *
     * <p>覆盖父类只有一个目的：让粒子能选「自发光」。原版所有 quad 粒子都必须跟着环境光照走
     * （{@code getLightCoords} 按世界位置查光照图），所以自发光效果只能靠实体/方块模型做；
     * 而我们在 {@code 0xF000F0} 这条路上顺手拿到了它。
     *
     * <p>注意：这是**参数级**的自发光，不影响阴影投射 —— 粒子在 Iris 的 shadow pass 里
     * 仍然按 {@code SHADOW_PARTICLES} 程序投影。要真正不投影得改 ShadowRenderer。
     */
    @Override
    public int getLightCoords(float partialTickTime) {
        return this.lightMode == LIGHT_FULL ? FULL_BRIGHT : super.getLightCoords(partialTickTime);
    }

    public int mode() {
        return this.mode;
    }

    /**
     * 是否设过绕心轨道（{@link #setOrbit}）。渲染端用它判断能不能拿到"形状中心"，
     * 拿不到就不做深度补偿。
     */
    public boolean hasOrbit() {
        return this.shellRadius > 0.0;
    }

    public double orbitCenterX() {
        return this.orbitCenterX;
    }

    public double orbitCenterY() {
        return this.orbitCenterY;
    }

    public double orbitCenterZ() {
        return this.orbitCenterZ;
    }

    public float roll() {
        return this.roll;
    }

    public void setRollSpeed(float rollSpeed) {
        this.rollSpeed = rollSpeed;
    }

    public float size() {
        return this.size;
    }

    public void setSize(float size) {
        this.size = size;
    }

    public void setColor(int argb) {
        this.packed = argb;
        this.red = ((argb >> 16) & 0xFF) / 255.0f;
        this.green = ((argb >> 8) & 0xFF) / 255.0f;
        this.blue = (argb & 0xFF) / 255.0f;
        this.alpha = ((argb >> 24) & 0xFF) / 255.0f;
    }

    public int argb() {
        return this.packed;
    }

    public float red() {
        return this.red;
    }

    public float green() {
        return this.green;
    }

    public float blue() {
        return this.blue;
    }

    public float alphaValue() {
        return this.alpha;
    }

    public void setUv(float u0, float u1, float v0, float v1) {
        this.u0 = u0;
        this.u1 = u1;
        this.v0 = v0;
        this.v1 = v1;
    }

    public float u0() {
        return this.u0;
    }

    public float u1() {
        return this.u1;
    }

    public float v0() {
        return this.v0;
    }

    public float v1() {
        return this.v1;
    }

    public void setLightMode(int lightMode) {
        this.lightMode = lightMode;
    }

    public int lightMode() {
        return this.lightMode;
    }

    /**
     * 当前坐标的只读访问器。
     *
     * <p>父类把 x/y/z 声明成 protected，而 {@link EngineParticleGroup} 不是 Particle 的子类，
     * 跨包也访问不到。这里显式暴露三个 getter，比在组里调 {@code lerpX(1.0f)} 少一次插值算术。
     */
    public double xPos() {
        return this.x;
    }

    public double yPos() {
        return this.y;
    }

    public double zPos() {
        return this.z;
    }

    /** 供渲染状态读取插值后的位置：26.3 的渲染是「模拟 20Hz + 渲染插值」。 */
    public double lerpX(float partialTickTime) {
        return this.xo + (this.x - this.xo) * partialTickTime;
    }

    public double lerpY(float partialTickTime) {
        return this.yo + (this.y - this.yo) * partialTickTime;
    }

    public double lerpZ(float partialTickTime) {
        return this.zo + (this.z - this.zo) * partialTickTime;
    }

    /** 到某点的距离平方。深度排序只比大小，省一次开方。 */
    public double squaredDistanceTo(net.minecraft.world.phys.Vec3 point) {
        double dx = this.x - point.x;
        double dy = this.y - point.y;
        double dz = this.z - point.z;
        return dx * dx + dy * dy + dz * dz;
    }
}