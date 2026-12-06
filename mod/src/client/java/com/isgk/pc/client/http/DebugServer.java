package com.isgk.pc.client.http;

import com.isgk.pc.client.ClientMessages;
import com.isgk.pc.client.command.ParticleRunner;
import com.isgk.pc.client.ParticleLabClientNet;
import com.isgk.pc.particle.ParticleSpec;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 模组自带的本地 HTTP 调试通道。
 *
 * <h2>为什么要有这个东西</h2>
 * 验证一条指令有没有生效，原来的链路是"往文件里写指令 → 等聊天栏回显 → 去最新日志行里
 * 按字节偏移捞 → 再 PrintWindow 截图看画面对不对"。慢的不是指令本身，是最后两步：
 * 读日志要处理缓冲与偏移，截图要抢窗口焦点、还要对付暂停菜单。
 *
 * <p>把这两件事搬进模组进程内解决：
 * <ul>
 *   <li>聊天栏内容在消息进入时就被 {@link ChatLog} 抄一份，带单调序号，读的人带 {@code since}
 *       就只拿新增的，不用管字节偏移；</li>
 *   <li>截图直接读游戏的渲染目标（{@code Screenshot.takeScreenshot}），不经过窗口，
 *       也就不受焦点、暂停菜单、窗口遮挡影响。</li>
 * </ul>
 *
 * <h2>设计取舍</h2>
 * <ul>
 *   <li><b>零依赖</b>：只用 JDK 自带的 {@code com.sun.net.httpserver}，不加任何 jar。
 *       对比之下 MCPFabric 那类方案要额外跑一个 Node 进程。</li>
 *   <li><b>只绑回环地址</b>：{@code 127.0.0.1}，局域网里别的机器连不上。
 *       默认不需要 token；配了 token 就要求 {@code Authorization: Bearer ...}。</li>
 *   <li><b>游戏访问一律回主线程</b>：HTTP 线程只负责收发字节，凡是碰 {@code Minecraft}
 *       的都丢给 {@code mc.submit(...)}，然后自己等结果。反过来（主线程里等 HTTP）会死锁。</li>
 *   <li><b>默认开启</b>：这是给自己的模组做的开发通道，端口只在本机，没有额外风险。
 *       不想要就在 {@code config/particle-lab/http.properties} 里写 {@code enabled=false}。</li>
 * </ul>
 *
 * <h2>接口</h2>
 * <pre>
 * GET  /health                      → {"ok":true,...}
 * GET  /stats                        → 引擎粒子数、本模组托管数、组数、聊天序号
 * GET  /groups                       → 两条通道的组一览：组名 / 颗数 / 引擎 / 归属 / 方块还在吗
 * GET  /dump?group=NAME&limit=5      → 组内前 N 个活着的粒子的位置/速度/颜色
 * GET  /engine?group=NAME&limit=5    → 自研引擎组内前 N 颗的位置/透明度
 * GET  /chat?since=0                 → 序号 >= since 的聊天行
 * GET  /screenshot?downscale=1       → PNG 字节流
 * POST /cmd   body=多行指令           → 排队交给客户端执行，返回接受条数
 * </pre>
 */
public final class DebugServer {
    private static final Logger LOGGER = LoggerFactory.getLogger("particle-lab/http");

    private static final String DIR = "config/particle-lab";
    private static final String CONFIG = "http.properties";
    private static final int DEFAULT_PORT = 25580;
    /** 截图最多等这么久。渲染线程被暂停菜单挡住时不该把 HTTP 线程也挂死。 */
    private static final long SCREENSHOT_TIMEOUT_SECONDS = 5L;

    private static HttpServer server;
    private static String token = "";
    /** 实际监听的端口。配置里改过端口时 {@code /health} 要报真实值，不能报默认值。 */
    private static int boundPort = DEFAULT_PORT;

    private DebugServer() {
    }

