/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.client.particle.Particle
 *  net.minecraft.world.phys.Vec3
 *  org.spongepowered.asm.mixin.Mixin
 *  org.spongepowered.asm.mixin.Shadow
 *  org.spongepowered.asm.mixin.Unique
 *  org.spongepowered.asm.mixin.injection.At
 *  org.spongepowered.asm.mixin.injection.Inject
 *  org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable
 */
package net.hackermdch.exparticle.mixin;

import java.util.function.Supplier;
import net.hackermdch.exparticle.util.ClientMessageUtil;
import net.hackermdch.exparticle.util.IExecutable;
import net.hackermdch.exparticle.util.IParticle;
import net.hackermdch.exparticle.util.ParticleStruct;
import net.minecraft.client.particle.Particle;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value={Particle.class})
public abstract class ParticleMixin
implements IParticle {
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
    @Shadow
    public double x;
    @Shadow
    public double y;
    @Shadow
    public double z;
    @Shadow
    public double xd;
    @Shadow
    public double yd;
    @Shadow
    public double zd;
    @Shadow
    public float rCol = 1.0f;
    @Shadow
    public float gCol = 1.0f;
    @Shadow
    public float bCol = 1.0f;
    @Shadow
    public float alpha = 1.0f;
    @Shadow
    protected float gravity;
    @Shadow
    protected float friction;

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

    @Override
    public void setCustomSize(double size) {
        this.customSize = size * 0.125;
    }

    @Override
    public double getCustomSize() {
        return this.customSize;
    }

    @Override
    public void setCustomLight(double light) {
        this.customLight = Double.isNaN(light) ? Double.NaN : (double)((int)(light * 255.0) & 0xFF) / 255.0;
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
    protected void customMove() {
        if (this.customMove && this.exe != null) {
            ParticleStruct data = this.exe.getData();
            if (this.moveT == 0.0) {
                data.cx = this.centerX;
                data.cy = this.centerY;
                data.cz = this.centerZ;
                this.initialX = this.x - this.centerX;
                this.initialY = this.y - this.centerY;
                this.initialZ = this.z - this.centerZ;
                this.initialDis = Math.sqrt((this.x - this.centerX) * (this.x - this.centerX) + (this.y - this.centerY) * (this.y - this.centerY) + (this.z - this.centerZ) * (this.z - this.centerZ));
                this.initialS1 = Math.atan2(this.z - this.centerZ, this.x - this.centerX);
                this.initialS2 = Math.atan2(this.y - this.centerY, Math.hypot(this.x - this.centerX, this.z - this.centerZ));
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
            data.cr = this.rCol;
            data.cg = this.gCol;
            data.cb = this.bCol;
            data.alpha = this.alpha;
            data.light = this.customLight;
            data.dis = Math.sqrt((this.x - this.centerX) * (this.x - this.centerX) + (this.y - this.centerY) * (this.y - this.centerY) + (this.z - this.centerZ) * (this.z - this.centerZ));
            data.s1 = Math.atan2(this.z - this.centerZ, this.x - this.centerX);
            data.s2 = Math.atan2(this.y - this.centerY, Math.hypot(this.x - this.centerX, this.z - this.centerZ));
            data.t = this.moveT;
            this.moveT += this.step;
            try {
                this.exe.invoke();
            }
            catch (RuntimeException e) {
                ClientMessageUtil.addChatMessage(e);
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
                Vec3 nc = this.bindCenter.get();
                Vec3 dis = nc.subtract(this.centerX, this.centerY, this.centerZ);
                data.vx = this.nanToZero(data.vx) + dis.x;
                data.vy = this.nanToZero(data.vy) + dis.y;
                data.vz = this.nanToZero(data.vz) + dis.z;
                this.centerX = nc.x;
                this.centerY = nc.y;
                this.centerZ = nc.z;
                data.cx = this.centerX;
                data.cy = this.centerY;
                data.cz = this.centerZ;
            }
            if (!(Double.isNaN(data.vx) && Double.isNaN(data.vy) && Double.isNaN(data.vz))) {
                this.setPos(this.preX, this.preY, this.preZ);
                data.vx = this.nanToZero(data.vx);
                data.vy = this.nanToZero(data.vy);
                data.vz = this.nanToZero(data.vz);
                this.move(data.vx, data.vy, data.vz);
            }
            this.rCol = (float)data.cr;
            this.gCol = (float)data.cg;
            this.bCol = (float)data.cb;
            this.alpha = (float)data.alpha;
        }
    }

    @Override
    public void setManaged(boolean val) {
        this.managed = val;
    }

    @Override
    public boolean isManaged() {
        return this.managed;
    }

    @Override
    public void setBind(Supplier<Vec3> provider) {
        this.bindCenter = provider;
    }

    @Unique
    private double nanToZero(double num) {
        return !Double.isNaN(num) ? num : 0.0;
    }

    @Inject(method={"getLightColor"}, at={@At(value="HEAD")}, cancellable=true)
    protected void onGetLightColor(float partialTick, CallbackInfoReturnable<Integer> cir) {
        double custom = this.customLight;
        if (!Double.isNaN(custom)) {
            int block = (int)(custom * 15.0);
            int sky = (int)(custom * 15.0);
            cir.setReturnValue((Object)(sky << 20 | block << 4));
        }
    }

    @Shadow
    public abstract void tick();

    @Shadow
    public abstract void move(double var1, double var3, double var5);

    @Shadow
    public abstract void remove();

    @Shadow
    public abstract void setPos(double var1, double var3, double var5);
}

