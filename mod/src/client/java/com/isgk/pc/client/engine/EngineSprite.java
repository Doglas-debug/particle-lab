package com.isgk.pc.client.engine;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/**
 * 自研粒子自己的贴图：运行时生成一张纯白圆盘，不走方块粒子图集。
 *
 * <p>为什么不用图集里的 {@code flash}：那是一个从中心就快速衰减的径向渐变。
 * 叠加在暗背景上时，它中段的半透明像素算出来是「白×alpha + 黑×(1-alpha)」，
 * 比中心暗、也比 bloom 那一圈暗 —— 这就是之前每颗粒子看着「裹了一层东西」的来源。
 *
 * <p>这里改成「实心圆盘 + 极窄的抗锯齿边」：整块圆盘 alpha=1，颜色不打折，
 * 亮度交给光影的 bloom 去扩散。bloom 是加法叠加的，它产生的光晕没有暗环。
 * 原版 end_rod 用的 glitter 也是一整块 alpha=255 的实心方块，同一个道理。
 *
 * <p>{@code QuadParticleFeatureRenderer} 里绑定贴图用的是
 * {@code textureManager().getTexture(layer.textureAtlasLocation())}，
 * 所以 Layer 只要求一个注册过的 Identifier，不要求它真的是图集 —— 自建贴图因此可行。
 */
public final class EngineSprite {

    private static final int SIZE = 64;

    /** 三种轮廓，用 {@code /particlex engine sprite} 切换，便于同一场景对照。 */
    public static final int PROFILE_DISC = 0;      // 实心圆盘 + 窄边：亮源最大，暗环最窄
    public static final int PROFILE_PLATEAU = 1;   // 实心中心 + 平滑外沿
    public static final int PROFILE_GAUSS = 2;     // 高斯衰减：最柔，但半透明区最宽
    public static final int PROFILE_GLOW = 3;      // 双瓣高斯：亮核 + 宽晕，自己就是一个光点
    public static final int PROFILE_SOFT = 4;
    /** 亮核 + 快速衰减 + 长尾，当前默认。 */
    public static final int PROFILE_LIGHT = 5;      // 宽平滑衰减：没有平台段，叠起来不留边

    private static final String[] PROFILE_NAMES = {"实心圆盘", "实心中心+平滑外沿", "高斯衰减", "亮核+宽晕",
            "宽平滑衰减", "自然光点（亮核+长尾）"};
    private static final int PROFILES = 6;

    private static final SingleQuadParticle.Layer[] LAYERS = new SingleQuadParticle.Layer[PROFILES];
    private static int current = PROFILE_LIGHT;

    private EngineSprite() {
    }

    public static SingleQuadParticle.Layer layer() {
        return layer(current);
    }

    public static SingleQuadParticle.Layer layer(int profile) {
        int index = Math.max(0, Math.min(PROFILES - 1, profile));
        SingleQuadParticle.Layer existing = LAYERS[index];
        if (existing != null) {
            return existing;
        }
        NativeImage image = buildImage(index);
        DynamicTexture texture = new DynamicTexture(() -> "particlex engine dot " + index, image);
        texture.upload();
        Identifier id = Identifier.fromNamespaceAndPath("particlex", "engine_dot_" + index);
        Minecraft.getInstance().getTextureManager().register(id, texture);
        SingleQuadParticle.Layer created = new SingleQuadParticle.Layer(
                true, id, RenderPipelines.TRANSLUCENT_PARTICLE, RenderPipelines.OIT_PARTICLE);
        LAYERS[index] = created;
        return created;
    }

    public static void setProfile(int profile) {
        current = Math.max(0, Math.min(PROFILES - 1, profile));
    }

    public static int profile() {
        return current;
    }

    public static String profileName(int profile) {
        return PROFILE_NAMES[Math.max(0, Math.min(PROFILES - 1, profile))];
    }

    public static int profileCount() {
        return PROFILES;
    }

    private static NativeImage buildImage(int profile) {
        NativeImage image = new NativeImage(NativeImage.Format.RGBA, SIZE, SIZE, true);
        float half = SIZE / 2.0f;
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                float dx = (x + 0.5f - half) / half;
                float dy = (y + 0.5f - half) / half;
                float r = (float) Math.sqrt(dx * dx + dy * dy);
                float alpha = alphaAt(profile, r);
                int a = Math.round(Math.max(0.0f, Math.min(1.0f, alpha)) * 255.0f);
                // RGB 全 255，所以 ABGR 与 ARGB 打包结果相同
                image.setPixelABGR(x, y, (a << 24) | 0x00FFFFFF);
            }
        }
        return image;
    }

    private static float alphaAt(int profile, float r) {
        return switch (profile) {
            case PROFILE_LIGHT -> lightProfile(r);
            case PROFILE_DISC -> {
                // 0.80 以内满不透明，0.96 归零：中间只有约 2.5 个像素的过渡
                yield ramp(r, 0.80f, 0.96f, false);
            }
            case PROFILE_PLATEAU -> {
                // 中心 45% 满不透明，之后二次曲线平滑落到边缘：中段比圆盘宽，比高斯窄
                yield ramp(r, 0.45f, 0.98f, true);
            }
            case PROFILE_GAUSS -> {
                float t = r / 0.42f;
                yield (float) Math.exp(-t * t);
            }
            case PROFILE_SOFT -> {
                // (1 - r^2)^2：中心 1、r=0.5 处 0.56、r=0.9 处 0.036。
                // 没有平台段，所以相邻两颗叠加时边界不会显影成"鳞片"；
                // 越过 fsh 的 alpha<0.1 硬截断时曲线已经很平，切口只有几个百分点。
                float s = 1.0f - r * r;
                yield s <= 0.0f ? 0.0f : s * s;
            }
            default -> {
                // 双瓣：一个 10% 半径的亮核负责"亮"，一个 60% 半径的宽瓣负责"晕"。
                // 两个尺度叠在同一个 alpha 上，衰减曲线在双对数下是两段斜率，
                // 观感上就是"一个亮心外面裹着一团雾"，而不是一个亮度均匀的圆盘。
                float core = (float) Math.exp(-(r / 0.20f) * (r / 0.20f));
                float halo = (float) Math.exp(-(r / 0.62f) * (r / 0.62f));
                yield 0.85f * core + 0.55f * halo;
            }
        };
    }

    /**
     * 自然光点：中心一段接近实心的高亮核，外面快速掉到很低的尾巴。
     *
     * <p>和 {@link #PROFILE_SOFT}（整张都是缓慢衰减）的区别就在这段核：软轮廓没有"中心"，
     * 每一圈都在渐弱，放大了就是一团糊；有核才像灯，糊的感觉来自核心不够亮不够小。
     */
    private static float lightProfile(float r) {
        if (r >= 1.0f) {
            return 0.0f;
        }
        if (r < 0.26f) {
            return 1.0f;
        }
        float t = (r - 0.26f) / 0.74f;
        float core = 1.0f - t;
        return core * core * core * 0.55f;
    }

    private static float ramp(float r, float core, float edge, boolean smooth) {
        if (r <= core) {
            return 1.0f;
        }
        if (r >= edge) {
            return 0.0f;
        }
        float t = (r - core) / (edge - core);
        return smooth ? (1.0f - t) * (1.0f - t) : 1.0f - t;
    }
}