    public static void start() {
        Properties config = loadConfig();
        if (!Boolean.parseBoolean(config.getProperty("enabled", "true"))) {
            LOGGER.info("本地 HTTP 通道已关闭（{} 里 enabled=false）", DIR + "/" + CONFIG);
            return;
        }
        int port = parsePort(config.getProperty("port"));
        token = config.getProperty("token", "").trim();
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
            // 单线程足够：所有请求都要回主线程排队，多线程只是多几个等待者。
            server.setExecutor(Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "particle-lab-http");
                t.setDaemon(true);
                return t;
            }));
            server.createContext("/", DebugServer::dispatch);
            server.start();
            boundPort = port;
            LOGGER.info("本地 HTTP 通道已启动：http://127.0.0.1:{}（token {}）",
                    port, token.isEmpty() ? "未设置" : "已启用");
        } catch (IOException e) {
            // 端口被占是最常见的失败，说清楚而不是静默
            ClientMessages.error(new IOException("本地 HTTP 通道启动失败（端口 " + port + "）：" + e.getMessage()));
            LOGGER.error("HTTP 通道启动失败", e);
        }
    }

    public static void stop() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    // ------------------------------------------------------------------ 路由

    private static void dispatch(HttpExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            if (!authorized(ex)) {
                sendText(ex, 401, "unauthorized");
                return;
            }
            switch (path) {
                case "/health" -> sendJson(ex, 200, healthJson());
                case "/stats" -> sendJson(ex, 200, onMainThread(DebugServer::statsJson));
                case "/groups" -> sendText(ex, 200, onMainThread(DebugServer::groupsText));
                case "/engine" -> {
                    String group = param(ex, "group");
                    int limit = parseInt(param(ex, "limit"), 5);
                    java.util.List<String> lines = onMainThread(
                            () -> com.isgk.pc.client.engine.EngineParticles.describeGroup(group, limit));
                    String summary = lines.isEmpty() ? "" : lines.get(lines.size() - 1);
                    sendJson(ex, 200, "{\"group\":" + quote(group)
                            + ",\"summary\":" + quote(summary)
                            + ",\"lines\":" + stringArray(lines) + "}");
                }
                case "/dump" -> {
                    String group = param(ex, "group");
                    int limit = parseInt(param(ex, "limit"), 5);
                    sendJson(ex, 200, onMainThread(() -> dumpJson(group, limit)));
                }
                case "/chat" -> {
                    long since = parseLong(param(ex, "since"), 0L);
                    sendJson(ex, 200, chatJson(since));
                }
                case "/cmd" -> sendCmd(ex);
                case "/bench" -> {
                    // 只读：跑由游戏内 /particlex bench 触发，这里负责取数。
                    // 跑的过程要真实帧时间，必须让游戏自己按帧推进，不能在外面等。
                    sendJson(ex, 200, onMainThread(com.isgk.pc.client.bench.BenchRunner::toJson));
                }
                case "/screenshot" -> sendScreenshot(ex);
                case "/cap" -> {
                    int value = parseInt(param(ex, "value"), -1);
                    int now = value < 0 ? com.isgk.pc.client.ParticleCap.get()
                            : com.isgk.pc.client.ParticleCap.set(value);
                    sendJson(ex, 200, "{\"cap\":" + now
                            + ",\"default\":" + com.isgk.pc.client.ParticleCap.DEFAULT
                            + ",\"max\":" + com.isgk.pc.client.ParticleCap.MAX + "}");
                }
                case "/nettest" -> {
                    boolean spawn = "1".equals(param(ex, "spawn"));
                    // loop=1：让服务端把包也回给发起者，用于在单人环境验证完整往返。
                    boolean loop = "1".equals(param(ex, "loop"));
                    com.isgk.pc.network.ParticleLabNet.echoToSender = loop;
                    sendJson(ex, 200, onMainThread(() -> netTestJson(spawn)));
                }
                default -> sendText(ex, 404, "not found: " + path);
            }
        } catch (RuntimeException e) {
            LOGGER.warn("处理 {} 出错", ex.getRequestURI(), e);
            sendText(ex, 500, String.valueOf(e));
        } finally {
            ex.close();
        }
    }

    private static boolean authorized(HttpExchange ex) {
        if (token.isEmpty()) {
            return true;
        }
        String header = ex.getRequestHeaders().getFirst("Authorization");
        if (header != null && header.equals("Bearer " + token)) {
            return true;
        }
        return token.equals(param(ex, "token"));
    }

    // ------------------------------------------------------------------ 各端点

    private static String healthJson() {
        return "{\"ok\":true,\"mod\":\"particle-lab\",\"port\":" + boundPort + "}";
    }

    /** 必须回主线程：{@code ParticleRunner} 的组表与引擎计数都只在客户端线程安全。 */
    /**
     * 编解码自检：用当前命令行参数造一个 spec，编码再解码，比字段是否一致，
     * 可选再生成一遍验证"收到别人的包"那条路径能出粒子。
     *
     * <p>参数全可选，缺省值挑的是"最容易暴露编码问题"的那种：
     * 有可空字段（expression/speedExpression/group 留空）、有双精度（pos）、有 varInt（age）。
     */
    private static String netTestJson(boolean spawn) {
        ParticleSpec spec = new ParticleSpec();
        spec.particle = net.minecraft.core.particles.ParticleTypes.END_ROD;
        spec.pos = new net.minecraft.world.phys.Vec3(-133.5, 120.25, -78.75);
        spec.r = 0.25f;
        spec.g = 0.5f;
        spec.b = 0.75f;
        spec.a = 1.0f;
        spec.vx = 0.125;
        spec.count = 7;
        spec.age = 300;
        spec.group = "nettest";
        spec.expression = "x=t;y=t^2";
        spec.speedExpression = "vx=0.01";
        spec.speedStep = 0.5;
        spec.begin = -3.0;
        spec.end = 3.0;
        spec.step = 0.25;
        spec.textContent = "网络";
        spec.imageMatrix = "E3";
        if (spawn) {
            // 这一支真正走"收到别人的包"那条路径：解码后的 spec 交给 runLocal。
            spec.pos = new net.minecraft.world.phys.Vec3(-133.5, 118.5, -78.5);
            spec.age = 400;
            return NetSelfTest.roundTripAndSpawn(spec, "normal");
        }
        return NetSelfTest.roundTrip(spec);
    }

    private static String statsJson() {
        Minecraft mc = Minecraft.getInstance();
        int managed = ParticleRunner.countManaged();
        int groups = ParticleRunner.groupCount();
        String engine = mc.particleEngine == null ? "n/a" : mc.particleEngine.countParticles();
        // 自研引擎的在场数单独报：它绕过了原版的容量闸门，而 `engine` 那行里的 "EG N"
        // 只有在粒子组已经建出来之后才出现，刚 spawn 的那一 tick 看不到。
        int engineParticles = com.isgk.pc.client.engine.EngineParticles.countManaged();
        return "{\"engine\":" + quote(engine)
                + ",\"engineParticles\":" + engineParticles
                + ",\"suspended\":" + com.isgk.pc.client.engine.EngineParticles.countSuspended()
                + ",\"leases\":" + com.isgk.pc.client.LeaseRegistry.count()
                + ",\"leasesExpired\":" + com.isgk.pc.client.LeaseRegistry.expiredTotal()
                + ",\"managed\":" + managed
                + ",\"groups\":" + groups
                + ",\"chat\":" + ChatLog.cursor()
                + ",\"inWorld\":" + (mc.level != null)
                + ",\"fps\":" + mc.getFps()
                + ",\"frameMs\":" + String.format(java.util.Locale.ROOT, "%.2f", mc.getFrameTimeNs() / 1.0e6)
                + ",\"cap\":" + com.isgk.pc.client.ParticleCap.get()
                + "," + ParticleLabClientNet.describe()
                + "}";
    }

    private static String dumpJson(String group, int limit) {
        List<String> lines = ParticleRunner.describeGroup(group, limit);
        // describeGroup 的最后一行是汇总（"组 'x' 共有 N 个…"），单独拎出来更便于判读
        String summary = lines.isEmpty() ? "" : lines.get(lines.size() - 1);
        return "{\"group\":" + quote(group)
                + ",\"summary\":" + quote(summary)
                + ",\"lines\":" + stringArray(lines) + "}";
    }

    private static String chatJson(long since) {
        List<String> lines = ChatLog.since(since);
        return "{\"cursor\":" + ChatLog.cursor()
                + ",\"since\":" + since
                + ",\"lines\":" + stringArray(lines) + "}";
    }

    private static void sendCmd(HttpExchange ex) throws IOException {
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        int[] counts = submitCommands(body);
        sendJson(ex, 200, "{\"accepted\":" + counts[0] + ",\"rejected\":" + counts[1] + "}");
    }

    /**
     * 把多行指令丢给客户端执行。
     *
     * <p>走 {@code ClientPacketListener.sendCommand}，和玩家自己敲回车是同一条路径 ——
     * 也就是说客户端指令、服务端指令、权限判定全都按原样走，不搞特例。
     *
     * <p>回主线程排进执行队列、不等待结果：指令是异步生效的（tick 系子命令要好几刻才铺完），
     * 想确认结果的人应该随后 {@code /chat?since=...} 去读回显。
     *
     * <p>返回 {@code {accepted, rejected}}：超长的行会被丢掉并计数，不交给客户端。
     * 不挡的话不是"指令失败"，而是 {@code ServerboundChatCommandPacket} 的
     * {@code writeUtf} 越界 —— 客户端编码失败、<b>直接把玩家踢出世界</b>
     * （实测 {@code String too big (was 33101 characters, max 32767)}）。
     * 这种"发错一个字就掉线"的失败模式不能留给调用方自己注意。
     */
    private static int[] submitCommands(String body) {
        CompletableFuture<int[]> future = new CompletableFuture<>();
        Minecraft.getInstance().submit(() -> {
            Minecraft mc = Minecraft.getInstance();
            ClientPacketListener conn = mc.getConnection();
            if (conn == null) {
                future.complete(new int[]{0, 0});
                return;
            }
            int n = 0;
            int rejected = 0;
            for (String raw : body.split("\\R")) {
                String line = raw.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                // 1 是去掉前导斜杠之后的实际长度，与数据包里的字节数对得上。
                if (line.length() - 1 > MAX_COMMAND_CHARS) {
                    rejected++;
                    LOGGER.warn("跳过超长指令：{} 字符 > {}", line.length() - 1, MAX_COMMAND_CHARS);
                    continue;
                }
                conn.sendCommand(line.startsWith("/") ? line.substring(1) : line);
                n++;
            }
            future.complete(new int[]{n, rejected});
        });
        try {
            return future.get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            LOGGER.warn("提交指令超时", e);
            return new int[]{0, 0};
        }
    }

    /**
     * 单行指令的字符上限。
     *
     * <p>{@code ServerboundChatCommandPacket} 用的 {@code FriendlyByteBuf.writeUtf()}
     * 默认上限是 <b>32767 字符</b>（注意是字符不是字节 —— 报错原文写的是
     * {@code String too big (was 33101 characters, max 32767)}）。超了客户端编码失败，
     * <b>直接把玩家踢出世界</b>，不会返回任何错误。
     *
     * <p>这里限的是<b>这一行本身</b>，不是行里那条 {@code particlex}。两者有时不等长：
     * 例如 {@code data merge block ... {Command:"particlexs run @p <3 万字符指令>"}}
     * 这一行比内层指令长几十个字符，但它同样是合法的、也要放行。所以取 32700 而不是
     * 更小的数 —— 留 67 字符余量足够覆盖行内开销，又不会误杀正常的近上限写法。
     */
    private static final int MAX_COMMAND_CHARS = 32700;

    /**
     * 抓当前画面。
     *
     * <p>{@code Screenshot.takeScreenshot} 是异步的：它下发一条 GPU 拷贝命令，回调在命令
     * 执行完之后才跑。所以这里先在主线程发起、拿到一个 future，再在 HTTP 线程上等。
     * <b>不能反过来</b>——主线程等在 {@code future.get()} 上的话，渲染线程根本没有机会
     * 推进那条 GPU 命令，必然超时。
     */
    private static void sendScreenshot(HttpExchange ex) throws IOException {
        int downscale = Math.max(1, parseInt(param(ex, "downscale"), 1));
        CompletableFuture<byte[]> future = new CompletableFuture<>();
        Minecraft.getInstance().submit(() -> {
            try {
                var target = Minecraft.getInstance().getMainRenderTarget();
                // 1.21.4 的 takeScreenshot 只有 (RenderTarget) 一个重载，没有 downscale 参数 ——
                // 降采样要自己做。这里保持"拿到原图就返回"，把 downscale 留作未实现（见下方注释）。
                try {
                    com.mojang.blaze3d.platform.NativeImage image =
                            net.minecraft.client.Screenshot.takeScreenshot(target);
                    Path tmp = Files.createTempFile("particle-lab-shot", ".png");
                    image.writeToFile(tmp);
                    image.close();
                    future.complete(Files.readAllBytes(tmp));
                    Files.deleteIfExists(tmp);
                } catch (IOException e) {
                    future.completeExceptionally(e);
                }
            } catch (RuntimeException e) {
                future.completeExceptionally(e);
            }
        });
        byte[] png;
        try {
            png = future.get(SCREENSHOT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            sendText(ex, 503, "screenshot failed: " + e);
            return;
        }
        ex.getResponseHeaders().set("Content-Type", "image/png");
        ex.sendResponseHeaders(200, png.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(png);
        }
    }

    // ------------------------------------------------------------------ 主线程桥

    /**
     * 在客户端主线程上跑一段逻辑并等结果。
     *
     * <p>HTTP 线程上碰 {@code Minecraft} 的后果是随机的（渲染状态、粒子列表都不是线程安全的），
     * 所以所有游戏内读取都从这里过一道。
     */
    /**
     * 两条通道的组一览：{@code 组名\t颗数\t引擎\t归属\t方块还在吗}。
     *
     * <p>三件排查用的东西合在一处：名字（好去 {@code /dump} / {@code /engine} 查明细）、
     * 是谁铺的（{@link com.isgk.pc.group.GroupNames#ownerOf}）、以及方块组对应的方块是否还在。
     * 最后这一列是「拆了方块粒子还在」的判据 —— 方块没了而组里还有粒子，说明租约那边漏了。
     */
    private static String groupsText() {
        java.util.TreeMap<String, String[]> rows = new java.util.TreeMap<>();
        for (java.util.Map.Entry<String, Integer> e : ParticleRunner.groupCounts().entrySet()) {
            rows.put(e.getKey(), new String[] {String.valueOf(e.getValue()), "old"});
        }
        for (java.util.Map.Entry<String, Integer> e
                : com.isgk.pc.client.engine.EngineParticles.groupCounts().entrySet()) {
            String[] old = rows.get(e.getKey());
            int oldCount = old == null ? 0 : Integer.parseInt(old[0]);
            rows.put(e.getKey(), new String[] {String.valueOf(oldCount + e.getValue()),
                    old == null ? "engine" : "old+engine"});
        }
        if (rows.isEmpty()) {
            return "没有活着的组。";
        }
        Minecraft mc = Minecraft.getInstance();
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String, String[]> e : rows.entrySet()) {
            String name = e.getKey();
            sb.append(name).append('\t').append(e.getValue()[0]).append('\t')
                    .append(e.getValue()[1]).append('\t')
                    .append(com.isgk.pc.group.GroupNames.ownerOf(name));
            net.minecraft.core.BlockPos pos = com.isgk.pc.group.GroupNames.blockOf(name);
            if (pos != null) {
                boolean alive = mc.level != null && mc.level.getBlockState(pos)
                        .is(com.isgk.pc.block.ParticleLabBlocks.PARTICLE_BLOCK);
                sb.append('\t').append(alive ? "方块在场" : "方块已没了");
            }
            sb.append('\n');
        }
        return sb.toString().stripTrailing();
    }

    private static <T> T onMainThread(java.util.function.Supplier<T> task) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.isSameThread()) {
            return task.get();
        }
        try {
            return mc.submit(task).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("主线程执行超时：" + e.getMessage(), e);
        }
    }

    // ------------------------------------------------------------------ 工具

    private static Properties loadConfig() {
        Properties props = new Properties();
        Path file = FabricLoader.getInstance().getGameDir().resolve(DIR).resolve(CONFIG);
        if (Files.isRegularFile(file)) {
            try (var in = Files.newInputStream(file)) {
                props.load(in);
            } catch (IOException e) {
                LOGGER.warn("读不了 {}，用默认配置", file, e);
            }
            return props;
        }
        // 第一次运行把默认配置写出来，省得用的人猜有哪些键
        props.setProperty("enabled", "true");
        props.setProperty("port", String.valueOf(DEFAULT_PORT));
        props.setProperty("token", "");
        try {
            Files.createDirectories(file.getParent());
            try (var out = Files.newOutputStream(file)) {
                props.store(out, "particle-lab local HTTP debug channel");
            }
        } catch (IOException e) {
            LOGGER.warn("写不了默认配置 {}", file, e);
        }
        return props;
    }

    private static int parsePort(String value) {
        try {
            int port = Integer.parseInt(value == null ? "" : value.trim());
            return port > 0 && port < 65536 ? port : DEFAULT_PORT;
        } catch (NumberFormatException e) {
            return DEFAULT_PORT;
        }
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value.trim());
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static long parseLong(String value, long fallback) {
        try {
            return Long.parseLong(value.trim());
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static String param(HttpExchange ex, String name) {
        String query = ex.getRequestURI().getQuery();
        if (query == null) {
            return "";
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            if (pair.substring(0, eq).equals(name)) {
                return java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return "";
    }

    static String quote(String s) {
        if (s == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder(s.length() + 2).append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }

    private static String stringArray(List<String> lines) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(quote(lines.get(i)));
        }
        return sb.append(']').toString();
    }

    private static void sendJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static void sendText(HttpExchange ex, int status, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }
}
