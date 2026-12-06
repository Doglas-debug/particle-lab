package com.isgk.pc.client.engine;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.TriState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 引擎粒子用的 {@link RenderType}：<b>加法混合</b>那条，以及"不写深度"那条。
 *
 * <h2>与 26.x 版本的根本差别</h2>
 * 26.x 有 {@code com.mojang.renderpearl.api.pipeline}（{@code RenderPipeline} /
 * {@code CompiledRenderPipeline} / {@code ShaderSource} / {@code PipelineCache}），
 * 可以自己编译 GLSL 再塞进管线缓存，还能用 {@code IrisPipelines.copyPipeline}
 * 把自建管线挂进 Iris 白名单。1.21.4 完全没有这套 —— 它只有
 * {@code RenderType} + {@code RenderStateShard} 的组合式状态机，
 * 着色器从 {@code CoreShaders} 里取现成的 {@code ShaderProgram}。
 *
 * <p>所以这里改成"用原版 {@code particle} 着色器 + 自建状态组合"：
 * 顶点格式仍是 {@code DefaultVertexFormat.PARTICLE}（Position/UV0/Color/UV2），
 * 贴图是我们自己生成的白色圆盘（{@link EngineSprite}），
 * 唯一被替换的是<b>混合方式</b>。
 *
 * <h2>为什么要从 alpha-over 换成"按 alpha 加光"</h2>
 * 26.x 的透明粒子走 OIT（{@code SingleQuadParticle.Layer} 的四参构造带
 * {@code RenderPipelines.OIT_PARTICLE}，原版 {@code TRANSLUCENT} / {@code TRANSLUCENT_TERRAIN}
 * 全都带），三个阶段是 depthBounds → transmittance → accumulate：重叠的粒子按透射率
 * <b>累积</b>而不是互相遮挡，所以叠得越多越亮。1.21.4 没有 OIT，只有单趟 alpha-over，
 * {@code dst = src*a + dst*(1-a)} —— 每颗粒子都被前一颗的 {@code (1-a)} 压住，
 * 满屏光点叠起来的亮度上限就是背景色加一层颜色，永远到不了"发光"。
 *
 * <p>单趟里能近似 OIT 累积的只有加光混合。两种可用因子：
 * <ul>
 *   <li>{@code ADDITIVE_TRANSPARENCY} = {@code (ONE, ONE)}：{@code dst += rgb}，
 *       <b>完全不看 alpha</b>，quad 里 alpha≈0 的角也会全额加光，淡尾变大白团；</li>
 *   <li>{@code LIGHTNING_TRANSPARENCY} = {@code (SRC_ALPHA, ONE)}：{@code dst += rgb*a}，
 *       按 alpha 加权加光。这正是 OIT 累积阶段的单趟形式，也是这里的默认。</li>
 * </ul>
 * 代价：加法混合不可逆，亮背景（白天天空）上粒子的对比度会下降，多色叠加会朝白走 ——
 * 这和 26.x 的 OIT 是同一类行为，不是失真。
 *
 * <p>光照图不参与：顶点里的 UV2 一律写 {@code 0x00F000F0}（满亮），
 * 原版 {@code particle} 着色器用它 {@code texelFetch} 出来的就是纯白，乘上去不改变颜色。
 * 这正是"自发光"在 1.21.4 的可行做法 —— 26.x 那边是靠换管线关掉光照采样，
 * 这里靠顶点数据。
 *
 * <h2>为什么状态 shard 要 access widener，而不是反射</h2>
 * {@code RenderStateShard} 里那些现成的 shard（{@code ADDITIVE_TRANSPARENCY} /
 * {@code NO_CULL} / {@code LIGHTMAP} / {@code LEQUAL_DEPTH_TEST} / {@code COLOR_WRITE} /
 * {@code PARTICLES_TARGET} / {@code PARTICLE_SHADER}）全是 {@code protected static}，
 * 而我们不在 {@code net.minecraft} 包里，编译期取不到。
 *
 * <p>反射是错的：开发环境跑的是 mojmap 名字（{@code ADDITIVE_TRANSPARENCY}），
 * 但 remap 之后生产环境里叫 {@code field_xxxxx}，{@code getDeclaredField("ADDITIVE_TRANSPARENCY")}
 * 在真机上<b>必然</b>抛 {@code NoSuchFieldException} —— 而且只在玩家那边炸，本地开发永远看不到。
 * {@code particle-lab.accesswidener} 由 loom 在 remap 时一并翻译，两边同名同义。
 *
 * <p>手搓魔数（{@code new DepthTestStateShard("lequal", 515)}）也不行：一旦和原版实现漂移，
 * 表现是"深度测试静默失效"，最难查。
 */
