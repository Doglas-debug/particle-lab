package com.isgk.pc.client.mixin;

import com.isgk.pc.client.ClientMessages;
import com.isgk.pc.client.IColorAccess;
import com.isgk.pc.client.IParticle;
import com.isgk.pc.expr.IExecutable;
import com.isgk.pc.expr.ParticleStruct;
import java.util.function.Supplier;
import net.minecraft.client.particle.Particle;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 把 {@code Particle} 的运动积分整个换掉。
 *
 * <h2>为什么必须先跑原版 tick 再覆盖回去</h2>
 * 原版 {@code Particle.tick()} 里除了位置更新，还做了三件不能跳过的事：
 * <ul>
 *   <li>{@code age++} 与 {@code age >= lifetime} 的自毁判定 —— 粒子的寿命必须照常流逝，
 *       否则自定义运动的粒子会永远不消失；</li>
 *   <li>重力与摩擦对 {@code xd/yd/zd} 的改写 —— 这一部分会被回滚，等价于"自定义运动不吃原版物理"；</li>
 *   <li>{@code onGround} / {@code stoppedByCollision} 状态位 —— 这些不复位，会从原版 tick 泄漏进来。</li>
 * </ul>
 * 所以顺序固定为：快照位置 → 跑原版 tick → 回滚位置 → 用表达式算出的速度自己移动。
 * 这与模组原版（ExParticle 1.21.1 的 {@code ParticleMixin.customTick}）完全一致。
 */
@Mixin(Particle.class)
public abstract class ParticleMixin implements IParticle, IColorAccess {
    @Unique
    private IExecutable exe;
    @Unique
    private double step;
    @Unique
    private double centerX;
    @Unique
    private double centerY;
    @Unique
    private double centerZ;
    @Unique
    private boolean customMove;
    @Unique
    private boolean stop;
    @Unique
    private double moveT;
    @Unique
    private double preX;
    @Unique
    private double preY;
    @Unique
    private double preZ;
    @Unique
    private double initialX;
    @Unique
    private double initialY;
    @Unique
    private double initialZ;
    @Unique
    private double initialDis;
    @Unique
    private double initialS1;
    @Unique
    private double initialS2;
    @Unique
    private boolean managed;
    @Unique
    private double customSize = Double.NaN;
    @Unique
    private double customLight = Double.NaN;
    @Unique
    private Supplier<Vec3> bindCenter;

    // 1.21.4 的 Particle 把这些字段全降成了 protected（26.x 里 x/y/z/xd/yd/zd/age 还是 public），
    // @Shadow 的可见性必须与被 shadow 的字段一致，否则 Mixin 在 apply 阶段报
    // "Cannot @Shadow public field ... which is protected"。
    @Shadow
    protected double x;
    @Shadow
    protected double y;
    @Shadow
    protected double z;
    @Shadow
    protected double xd;
    @Shadow
    protected double yd;
    @Shadow
    protected double zd;
    @Shadow
    protected int age;
    @Shadow
    protected float gravity;
    @Shadow
    protected float friction;

    // 1.21.4 与 26.3 相反：这四个颜色字段声明在 Particle 上（26.3 在 SingleQuadParticle 上），
    // 所以 IColorAccess 由本混入实现，不再需要 SingleQuadParticleMixin 转一层。
    @Shadow
    protected float rCol;
    @Shadow
    protected float gCol;
    @Shadow
    protected float bCol;
    @Shadow
    protected float alpha;

    @Override
    public float red() {
        return this.rCol;
    }

    @Override
    public float green() {
        return this.gCol;
    }

    @Override
    public float blue() {
        return this.bCol;
    }

    @Override
    public float alphaValue() {
        return this.alpha;
    }

    @Override
    public void writeColor(float red, float green, float blue, float a) {
        this.rCol = red;
        this.gCol = green;
        this.bCol = blue;
        this.alpha = a;
    }

    @Shadow
    public abstract void tick();

    @Shadow
    public abstract void move(double dx, double dy, double dz);

    @Shadow
    public abstract void remove();

    @Shadow
    public abstract void setPos(double x, double y, double z);

    @Override
    public void setExe(IExecutable exe) {
        this.exe = exe;
    }

    @Override
    public void setStep(double step) {
        this.step = step;
    }

    @Override
    public double getCenterX() {
        return this.centerX;
    }

