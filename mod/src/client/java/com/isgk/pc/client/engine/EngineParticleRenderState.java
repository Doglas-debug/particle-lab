package com.isgk.pc.client.engine;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.List;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.ParticleGroupRenderState;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/**
 * 自研引擎的渲染状态 —— P2″ 版：不再自己写顶点，而是把每颗粒子翻译成一行
 * {@link QuadParticleRenderState#add} 的参数，交回原版 quad 粒子管线去执行。
 *
 * <h2>为什么改成这样</h2>
 * P2′ 版本走 {@code submitCustomGeometry + RenderTypes.debugQuads()} 自建通道，实测在无光影时
 * 比原版快一倍，但**只要开着光影就整条通道不画**：Iris 按 {@code RenderPipeline} 对象查覆盖表
 * （{@code IrisPipelines.coreShaderMap}），我们的管线不在表里，查到 {@code program == null}
 * 时直接跳过绘制，命名空间只影响日志级别。所以自建顶点着色器这条路和光影光照在架构上互斥 ——
 * 不是配置问题，绕不过去。
 *
 * <p>而光影认得的是 {@code RenderPipelines.OPAQUE_PARTICLE / TRANSLUCENT_PARTICLE} 这两条，
 * 它们被 {@code assignToMain(..., ShaderKey.PARTICLES)} 硬编码接管。要同时拿到光影光照和
 * 「原版做不到的朝向」，唯一的入口就是 {@link QuadParticleRenderState}：
 * 它接受完整四元数、任意 UV 矩形、任意 ARGB、任意 lightCoords，
 * 然后由 {@code QuadParticleFeatureRenderer} 统一展开成顶点。**自由度在上游，执行在下游。**
 *
 * <h2>这条路换来了什么、丢掉了什么</h2>
 * <ul>
 *   <li>得到：光影光照（gbuffer 里正常参与阴影、体积光、泛光）、阴影贴图、正确的深度/OIT。</li>
 *   <li>得到：任意朝向（四元数直填，不受 {@code FacingCameraMode} 的两个常量限制）。</li>
 *   <li>失去：实例化 billboard。{@code QuadParticleRenderState} 仍在 CPU 上逐 quad 展开四角，
 *       每颗粒子约 95~101 ns，十万颗就是 10 ms 量级。这是原版管线的物理上限，不是实现问题。</li>
 * </ul>
 */
public class EngineParticleRenderState implements ParticleGroupRenderState {

    /** 平躺时绕 X 轴转 90°：把基础 quad 所在的 XY 平面转到 XZ 平面。 */
    /**
     * 每次 capture 都会重排粒子列表；超过这个数量排序本身比画面收益更贵。
     *
     * <p><b>超了不是"不排"而是"静默不排"</b>：这个上限曾经只在注释里，
     * {@code engine sort} 照样回显「开（远→近提交）」，于是四万颗的场上你以为在排序、
     * 其实按生成顺序提交。现在 {@link #lastSortSkipped()} 会把实际情况报给命令层。
     */
    private static final int MAX_SORTED_PARTICLES = 20000;

    private static boolean depthSort = true;

    /** 上一帧实际参与排序的颗数（0 = 没排）。 */
    private static int lastSorted = 0;

    /** 上一帧因为超过 {@link #MAX_SORTED_PARTICLES} 而被跳过排序的颗数（0 = 没跳过）。 */
    private static int lastSortSkipped = 0;

    /**
     * 单颗光点在屏幕上的最大直径（像素），0 = 不限制（默认）。
     *
     * <p>这个夹取曾经默认开着 28 像素，用来防止"走进光云时满屏盘子"。但它有个致命副作用：
     * <b>越走近，光点反而被压得越小</b>，因为世界尺寸被按 {@code maxPixelSize / 投影直径}
     * 缩掉了。走进去看到的是"近处的小点、远处的大点"，与透视完全相反 —— 这就是
     * 「凑近了近处光点变小」的直接原因。
     *
     * <p>正确做法不是压尺寸而是压不透明度：尺寸照透视走（走近就变大，这是对的），
     * 只有在屏幕上大到快糊住视野时才让 alpha 退场，见 {@link #COVER_FADE_START}。
     * 所以这里默认关闭，保留开关只为做对照实验。
     */
    private static float maxPixelSize = 0.0f;

    public static void setMaxPixelSize(float pixels) {
        maxPixelSize = Math.max(0.0f, Math.min(400.0f, pixels));
    }

    public static float maxPixelSize() {
        return maxPixelSize;
    }

    /**
     * 按<b>屏幕覆盖率</b>淡出的阈值，单位是"占窗口高度的几分之几"。
     *
     * <p>以前这里是按距离淡出（0.4~1.6 格），结果是贴着相机的光点直接消失 ——
     * 而那个距离上，一颗 0.35 格的光点其实只有几十像素，根本不需要淡出。
     * 距离不是问题，屏幕占比才是：只有真的一颗光点摊到半屏以上，才该退场。
     *
     * <p>取值依据：0.55 屏高约等于"这颗光点比半个画面还高"，这时它已经不读作光点
     * 而是读作一片雾，用 alpha 退场比用尺寸压缩自然；1.20 屏高（比屏幕还高）时完全透明。
     */
    private static final float COVER_FADE_START = 0.55f;

