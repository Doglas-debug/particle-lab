package com.isgk.pc.client.engine;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleRenderType;

/**
 * 自研引擎的粒子对象。第一版故意做得极薄：只存「位置 + 朝向模式 + 自转 + 尺寸 + 颜色」，
 * 不接表达式、不做物理。P2' 要验证的是渲染通道能不能跑通，不是粒子的行为。
 *
 * <p>{@code getGroup()} 返回 {@link EngineParticles#RENDER_TYPE}，这是整条链的开关：
 * {@code ParticleEngine.add} 把它丢进 {@code particlesToAdd}，下一个 tick 用
 * {@code createParticleGroup(RENDER_TYPE)} 建出 {@link EngineParticleGroup}，之后由我们自己接管。
 */
public class EngineParticle extends Particle {

    private final int mode;
    private float roll;
    private float rollSpeed;
    private float size;
    /**
     * 自带颜色，不用父类的 —— {@code Particle} 本身没有颜色字段（rCol/gCol/bCol/alpha 在
     * {@code SingleQuadParticle} 上，是 protected 的），而我们这条渲染路径根本不经过它。
     */
    private float red = 1.0f;
    private float green = 1.0f;
    private float blue = 1.0f;
    private float alpha = 1.0f;

    /**
     * 用 public 的六参构造器：{@code Particle} 还有一个 protected 的三参构造器，
     * 但 protected 的只能在同包或子类构造器里调，public 这个能直接传速度。
     * 速度给 0，位置由我们每 tick 自己推进（第一版干脆让它静止）。
     */
    public EngineParticle(ClientLevel level, double x, double y, double z, int mode) {
        super(level, x, y, z, 0.0, 0.0, 0.0);
        this.mode = mode;
        this.size = 0.06f;
        // 无限寿命：第一次验证要让粒子稳定停在视野里，`Particle.tick` 里 age>=lifetime 会 remove()
        this.lifetime = Integer.MAX_VALUE;
        // 关掉原版的一切运动来源，避免它们干扰我们要观察的外观
        this.gravity = 0.0f;
        this.friction = 1.0f;
        this.hasPhysics = false;
        this.xd = 0.0;
        this.yd = 0.0;
        this.zd = 0.0;
    }

    @Override
    public void tick() {
        // 先让原版 tick 跑（它会 xo=x、age++、按 gravity/friction 动位置、判寿命），
        // 但我们把速度全置 0 且 lifetime 顶到 MAX_VALUE，所以它实际上什么都不做。
        super.tick();
        this.roll += this.rollSpeed;
    }

    @Override
    public ParticleRenderType getGroup() {
        return EngineParticles.RENDER_TYPE;
    }

    public int mode() {
        return this.mode;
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
        this.red = ((argb >> 16) & 0xFF) / 255.0f;
        this.green = ((argb >> 8) & 0xFF) / 255.0f;
        this.blue = (argb & 0xFF) / 255.0f;
        this.alpha = ((argb >> 24) & 0xFF) / 255.0f;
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
}