    @Override
    public void setCenterX(double centerX) {
        this.centerX = centerX;
    }

    @Override
    public double getCenterY() {
        return this.centerY;
    }

    @Override
    public void setCenterY(double centerY) {
        this.centerY = centerY;
    }

    @Override
    public double getCenterZ() {
        return this.centerZ;
    }

    @Override
    public void setCenterZ(double centerZ) {
        this.centerZ = centerZ;
    }

    @Override
    public void setCustomMove(boolean customMove) {
        this.customMove = customMove;
    }

    @Override
    public void setStop(boolean stop) {
        this.stop = stop;
    }

    /**
     * 表达式里的 {@code size} 是"相对缩放"。原版模组用 0.125 作为换算系数，
     * 保证同一个 size 值在两个模组里画出同样大的粒子。
     */
    @Override
    public void setCustomSize(double size) {
        this.customSize = size * 0.125;
    }

    @Override
    public double getCustomSize() {
        return this.customSize;
    }

    /**
     * 表达式里的 {@code light} 是 [0,1] 的归一化亮度，原版 {@code getLightColor} 返回的是
     * {@code sky << 20 | block << 4} 的打包整数。这里先量化到 8 位再存，避免同一个
     * 视觉结果因为浮点尾巴被反复触发 setCustomLight。
     */
    @Override
    public void setCustomLight(double light) {
        this.customLight = Double.isNaN(light) ? Double.NaN : (double) ((int) (light * 255.0) & 0xFF) / 255.0;
    }

    @Override
    public void setGravity(float gravity) {
        this.gravity = gravity;
    }

    @Override
    public void setFriction(float friction) {
        this.friction = friction;
    }

    @Override
    public void setManaged(boolean value) {
        this.managed = value;
    }

    @Override
    public boolean isManaged() {
        return this.managed;
    }

    @Override
    public void setBind(Supplier<Vec3> provider) {
        this.bindCenter = provider;
    }

    @Override
    public void setVelocity(double vx, double vy, double vz) {
        this.xd = vx;
        this.yd = vy;
        this.zd = vz;
    }

    @Override
    public double getVelocityX() {
        return this.xd;
    }

    @Override
    public double getVelocityY() {
        return this.yd;
    }

    @Override
    public double getVelocityZ() {
        return this.zd;
    }

    @Override
    public void moveBy(double dx, double dy, double dz) {
        this.move(dx, dy, dz);
    }

    @Override
    public double getPosX() {
        return this.x;
    }

    @Override
    public double getPosY() {
        return this.y;
    }

    @Override
    public double getPosZ() {
        return this.z;
    }

    @Override
    public int getAgeValue() {
        return this.age;
    }

    /**
     * {@code rCol/gCol/bCol/alpha} 在 26.3 里声明在 {@code SingleQuadParticle} 上，
     * 不是 {@code Particle} 上 —— 所以这里不能直接 @Shadow 后赋值。
     *
     * <p>先试 {@code SingleQuadParticle}（绝大多数要用的粒子都是它），
     * 不是的话退化成"只改颜色、不透明度忽略"：{@code setColor} 在那边是 public，
     * 而 {@code setAlpha} 是 protected，得靠混入。若两者都拿不到，就安静地什么都不做 ——
     * 让粒子出来但不改色，比抛异常中断整个指令好。
     */
    @Override
    public void setColorAndAlpha(float red, float green, float blue, float a) {
        IColorAccess color = this.colorAccess();
        if (color != null) {
            color.writeColor(red, green, blue, a);
        }
    }

    /** 颜色只在 {@code SingleQuadParticle} 这一层存在；不是它就没有颜色可改。 */
    @Unique
    private IColorAccess colorAccess() {
        return this instanceof IColorAccess access ? access : null;
    }

    @Override
    public void customTick() {
        this.preX = this.x;
        this.preY = this.y;
        this.preZ = this.z;
        this.tick();
        if (this.stop) {
            this.setPos(this.preX, this.preY, this.preZ);
        }
        this.customMove();
    }