    private static final float COVER_FADE_END = 1.20f;

    /**
     * 距离衰减的参考距离（格）。0 表示关闭。
     *
     * <p>要解决的是「远处的光点比眼前的光点还亮、直接把近处盖住」。加法混合下，
     * 每颗粒子的核心都是饱和白，远近一样白 —— 屏幕上就没有前后关系了，看着像一层层堆着。
     * 真实世界里同一个光源离得越远越暗，这里按 {@code 1/(1+d/ref)} 压一下亮度，
     * 近处仍是满亮度，远处（ref 的 4 倍处约 0.2）退成淡淡的背景，层次才回得来。
     *
     * <p>指数是<b>平方</b>，理由见 {@link #depthAtten(float)} 里的实测表：
     * 一团粒子投影面积 ∝ 1/d²，每像素叠的颗数 ∝ d²，所以单颗必须 ∝ 1/d² 才能让
     * 屏幕上的累计亮度不随距离变。一开始以为是"两次衰减"而用了 1/d，
     * 结果实测远/近比 1.13（远处仍然更亮）—— 那个直觉是错的。
     *
     * <p>参考距离从 12 抬到 60，是因为 12 在当时能解决问题，靠的是<b>顺手把亮度压下来了</b>：
     * 我们默认把粒子摆在 26~31 格外（{@code spawnShape} 用 radius*3.2），
     * 12 意味着 1/(1+31/12) ≈ 0.28，整幅画面暗掉七成。当时 {@code lookAlpha} 还是 0.6、
     * 核心也小，压完看着"层次分明"；现在 alpha 提到 1.0，0.28 就成了"整片都暗"。
     *
     * <p>实测（展示墙 6320 颗，856x480，midnight，alpha 1.0，hi200 = 亮度>200 的像素数）：
     * ref=12 → 389；ref=60 → 3186；ref=120 → 4232；ref=0（关）→ 6729。
     * 12 把 94% 的亮部吃掉了。60 是"离镜头 60 格才衰减到一半"，
     * 覆盖我们所有效果的常用距离（30 格内保留 67% 以上），同时仍保留远处降亮度的语义。
     */
    private static float depthAttenRef = 60.0f;
    private static float coverFadeStart = COVER_FADE_START;

    private static float coverFadeEnd = COVER_FADE_END;

    public static void setCoverFade(float start, float end) {
        coverFadeStart = Math.max(0.05f, Math.min(4.0f, start));
        coverFadeEnd = Math.max(coverFadeStart + 0.05f, Math.min(6.0f, end));
    }

    /** 距离衰减参考距离（格），0 = 关闭。 */
    public static void setDepthAtten(float ref) {
        depthAttenRef = Math.max(0.0f, Math.min(200.0f, ref));
    }

    public static float depthAttenRef() {
        return depthAttenRef;
    }

    /** 距离衰减系数：近处 1.0，远处趋 0（但永不为 0，否则远处会整片消失）。 */
    private static float depthAtten(float depth) {
        if (depthAttenRef <= 0.0f) {
            return 1.0f;
        }
        float d = Math.max(0.0f, depth) / depthAttenRef;
        // 平方而不是一次方，是实测逼出来的。一团 N 颗粒子在距离 d 处投影到屏幕上的
        // 面积 ∝ 1/d²，于是"每个像素上叠了几颗" ∝ d²。要让每像素的累计亮度不随距离
        // 变化，单颗贡献就必须 ∝ 1/d² —— 一次方只能抵掉一半，远处照样更亮。
        //
        // 实测（同一团 400 颗，站近 d=6 与站远 d=40，取窗口 p99.9）：
        //   atten=60 一次方：近 204 / 远 231 → 远/近 1.13（远处更亮）
        //   atten=40 一次方：188 / 220 → 1.17
        //   atten=30 一次方：204 / 213 → 1.04
        //   atten=20 一次方：204 / 204 → 1.00（刚好打平，但整体已经压暗）
        // 一次方要靠把 ref 压到 20 才追平，代价是整幅画面暗掉四成。
        // 平方之后 1/(1+d/ref)² 在 d=6/ref=60 得 0.83，d=40 得 0.36，比 1.13 反过来。
        return 1.0f / ((1.0f + d) * (1.0f + d));
    }

    public static float coverFadeStart() {
        return coverFadeStart;
    }

    public static float coverFadeEnd() {
        return coverFadeEnd;
    }

    /** 深度排序开关：关掉可以对照「原版的提交顺序」长什么样。 */
    public static void setDepthSort(boolean value) {
        depthSort = value;
    }

    public static boolean depthSort() {
        return depthSort;
    }

    /** 上一帧实际参与排序的颗数（0 = 没排）。 */
    public static int lastSorted() {
        return lastSorted;
    }

    /** 上一帧因为超过上限而没排序的颗数（0 = 没跳过）。 */
    public static int lastSortSkipped() {
        return lastSortSkipped;
    }

    /** 排序上限（颗）。命令层用它解释"为什么没排"。 */
    public static int maxSortedParticles() {
        return MAX_SORTED_PARTICLES;
    }

