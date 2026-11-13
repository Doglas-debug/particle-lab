package com.isgk.pc.client.mixin;

import com.isgk.pc.client.IParticle;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleGroup;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import com.isgk.pc.client.ParticleCap;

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

    /**
     * 放开每组的粒子数上限。
     *
     * <h2>为什么是 Redirect 而不是 Inject</h2>
     * {@code add} 的判定是「{@code particles.size()} 和两个立即数比大小」，
     * 即 {@code getfield particles} 之后紧跟 {@code invokeinterface Queue.size()}。
     * 用 Redirect 把那次 {@code size()} 调用换掉，判定逻辑一个字都不用碰，
     * 12288 起的二次衰减也自动跟着等比例移动。
     *
     * <h2>为什么返回值还能当容量用</h2>
     * 见 {@link ParticleCap#scaleForVanilla}：把真实的 size 缩放成原版眼里该有的数字。
     * 没开的时候 {@code ParticleCap.get() == 16384}，缩放是恒等，行为与原版完全一致。
     */
    @Redirect(
            method = "add",
            at = @At(value = "INVOKE", target = "Ljava/util/Queue;size()I")
    )
    private int redirectSizeForCap(java.util.Queue<?> queue) {
        return ParticleCap.scaleForVanilla(queue.size());
    }
}
