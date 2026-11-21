package com.isgk.pc.client.engine;

import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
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