    private static final float HALF_PI = (float) (Math.PI / 2.0);

    /**
     * 原版的四元数粒子缓冲。它内部按 {@code SingleQuadParticle.Layer} 分桶
     * （{@code HashMap<Layer, Storage>}，每颗 12 float + 2 int），
     * {@code clear()} 只是把各桶的写指针归零，不释放内存，所以可以长期持有、每帧复用。
     */
    private final QuadParticleRenderState quad = new QuadParticleRenderState();

    /** 逐颗复用的朝向四元数，避免每颗粒子 new 一个。 */
    private final Quaternionf rotation = new Quaternionf();
    /** 表达式写的逐颗朝向，右乘到 {@link #rotation} 上；每帧复用，不新分配。 */
    private final Quaternionf exprOrient = new Quaternionf();

    /**
     * 渲染通道选择：0 = 原版 quad 通道（{@code submitQuadParticleGroup}，默认），
     * 1 = P2′ 自建通道（{@code submitCustomGeometry} + {@code RenderTypes.debugQuads()}，自己写顶点）。
     *
     * <p>存在的意义是让「两条通道在同一次运行里对比」成为可能 —— 尤其是证明
     * 「自建通道在 Iris 光影下不画」。Iris 的 {@code MixinShaderManager_Overrides} 只对
     * {@code IrisPipelines.coreShaderMap} 里登记过的管线换程序，不在表里的管线拿不到
     * {@code program} 就直接跳过，所以那条路上什么都画不出来。这个开关能把那句话变成
     * 一条可复现的指令，而不是只留在反编译结论里。
     *
     * <p>正式渲染永远走 0 号通道。
     */
    public static final int CHANNEL_QUAD = 0;
    public static final int CHANNEL_CUSTOM = 1;
    /**
     * 加法混合通道：自己编译一条 {@code BlendFunction.ADDITIVE} 的管线来画（见 {@link EnginePipeline}）。
     * 它不经过 {@code ShaderManager}，所以 Iris 接管不到它 —— 光影开着也能跑。
     */
    public static final int CHANNEL_ADDITIVE = 2;

    private static int channel = CHANNEL_QUAD;

    /**
     * 每颗粒子画几层 quad：1 = 单张（光晕交给光影 bloom），3 = 三层同心叠柔光。
     *
     * <p>默认单层，因为原版 end_rod 本身就是单层 —— 它的光晕是 bloom 加的。
     * 三层那种"半透明大圈"在暗背景上只会变成灰，达不到发光的效果。
     */
    // 观感参数（运行时可用 /particlex engine look 调，便于同一场景下逐组对比）
    /**
     * 粒子尺寸倍率。
     *
     * <p>从 2.5 降到 2.2 是跟着 {@code EngineSprite.lightProfile} 一起改的：新剖面
     * 把外侧三次曲线的起点拉回 1.0，alpha>0.1 的可见范围从占圆盘 33.8% 涨到 43.1%
     * （面积 +27%），同样的 2.5 倍会让每颗光点在屏幕上明显变胖一圈 ——
     * 而"光点看起来像一颗小珠子"依赖的正是"小而亮"，不是"大而柔"。
     * 参考原版 end_rod：quadSize 0.1 再乘 0.75 = 0.075 格，比我们小得多。
     */
    private static float lookSizeMul = 2.2f;    // 粒子尺寸倍率：13 格外约 22 像素，梯度看得清
    /**
     * 整体不透明度。默认 1.0，不再是 0.6。
     *
     * <p>0.6 是"看起来不刺眼"的取值，但它同时把 bloom 的路堵死了：
     * 光影在 composite5 里对 colortex3 做的是 {@code bloom *= bloom; bloom *= bloom; return bloom * 128.0}
     * （四次方再乘 128），只有源接近 1.0 的像素才会被扩散出来。
     * 顶点色经 alpha 混合后最大就是 alpha 本身，0.6 意味着屏幕上最亮只到 153/255，
     * 四次方之后只剩 2.6% —— 等于完全不发光。
     *
     * <p>实测（900 颗心形，atten 0，冻结 midnight）：
     * alpha 0.6 时 hi200=66、hi150=69；alpha 1.0 时 hi200=1033、hi150=4573。
     * 15~66 倍的亮部差距，全在这一个数上。
     */
    private static float lookAlpha = 1.0f;      // <0 表示用粒子自身 alpha
    private static float lookWhiten = 0.10f;
    /** 拖影段数，0 = 不画。段数是「往回取几个 tick 的位置」，不是像素长度。 */
    private static int trailCount = 0;    // 向白靠多少：越高越亮，但颜色越淡

    public static void setLook(float sizeMul, float alpha, float whiten) {
        lookSizeMul = Math.max(0.05f, Math.min(8.0f, sizeMul));
        lookAlpha = alpha < 0.0f ? -1.0f : Math.max(0.02f, Math.min(1.0f, alpha));
        lookWhiten = Math.max(0.0f, Math.min(1.0f, whiten));
    }

    public static float lookSizeMul() { return lookSizeMul; }
    public static float lookAlpha() { return lookAlpha; }
    public static void setTrailCount(int count) {
        trailCount = Math.max(0, Math.min(EngineParticle.TRAIL_MAX, count));
    }

