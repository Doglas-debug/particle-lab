package com.isgk.pc.client.mixin;

import com.isgk.pc.client.IParticle;
import com.isgk.pc.client.engine.EngineParticleGroup;
import com.isgk.pc.client.engine.EnginePipeline;
import net.minecraft.client.Camera;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 把原版的粒子 tick 换成表达式驱动的 {@code customTick}。
 *
 * <h2>为什么挂在 {@code ParticleEngine} 上</h2>
 * 26.x 把粒子遍历搬进了 {@code ParticleGroup}，接管点在那里。1.21.4 还是老的
 * {@code ParticleEngine.tickParticleList} → {@code tickParticle(Particle)} → {@code Particle.tick()}，
 * 所以挂回 {@code ParticleEngine}。
 *
 * <h2>为什么 Redirect 而不是 Inject</h2>
 * 目标只是把一次调用换成另一次，不需要取消或改控制流。{@code @Redirect} 能精确命中
 * 那一条 {@code INVOKE}，比 {@code @Inject} + {@code ci.cancel()} 少一次栈帧。
 *
 * <h2>为什么打到私有方法上</h2>
 * {@code tickParticle} 是 {@code ParticleEngine} 的私有方法，而 {@code tickParticleList}
 * 只负责迭代并调用它。把 Redirect 挂在 {@code tickParticleList} 上找不到
 * {@code Particle.tick()} 这条指令（它在另一个方法里），所以必须直接指向 {@code tickParticle}。
 * Mixin 对私有方法同样可以注入。
 *
 * <h2>容量闸门那条为什么没了</h2>
 * 26.x 版这里还有一个 {@code @Redirect(method="add", target="Ljava/util/Queue;size()I")}
 * 调 {@code ParticleCap.scaleForVanilla}，用来绕开每组的 16384 上限。
 * 1.21.4 的上限判定在 {@code ParticleEngine.add} 里，而且<b>只对
 * {@code getParticleGroup()} 非空的粒子生效</b>；我们的 {@code EngineParticle} 没有覆盖
 * 那个方法，默认 {@code Optional.empty()}，压根不进闸门。所以整条 Redirect 删掉，
 * 行为等价且少一处与实现绑死的字节码匹配。
 */
@Mixin(ParticleEngine.class)
public abstract class ParticleEngineMixin {
    @Redirect(
            method = "tickParticle",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/particle/Particle;tick()V")
    )
    private void redirectParticleTick(Particle particle) {
        ((IParticle) particle).customTick();
    }

    /**
     * 帧边界：{@code renderCustomParticles} 每帧只被调一次（且只在 CUSTOM 队列非空时调），
     * 而它对队列里每颗粒子各调一次 {@code renderCustom}。
     *
     * <p>我们的顶点写入是整批一次，所以必须在这里复位"本帧已画"标志，
     * 让第一颗粒子的 {@code renderCustom} 触发整组绘制、其余的立刻返回。
     */
    @Inject(method = "renderCustomParticles", at = @At("HEAD"))
    private static void onRenderCustomParticles(CallbackInfo ci) {
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group != null) {
            group.beginFrame();
        }
    }

    /**
     * 原版粒子也加光。
     *
     * <p>{@code renderParticleType} 里只有一处 {@code bufferSource.getBuffer(type.renderType())}，
     * 把返回的 {@code RenderType} 换成加光版即可 —— 顶点数据、着色器、贴图图集全不动，
     * 只换混合因子。26.x 上这一步由 OIT 完成（原版 {@code PARTICLE_SHEET_TRANSLUCENT}
     * 带 {@code OIT_PARTICLE}），1.21.4 没有 OIT，只能在这里补。
     */
    @Redirect(
            method = "renderParticleType",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/particle/ParticleRenderType;"
                            + "renderType()Lnet/minecraft/client/renderer/RenderType;")
    )
    private static RenderType redirectParticleRenderType(
            net.minecraft.client.particle.ParticleRenderType type) {
        return EnginePipeline.swapVanillaParticle(type, type.renderType());
    }

    /**
     * 收尾：加光类型是我们自己建的，不在原版 {@code endBatch()} 的覆盖范围里
     * （那只结束 {@code lastSharedType} 与 {@code fixedBuffers}），必须显式 flush，
     * 否则整批顶点留在 builder 里不画。
     */
    @Inject(method = "render", at = @At("TAIL"))
    private void onRenderTail(Camera camera, float partialTickTime,
                              MultiBufferSource.BufferSource bufferSource, CallbackInfo ci) {
        RenderType swapped = EnginePipeline.vanillaAdditive();
        if (swapped != null) {
            bufferSource.endBatch(swapped);
        }
    }
}
