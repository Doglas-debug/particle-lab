/*
 * Decompiled with CFR 0.152.
 */
package com.isgk.exparticle.util;

import com.isgk.exparticle.util.IExecutable;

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
}

