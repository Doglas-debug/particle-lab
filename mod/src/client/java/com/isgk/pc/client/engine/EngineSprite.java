package com.isgk.pc.client.engine;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;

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
 * <p>1.21.4 没有 {@code SingleQuadParticle.Layer}（那是 26.x 的概念），贴图只能绑在
 * {@code RenderType} 的 {@code TextureStateShard} 上，所以每一档剖面各建一条 RenderType，
 * 由 {@link EnginePipeline} 负责组装状态。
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
    /**
     * 改造前的旧剖面，只作对照保留：中心 26% 恒为 1、之后从 0.55 起三次衰减。
     *
     * <p>它在 r=0.26 处 alpha 一步跳掉 0.45，那圈硬边就是"堆叠感"的来源。
     * 留着它是为了能在同一帧、同一相机下和 {@link #PROFILE_LIGHT} 直接对着看 ——
     * 跨构建比较会因为相机与粒子相位不同而失效（实测同一份代码两次测出的 edge 能差一倍）。
     */
    public static final int PROFILE_LIGHT_OLD = 6;
    /**
     * 直接用原版图集里的 {@code glitter_7} —— 也就是 end_rod 粒子本该用的那一帧。
     *
     * <p>用户提过「或者用着 end_rod 粒子」。这一档就是那个做法的对照实现：
     * 不走自建贴图，而是把 Layer 换回 {@link SingleQuadParticle.Layer#TRANSLUCENT}
     * （= 粒子图集 + 原版管线），UV 取 {@code glitter_7} 在图集里的那 8×8 格子。
     *
     * <p>为什么值得单独留一档：{@code glitter_7} 是一整块 alpha 全 255 的实心方块，
     * 放大后是马赛克而不是柔和光点 —— 原版之所以看不出马赛克，是因为它的 quad 只有
     * 0.075 格、在屏幕上常常不到 5 个像素。「end_rod 好看」和「end_rod 的贴图好看」
     * 是两件事，这一档就是为了把这件事量出来。
     */
    public static final int PROFILE_VANILLA_END_ROD = 7;
    /**
     * 更大的实心核心：核心占 45% 半径，外侧同样归一化三次。
     *
     * <p>来自 end_rod 对照实验的结论：{@code glitter_7} 是一整块实心方块，
     * 远景下反而比我们的柔和剖面更"实"、更亮。柔和剖面在核心那一圈掉得太快，
     * 远看就散成雾。这一档把核心从 26% 放大到 45%，同时保持外侧连续无台阶。
     */
    public static final int PROFILE_LIGHT_WIDE = 8;
    /**
     * 小核心 + 陡衰减：核心占 20% 半径，外侧五次方。**当前默认。**
     *
     * <p>为什么从「核心 45%、三次」换成这一档 —— 用户 m08209 的反馈是
     * 「中心可以细一点」和「黑边重叠」，这两件事指向同一个量化指标：
     * **写深度面积**。原版 {@code particle.fsh} 只 {@code discard(color.a < 0.1)}，
     * 所以 alpha >= 0.1 的每个像素都会写一次深度；而 {@code PARTICLE_SNIPPET} 用的是
     * {@code DepthStencilState.DEFAULT}（writeDepth = true），于是每颗光点外围那圈
     * 半透明尾巴都会挡住它后面的光点 —— 叠起来就是"暗块"。
     *
     * <p>400×400 单位圆解析（写深度面积 = alpha>=0.1 的面积占整张 quad）：
     * <pre>
     *   核心 45% 三次（原默认）  能量 0.357  写深度 55.5%  亮核 31.7%
     *   核心 26% 三次           能量 0.219  写深度 43.1%  亮核 17.0%
     *   核心 20% 五次（本档）    能量 0.124  写深度 24.5%   亮核  9.2%
     * </pre>
     * 写深度面积砍到 44%，中心也真的细了 —— 两个诉求是同一条曲线的两个读数。
     */
    public static final int PROFILE_LIGHT_TIGHT = 9;
    /**
     * 折中档：核心占 32% 半径，外侧四次方。**当前默认。**
     *
     * <p>为什么不是 {@link #PROFILE_LIGHT_TIGHT}（核心 20%）：用户的诉求是「中心细一点」，
     * 但核心占比同时决定了能量（亮度），两者在这条曲线上几乎成正比 ——
     * 400×400 解析：核心 20% 能量只剩 0.124，是核心 45% 的 35%，
     * 实测亮像素从 2860 掉到 704，光点在远景下直接看不见了。
     * 「细」不能靠牺牲亮度换，得在保能量的前提下缩小<b>饱和核</b>。
     *
     * <pre>
     *   核心 45% 三次   能量 0.357  写深度 55.5%  饱和核 31.7%
     *   核心 32% 四次   能量 0.220  写深度 38.2%  饱和核 18.3%   ← 本档
     *   核心 26% 三次   能量 0.219  写深度 43.1%  饱和核 17.0%
     *   核心 20% 五次   能量 0.124  写深度 24.6%  饱和核  9.2%
     * </pre>
     * 本档与「核心 26% 三次」能量几乎相同（0.220 vs 0.219），但饱和核一样小而衰减更陡：
     * 十次方言把自己叠成雾，四次方把过渡带收得更紧。
     *
     * <p>另外：写深度面积这一列在本档之后<b>不再是主要矛盾</b> ——
     * {@code engine nodepth 1} 已经把整条管线的深度写入关掉了，
     * 剩下影响观感的只有饱和核大小与能量。
     */
    public static final int PROFILE_LIGHT_MEDIUM = 10;

    private static final String[] PROFILE_NAMES = {"实心圆盘", "实心中心+平滑外沿", "高斯衰减", "亮核+宽晕",
            "宽平滑衰减", "自然光点（亮核+长尾）", "旧版光点（有台阶，对照用）", "原版 end_rod（glitter_7）",
            "大核心光点（核心 45%）", "小核心光点（核心 20%）", "中核心光点（核心 32%）"};
    private static final int PROFILES = 11;

    /** 每档剖面一条 RenderType，惰性创建。 */
    private static final RenderType[] TYPES = new RenderType[PROFILES];
    /** 每档剖面注册进 TextureManager 的贴图 id；end_rod 档借图集，这里为 null。 */
    private static final ResourceLocation[] TEXTURES = new ResourceLocation[PROFILES];
    /** 是否用"不写深度"的 RenderType；默认开。 */
    private static boolean noDepthEnabled = false;
    /**
     * 当前默认档：中核心（32%）。见 {@link #PROFILE_LIGHT_MEDIUM} 的推导。
     */
    private static int current = PROFILE_LIGHT_MEDIUM;

    private EngineSprite() {
    }

    /** 当前档位的 RenderType（不写深度那条优先）。 */
    public static RenderType renderType() {
        return renderType(current);
    }

    /**
     * 取某档剖面的 RenderType，惰性创建。
     *
     * <p>建不出来（反射失败 / 贴图没注册上）时返回 {@code null}，调用方回落到
     * {@link RenderType#translucentParticle} —— 宁可看到暗斑，也不能让粒子不画。
     */
    public static RenderType renderType(int profile) {
        int index = Math.max(0, Math.min(PROFILES - 1, profile));
        RenderType existing = TYPES[index];
        if (existing != null) {
            return existing;
        }
        try {
            textureId(index);
            TYPES[index] = EnginePipeline.create(
                    "particlex_engine_dot_" + index, !noDepthEnabled);
        } catch (Throwable t) {
            TYPES[index] = RenderType.translucentParticle(TextureAtlas.LOCATION_PARTICLES);
        }
        return TYPES[index];
    }

    /**
     * 某档剖面的贴图 id；首次调用时生成 64×64 的白色圆盘并注册。
     *
     * <p>end_rod 那一档不建贴图，返回原版粒子图集的 id —— 它的 UV 由 {@link #uv(int)}
     * 指向 {@code glitter_7} 那一小格。
     */
    public static ResourceLocation textureId(int profile) {
        int index = Math.max(0, Math.min(PROFILES - 1, profile));
        ResourceLocation existing = TEXTURES[index];
        if (existing != null) {
            return existing;
        }
        if (index == PROFILE_VANILLA_END_ROD) {
            TEXTURES[index] = TextureAtlas.LOCATION_PARTICLES;
            return TEXTURES[index];
        }
        NativeImage image = buildImage(index);
        // 1.21.4 的 DynamicTexture 只有 (NativeImage) 与 (int,int,boolean) 两个构造器，没有带名字的。
        DynamicTexture texture = new DynamicTexture(image);
        texture.upload();
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath("particlex", "engine_dot_" + index);
        Minecraft.getInstance().getTextureManager().register(id, texture);
        TEXTURES[index] = id;
        return id;
    }

    /**
     * 切换"不写深度"管线。切换后必须重建 Layer —— Layer 是不可变 record，
     * 而 {@link #LAYERS} 是缓存，所以这里直接清空让下次取用时按新管线重建。
     */
    public static void setNoDepth(boolean enabled) {
        if (noDepthEnabled == enabled && TYPES.length > 0 && TYPES[0] != null) {
            return;
        }
        noDepthEnabled = enabled;
        // RenderType 是不可变对象，深度写入状态编在里面，所以整批作废重建。
        java.util.Arrays.fill(TYPES, null);
    }

    public static boolean noDepthEnabled() {
        return noDepthEnabled;
    }

    /**
     * 切换混合方式（{@link EnginePipeline#BLEND_ALPHA_OVER} / {@code BLEND_LIGHTNING} /
     * {@code BLEND_ADDITIVE}）。混合因子编在 RenderType 里，所以整批作废重建。
     */
    public static void setBlend(int mode) {
        EnginePipeline.setBlend(mode);
        java.util.Arrays.fill(TYPES, null);
    }

    public static int blend() {
        return EnginePipeline.blend();
    }

    public static void setProfile(int profile) {
        current = Math.max(0, Math.min(PROFILES - 1, profile));
    }

    /**
     * 当前档位该用的 UV 矩形（{@code u0, u1, v0, v1}）。
     *
     * <p>自建贴图是整张图一个圆盘，所以永远是 0..1；end_rod 那一档要的是
     * {@code glitter_7} 在粒子图集里的那一小格。图集没就绪时退回 0..1
     * （画出来是整张图集，很丑但不会崩，只可能发生在进世界之前）。
     */
    public static float[] uv() {
        return uv(current);
    }

    public static float[] uv(int profile) {
        int index = Math.max(0, Math.min(PROFILES - 1, profile));
        if (index != PROFILE_VANILLA_END_ROD) {
            return FULL_UV;
        }
        TextureAtlasSprite sprite = endRodSprite();
        if (sprite == null) {
            return FULL_UV;
        }
        return new float[]{sprite.getU0(), sprite.getU1(), sprite.getV0(), sprite.getV1()};
    }

    /**
     * 原版 end_rod 用的那一帧 {@code glitter_7}。
     *
     * <p>1.21.4 的 {@code Minecraft} 没有 {@code getTextureAtlas(ResourceLocation)}，
     * 只能从 TextureManager 拿到 {@link TextureAtlas} 再 {@code getSprite}。
     * 用 {@code contents() == missingSprite().contents()} 判断是否真的命中 ——
     * 名字写错时不会抛异常，只会静默返回 missing，那样画出来是紫黑格。
     */
    private static TextureAtlasSprite endRodSprite() {
        if (endRodResolved) {
            return endRodSprite;
        }
        endRodResolved = true;
        if (!(Minecraft.getInstance().getTextureManager()
                .getTexture(TextureAtlas.LOCATION_PARTICLES) instanceof TextureAtlas atlas)) {
            return null;
        }
        // 1.21.4 的 TextureAtlas 没有 missingSprite() getter（字段 private），
        // 但缺失贴图的 id 是公开常量 —— 拿它去 getSprite 再比 contents() 等价。
        TextureAtlasSprite missing = atlas.getSprite(
                net.minecraft.client.renderer.texture.MissingTextureAtlasSprite.getLocation());
        TextureAtlasSprite candidate = atlas.getSprite(ResourceLocation.withDefaultNamespace("glitter_7"));
        if (candidate.contents() == missing.contents()) {
            return null;
        }
        endRodSprite = candidate;
        return candidate;
    }

    private static final float[] FULL_UV = {0.0f, 1.0f, 0.0f, 1.0f};
    private static boolean endRodResolved;
    private static TextureAtlasSprite endRodSprite;

    public static int profile() {
        return current;
    }

    /** 当前生效的剖面档位（0..8）。 */
    public static int current() {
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
                // 1.21.4 的 setPixelABGR 是 private，公开入口是 setPixel(ARGB)（内部转 ABGR）。
                // RGB 全 255，所以两种打包在这张图上结果相同。
                image.setPixel(x, y, (a << 24) | 0x00FFFFFF);
            }
        }
        return image;
    }

    private static float alphaAt(int profile, float r) {
        return switch (profile) {
            case PROFILE_LIGHT -> lightProfile(r);
            case PROFILE_LIGHT_WIDE -> lightWideProfile(r);
            case PROFILE_LIGHT_TIGHT -> lightTightProfile(r);
            case PROFILE_LIGHT_MEDIUM -> lightMediumProfile(r);
            case PROFILE_LIGHT_OLD -> lightProfileOld(r);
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
        // 剖面在整张图上必须连续 —— 这是"圆盘感"的真正来源。
        //
        // 旧版是「0.26 以内恒为 1、之后从 0.55 开始三次衰减」，在 r=0.26 处 alpha
        // 一步跳掉 0.45。64px 贴图放大到屏幕上几十像素后，那道环就是一圈看得见的硬边；
        // 相邻光点一叠，每张圆片的轮廓全部显影 —— 用户说的"堆叠感"就是这个。
        // 实测最大梯度台阶 0.673，是平滑剖面的九倍。
        //
        // 修法不是"取消核心"，而是**把外侧那段三次曲线的起点拉到 1.0**：
        // 旧版错在衰减段从 0.55 起跳，而不是错在有核心。归一化之后
        //   t = (1-r)/0.74  →  r=0.26 时 t=1，正好接上平台；r=1 时 t=0
        // 两段在 r=0.26 处值相同（都是 1.0），断点消失，核心的大小和亮度一点没变。
        //
        // 三种候选在 200×200 单位圆上的实测（max梯度台阶 / 面积能量 / 亮核占比）：
        //   旧版平台+0.55起跳      0.673 / 4685.6 /  8.0%   ← 硬边来源
        //   纯三次 gain=1.5        0.068 / 4588.1 /  9.4%   ← 平了，但核心塌成尖、暗 48%
        //   平台+归一化三次（本版） 0.079 / 6797.8 / 17.1%   ← 边缘同样平，核心保住且更亮
        // 也就是说"去台阶"和"保核心"不冲突，之前 gain=1.5 白丢了 48% 的能量。
        float t = (1.0f - r) / (1.0f - 0.26f);
        // r < 0.26 时 t > 1，夹回 1.0 —— 这一夹就形成核心那段满不透明的平台，
        // 而平台内部处处等于 1、没有梯度，所以它本身不会显影成边。
        return t >= 1.0f ? 1.0f : t * t * t;
    }

    /**
     * 大核心版：核心占 45% 半径（{@link #PROFILE_LIGHT} 是 26%），外侧同样归一化。
     *
     * <p>为什么要这一档：和原版 end_rod 的 {@code glitter_7}（一整块实心方块）
     * 对照时发现，核心 26% 那一版在远景下明显更"散"、更暗 —— 核心占的面积太小，
     * 屏幕上一缩小就只剩外面那圈半透明，读出来是一团雾而不是一颗光点。
     *
     * <p>台阶仍然消失：{@code r=0.45} 时 t=1 接上平台，两段同值。
     * 180×180 单位圆解析（核心 45%）：最大梯度台阶 0.098、面积能量 9828.4、
     * alpha>0.5 占比 27.5% —— 能量比 26% 核心版高 45%，台阶只从 0.079 涨到 0.098。
     */
    private static float lightWideProfile(float r) {
        if (r >= 1.0f) {
            return 0.0f;
        }
        float t = (1.0f - r) / (1.0f - 0.45f);
        return t >= 1.0f ? 1.0f : t * t * t;
    }

    /**
     * 小核心版：核心占 20% 半径，外侧五次方。核心细、尾巴断得快。
     *
     * <p>三次方在 r=0.6 处还剩 (0.4/0.8)³ = 0.125，正好压在 fsh 的 alpha<0.1 截断线上面，
     * 于是那圈像素照样写深度。换成五次方后同样位置只剩 0.031，直接掉进 discard 区 ——
     * <b>这就是"写深度面积"从 55% 降到 24% 的全部来源</b>，与核心大小无关。
     *
     * <p>核心从 45% 收到 20% 是用户要的"中心细一点"；但要先说清楚：
     * 核心缩小本身不解决黑边，真正起作用的是幂次。两件事撞在同一个方向上纯属巧合。
     */
    private static float lightTightProfile(float r) {
        if (r >= 1.0f) {
            return 0.0f;
        }
        float t = (1.0f - r) / (1.0f - 0.20f);
        if (t >= 1.0f) {
            return 1.0f;
        }
        float t2 = t * t;
        return t2 * t2 * t;
    }

    /**
     * 中核心版：核心占 32% 半径，外侧四次方。
     *
     * <p>为什么是 32%/四次而不是 20%/五次：用户在 m08209 里同时提了「中心可以细一点」，
     * 但核心占比和能量在这条曲线上几乎成正比 —— 20% 档的能量只有 45% 档的 35%，
     * 实测远景亮像素从 2860 掉到 704，光点直接看不见了。「细」不能用亮度换。
     *
     * <p>32%/四次 与 26%/三次 的能量几乎相同（0.2204 vs 0.2187），
     * 但饱和核占比相近（18.3% vs 17.0%）而过渡带更短：在保住亮度的前提下把中心收细了一点。
     */
    private static float lightMediumProfile(float r) {
        if (r >= 1.0f) {
            return 0.0f;
        }
        float t = (1.0f - r) / (1.0f - 0.32f);
        if (t >= 1.0f) {
            return 1.0f;
        }
        float t2 = t * t;
        return t2 * t2;
    }

    /** 改造前的剖面，只为对照保留。r=0.26 处有 0.45 的断点，那圈硬边就是堆叠感来源。 */    private static float lightProfileOld(float r) {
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