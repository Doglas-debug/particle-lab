/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.class_702
 *  net.minecraft.class_703
 *  org.spongepowered.asm.mixin.Mixin
 *  org.spongepowered.asm.mixin.injection.At
 *  org.spongepowered.asm.mixin.injection.Constant
 *  org.spongepowered.asm.mixin.injection.ModifyArg
 *  org.spongepowered.asm.mixin.injection.ModifyConstant
 *  org.spongepowered.asm.mixin.injection.Redirect
 */
package com.isgk.exparticle.mixin;

import com.isgk.exparticle.ExParticleConfig;
import com.isgk.exparticle.util.IParticle;
import net.minecraft.class_702;
import net.minecraft.class_703;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value={class_702.class})
public abstract class ParticleManagerMixin {
    @Redirect(method={"tickParticle(Lnet/minecraft/client/particle/Particle;)V"}, at=@At(value="INVOKE", target="net.minecraft.client.particle.Particle.tick()V"))
    private void redirectTickParticle(class_703 particle) {
        ((IParticle)particle).customTick();
    }

    @ModifyArg(method={"method_18125"}, at=@At(value="INVOKE", target="com.google.common.collect.EvictingQueue.create(I)Lcom/google/common/collect/EvictingQueue;", remap=false))
    private static int modifyArgTick(int maxParticleCount) {
        return ExParticleConfig.config.maxParticleCount;
    }

    @ModifyConstant(method={"tickParticles"}, constant={@Constant(longValue=20L)}, require=0)
    private long modifyConstantTickParticles(long limitTime) {
        return ExParticleConfig.config.maxParticleTickMillis;
    }
}