    public static int trailCount() {
        return trailCount;
    }

    public static float lookWhiten() { return lookWhiten; }

    private static int glowLayers = 1;

    public static void setGlowLayers(int layers) {
        glowLayers = Math.max(1, Math.min(3, layers));
    }

    public static int glowLayers() {
        return glowLayers;
    }

    public static void setChannel(int value) {
        channel = value;
    }

    public static int channel() {
        return channel;
    }

    /** 自建通道用的扁平快照（只有在 {@link #CHANNEL_CUSTOM} 下才会被填）。 */
    private float[] rawX = new float[0];
    private float[] rawY = new float[0];
    private float[] rawZ = new float[0];
    private float[] rawSize = new float[0];
    private float[] rawRoll = new float[0];
    private int[] rawMode = new int[0];
    private int[] rawColor = new int[0];
    /**
     * 每颗粒子的朝向四元数。
     *
     * <p>自建通道曾经只按 {@code roll} 绕 Y 转、完全不跟随相机 —— 于是 {@code MODE_BILLBOARD}
     * 在那个通道里根本不正对镜头，侧看就退化成一条线。朝向必须和 quad 通道用同一个四元数，
     * 两个通道的观感才能对得上，所以这里把 {@link #rotationFor} 的结果一并快照下来。
     */
    private float[] rawQx = new float[0];
    private float[] rawQy = new float[0];
    private float[] rawQz = new float[0];
    private float[] rawQw = new float[0];
    /** {@link #rotateBasis} 的输出槽位，避免每颗粒子每帧分配一个向量。 */
    private float basisX;
    private float basisY;
    private float basisZ;
    private int rawCount;

    /** 自建通道的 PoseStack；{@code submitCustomGeometry} 会在提交时 {@code last().copy()} 快照。 */
    private final PoseStack poseStack = new PoseStack();

    /**
     * 把这一帧可见的粒子翻译进原版缓冲。
     *
     * <p>位置必须转成**相机相对坐标**（减 {@code camera.position()}）：原版 {@code extract}
     * 也是这么做的，因为随后 {@code QuadParticleFeatureRenderer} 会用
     * {@code DynamicTransforms}（模型视图矩阵）来变换这些顶点。少减这一下，粒子会飞出去
     * 一个相机坐标的距离 —— 在原点附近看不出来，走远了才暴露。
     *
     * <p>{@code scale} 传 {@code size * 2}：{@link QuadParticleRenderState#add} 的 scale 是
     * **全边长**（四角在 {@code ±0.5 * scale}），而 {@link EngineParticle#size()} 一直是
     * 半边长（P2′ 自己写顶点时用的是 {@code ±size}）。乘 2 是为了让视觉尺寸保持不变。
     */
    public void capture(List<EngineParticle> particles, Camera camera, float partialTickTime) {
        this.quad.clear();
        int n = particles.size();
        if (n == 0) {
            return;
        }
        Vec3 cam = camera.position();
        // 深度排序：alpha 混合是「后画的盖住先画的」，原版不排序，于是密集重叠时
        // 谁盖谁看提交顺序，出现一块块随视角跳变的色斑。从远到近提交能让
        // 半透明叠加符合直觉；代价是 n log n 一次排序，超过上限就跳过（那时已经糊成一片）。
        // 排序与不排序都要把"这一帧到底排了多少"记下来：命令回显与诊断靠它，
        // 否则「开了排序」和「排序真的发生了」在界面上是同一句话。
        if (depthSort && n <= MAX_SORTED_PARTICLES) {
            particles.sort((a, b) -> Double.compare(b.squaredDistanceTo(cam), a.squaredDistanceTo(cam)));
            lastSorted = n;
            lastSortSkipped = 0;
        } else {
            lastSorted = 0;
            lastSortSkipped = depthSort ? n : 0;
        }
        float centerDistance = this.centerDistance(particles, cam);
        for (int i = 0; i < n; i++) {
            EngineParticle p = particles.get(i);
            this.rotationFor(p, camera);
            this.addGlow(p, cam, partialTickTime, centerDistance);
        }
        if (channel == CHANNEL_CUSTOM || channel == CHANNEL_ADDITIVE) {
            this.snapshotRaw(particles, cam, camera, partialTickTime);
        }
    }

    /**
     * 一颗粒子画三层 quad：外晕、内晕、核心。
     *
     * <p>这是做出"自发光的柔光"唯一靠得住的办法。原版粒子一颗只能是"一张贴图乘一个颜色"，
     * 边缘就是贴图的边缘；而我们能对同一位置提交任意多个 quad —— 于是可以用三层不同大小、
     * 不同 alpha 的同心 quad 叠出「中心亮、向外快速衰减到透明」的径向亮度曲线。
     * 贴图本身的马赛克被外圈那层大而淡的晕盖住，看起来就是一团光而不是一个圆片。
     *
     * <p>三层共用一个朝向四元数，三层同心，所以不会出现错位。
     * 渲染量变成三倍，但粒子数不变 —— 五千颗仍然是五千颗的数据。
     */
    /** 竖直焦距（像素）：fov 是竖直视角，窗口高度是帧缓冲高度。 */
    private static float focalPixels() {
        Minecraft mc = Minecraft.getInstance();
        double fovDegrees = mc.options.fov().get();
        double height = mc.getWindow().getHeight();
        return (float) (0.5 * height / Math.tan(Math.toRadians(fovDegrees) * 0.5));
    }