public final class EnginePipeline {

    private static final Logger LOG = LoggerFactory.getLogger("particle-lab/engine-pipeline");

    /** 加法混合的 RenderType；初始化失败返回 {@code null}，调用方回落到原版半透明通道。 */
    private static RenderType additive;
    /** 加法通道初始化失败的原因，给 {@code /particlex engine channel} 回显。 */
    private static String failure;
    private static boolean additiveTried;

    /**
     * 关掉深度写入的半透明 RenderType；失败返回 {@code null}。
     *
     * <p>原版粒子管线是写深度的：一颗粒子只要片元 alpha ≥ 0.1，就把它那片 quad 的深度
     * 写进去，后面同像素的粒子被 {@code GREATER_THAN_OR_EQUAL} 拒掉。半透明粒子的"尾巴"
     * 本来就又大又淡，结果就是每颗光点都在替后面的光点做遮挡 —— 叠起来是一块块暗斑。
     */
    private static RenderType noDepth;
    private static String noDepthFailure;
    private static boolean noDepthTried;

    private EnginePipeline() {
    }

    /** {@code (SRC_ALPHA, ONE_MINUS_SRC_ALPHA)}：标准 alpha-over，26.x 之前的老观感。 */
    public static final int BLEND_ALPHA_OVER = 0;
    /** {@code (SRC_ALPHA, ONE)}：按 alpha 加光，OIT 累积的单趟近似。<b>默认。</b> */
    public static final int BLEND_LIGHTNING = 1;
    /** {@code (ONE, ONE)}：全额加光，不看 alpha，最容易过曝成白团。 */
    public static final int BLEND_ADDITIVE = 2;

    private static final String[] BLEND_NAMES = {"alpha-over（叠起来发灰）", "按 alpha 加光", "全额加光（易过曝）"};

    private static int blend = BLEND_LIGHTNING;

    public static int blend() {
        return blend;
    }

    public static String blendName() {
        return BLEND_NAMES[Math.max(0, Math.min(BLEND_NAMES.length - 1, blend))];
    }

    /** 切换混合方式；已有 RenderType 编死了状态，调用方要同时作废 {@link EngineSprite} 的缓存。 */
    public static void setBlend(int mode) {
        blend = Math.max(BLEND_ALPHA_OVER, Math.min(BLEND_ADDITIVE, mode));
    }

    private static RenderStateShard.TransparencyStateShard transparency() {
        return switch (blend) {
            case BLEND_ALPHA_OVER -> RenderStateShard.TRANSLUCENT_TRANSPARENCY;
            case BLEND_ADDITIVE -> RenderStateShard.ADDITIVE_TRANSPARENCY;
            default -> RenderStateShard.LIGHTNING_TRANSPARENCY;
        };
    }

    public static RenderType additive() {
        if (!additiveTried) {
            additiveTried = true;
            try {
                additive = create("particlex_engine_additive", true);
            } catch (Throwable t) {
                failure = t.getClass().getSimpleName() + ": " + t.getMessage();
                LOG.error("引擎粒子加法通道初始化失败，回落原版半透明通道", t);
                additive = null;
            }
        }
        return additive;
    }

    public static String failure() {
        return failure;
    }

    public static RenderType noDepth() {
        if (!noDepthTried) {
            noDepthTried = true;
            try {
                noDepth = create("particlex_engine_nodepth", false);
            } catch (Throwable t) {
                noDepthFailure = t.getClass().getSimpleName() + ": " + t.getMessage();
                LOG.error("引擎粒子无深度通道初始化失败，回落原版半透明通道", t);
                noDepth = null;
            }
        }
        return noDepth;
    }

    public static String noDepthFailure() {
        return noDepthFailure;
    }

    /** 原版粒子图集的加光版本；初始化失败返回 {@code null}，调用方回落到原版通道。 */
    private static RenderType vanillaAdditive;
    private static boolean vanillaAdditiveTried;

