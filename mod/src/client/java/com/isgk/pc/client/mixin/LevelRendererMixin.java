package com.isgk.pc.client.mixin;

import com.mojang.blaze3d.framegraph.FrameGraphBuilder;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import net.minecraft.client.Camera;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.renderer.FogParameters;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 把粒子 pass 挪到云 pass 之后。
 *
 * <p>1.21.4 的 {@code LevelRenderer.renderLevel} 用帧图编排，调用顺序是
 * {@code main → particles → clouds → weather}。粒子不写深度时，深度缓冲里没有它，
 * 后画的云按深度测试通过就会把粒子盖住；粒子写深度又会让重叠处只剩最近的一颗。
 *
 * <p>这里把 {@code addParticlesPass} 的调用拦下来存参数，等 {@code addCloudsPass}
 * 真正执行完之后再补上。帧图的依赖靠 {@code LevelTargetBundle.main} 这个
 * {@code ResourceHandle} 的版本链表达——每次 {@code addPass} 后用
 * {@code pass.readsAndWrites(main)} 换出新 handle，所以<strong>调用顺序就是渲染顺序</strong>，
 * 换过来之后云先落地、粒子后写，两者不再互相覆盖。
 *
 * <p>代价：粒子现在画在所有云之上，连本该在身后的云也会被粒子压住。视觉上是
 * 「粒子永远在最前面」，比「被云整个盖掉」更接近 26.3 的观感。
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {

    @Shadow
    private void addParticlesPass(FrameGraphBuilder builder, Camera camera, float partialTickTime,
                                  FogParameters fog) {
    }

    @Shadow
    private void addCloudsPass(FrameGraphBuilder builder, Matrix4f frustumMatrix, Matrix4f projectionMatrix,
                               CloudStatus cloudStatus, Vec3 cameraPos, float ticks, int color, float partialTickTime) {
    }

    private static final Logger LOG = LoggerFactory.getLogger("particle-lab/level-mixin");

    /** 诊断计数：每 120 次被拦下的粒子 pass 打一行。 */
    private static int dbgDeferred;
    private static int dbgApplied;
    private static int dbgFlushed;

    /** 被推迟的粒子 pass 参数，每次 renderLevel 只会有一次。 */
    private static FrameGraphBuilder pendingBuilder;
    private static Camera pendingCamera;
    private static float pendingPartialTick;
    private static FogParameters pendingFog;

    @Redirect(method = "renderLevel",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;addParticlesPass(Lcom/mojang/blaze3d/framegraph/FrameGraphBuilder;Lnet/minecraft/client/Camera;FLnet/minecraft/client/renderer/FogParameters;)V"))
    private void deferParticlesPass(LevelRenderer self, FrameGraphBuilder builder, Camera camera,
                                    float partialTickTime, FogParameters fog) {
        pendingBuilder = builder;
        pendingCamera = camera;
        pendingPartialTick = partialTickTime;
        pendingFog = fog;
        if (++dbgDeferred % 600 == 0) {
            LOG.info("particles deferred {} applied {} flushed {}", dbgDeferred, dbgApplied, dbgFlushed);
        }
    }

    @Redirect(method = "renderLevel",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;addCloudsPass(Lcom/mojang/blaze3d/framegraph/FrameGraphBuilder;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lnet/minecraft/client/CloudStatus;Lnet/minecraft/world/phys/Vec3;FIF)V"))
    private void particlesAfterClouds(LevelRenderer self, FrameGraphBuilder builder, Matrix4f frustumMatrix,
                                      Matrix4f projectionMatrix, CloudStatus cloudStatus, Vec3 cameraPos,
                                      float ticks, int color, float partialTickTime) {
        this.addCloudsPass(builder, frustumMatrix, projectionMatrix, cloudStatus, cameraPos, ticks, color,
                partialTickTime);
        if (pendingBuilder != null) {
            this.addParticlesPass(pendingBuilder, pendingCamera, pendingPartialTick, pendingFog);
            pendingBuilder = null;
            pendingCamera = null;
            pendingFog = null;
            dbgApplied++;
        }
    }

    /**
     * 云 pass 不一定每帧都被调用（云关闭、维度不同、帧图上没有云时）。没被调用时，
     * 粒子 pass 会一直挂在 {@code pendingBuilder} 里，等于这一帧不画粒子 —— 而且
     * 没有任何报错，看起来就是「粒子突然消失」。所以执行帧图之前兜一次底。
     */
    @Redirect(method = "renderLevel",
            at = @At(value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/framegraph/FrameGraphBuilder;execute(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;Lcom/mojang/blaze3d/framegraph/FrameGraphBuilder$Inspector;)V"))
    private void flushPendingBeforeExecute(FrameGraphBuilder builder, GraphicsResourceAllocator allocator,
                                           FrameGraphBuilder.Inspector inspector) {
        if (pendingBuilder != null) {
            this.addParticlesPass(pendingBuilder, pendingCamera, pendingPartialTick, pendingFog);
            pendingBuilder = null;
            pendingCamera = null;
            pendingFog = null;
            dbgFlushed++;
        }
        builder.execute(allocator, inspector);
    }
}