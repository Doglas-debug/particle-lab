/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.client.multiplayer.ClientLevel
 *  net.minecraft.client.particle.SimpleAnimatedParticle
 *  net.minecraft.client.particle.TextureSheetParticle
 *  org.spongepowered.asm.mixin.Mixin
 *  org.spongepowered.asm.mixin.injection.At
 *  org.spongepowered.asm.mixin.injection.Inject
 *  org.spongepowered.asm.mixin.injection.callback.CallbackInfo
 *  org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable
 */
package net.hackermdch.exparticle.mixin;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SimpleAnimatedParticle;
import net.minecraft.client.particle.TextureSheetParticle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value={SimpleAnimatedParticle.class})
public abstract class SimpleAnimatedParticleMixin
extends TextureSheetParticle {
    protected SimpleAnimatedParticleMixin(ClientLevel level, double x, double y, double z) {
        super(level, x, y, z);
    }

    @Inject(method={"tick"}, at={@At(value="INVOKE", target="Lnet/minecraft/client/particle/SimpleAnimatedParticle;setAlpha(F)V")}, cancellable=true)
    private void onSetAlpha(CallbackInfo ci) {
        if (this.isManaged()) {
            ci.cancel();
        }
    }

    @Inject(method={"getLightColor"}, at={@At(value="HEAD")}, cancellable=true)
    private void getLightColor(float partialTick, CallbackInfoReturnable<Integer> cir) {
        cir.setReturnValue((Object)super.getLightColor(partialTick));
    }
}

