package com.isgk.pc.client.engine;

import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderSource;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 粒子专属的渲染管线：<b>加法混合</b>。
 *
 * <p>为什么需要它：原版粒子的 {@code Layer.TRANSLUCENT} 走 {@code TRANSLUCENT_PARTICLE}，是标准的
 * alpha-over（{@code src*a + dst*(1-a)}）。半透明白叠在暗背景上必然得到灰，叠得越多越灰，
 * 所以"发光"这件事在这条管线上做不出来 —— 那是颜料模型，光不是这么叠的。
 * 加法混合（{@code src + dst}）才是光：叠得越多越亮，最终收敛到白，中心自然比边缘亮。
 *
 * <p>为什么能绕开 Iris：Iris 只接管 {@code ShaderManager} 解析管线的那一个入口，把登记表里的
 * 管线换成光影包编译出的程序（{@code core/particle} → {@code gbuffers_particles}），表里没有的
 * 管线拿到 {@code null} 程序、整条跳过绘制。这里不去登记表，而是自己
 * {@code device.compilePipeline(...)} 编译、塞进<b>当前</b>的 {@code PipelineCache}，
 * 于是 {@code RenderSystem.getCompiledPipeline} 能查到它，用的又是我们指定的 GLSL。
 */
public final class EnginePipeline {

    private static final Logger LOG = LoggerFactory.getLogger("particle-lab/engine-pipeline");

    private static final String NAME = "particlex_engine_additive";
    private static final Identifier LOCATION = Identifier.fromNamespaceAndPath("particlex", "engine_additive");
    private static final Pattern INCLUDE = Pattern.compile("#include\\s*<([^>]+)>");
    /** 我们自己的着色器，放在 mod 的 {@code assets/particlex/shaders/core/} 下。 */
    private static final Identifier SHADER = Identifier.fromNamespaceAndPath("particlex", "core/engine_glow");

    private static RenderPipeline pipeline;
    private static CompiledRenderPipeline compiledPipeline;
    private static RenderType renderType;
    private static boolean initialized;
    private static String failure;
    /**
     * 第二条管线：术语上仍是原版粒子管线，<b>唯一差别是关掉深度写入</b>。
     *
     * <p>为什么必须要它：{@code RenderPipelines.PARTICLE_SNIPPET} 用的是
     * {@code DepthStencilState.DEFAULT}（{@code writeDepth = true}），于是一颗粒子只要它的
     * 片元 alpha ≥ 0.1，就把它那片 quad 的深度写进去；后面同像素的粒子被
     * {@code GREATER_THAN_OR_EQUAL} 拒掉。半透明粒子的"尾巴"本来就又大又淡，
     * 结果就是**每颗光点都在替后面的光点做遮挡**——叠起来是一块块暗斑，
     * 转动视角时亮的是正对相机那几颗，整体像"看向哪部分哪部分才发光"。
     *
     * <p>关掉深度写之后，粒子之间只剩 alpha 混合，谁先画谁后画不再决定可见性。
     *
     * <p>难处在于：自建管线进不了 Iris 的白名单（{@code IrisPipelines.coreShaderMap} 只登记了
     * 原版的 {@code OPAQUE_PARTICLE} / {@code TRANSLUCENT_PARTICLE}），光影开着时拿到 null 程序、
     * 整条不画。解法用 {@code IrisPipelines.copyPipeline(TRANSLUCENT_PARTICLE, ours)}
     * —— 它把我们的管线映射到 {@code TRANSLUCENT_PARTICLE} 同一个 {@code ShaderKey.PARTICLES_TRANS}，
     * 而 Iris 的 {@code iris$createInfo} 是**从我们的管线取深度状态**的，
     * 所以"用光影的程序渲染 + 我们自己的深度状态"两件事同时成立。
     */
    private static RenderPipeline noDepthPipeline;
    private static CompiledRenderPipeline noDepthCompiled;
    private static boolean noDepthInitialized;
    private static String noDepthFailure;
    private static final String NO_DEPTH_NAME = "particlex_engine_nodepth";
    private static final Identifier NO_DEPTH_LOCATION =
            Identifier.fromNamespaceAndPath("particlex", "engine_nodepth");

    private EnginePipeline() {
    }

    /** 加法混合的 RenderType；初始化失败返回 {@code null}，调用方回落到原版通道。 */
    public static RenderType additive() {
        if (!initialized) {
            initialized = true;
            try {
                renderType = create();
            } catch (Throwable t) {
                failure = t.getClass().getSimpleName() + ": " + t.getMessage();
                LOG.error("引擎粒子加法管线初始化失败，回落原版通道", t);
                renderType = null;
            }
        }
        return renderType;
    }

