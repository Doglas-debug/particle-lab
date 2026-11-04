/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.client.particle.SingleQuadParticle
 *  org.spongepowered.asm.mixin.Mixin
 *  org.spongepowered.asm.mixin.injection.At
 *  org.spongepowered.asm.mixin.injection.Inject
 *  org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable
 */
package net.hackermdch.exparticle.mixin;

import net.hackermdch.exparticle.util.IParticle;
import net.minecraft.client.particle.SingleQuadParticle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value={SingleQuadParticle.class})
public abstract class SingleQuadParticleMixin
implements IParticle {
    @Inject(method={"getQuadSize"}, at={@At(value="HEAD")}, cancellable=true)
    private void onGetQuadSize(float scaleFactor, CallbackInfoReturnable<Float> cir) {
        double custom = this.getCustomSize();
        if (!Double.isNaN(custom)) {
            cir.setReturnValue((Object)Float.valueOf((float)custom));
        }
    }
}

