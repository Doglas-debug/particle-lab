package com.isgk.pc.client.mixin;

import com.isgk.pc.client.IParticle;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleGroup;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * 26.3 把粒子遍历从 {@code ParticleEngine} 搬进了 {@code ParticleGroup}，
 * 所以接管点也必须在 {@code ParticleGroup} 上。
 *
 * <h2>为什么 Redirect 而不是 Inject</h2>
 * 目标只是把一次调用替换成另一次，不需要取消或修改控制流。
 * {@code @Redirect} 能精确命中那一条 {@code INVOKE}，比 {@code @Inject} + {@code ci.cancel()}
 * 少一次栈帧。
 *
 * <h2>为什么打到私有方法上</h2>
 * 26.3 的 {@code tickParticle} 是 {@code ParticleGroup} 的 <b>私有</b>方法，
 * 而 {@code tickParticles()} 只负责迭代并调用它。把 Redirect 挂在
 * {@code tickParticles} 上找不到 {@code Particle.tick()} 这条指令（它在另一个方法里），
 * 所以必须直接指向 {@code tickParticle}。Mixin 对私有方法同样可以注入。
 */
@Mixin(ParticleGroup.class)
public abstract class ParticleGroupMixin {
    @Redirect(
            method = "tickParticle",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/particle/Particle;tick()V")
    )
    private void redirectParticleTick(Particle particle) {
        ((IParticle) particle).customTick();
    }
}