    public static String failure() {
        return failure;
    }

    private static RenderType create() throws Exception {
        // 以原版 DEBUG_QUADS 为模板：同样的顶点格式（Pos+Color）、图元与深度状态，
        // 唯一差别是 ColorTargetState 换成 ADDITIVE。这样顶点写法不用改。
        RenderPipeline base = RenderPipelines.DEBUG_QUADS;

        RenderPipeline.Builder builder = RenderPipeline.builder();
        for (BindGroupLayout layout : base.getBindGroupLayouts()) {
            builder.withBindGroupLayout(layout);
        }
        RenderPipeline pipeline = builder
                .withLocation(LOCATION)
                // 必须用 Identifier 重载：String 重载会强制加上 minecraft: 前缀
                .withVertexShader(SHADER)
                .withFragmentShader(SHADER)
                // PARTICLE 格式（Position / UV0 / Color / UV2）：UV 只用来在片元里算径向剖面，
                // UV2 不参与计算 —— 光点不该被方块光照图压暗。
                .withVertexBinding(0, com.mojang.blaze3d.vertex.DefaultVertexFormat.PARTICLE)
                .withPrimitiveTopology(base.getPrimitiveTopology())
                .withDepthStencilState(base.getDepthStencilState())
                .withCull(false)
                .withColorTargetState(new ColorTargetState(Optional.of(BlendFunction.ADDITIVE),
                        com.mojang.renderpearl.api.GpuFormat.RGBA8_UNORM, ColorTargetState.WRITE_COLOR))
                .build();

        ResourceShaderSource source = new ResourceShaderSource(Minecraft.getInstance(), pipeline);
        CompiledRenderPipeline compiled = RenderSystem.getDevice()
                .compilePipeline(pipeline, source, Runnable::run)
                .join()
                .finishCompile();

        // 塞进当前的管线缓存，让 RenderSystem.getCompiledPipeline 正常查到。
        // 不要动 setFallbackPipelineCache —— 那是全局兜底，换掉之后任何在 current 里查不到的
        // 管线都会落到我们的空缓存上，拿到 null 程序再交给 GL 就是一次 JVM 级崩溃。
        // 两个缓存都塞：getCompiledPipelineNullable 先查 current 再查 fallback，
        // 而 current 会在资源重载时被整个换掉，只塞一处迟早查不到。
        insertEverywhere(pipeline, compiled);

        EnginePipeline.pipeline = pipeline;
        EnginePipeline.compiledPipeline = compiled;
        RenderSetup setup = RenderSetup.builder(pipeline).createRenderSetup();
        Method create = RenderType.class.getDeclaredMethod("create", String.class, RenderSetup.class);
        create.setAccessible(true);
        return (RenderType) create.invoke(null, NAME, setup);
    }

    /**
     * 关掉深度写入的粒子管线；初始化失败返回 {@code null}，调用方用原版 Layer。
     *
     * <p>它和 {@link #additive()} 是两件事：加法通道解决"叠得越多越亮"，这条解决
     * "谁先画谁挡谁"。两条都要，但在光影下只有这条能活（加法通道进不了 Iris 白名单）。
     */
    public static RenderPipeline noDepthPipeline() {
        if (!noDepthInitialized) {
            noDepthInitialized = true;
            try {
                createNoDepth();
            } catch (Throwable t) {
                noDepthFailure = t.getClass().getSimpleName() + ": " + t.getMessage();
                LOG.error("引擎粒子无深度管线初始化失败，回落原版 Layer", t);
                noDepthPipeline = null;
                noDepthCompiled = null;
            }
        }
        return noDepthPipeline;
    }

    public static String noDepthFailure() {
        return noDepthFailure;
    }

    /**
     * 提交前确认无深度管线还在缓存里；不在就补插。
     *
     * <p>和 {@link #ensureReady()} 同样的道理：Iris 的注入点直接对返回值解引用，
     * 查表拿到 null 就是一次崩溃而不是"不画"。
     */
    public static boolean ensureNoDepthReady() {
        if (noDepthPipeline == null || noDepthCompiled == null) {
            return false;
        }
        try {
            if (RenderSystem.getCompiledPipelineNullable(noDepthPipeline) != null) {
                return true;
            }
            insertEverywhere(noDepthPipeline, noDepthCompiled);
            return RenderSystem.getCompiledPipelineNullable(noDepthPipeline) != null;
        } catch (Throwable t) {
            noDepthFailure = t.getClass().getSimpleName() + ": " + t.getMessage();
            LOG.warn("无深度管线查表失败，本条通道停用", t);
            return false;
        }
    }

