package com.isgk.pc.client.mixin;

import com.mojang.blaze3d.framegraph.FrameGraphBuilder;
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
        }
    }
}