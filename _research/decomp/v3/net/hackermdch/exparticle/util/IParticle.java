/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.world.phys.Vec3
 */
package net.hackermdch.exparticle.util;

import java.util.function.Supplier;
import net.hackermdch.exparticle.util.IExecutable;
import net.minecraft.world.phys.Vec3;

public interface IParticle {
    public void setExe(IExecutable var1);

    public void setStep(double var1);

    public double getCenterX();

    public void setCenterX(double var1);

    public double getCenterY();

    public void setCenterY(double var1);

    public double getCenterZ();

    public void setCenterZ(double var1);

    public void setCustomMove(boolean var1);

    public void setStop(boolean var1);

    public void customTick();

    public void setManaged(boolean var1);

    public boolean isManaged();

    public double getCustomSize();

    public void setCustomSize(double var1);

    public void setCustomLight(double var1);

    public void setGravity(float var1);

    public void setFriction(float var1);

    public void setBind(Supplier<Vec3> var1);
}

