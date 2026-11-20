package com.isgk.pc.client.engine;

import net.fabricmc.fabric.api.client.particle.v1.ParticleGroupRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.world.phys.Vec3;

/**
 * 自研粒子引擎的 P2' 入口：注册一条独立的 {@link ParticleRenderType}，
 * 让 {@code ParticleEngine} 把我们的粒子交给 {@link EngineParticleGroup} 管理，
 * 渲染走 {@link EngineParticleRenderState} 自己写的几何，而不是原版 quad 粒子管线。
 *
 * <p>为什么 P2' 不改任何现有代码：整条链上要用的四个挂点全是公开 API ——
 * {@code ParticleGroupRegistry.register} 负责把自定义组塞进 {@code RENDER_ORDER}（Fabric 的
 * {@code ParticleEngineMixin} 已经把那个不可变 List 换成 ArrayList），
 * {@code ParticleGroup.add} 是 public 可覆盖，{@code ParticleGroupRenderState.submit}
 * 只有一个方法，{@code SubmitNodeCollector.submitCustomGeometry} 是原版给自定义几何留的口子。
 * 现有的四个 mixin（Particle / ParticleGroup / SingleQuadParticle / ChatComponent）一个都不用动。
 */
public final class EngineParticles {

    /**
     * 独立的渲染类型。名字与缩写会出现在 {@code /particlex stats count} 的
     * {@code ParticleEngine.countParticles()} 输出里（格式 "缩写+空格+数量"），
     * 用 "EG" 是为了和原版的 SQ / T 区分开。
     */
    public static final ParticleRenderType RENDER_TYPE = new ParticleRenderType("isgk_engine", "EG");

    /** 平躺：quad 躺在 XZ 平面上。原版粒子永远朝向相机，画不出这个。 */
    public static final int MODE_FLAT = 0;
    /** 竖立：quad 竖直，绕 Y 轴转到某个固定朝向。原版只有 LOOKAT_XYZ / LOOKAT_Y 两种朝向。 */
    public static final int MODE_UPRIGHT = 1;

    private EngineParticles() {
    }

    public static void register() {
        ParticleGroupRegistry.register(RENDER_TYPE, EngineParticleGroup::new);
    }

    /**
     * 在球壳上铺 count 个粒子。球壳（而不是实心球）的理由与 BenchRunner 相同：
     * 实心球的内层粒子被外层挡住、不产生片元，测出来的渲染成本会偏低。
     *
     * @return 实际交给引擎的粒子数（{@code ParticleEngine.add} 只入队不判容量，所以恒等于 count）
     */
    public static int spawnShell(ClientLevel level, Vec3 center, int count, int mode) {
        if (count <= 0) {
            return 0;
        }
        double golden = Math.PI * (1.0 + Math.sqrt(5.0));
        double radius = 4.0;
        for (int i = 0; i < count; i++) {
            double k = count == 1 ? 0.0 : (double) i / (count - 1);
            double cosPhi = 1.0 - 2.0 * k;
            double sinPhi = Math.sqrt(Math.max(0.0, 1.0 - cosPhi * cosPhi));
            double theta = golden * i;
            double x = center.x + radius * sinPhi * Math.cos(theta);
            double y = center.y + radius * cosPhi;
            double z = center.z + radius * sinPhi * Math.sin(theta);
            EngineParticle p = new EngineParticle(level, x, y, z, mode);
            // 每颗粒子绕自己的轴慢慢转，配合平躺/竖立的朝向，这是原版完全做不到的外观
            p.setRollSpeed((float) ((i % 17) * 0.004 + 0.002));
            p.setSize(0.14f + (float) ((i % 7) * 0.008));
            // 彩虹色：既是肉眼可分辨的验证信号，也证明顶点色是原样输出的 ——
            // 原版走 core/particle，片元里要做 Color * sample_lightmap(UV2)，
            // 暗处必然变暗；这条管线没有 UV2，颜色是多少就是多少。
            p.setColor(hsv(count == 1 ? 0.0f : (float) i / (float) count));
            Minecraft.getInstance().particleEngine.add(p);
        }
        return count;
    }

    public static int countManaged() {
        EngineParticleGroup group = EngineParticleGroup.current();
        return group == null ? 0 : group.size();
    }

    /**
     * HSV → ARGB，色相 0..1，饱和度与明度都固定 1。
     *
     * <p>为什么用彩虹而不是单一颜色：白色粒子在超平坦的浅灰天空上几乎看不见
     * （第一次验证时截图里只有放大四倍才看得到的白点）。彩虹即能肉眼分辨，
     * 又顺带证明了顶点色是原样输出的。
     */
    private static int hsv(float hue) {
        float h = (hue - (float) Math.floor(hue)) * 6.0f;
        int sector = (int) h;
        float f = h - sector;
        float q = 1.0f - f;
        float t = f;
        float r;
        float g;
        float b;
        switch (sector) {
            case 0 -> { r = 1.0f; g = t; b = 0.0f; }
            case 1 -> { r = q; g = 1.0f; b = 0.0f; }
            case 2 -> { r = 0.0f; g = 1.0f; b = t; }
            case 3 -> { r = 0.0f; g = q; b = 1.0f; }
            case 4 -> { r = t; g = 0.0f; b = 1.0f; }
            default -> { r = 1.0f; g = 0.0f; b = q; }
        }
        return 0xFF000000
                | ((int) (r * 255.0f) << 16)
                | ((int) (g * 255.0f) << 8)
                | (int) (b * 255.0f);
    }
}