    private void addGlow(EngineParticle p, Vec3 cam, float partialTickTime, float centerDistance) {
        float x = (float) (p.lerpX(partialTickTime) - cam.x);
        float y = (float) (p.lerpY(partialTickTime) - cam.y);
        float z = (float) (p.lerpZ(partialTickTime) - cam.z);
        float qx = this.rotation.x;
        float qy = this.rotation.y;
        float qz = this.rotation.z;
        float qw = this.rotation.w;
        // UV 跟着档位走：自建贴图整张就是一个圆盘（0..1），
        // 而 end_rod 那一档借的是原版图集里 glitter_7 的那一小格。
        SingleQuadParticle.Layer layer = EngineSprite.layer();
        float[] uv = EngineSprite.uv();
        float u0 = uv[0];
        float u1 = uv[1];
        float v0 = uv[2];
        float v1 = uv[3];
        int light = p.getLightCoords(partialTickTime);
        // 深度补偿用的是「相对形状中心」的比例，不是绝对距离：球正面离相机近、背面远，
        // 不做补偿时正面粒子在屏幕上比背面大一倍多，看着就是"凹凸不平、密度不均"。
        // 补偿后屏幕大小一致；而人整体走远时中心距离一起变大，整体照常按透视缩小。
        float base = p.size() * lookSizeMul;            // 半边长；quad.add 的 scale 是全边长
        // 生命周期曲线：淡入淡出与首尾尺寸是独立乘子，与任何 alpha/尺寸来源相乘，
        // 所以「散开变淡 + 呼吸」同时开不会互相覆盖（这是 P4 的验收判据）。
        base *= p.lifeScale();
        // 这里曾经有一段「按 depth/centerDistance 补偿」的代码，把球背面（离相机远）的粒子
        // 放大到和正面一样，为的是消除球面上的大小不均。副作用是<b>远处整片粒子也一起变大</b>：
        // 形状缩小的同时粒子不变小，看起来就是"远处一堆大点糊在一起"。
        // 透视就该整体一起缩 —— 原版 end_rod 走远了也是变小，没有谁去补偿。
        // 真的出现大小不均，那是形状抖动造成的，应该在生成端解决，不是在这里放大。
        // 投影直径（像素）。既用来做可选的尺寸封顶，也用来决定「要不要因为太大而退场」。
        // 注意这里算的是<b>全边长</b>的投影，不是半径。
        double depth = Math.sqrt(x * x + y * y + z * z);
        float apparent = depth > 0.05
                ? (float) (base * 2.0 / depth) * focalPixels()
                : Float.MAX_VALUE;
        if (maxPixelSize > 0.0f && apparent > maxPixelSize) {
            base *= maxPixelSize / apparent;
            apparent = maxPixelSize;
        }
        // 用带了亮度增益的通道值：engine lum 必须能影响这一条路径，
        // 否则在光影下（自建通道不画）它就是一条死命令。
        float r = p.renderRed();
        float g = p.renderGreen();
        float b = p.renderBlue();
        // 乘上粒子自己的 alpha 而不是整个替换：形状层会给外缘粒子调低 alpha 做「中心亮边缘淡」，
        // 一刀切成常量的话那层梯度就没了。
        float a = lookAlpha >= 0.0f
                ? lookAlpha * clamp01(p.alphaValue())
                : p.alphaValue();
        // 生命周期曲线的 alpha 乘子：与上面的来源相乘，不替换任何一方。
        a *= p.lifeAlpha();
        // 显示距离的淡出：engine range 的 near..far 之间线性降到 0。
        // 乘子而不是替换，与上面几条同一个理由 —— 想让远处"先变淡再消失"，
        // 不然 64 格那条线上会看到整片粒子一起啪地没有。
        a *= clamp01(p.rangeFade());
        // 距离衰减：远处的光点不该和眼前的一样亮，否则加法混合下前后关系就没了。
        a *= depthAtten((float) depth);
        // 按屏幕覆盖率淡出（取代原来的按距离淡出）。
        // 原来的 0.4~1.6 格是把"贴脸"当问题，实测那个距离上一颗光点只有几十像素，
        // 结果是站在光云里时眼前一片空白、光点一个都不剩。真正该退场的是"一颗光点
        // 大到快糊满屏幕"那一刻，而那由屏幕占比决定，与距离没有固定关系。
        float screenHeight = Minecraft.getInstance().getWindow().getHeight();
        float cover = screenHeight > 0.0f ? apparent / screenHeight : 0.0f;
        float coverFade = cover <= coverFadeStart ? 1.0f
                : Math.max(0.0f, 1.0f - (cover - coverFadeStart) / (coverFadeEnd - coverFadeStart));
        a *= coverFade;
        if (glowLayers >= 3) {
            // 三层的意思不是"叠亮度"，是拆开一件东西的两个职责：
            // 核心负责「亮」（小而实，撑住 bloom 需要的亮源尺寸），
            // 外两层负责「透」（大而极淡，背景能透过来，边界是渐隐的不是一圈硬边）。
            // 只用一层时这两个职责必然打架 —— 要么不透，要么不亮。
            // 外晕：4.6 倍大小、10% 不透明度，把核心那一圈边界化开
            this.quad.add(layer, x, y, z, qx, qy, qz, qw,
                    base * 3.8f, u0, u1, v0, v1, pack(r, g, b, a * 0.05f), light);
            // 内晕：2.4 倍、26%，颜色最饱和的一层，光晕的主体
            this.quad.add(layer, x, y, z, qx, qy, qz, qw,
                    base * 2.0f, u0, u1, v0, v1, pack(r, g, b, a * 0.13f), light);
            // 核心：只比粒子本体大一点，近白，负责亮
            this.quad.add(layer, x, y, z, qx, qy, qz, qw,
                    base * 1.1f, u0, u1, v0, v1,
                    pack(lerp(r, 1.0f, 0.55f), lerp(g, 1.0f, 0.55f), lerp(b, 1.0f, 0.55f),
                            Math.min(1.0f, a * 1.05f)), light);
        } else {
            // 单层：只有一张 quad，光晕交给光影的 bloom —— 这正是原版 end_rod 的做法。
            // 半透明白叠在暗背景上只会得到灰，叠三层也一样灰，所以"多叠几层"当不了光晕。
            this.quad.add(layer, x, y, z, qx, qy, qz, qw,
                    base * 2.0f, u0, u1, v0, v1,
                    pack(lerp(r, 1.0f, lookWhiten), lerp(g, 1.0f, lookWhiten), lerp(b, 1.0f, lookWhiten),
                            Math.min(1.0f, a)), light);
        }
        // 拖影：把前几个 tick 的位置也各画一张，越旧越淡、越小。
        // 静止时它们和本体完全重叠（看不出任何变化），一旦运动就拉出短尾 ——
        // 这正是「静止是珠、运动是流」里那条"流"的最便宜实现，
        // 代价只是每颗粒子多画 1~4 张 quad（远景建议关掉，否则远处会糊成一片）。
        int tail = Math.min(trailCount, p.trailCount());
        for (int t = 1; t <= tail; t++) {
            float fade = 1.0f - (float) t / (float) (tail + 1);
            this.quad.add(layer,
                    (float) (p.trailX(t) - cam.x), (float) (p.trailY(t) - cam.y), (float) (p.trailZ(t) - cam.z),
                    qx, qy, qz, qw,
                    base * 2.0f * (0.55f + 0.45f * fade), u0, u1, v0, v1,
                    pack(r, g, b, a * fade * 0.55f), light);
        }
    }

