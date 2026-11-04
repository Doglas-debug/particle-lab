/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.class_703
 *  org.spongepowered.asm.mixin.Mixin
 *  org.spongepowered.asm.mixin.gen.Accessor
 */
package com.isgk.exparticle.mixin;

import net.minecraft.class_703;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value={class_703.class})
public interface IParticleMixin {
    @Accessor
    public double getX();

    @Accessor
    public double getY();

    @Accessor
    public double getZ();

    @Accessor
    public double getVelocityX();

    @Accessor
    public void setVelocityX(double var1);

    @Accessor
    public double getVelocityY();

    @Accessor
    public void setVelocityY(double var1);

    @Accessor
    public double getVelocityZ();

    @Accessor
    public void setVelocityZ(double var1);

    @Accessor
    public int getAge();

    @Accessor
    public float getColorRed();

    @Accessor
    public float getColorGreen();

    @Accessor
    public float getColorBlue();

    @Accessor
    public float getColorAlpha();

    @Accessor(value="colorAlpha")
    public void setAlpha(float var1);
}

