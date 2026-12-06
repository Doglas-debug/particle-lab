package com.isgk.pc.client.mixin;

import com.isgk.pc.client.IParticle;
import net.minecraft.client.particle.SingleQuadParticle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 接管 {@code SingleQuadParticle.getQuadSize}：表达式里的 {@code size} 写回
 * {@code ParticleMixin.customSize}，但原版渲染只读 {@code quadSize} 字段，
 * 没有 setter 也没有中间层。不在这里拦一道，{@code size=} 就完全不生效。
 *
 * <p>1.21.4 起颜色字段 {@code rCol/gCol/bCol/alpha} 声明在 {@code Particle} 上，
 * 已由 {@code ParticleMixin} 直接 shadow —— 本混入只剩这一个职责。
 */
@Mixin(SingleQuadParticle.class)
public abstract class SingleQuadParticleMixin {
    @Inject(method = "getQuadSize", at = @At("HEAD"), cancellable = true)
    protected void onGetQuadSize(float partialTick, CallbackInfoReturnable<Float> cir) {
        if (this instanceof IParticle particle) {
            double custom = particle.getCustomSize();
            if (!Double.isNaN(custom)) {
                cir.setReturnValue((float) custom);
            }
        }
    }
}