    private static int pack(float r, float g, float b, float a) {
        int ai = Math.round(Math.max(0.0f, Math.min(1.0f, a)) * 255.0f);
        return (ai << 24)
                | (Math.round(clamp01(r) * 255.0f) << 16)
                | (Math.round(clamp01(g) * 255.0f) << 8)
                | Math.round(clamp01(b) * 255.0f);
    }

    private static float clamp01(float v) {
        return Math.max(0.0f, Math.min(1.0f, v));
    }

    private static float lerp(float from, float to, float t) {
        return from + (to - from) * t;
    }

    /**
     * 自建通道用的扁平快照：只存位置/尺寸/朝向/颜色，顶点在 submit 里现算。
     *
     * <p>每颗的朝向在这里**重新算一次**，不能复用 {@link #capture} 那个循环留下的
     * {@link #rotation} —— 那个字段只保留最后一颗粒子的值，于是所有粒子会拿到同一个四元数，
     * 三种朝向在自建通道里看不出区别（实测 mode 0/1/2 的 mean 差 0.04，等于没生效）。
     * {@code rotationFor} 只读相机与粒子自身字段，重算是幂等的。
     */
    private void snapshotRaw(List<EngineParticle> particles, Vec3 cam, Camera camera, float partialTickTime) {
        int n = particles.size();
        this.ensureRawCapacity(n);
        for (int i = 0; i < n; i++) {
            EngineParticle p = particles.get(i);
            this.rawX[i] = (float) (p.lerpX(partialTickTime) - cam.x);
            this.rawY[i] = (float) (p.lerpY(partialTickTime) - cam.y);
            this.rawZ[i] = (float) (p.lerpZ(partialTickTime) - cam.z);
            this.rawSize[i] = p.size();
            this.rawRoll[i] = p.roll();
            this.rawMode[i] = p.mode();
            this.rawColor[i] = p.argb();
            this.rotationFor(p, camera);
            this.rawQx[i] = this.rotation.x;
            this.rawQy[i] = this.rotation.y;
            this.rawQz[i] = this.rotation.z;
            this.rawQw[i] = this.rotation.w;
        }
        this.rawCount = n;
    }

    private void ensureRawCapacity(int needed) {
        if (this.rawX.length >= needed) {
            return;
        }
        int capacity = Math.max(needed, Math.max(16, this.rawX.length * 2));
        this.rawX = new float[capacity];
        this.rawY = new float[capacity];
        this.rawZ = new float[capacity];
        this.rawSize = new float[capacity];
        this.rawRoll = new float[capacity];
        this.rawMode = new int[capacity];
        this.rawColor = new int[capacity];
        this.rawQx = new float[capacity];
        this.rawQy = new float[capacity];
        this.rawQz = new float[capacity];
        this.rawQw = new float[capacity];
    }

