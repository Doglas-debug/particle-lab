package com.isgk.pc.client;

import com.isgk.pc.expr.IExecutable;
import java.util.function.Supplier;
import net.minecraft.world.phys.Vec3;

/**
 * 让原版 {@code Particle} 具备"被表达式驱动"的能力。
 *
 * <p>实现方是 {@link com.isgk.pc.client.mixin.ParticleMixin}。这里刻意保持成一个
 * 纯客户端接口：服务端不需要也不应该知道粒子长什么样。
 */
public interface IParticle {
    void setExe(IExecutable exe);

    void setStep(double step);

    double getCenterX();

    void setCenterX(double centerX);

    double getCenterY();

    void setCenterY(double centerY);

    double getCenterZ();

    void setCenterZ(double centerZ);

    void setCustomMove(boolean customMove);

    void setStop(boolean stop);

    /** 先跑一遍原版 tick（含寿命、重力、摩擦），再用表达式接管位置与速度。 */
    void customTick();

    void setManaged(boolean value);

    boolean isManaged();

    double getCustomSize();

    void setCustomSize(double size);

    void setCustomLight(double light);

    void setGravity(float gravity);

    void setFriction(float friction);

    /**
     * 下面这组是 {@code Particle} 里 protected 字段的访问口。
     *
     * <p>为什么不直接在 {@code ParticleRunner} 里读 {@code particle.x}：26.3 的
     * {@code Particle.x/y/z/xd/yd/zd/alpha/age} 全是 protected，同一个包的类能读，
     * 但我们在 {@code com.isgk.pc.client.command} 包里，读不到。
     * 混入类本身继承自 {@code Particle}，所以由它转接一次最省事，也不用反射。
     */
    void setVelocity(double vx, double vy, double vz);

    double getVelocityX();

    double getVelocityY();

    double getVelocityZ();

    /**
     * 按原版 {@code Particle.move} 的语义移动（含碰撞裁剪、{@code stoppedByCollision}、
     * {@code onGround} 更新）。{@code group change parameter} 必须用它而不是直接改坐标，
     * 否则粒子会穿墙、并且和原版的停止判定脱节。
     */
    void moveBy(double dx, double dy, double dz);

    double getPosX();

    double getPosY();

    double getPosZ();

    int getAgeValue();

    /** 颜色与不透明度一起写。{@code Particle} 本身没有 setColor，只有 SingleQuadParticle 有。 */
    void setColorAndAlpha(float red, float green, float blue, float alpha);

    /** 让粒子的运动中心每 tick 跟随一个会移动的目标（比如玩家）。 */
    void setBind(Supplier<Vec3> provider);
}
