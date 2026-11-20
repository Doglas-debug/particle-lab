package com.isgk.pc.client.engine;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.ParticleGroupRenderState;
import net.minecraft.world.phys.Vec3;

/**
 * 自研引擎的渲染状态：把粒子快照成扁平数组，在 {@link #submit} 里自己写顶点。
 *
 * <p>与原版 `QuadParticleRenderState` 的分工正好相反 —— 原版在 extract 阶段就把每颗 quad 的
 * 四个角算成世界坐标（每颗 4 顶点 × 12 float + 2 int，每顶点一次 `Vector3f.rotate`），
 * 我们只存一份粒子快照，顶点在 submit 里现算。
 *
 * <p>第一版用的顶点格式是 {@code DefaultVertexFormat.POSITION_COLOR}（只有 Position 与 Color，
 * 没有 UV、没有 UV2）。这带来一个原版拿不到的效果：**完全不受光照图影响**。
 * 原版粒子走 `core/particle`，片元里 `vertexColor = Color * sample_lightmap(Sampler2, UV2)`，
 * 所以暗处的粒子必然变暗；我们这条管线的 `core/position_color` 直接把 Color 输出，
 * 颜色是多少就是多少。
 */
public class EngineParticleRenderState implements ParticleGroupRenderState {

    /** 相机相对坐标（x, y, z）+ 尺寸 + 自转角 + 朝向模式 + ARGB。每颗粒子占 7 个 float/int 位。 */
    private float[] posX = new float[0];
    private float[] posY = new float[0];
    private float[] posZ = new float[0];
    private float[] size = new float[0];
    private float[] roll = new float[0];
    private int[] mode = new int[0];
    private int[] color = new int[0];
    private int count;

    /** 复用同一个 PoseStack：`submitCustomGeometry` 会在提交时 `poseStack.last().copy()` 快照，所以可以反复用。 */
    private final PoseStack poseStack = new PoseStack();

    /**
     * 把这一帧可见的粒子快照进扁平数组。相机相对坐标在这里一次算好，
     * 因为渲染阶段拿不到 {@link Camera}（只有 {@link CameraRenderState}，而且它的 {@code pos}
     * 字段在 extract 阶段之后才有意义 —— 直接用 extract 手里的 Camera 更可靠）。
     */
    public void capture(List<EngineParticle> particles, Camera camera, float partialTickTime) {
        int n = particles.size();
        this.ensureCapacity(n);
        this.count = n;
        Vec3 cam = camera.position();
        for (int i = 0; i < n; i++) {
            EngineParticle p = particles.get(i);
            this.posX[i] = (float) (p.lerpX(partialTickTime) - cam.x);
            this.posY[i] = (float) (p.lerpY(partialTickTime) - cam.y);
            this.posZ[i] = (float) (p.lerpZ(partialTickTime) - cam.z);
            this.size[i] = p.size();
            this.roll[i] = p.roll();
            this.mode[i] = p.mode();
            this.color[i] = packArgb(p.red(), p.green(), p.blue(), p.alphaValue());
        }
    }

    @Override
    public void clear() {
        this.count = 0;
    }

    @Override
    public void submit(SubmitNodeCollector collector, CameraRenderState camera) {
        int n = this.count;
        if (n == 0) {
            return;
        }
        // debugQuads() = QUADS 图元 + POSITION_COLOR + 半透明混合 + 不剔除 + sortOnUpload + 配好 OIT。
        // 不自己建 RenderType 的理由：RenderType.create 是包内可见，要么 @Invoker mixin 要么反射，
        // 而本项目没开 --add-opens。第一版复用原版这条已注册的管线就够了。
        collector.submitCustomGeometry(this.poseStack, RenderTypes.debugQuads(), (pose, buffer) -> {
            for (int i = 0; i < n; i++) {
                this.writeQuad(buffer, i);
            }
        });
    }

    /**
     * 写一颗粒子的四个顶点。
     *
     * <p>两种朝向都是原版画不出来的：原版 `SingleQuadParticle$FacingCameraMode` 只有
     * LOOKAT_XYZ（球面朝向相机）与 LOOKAT_Y（绕 Y 轴朝向相机）两个常量，无论怎么选，
     * quad 永远正对相机。平躺的 quad 在侧面看是一条线，竖立的 quad 在正上方看是一条线，
     * 这两种「会消失的平面」原版拿不到。
     */
    private void writeQuad(VertexConsumer buffer, int i) {
        float cx = this.posX[i];
        float cy = this.posY[i];
        float cz = this.posZ[i];
        float s = this.size[i];
        int argb = this.color[i];

        if (this.mode[i] == EngineParticles.MODE_FLAT) {
            // 躺在 XZ 平面上，绕 Y 轴自转
            float cos = (float) Math.cos(this.roll[i]);
            float sin = (float) Math.sin(this.roll[i]);
            float ax = cos * s;
            float az = sin * s;
            // 另一条边与 (ax, az) 正交：(−sin, cos) * s
            float bx = -sin * s;
            float bz = cos * s;
            vertex(buffer, cx - ax - bx, cy, cz - az - bz, argb);
            vertex(buffer, cx + ax - bx, cy, cz + az - bz, argb);
            vertex(buffer, cx + ax + bx, cy, cz + az + bz, argb);
            vertex(buffer, cx - ax + bx, cy, cz - az + bz, argb);
        } else {
            // 竖直平面，绕 Y 轴自转到某个固定朝向（不做相机跟随，所以侧看会变成一条线）
            float cos = (float) Math.cos(this.roll[i]);
            float sin = (float) Math.sin(this.roll[i]);
            float ax = cos * s;
            float az = sin * s;
            vertex(buffer, cx - ax, cy - s, cz - az, argb);
            vertex(buffer, cx + ax, cy - s, cz + az, argb);
            vertex(buffer, cx + ax, cy + s, cz + az, argb);
            vertex(buffer, cx - ax, cy + s, cz - az, argb);
        }
    }

    private static void vertex(VertexConsumer buffer, float x, float y, float z, int argb) {
        buffer.addVertex(x, y, z).setColor(argb);
    }

    private static int packArgb(float r, float g, float b, float a) {
        int ai = clamp255(a);
        int ri = clamp255(r);
        int gi = clamp255(g);
        int bi = clamp255(b);
        return (ai << 24) | (ri << 16) | (gi << 8) | bi;
    }

    private static int clamp255(float v) {
        int i = (int) (v * 255.0f);
        return i < 0 ? 0 : Math.min(i, 255);
    }

    private void ensureCapacity(int n) {
        if (this.posX.length >= n) {
            return;
        }
        // 按需翻倍，避免每帧重新分配；16 万颗粒子也只是 6 个 640KB 的数组
        int cap = Math.max(n, Math.max(1024, this.posX.length * 2));
        this.posX = Arrays.copyOf(this.posX, cap);
        this.posY = Arrays.copyOf(this.posY, cap);
        this.posZ = Arrays.copyOf(this.posZ, cap);
        this.size = Arrays.copyOf(this.size, cap);
        this.roll = Arrays.copyOf(this.roll, cap);
        this.mode = Arrays.copyOf(this.mode, cap);
        this.color = Arrays.copyOf(this.color, cap);
    }
}