    @Override
    public void clear() {
        this.quad.clear();
        this.rawCount = 0;
    }

    /**
     * 按 {@link EngineParticle#mode()} 算朝向四元数。
     *
     * <p>基础 quad 在 XY 平面（z = 0），法线指向 +Z，所以「朝向」就是把 +Z 转到目标方向。
     * 原版只给两档（{@code LOOKAT_XYZ} 正对相机 / {@code LOOKAT_Y} 只保留偏航），
     * 这里能表达任意朝向 —— 这正是 P2″ 相对原版粒子类的增益。
     */
    /**
     * 相机到形状中心的距离。用它做深度补偿的基准：每颗按「自己到相机的距离 / 中心距离」
     * 反向缩放，屏幕上的大小就和中心处的粒子一致 —— 近侧不再撑大、远侧不再缩没。
     * 基准是相对量，所以整个人走远时中心距离一起变大，整体照常按透视缩小。
     */
    private float centerDistance(List<EngineParticle> particles, Vec3 cam) {
        for (int i = 0; i < particles.size(); i++) {
            EngineParticle p = particles.get(i);
            if (!p.hasOrbit()) {
                continue;
            }
            double dx = p.orbitCenterX() - cam.x;
            double dy = p.orbitCenterY() - cam.y;
            double dz = p.orbitCenterZ() - cam.z;
            return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
        return 0.0f;
    }

    private void rotationFor(EngineParticle particle, Camera camera) {
        switch (particle.mode()) {
            case EngineParticles.MODE_BILLBOARD ->
                    // 正对相机：直接拿相机的旋转。等价于原版 LOOKAT_XYZ。
                    this.rotation.set(camera.rotation());
            case EngineParticles.MODE_UPRIGHT ->
                    // 竖直平面，绕 Y 轴自转：从单位四元数起转，不跟随相机。
                    // 这在正上方俯视时会退化成一条线，代价换的是「像一片会转的纸」的观感。
                    this.rotation.identity().rotateY(particle.roll());
            default ->
                    // 平躺在 XZ 平面：先把 XY 平面绕 X 转 90°（Y 轴 → Z 轴），再绕 Y 自转。
                    // 注意旋转顺序：rotateX 在前、rotateY 在后，等价于 body-fixed 的 Y 轴自转。
                    this.rotation.identity().rotateX(HALF_PI).rotateY(particle.roll());
        }
        // 表达式写的逐颗朝向：右乘 = 在这颗粒子自己的局部坐标里转，不改变它「正对相机/立着」那层基。
        // 放在最后而不是塞进每个 case，是为了三种 mode 共用一条路径，也不会漏掉自建通道的快照
        //（snapshotRaw 也走这里）。
        if (particle.hasExprOrient()) {
            this.exprOrient.set(particle.exprOrientX(), particle.exprOrientY(),
                    particle.exprOrientZ(), particle.exprOrientW());
            this.rotation.mul(this.exprOrient);
        }
    }

    /**
     * 交给原版的 quad 粒子渲染器。
     *
     * <p>{@code submitQuadParticleGroup} 会在 {@code SubmitNodeCollection} 里落一个
     * {@code ParticleSubmit}，最终由 {@code QuadParticleFeatureRenderer} 执行 —— 那条管线
     * 就是 {@code RenderPipelines.TRANSLUCENT_PARTICLE}，在 Iris 的覆盖表里，
     * 所以光影开着时走的是光影包的粒子程序，光照、阴影、泛光全都正常。
     */
    @Override
    public void submit(SubmitNodeCollector collector, CameraRenderState camera) {
        if (channel == CHANNEL_CUSTOM || channel == CHANNEL_ADDITIVE) {
            this.submitCustom(collector);
            return;
        }
        if (this.quad.isEmpty()) {
            return;
        }
        collector.submitQuadParticleGroup(this.quad);
    }

    /**
     * P2′ 通道：自己算顶点、走 {@code submitCustomGeometry}。
     *
     * <p>顶点格式 {@code POSITION_COLOR} 没有 UV2，所以不受光照图影响 —— 暗处的粒子不会变暗。
     * 这正是它在光影下失效之外的另一半差别：拿不到光照，也就谈不上"光影的光照感"。
     */
    private void submitCustom(SubmitNodeCollector collector) {
        int n = this.rawCount;
        if (n == 0) {
            return;
        }
        // 加法通道用自己编译的管线（RenderType 走反射创建，见 EnginePipeline）；
        // 编译失败就退回原版 debugQuads，不会因为一条渲染实验把粒子整体搞没。
        net.minecraft.client.renderer.rendertype.RenderType type = RenderTypes.debugQuads();
        if (channel == CHANNEL_ADDITIVE) {
            net.minecraft.client.renderer.rendertype.RenderType additive = EnginePipeline.additive();
            if (additive != null && EnginePipeline.ensureReady()) {
                type = additive;
            }
        }
        boolean additive = channel == CHANNEL_ADDITIVE && type != RenderTypes.debugQuads();
        collector.submitCustomGeometry(this.poseStack, type, (pose, buffer) -> {
            for (int i = 0; i < n; i++) {
                if (additive) {
                    this.writeQuadTextured(buffer, pose, i);
                } else {
                    this.writeQuad(buffer, i);
                }
            }
        });
    }

    /**
     * 加法通道的顶点：{@code POSITION_COLOR} 换成 {@code PARTICLE}（多一个 UV0），
     * UV 从 (0,0) 到 (1,1)，片元着色器拿它在单位圆里算径向剖面 —— 这样不需要任何贴图。
     *
     * <p>四个角由「朝向四元数转出来的两条基向量」张成，与 quad 通道同一个四元数。
     * 旧版这里只按 roll 绕 Y 转、不跟随相机，所以 {@code MODE_BILLBOARD} 在这个通道里
     * 侧看会退化成一条线 —— 两个通道观感对不上，对照实验的结论也就不可信。
     */
    private void writeQuadTextured(VertexConsumer buffer, PoseStack.Pose pose, int i) {
        float cx = this.rawX[i];
        float cy = this.rawY[i];
        float cz = this.rawZ[i];
        float s = this.rawSize[i];
        int argb = this.rawColor[i];
        // 两颗基向量：四元的旋转是线性的，转 (s,0,0) 与 (0,s,0) 再线性组合即可，
        // 比逐角转四次省一半。基向量与位置都在相机相对坐标系里，朝向已经含了相机旋转。
        this.rotateBasis(i, s, 0.0f);
        float axx = this.basisX;
        float axy = this.basisY;
        float axz = this.basisZ;
        this.rotateBasis(i, 0.0f, s);
        float ayx = this.basisX;
        float ayy = this.basisY;
        float ayz = this.basisZ;
        texturedVertex(buffer, pose, cx - axx - ayx, cy - axy - ayy, cz - axz - ayz, 0.0f, 0.0f, argb);
        texturedVertex(buffer, pose, cx + axx - ayx, cy + axy - ayy, cz + axz - ayz, 1.0f, 0.0f, argb);
        texturedVertex(buffer, pose, cx + axx + ayx, cy + axy + ayy, cz + axz + ayz, 1.0f, 1.0f, argb);
        texturedVertex(buffer, pose, cx - axx + ayx, cy - axy + ayy, cz - axz + ayz, 0.0f, 1.0f, argb);
    }

    /** 用第 i 颗的四元数旋转 (x, y, 0)，结果落在 basis 三个字段里（避免逐颗分配对象）。 */
    private void rotateBasis(int i, float x, float y) {
        float qx = this.rawQx[i];
        float qy = this.rawQy[i];
        float qz = this.rawQz[i];
        float qw = this.rawQw[i];
        // t = 2 * (q_vec × v)，v' = v + qw * t + q_vec × t
        float tx = 2.0f * (qy * 0.0f - qz * y);
        float ty = 2.0f * (qz * x - qx * 0.0f);
        float tz = 2.0f * (qx * y - qy * x);
        this.basisX = x + qw * tx + (qy * tz - qz * ty);
        this.basisY = y + qw * ty + (qz * tx - qx * tz);
        this.basisZ = qw * tz + (qx * ty - qy * tx);
    }

    private static void texturedVertex(VertexConsumer buffer, PoseStack.Pose pose,
                                       float x, float y, float z, float u, float v, int argb) {
        buffer.addVertex(pose, x, y, z).setUv(u, v).setColor(argb).setLight(0x00F000F0);
    }

    private void writeQuad(VertexConsumer buffer, int i) {
        float cx = this.rawX[i];
        float cy = this.rawY[i];
        float cz = this.rawZ[i];
        float s = this.rawSize[i];
        int argb = this.rawColor[i];
        float cos = (float) Math.cos(this.rawRoll[i]);
        float sin = (float) Math.sin(this.rawRoll[i]);
        float ax = cos * s;
        float az = sin * s;
        if (this.rawMode[i] == EngineParticles.MODE_FLAT) {
            // 躺在 XZ 平面上，绕 Y 轴自转
            float bx = -sin * s;
            float bz = cos * s;
            quadVertex(buffer, cx - ax - bx, cy, cz - az - bz, argb);
            quadVertex(buffer, cx + ax - bx, cy, cz + az - bz, argb);
            quadVertex(buffer, cx + ax + bx, cy, cz + az + bz, argb);
            quadVertex(buffer, cx - ax + bx, cy, cz - az + bz, argb);
        } else {
            // 竖直平面，绕 Y 轴自转到某个固定朝向（不做相机跟随，所以侧看会变成一条线）
            quadVertex(buffer, cx - ax, cy - s, cz - az, argb);
            quadVertex(buffer, cx + ax, cy - s, cz + az, argb);
            quadVertex(buffer, cx + ax, cy + s, cz + az, argb);
            quadVertex(buffer, cx - ax, cy + s, cz - az, argb);
        }
    }

    private static void quadVertex(VertexConsumer buffer, float x, float y, float z, int argb) {
        buffer.addVertex(x, y, z).setColor(argb);
    }
}