    private static void createNoDepth() throws Exception {
        // 模板就是原版那条半透明粒子管线：顶点格式、绑定组、图元、混合方式全都照抄，
        // 只把 DepthStencilState 从 DEFAULT（writeDepth = true）换成不写深度。
        RenderPipeline base = RenderPipelines.TRANSLUCENT_PARTICLE;

        RenderPipeline.Builder builder = RenderPipeline.builder();
        for (BindGroupLayout layout : base.getBindGroupLayouts()) {
            builder.withBindGroupLayout(layout);
        }
        DepthStencilState original = base.getDepthStencilState();
        DepthStencilState noDepth = new DepthStencilState(
                original == null ? CompareOp.GREATER_THAN_OR_EQUAL : original.depthTest(), false);

        RenderPipeline created = builder
                .withLocation(NO_DEPTH_LOCATION)
                .withVertexShader("core/particle")
                .withFragmentShader("core/particle")
                .withVertexBinding(0, com.mojang.blaze3d.vertex.DefaultVertexFormat.PARTICLE)
                .withPrimitiveTopology(base.getPrimitiveTopology())
                .withDepthStencilState(noDepth)
                .withCull(false)
                .withColorTargetState(new ColorTargetState(Optional.of(BlendFunction.TRANSLUCENT),
                        com.mojang.renderpearl.api.GpuFormat.RGBA8_UNORM, ColorTargetState.WRITE_COLOR))
                .build();

        // 着色器用原版 core/particle（和模板同一份，走 ShaderManager 的常规资源），
        // 所以这里的 ShaderSource 只需要能读到它即可 —— 复用已有的读资源逻辑。
        ResourceShaderSource source = new ResourceShaderSource(Minecraft.getInstance(), created);
        CompiledRenderPipeline compiled = RenderSystem.getDevice()
                .compilePipeline(created, source, Runnable::run)
                .join()
                .finishCompile();

        insertEverywhere(created, compiled);

        // 关键：把自己挂到 Iris 的白名单上，复用 TRANSLUCENT_PARTICLE 的 ShaderKey。
        // 这一步只在装了 Iris 时有意义；没装 Iris 时它是无害的空操作（类找不到就跳过）。
        registerWithIris(created);

        noDepthPipeline = created;
        noDepthCompiled = compiled;
    }

    /**
     * 让 Iris 认识我们的管线。
     *
     * <p>用反射而不是编译期依赖：Iris 是可选模组，装了才需要这一步。
     * {@code copyPipeline} 只是往静态 map 里放一条映射，不会自己绘制任何东西，
     * 所以重复调用是安全的（同 key 覆盖同一个 Function）。
     */
    private static void registerWithIris(RenderPipeline ours) {
        try {
            Class<?> clazz = Class.forName("net.irisshaders.iris.pipeline.IrisPipelines");
            Method copy = clazz.getMethod("copyPipeline", RenderPipeline.class, RenderPipeline.class);
            copy.invoke(null, RenderPipelines.TRANSLUCENT_PARTICLE, ours);
            LOG.info("无深度粒子管线已挂到 Iris 白名单（复用 TRANSLUCENT_PARTICLE 的 ShaderKey）");
        } catch (ClassNotFoundException e) {
            LOG.info("没装 Iris，无深度管线不需要白名单登记");
        } catch (Throwable t) {
            LOG.warn("挂 Iris 白名单失败，光影下这条管线不会绘制", t);
        }
    }

    private static void insertEverywhere(RenderPipeline pipeline, CompiledRenderPipeline compiled) throws Exception {
        for (String name : new String[]{"currentPipelineCache", "fallbackPipelineCache"}) {
            PipelineCache cache = cache(name);
            if (cache != null) {
                cache.insert(pipeline, compiled);
            }
        }
    }

    private static PipelineCache cache(String fieldName) throws Exception {
        Field field = RenderSystem.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        return (PipelineCache) field.get(null);
    }

    /**
     * 我们的管线必须<b>在查表前</b>确实在缓存里。
     *
     * <p>Iris 的 {@code redirectIrisProgram} 注入在 {@code RenderSystem.getCompiledPipelineNullable}
     * 的返回处，它直接 {@code cir.getReturnValue().backendRenderPipeline()}；只要查表返回 null，
     * 它就是一个空指针崩溃（不是"不画"）。所以这里在提交前自己查一次，查不到就补插，
     * 仍然查不到就干脆不用这条通道 —— 宁可回落到原版，也不能让游戏崩。
     */
    public static boolean ensureReady() {
        if (pipeline == null || compiledPipeline == null) {
            return false;
        }
        try {
            if (RenderSystem.getCompiledPipelineNullable(pipeline) != null) {
                return true;
            }
            insertEverywhere(pipeline, compiledPipeline);
            return RenderSystem.getCompiledPipelineNullable(pipeline) != null;
        } catch (Throwable t) {
            failure = t.getClass().getSimpleName() + ": " + t.getMessage();
            LOG.warn("加法管线查表失败，本条通道停用", t);
            return false;
        }
    }

