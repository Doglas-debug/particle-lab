package com.isgk.pc.client.mixin;

import com.isgk.pc.client.IColorAccess;
import com.isgk.pc.client.IParticle;
import net.minecraft.client.particle.SingleQuadParticle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 把 {@code SingleQuadParticle} 的四个颜色字段暴露给本模组。
 *
 * <p>为什么要单独一个混入：26.3 的颜色字段不在 {@code Particle} 上，而在这一层，
 * 且是 {@code protected} —— {@code ParticleMixin} 从 {@code Particle} 里拿不到它们。
 *
 * <p>{@code @Shadow} 只能在本混入自己的方法里用，所以这里把读写各包一层，
 * 由 {@link IColorAccess} 转给 {@code ParticleMixin}。
 *
 * <p>另外接管 {@code getQuadSize}：表达式里的 {@code size} 写回
 * {@code ParticleMixin.customSize}，但原版渲染只读 {@code quadSize} 字段，
 * 没有 setter 也没有中间层。不在这里拦一道，{@code size=} 就完全不生效。
 */
@Mixin(SingleQuadParticle.class)
public abstract class SingleQuadParticleMixin implements IColorAccess {
    @Shadow
    protected float rCol;
    @Shadow
    protected float gCol;
    @Shadow
    protected float bCol;
    @Shadow
    protected float alpha;

    @Shadow
    protected abstract void setAlpha(float alpha);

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