    /**
     * 把原版粒子图集的半透明通道换成加光。
     *
     * <p>原版 {@code PARTICLE_SHEET_TRANSLUCENT} 用的是 {@code translucentParticle}，
     * 也就是 alpha-over。26.x 上这一条同样被 OIT 接管过（{@code SingleQuadParticle.Layer}
     * 的 {@code TRANSLUCENT} 带 {@code OIT_PARTICLE}），所以原版粒子在 26.x 上也是
     * "叠得越亮"；1.21.4 没有 OIT，原版粒子只能平铺。
     *
     * <p>深度写入跟随原版（{@code COLOR_DEPTH_WRITE}）：原版粒子写深度，所以它们
     * 不会被后画的东西（云、天气）盖住。这也是 {@link EngineSprite} 那条自建通道
     * 默认写深度的同一个理由。
     */
    public static RenderType vanillaAdditive() {
        if (!vanillaAdditiveTried) {
            vanillaAdditiveTried = true;
            try {
                vanillaAdditive = create("particlex_vanilla_additive", true,
                        net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_PARTICLES);
            } catch (Throwable t) {
                LOG.error("原版粒子加光通道初始化失败，保持原版半透明通道", t);
                vanillaAdditive = null;
            }
        }
        return vanillaAdditive;
    }

    /**
     * 把原版粒子的半透明通道换成加光版；其余类型原样返回。
     *
     * <p>判定用的是 {@link net.minecraft.client.particle.ParticleRenderType} 这个常量本身，
     * 而不是它 {@code renderType()} 返回的 {@code RenderType} 实例 ——
     * {@code RenderType.translucentParticle(...)} 不保证每次返回同一对象，
     * 用实例比较会在某些版本上静默失效（替换不生效但也不报错）。
     * {@code ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT} 是 {@code static final} 单例，
     * {@code ==} 永远可靠。
     */
    public static RenderType swapVanillaParticle(
            net.minecraft.client.particle.ParticleRenderType type, RenderType original) {
        if (blend == BLEND_ALPHA_OVER) {
            return original;
        }
        if (type != net.minecraft.client.particle.ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT) {
            return original;
        }
        RenderType swapped = vanillaAdditive();
        return swapped == null ? original : swapped;
    }

    /**
     * 1.21.4 里这条通道不需要"提交前确认还在缓存里"那一步。
     *
     * <p>26.x 要它是因为管线是手动塞进 {@code PipelineCache} 的，资源重载会把 current 换掉；
     * 而 {@code RenderType} 是普通 Java 对象，创建完就一直有效。
     * 保留这两个方法只是为了不动调用方。
     */
    public static boolean ensureReady() {
        return additive != null;
    }

    public static boolean ensureNoDepthReady() {
        return noDepth != null;
    }

    /**
     * 用当前档位的贴图建一条 RenderType。
     *
     * @param name      RenderType 名（调试与 Iris 日志里会显示）
     * @param writeDepth 是否写深度；混合方式由 {@link #setBlend(int)} 决定，不从这里传
     */
    static RenderType create(String name, boolean writeDepth) throws Exception {
        return create(name, writeDepth, EngineSprite.textureId(EngineSprite.profile()));
    }

    static RenderType create(String name, boolean writeDepth, ResourceLocation texture) throws Exception {
        RenderType.CompositeState state = RenderType.CompositeState.builder()
                .setTextureState(new RenderStateShard.TextureStateShard(texture, TriState.DEFAULT, false))
                .setShaderState(RenderStateShard.PARTICLE_SHADER)
                .setTransparencyState(transparency())
                .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                .setCullState(RenderStateShard.NO_CULL)
                .setLightmapState(RenderStateShard.LIGHTMAP)
                .setWriteMaskState(writeDepth
                        ? RenderStateShard.COLOR_DEPTH_WRITE
                        : RenderStateShard.COLOR_WRITE)
                .setOutputState(RenderStateShard.PARTICLES_TARGET)
                // 参数是 OutlineProperty：true = AFFECTS_OUTLINE（会参与实体描边），
                // false = NONE。原版 translucent_particle 传 false，粒子不该影响描边。
                .createCompositeState(false);
        return RenderType.create(name, DefaultVertexFormat.PARTICLE,
                VertexFormat.Mode.QUADS, 1536, state);
    }
}