    /**
     * 从资源包读 GLSL 的 {@link ShaderSource}。
     *
     * <p><b>所有 include 必须提前建好</b>：{@code GlslCompiler.processInclude} 是 shaderc 的
     * 原生回调，在它里面再去 {@code CachedIncludeSource.create(...)}（又一次原生调用）会直接把
     * JVM 打进 {@code EXCEPTION_ACCESS_VIOLATION}（实测两次崩在同一个栈帧）。
     * 所以这里在编译前把整棵 include 树读完、全部 create 好，{@code getInclude} 只做一次查表。
     */
    private static final class ResourceShaderSource implements ShaderSource {

        private final Minecraft minecraft;
        private final Map<Identifier, CachedIncludeSource> includes = new HashMap<>();

        ResourceShaderSource(Minecraft minecraft, RenderPipeline pipeline) {
            this.minecraft = minecraft;
            Map<ShaderType, Identifier> shaders = pipeline.getShaders();
            String vertex = read(shaderFile(shaders.get(ShaderType.VERTEX), ShaderType.VERTEX));
            String fragment = read(shaderFile(shaders.get(ShaderType.FRAGMENT), ShaderType.FRAGMENT));
            this.collectIncludes(vertex);
            this.collectIncludes(fragment);
        }

        private static Identifier shaderFile(Identifier id, ShaderType type) {
            String suffix = type == ShaderType.VERTEX ? ".vsh" : ".fsh";
            return Identifier.fromNamespaceAndPath(id.getNamespace(), "shaders/" + id.getPath() + suffix);
        }

        /** 递归读完整棵 include 树，每个都建好 {@link CachedIncludeSource}。 */
        private void collectIncludes(String source) {
            Deque<String> queue = new ArrayDeque<>();
            Set<Identifier> seen = new HashSet<>();
            queue.add(source);
            while (!queue.isEmpty()) {
                Matcher matcher = INCLUDE.matcher(queue.poll());
                while (matcher.find()) {
                    Identifier id = includeId(matcher.group(1));
                    if (!seen.add(id)) {
                        continue;
                    }
                    String text = read(includeFile(id));
                    CachedIncludeSource created = CachedIncludeSource.create(id, text);
                    // 编译器给过来的 id 带不带 .glsl 取决于它的解析方式，两种都登记。
                    this.includes.put(id, created);
                    this.includes.put(withExtension(id), created);
                    queue.add(text);
                }
            }
        }

        private static Identifier includeId(String raw) {
            String path = raw.endsWith(".glsl") ? raw.substring(0, raw.length() - 5) : raw;
            int colon = path.indexOf(':');
            return colon < 0
                    ? Identifier.fromNamespaceAndPath("minecraft", path)
                    : Identifier.fromNamespaceAndPath(path.substring(0, colon), path.substring(colon + 1));
        }

        private static Identifier withExtension(Identifier id) {
            return Identifier.fromNamespaceAndPath(id.getNamespace(), id.getPath() + ".glsl");
        }

        private static Identifier includeFile(Identifier id) {
            return Identifier.fromNamespaceAndPath(id.getNamespace(), "shaders/include/" + id.getPath() + ".glsl");
        }

        @Override
        public String getShader(Identifier id, ShaderType type) {
            // 编译前就会被调用，纯 Java 读资源，安全。
            return read(shaderFile(id, type));
        }

        @Override
        public CachedIncludeSource getInclude(Identifier id) {
            CachedIncludeSource cached = this.includes.get(id);
            if (cached == null) {
                throw new IllegalStateException("没有预读的 include：" + id);
            }
            return cached;
        }

        private String read(Identifier file) {
            Optional<Resource> resource = this.minecraft.getResourceManager().getResource(file);
            if (resource.isEmpty()) {
                throw new IllegalStateException("找不到着色器文件 " + file);
            }
            try (InputStream in = resource.get().open()) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new IllegalStateException("读取着色器失败 " + file, e);
            }
        }

        @Override
        public void close() {
            for (CachedIncludeSource include : this.includes.values()) {
                include.close();
            }
            this.includes.clear();
        }
    }
}