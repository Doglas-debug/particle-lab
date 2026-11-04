/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.class_703
 *  org.spongepowered.asm.mixin.Mixin
 *  org.spongepowered.asm.mixin.Shadow
 */
package com.isgk.exparticle.mixin;

import com.isgk.exparticle.mixin.IParticleMixin;
import com.isgk.exparticle.util.ClientMessageUtil;
import com.isgk.exparticle.util.IExecutable;
import com.isgk.exparticle.util.IParticle;
import com.isgk.exparticle.util.ParticleStruct;
import net.minecraft.class_703;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(value={class_703.class})
public abstract class ParticleMixin
implements IParticleMixin,
IParticle {
    private IExecutable exe;
    private double step;
    private double centerX;
    private double centerY;
    private double centerZ;
    private boolean customMove;
    private boolean stop;
    private double moveT;
    private double preX;
    private double preY;
    private double preZ;
    private double preVx;
    private double preVy;
    private double preVz;
    @Shadow
    public double field_3874;
    @Shadow
    public double field_3854;
    @Shadow
    public double field_3871;
    @Shadow
    public double field_3852;
    @Shadow
    public double field_3869;
    @Shadow
    public double field_3850;
    @Shadow
    protected float field_3861 = 1.0f;
    @Shadow
    protected float field_3842 = 1.0f;
    @Shadow
    protected float field_3859 = 1.0f;
    @Shadow
    protected float field_3841 = 1.0f;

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

    @Shadow
    public abstract void method_3070();

    @Shadow
    public abstract void method_3069(double var1, double var3, double var5);

    @Shadow
    public abstract void method_3085();

    @Override
    public void customTick() {
        if (this.customMove || this.stop) {
            this.preX = this.field_3874;
            this.preY = this.field_3854;
            this.preZ = this.field_3871;
            this.preVx = this.field_3852;
            this.preVy = this.field_3869;
            this.preVz = this.field_3850;
        }
        this.method_3070();
        if (this.customMove || this.stop) {
            this.field_3874 = this.preX;
            this.field_3854 = this.preY;
            this.field_3871 = this.preZ;
            this.field_3852 = this.preVx;
            this.field_3869 = this.preVy;
            this.field_3850 = this.preVz;
            this.customMove();
        }
    }

    protected void customMove() {
        if (this.customMove && this.exe != null) {
            ParticleStruct data = this.exe.getData();
            if (this.moveT == 0.0) {
                data.vx = this.field_3852;
                data.vy = this.field_3869;
                data.vz = this.field_3850;
                data.cx = this.centerX;
                data.cy = this.centerY;
                data.cz = this.centerZ;
                data.dx = this.field_3874 - this.centerX;
                data.dy = this.field_3854 - this.centerY;
                data.dz = this.field_3871 - this.centerZ;
                data.ddis = Math.sqrt((this.field_3874 - this.centerX) * (this.field_3874 - this.centerX) + (this.field_3854 - this.centerY) * (this.field_3854 - this.centerY) + (this.field_3871 - this.centerZ) * (this.field_3871 - this.centerZ));
                data.ds1 = Math.atan2(this.field_3871 - this.centerZ, this.field_3874 - this.centerX);
                data.ds2 = Math.atan2(this.field_3854 - this.centerY, Math.hypot(this.field_3874 - this.centerX, this.field_3871 - this.centerZ));
                data.cr = this.field_3861;
                data.cg = this.field_3842;
                data.cb = this.field_3859;
                data.alpha = this.field_3841;
            }
            data.x = this.field_3874 - this.centerX;
            data.y = this.field_3854 - this.centerY;
            data.z = this.field_3871 - this.centerZ;
            data.dis = Math.sqrt((this.field_3874 - this.centerX) * (this.field_3874 - this.centerX) + (this.field_3854 - this.centerY) * (this.field_3854 - this.centerY) + (this.field_3871 - this.centerZ) * (this.field_3871 - this.centerZ));
            data.s1 = Math.atan2(this.field_3871 - this.centerZ, this.field_3874 - this.centerX);
            data.s2 = Math.atan2(this.field_3854 - this.centerY, Math.hypot(this.field_3874 - this.centerX, this.field_3871 - this.centerZ));
            data.t = this.moveT;
            this.moveT += this.step;
            try {
                this.exe.invoke();
            }
            catch (RuntimeException e) {
                ClientMessageUtil.addChatMessage(e);
            }
            if (data.destory != 0.0) {
                this.method_3085();
                return;
            }
            this.method_3069(data.vx, data.vy, data.vz);
            this.field_3861 = (float)data.cr;
            this.field_3842 = (float)data.cg;
            this.field_3859 = (float)data.cb;
            this.field_3841 = (float)data.alpha;
        }
    }
}