    @Unique
    private void customMove() {
        if (!this.customMove || this.exe == null) {
            return;
        }
        ParticleStruct data = this.exe.getData();
        if (this.moveT == 0.0) {
            // 只在第一 tick 记录：中心点、相对位移、极坐标初值。
            // 后续 tick 用这些"出生时"的量，是为了让表达式里的 dx/dy/dz/ds1/ds2/ddis
            // 表示"相对出生位置"而不是"相对上一帧"——后者会随运动自激。
            data.cx = this.centerX;
            data.cy = this.centerY;
            data.cz = this.centerZ;
            this.initialX = this.x - this.centerX;
            this.initialY = this.y - this.centerY;
            this.initialZ = this.z - this.centerZ;
            this.initialDis = Math.sqrt(this.initialX * this.initialX
                    + this.initialY * this.initialY
                    + this.initialZ * this.initialZ);
            this.initialS1 = Math.atan2(this.initialZ, this.initialX);
            this.initialS2 = Math.atan2(this.initialY, Math.hypot(this.initialX, this.initialZ));
        }
        data.vx = this.xd;
        data.vy = this.yd;
        data.vz = this.zd;
        data.x = this.x - this.centerX;
        data.y = this.y - this.centerY;
        data.z = this.z - this.centerZ;
        data.dx = this.initialX;
        data.dy = this.initialY;
        data.dz = this.initialZ;
        data.ddis = this.initialDis;
        data.ds1 = this.initialS1;
        data.ds2 = this.initialS2;
        data.size = this.customSize;
        IColorAccess color = this.colorAccess();
        if (color != null) {
            data.cr = color.red();
            data.cg = color.green();
            data.cb = color.blue();
            data.alpha = color.alphaValue();
        } else {
            data.cr = 1.0;
            data.cg = 1.0;
            data.cb = 1.0;
            data.alpha = 1.0;
        }
        data.light = this.customLight;
        data.dis = Math.sqrt(data.x * data.x + data.y * data.y + data.z * data.z);
        data.s1 = Math.atan2(data.z, data.x);
        data.s2 = Math.atan2(data.y, Math.hypot(data.x, data.z));
        data.t = this.moveT;
        this.moveT += this.step;

        try {
            this.exe.invoke();
        } catch (RuntimeException e) {
            // 表达式在运行期炸了（除零、数组越界……）。让这个粒子消失，而不是让整个客户端崩掉。
            ClientMessages.error(e);
            this.remove();
            return;
        }

        if (data.destroy != 0.0) {
            this.remove();
            return;
        }
        if (!Double.isNaN(data.size) && data.size != this.customSize) {
            this.setCustomSize(data.size);
        }
        if (!Double.isNaN(data.light) && data.light != this.customLight) {
            this.setCustomLight(data.light);
        }
        if (this.bindCenter != null) {
            Vec3 next = this.bindCenter.get();
            data.vx = nanToZero(data.vx) + (next.x - this.centerX);
            data.vy = nanToZero(data.vy) + (next.y - this.centerY);
            data.vz = nanToZero(data.vz) + (next.z - this.centerZ);
            this.centerX = next.x;
            this.centerY = next.y;
            this.centerZ = next.z;
            data.cx = this.centerX;
            data.cy = this.centerY;
            data.cz = this.centerZ;
        }
        // 三个速度分量全是 NaN 时说明表达式根本没给出速度（比如只写了颜色），
        // 此时不动比"按 0 移动"更接近原意——原版模组就是这么判的。
        if (!(Double.isNaN(data.vx) && Double.isNaN(data.vy) && Double.isNaN(data.vz))) {
            this.setPos(this.preX, this.preY, this.preZ);
            this.move(nanToZero(data.vx), nanToZero(data.vy), nanToZero(data.vz));
        }
        if (color != null) {
            color.writeColor((float) data.cr, (float) data.cg, (float) data.cb, (float) data.alpha);
        }
    }

    @Unique
    private static double nanToZero(double value) {
        return Double.isNaN(value) ? 0.0 : value;
    }

    /**
     * 表达式能改 {@code light}，但原版光照是渲染期从世界采样出来的，没有 setter。
     * 只能在取光照值时拦一道。打包格式与 {@code LevelRenderer} 一致：
     * 高 20 位是天空光，低 4 位以上是方块光。
     */
    @Inject(method = "getLightColor", at = @At("HEAD"), cancellable = true)
    protected void onGetLightColor(float partialTick, CallbackInfoReturnable<Integer> cir) {
        double custom = this.customLight;
        if (!Double.isNaN(custom)) {
            int block = (int) (custom * 15.0);
            int sky = (int) (custom * 15.0);
            cir.setReturnValue(sky << 20 | block << 4);
        }
    }
}
