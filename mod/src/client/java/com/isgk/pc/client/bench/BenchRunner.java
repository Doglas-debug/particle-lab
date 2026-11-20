package com.isgk.pc.client.bench;

import com.isgk.pc.expr.ExpressionUtil;
import com.isgk.pc.client.ClientMessages;
import com.isgk.pc.client.ParticleCap;
import com.isgk.pc.client.command.ParticleRunner;
import com.isgk.pc.particle.ParticleSpec;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.phys.Vec3;

/**
 * 游戏内粒子基线测量：跑一组固定场景，输出每帧毫秒数。
 *
 * <p><b>为什么要在游戏里测，不能看 F3：</b>F3 显示的是 fps，而 fps 是
 * {@code 1000/ms} 的非线性倒数——60fps 跳到 30fps 是每帧 16.7ms 变 33.3ms，
 * 差 16.6ms；而 120fps 跳到 90fps 每帧只差 2.8ms，看上去却"掉了 30 帧"。
 * 判断性能拐点必须看毫秒，且要手工数帧取均值，这正是自动化要解决的问题。
 *
 * <p><b>为什么用 {@code Minecraft.getFrameTimeNs()}：</b>它是原版在
 * {@code runTick} 末尾写入的"上一整帧耗时"，含 tick、渲染、交换链提交。
 * 自己要插计时钩子只能包住其中一段，反倒丢了 swapchain 等待——
 * 而那恰恰是 vsync 开启时的主要开销。
 *
 * <p><b>tick 与渲染怎么拆：</b>拿不到"渲染单独耗时"的官方口径，所以这里
 * 采两个数：{@code frameMs}（整帧）与 {@code tickMs}（{@code START_CLIENT_TICK}
 * 到 {@code END_CLIENT_TICK} 的墙钟差）。{@code frameMs - tickMs} 是渲染的上界，
 * 里面含 swapchain 等待与帧间空隙，因此报告里如实标成"渲染(上界)"，
 * 不当成精确值用。
 *
 * <p><b>为什么粒子用斐波那契球壳而不是 {@code normal()}：</b>{@code normal()} 走
 * 高斯散布，会有长尾——同样 {@code count} 两次跑出来的包围盒不一样，
 * 帧时间也就不可比。球壳分布是确定性的，同样参数每次铺出同样的点，
 * 拐点才测得出来。半径固定 4 格且在视线前方，保证整团都在视锥内，
 * 不引入"粒子飞出去了所以变快"的假象。
 */
public final class BenchRunner {

    /**
     * 预热帧数。
     *
     * <p>光照、区块、着色器编译、JIT 都在前几十帧里兑现，不预热会把启动成本算进来。
     * 90 帧在 30fps 下是 3 秒，够 JIT 把 {@code customMove} 那几百字节的热点方法编译掉。
     */
    private static final int WARMUP_FRAMES = 90;

    /**
     * 采样帧数。
     *
     * <p>240 帧在 30fps 下是 8 秒、在 200fps 下是 1.2 秒。取大是因为慢的场景
     * 恰恰最需要样本——如果只采 120 帧，30fps 的场景只有 4 秒数据，
     * 而 200fps 的场景有 0.6 秒，慢场景的方差反而没被压住。
     */
    private static final int SAMPLE_FRAMES = 240;

    /** 球壳半径（格）。4 格在 6 格外的相机前完全占满视野，又不至于贴脸。 */
    private static final double SHELL_RADIUS = 4.0;

    /** 相机前方多少格放这团粒子。 */
    private static final double FORWARD = 6.0;

    /** 预热帧数，给命令回显用。 */
    public static int warmupFrames() {
        return WARMUP_FRAMES;
    }

    /** 采样帧数，给命令回显用。 */
    public static int sampleFrames() {
        return SAMPLE_FRAMES;
    }

    private enum Phase {
        /** 没在跑。 */
        IDLE,
        /** 预热中，采样丢弃。 */
        WARMUP,
        /** 采样中。 */
        SAMPLE
    }

    /**
     * 一个待测场景。
     *
     * <p>{@code chars} 是速度表达式的字符数（0 表示不挂表达式）；{@code math} 决定长表达式
     * 长成什么样——这个区别很要紧，见 {@link #fillerExpression} 与 {@link #mathExpression}。
     */
    private enum ExprKind {
        /** 无表达式。 */
        NONE,
        /** 常数累加，纯语法开销。 */
        FILL,
        /** 纯算术，无超越函数。 */
        ARITH,
        /** 三角函数，接近造型库真实产出。 */
        MATH,
        /**
         * 造型库真实产出的那条表达式（sphere 全开运动，1149 字符 / 20 三角 / 49 语句）。
         *
         * <p>为什么要在 MATH 之外再单独一档：MATH 是我自己按"每字符塞一对三角"造的
         * 压力测试，它的三角密度（每 45 字符 2 次）远高于真实造型（每 57 字符 1 次）。
         * 用 MATH 外推真实效果会高估成本。这一档直接用
         * {@code web/shapes.js} 的 {@code buildShapeCommand('sphere', 全开参数)}
         * 输出里最长的那个引号串，所以"预测"和"实测"是同一个东西。
         */
        REAL,
        /**
         * 真实造型表达式，但显式关掉批量化。
         *
         * <p>和 REAL 配对使用：REAL 走 {@code ExpressionUtil.parse}（默认批量化开启），
         * BATCHED 也走它但先 {@code setBatchEnabled(false)}。两次测量在同一份代码上跑，
         * 差别只来自批量化本身，不来自重新编译或环境漂移。
         */
        REAL_NOBATCH
    }

    private record Scenario(String label, int count, int chars, ExprKind kind) {
    }

    /** 一个测完的场景。字段名与 JSON 输出一致，方便外部脚本按名取值。 */
    private record Result(String label, int count, int chars,
                          double frameMs, double frameP95Ms, double tickMs, double renderUpperMs,
                          double wallMs, double wallP95Ms,
                          String engine, int managed, boolean iris, int frames) {
    }

    private static Phase phase = Phase.IDLE;

    /** 本轮要跑的场景队列与游标。{@code sweep} 用它；{@code one} 只放一个。 */
    private static List<Scenario> queue = List.of();
    private static int cursor;

    /** 已经跑完的结果。整轮开始时清空，中途也能读——外部轮询靠它判断进度。 */
    private static final List<Result> results = new ArrayList<>();

    private static Scenario current;

    private static int framesLeft;

    /** 当前场景已采样的帧耗时（毫秒）。 */
    private static final List<Double> frameSamples = new ArrayList<>();

    /** 当前场景已采样的 tick 耗时（毫秒）。 */
    private static final List<Double> tickSamples = new ArrayList<>();

    /** 本 tick 的起点纳秒，{@code -1} 表示这一 tick 没在计时。 */
    private static long tickStartNs = -1L;

    /** 采样开始时的墙钟纳秒，用来独立验算真实帧率。 */
    private static long sampleStartNs = -1L;

    /** 上一帧 END_MAIN 的墙钟纳秒，用于算真实帧间隔。 */
    private static long lastFrameEndNs = -1L;

    /**
     * 真实帧间隔（毫秒）。
     *
     * <p>为什么不直接用 {@code Minecraft.getFrameTimeNs()}：实测两者差 8 倍。
     * 同一场景里 {@code getFrameTimeNs()} 报 3.78ms，但 119 帧期间采到了 80 个
     * tick——20 TPS 下 80 tick 是 4 秒，即真实帧间隔约 33ms。也就是说
     * {@code getFrameTimeNs()} 量的是 {@code runTick} 里 CPU 那一段，
     * 不含 GPU 提交后的等待与垂直同步；用它算 fps 会把 30fps 报成 265fps。
     *
     * <p>所以这里自己记 END_MAIN 之间的墙钟差。END_MAIN 是整帧渲染完成后的
     * 回调点，相邻两次之差就是玩家实际感知的帧间隔。
     */
    private static final List<Double> wallFrameSamples = new ArrayList<>();

    private BenchRunner() {
    }

    /** 由 {@code ParticleLabClient} 调用一次。 */
    public static void register() {
        // tick 计时要包住整个 tick（原版 tick + 粒子 tick + 我们的队列），
        // 所以起点用 START_CLIENT_TICK、终点用 END_CLIENT_TICK，而不是只包粒子那一段。
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.START_CLIENT_TICK
                .register(client -> tickStartNs = System.nanoTime());
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK
                .register(client -> {
                    if (phase == Phase.IDLE || phase == Phase.WARMUP) {
                        // 预热阶段也采 tick，用于确认"预热够了没有"，但不进正式样本。
                        tickStartNs = -1L;
                        return;
                    }
                    if (tickStartNs > 0) {
                        tickSamples.add((System.nanoTime() - tickStartNs) / 1_000_000.0);
                    }
                    tickStartNs = -1L;
                });
        // 帧采样点必须是"一帧的末尾"：END_MAIN 在整帧渲染完成后回调，
        // 此时 getFrameTimeNs() 里装的是刚刚这一帧的数字。
        net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.END_MAIN
                .register(ctx -> onFrameEnd());
    }

    // ------------------------------------------------------------------ 对外命令

    /** {@code /particlex bench sweep}：跑完整矩阵。 */
    public static void startSweep() {
        List<Scenario> list = new ArrayList<>();

        // 第一组：规模扫描，不挂表达式。回答"多少颗时开始掉帧"。
        // 上限贴着 ParticleCap.MAX 的一半，再高集成显卡没有实用意义。
        for (int n : new int[] {1000, 4000, 8000, 12000, 16384}) {
            list.add(new Scenario("count=" + n, n, 0, ExprKind.NONE));
        }

        // 第二组：固定 1000 颗，只写 vx 的纯赋值，字符数从短到长。
        // 这组是「语法开销」的对照组：语句变长但每条都是常数，
        // 如果它不涨而第三组涨，说明成本在数学运算不在解析/赋值。
        for (int c : new int[] {100, 300, 900}) {
            list.add(new Scenario("count=1000 赋值" + c, 1000, c, ExprKind.FILL));
        }

        // 第三组：同样 1000 颗，但每句只有加减乘，没有超越函数。
        // 它与第四组字符数对齐，两者一比就能把「字符多」和「三角多」分开——
        // 这两者的优化方向相反：前者靠化简表达式/降更新频率，后者靠换算法。
        for (int c : new int[] {100, 300, 900}) {
            list.add(new Scenario("count=1000 算术" + c, 1000, c, ExprKind.ARITH));
        }

        // 第四组：同样 1000 颗，但每条语句是真三角函数。
        // 这才是造型库实际会生成的那种表达式（tint/grow/wave 都是 sin/cos 叠出来的），
        // 第一版只测了常数赋值，900 字符才多 0.08ms，反倒把人骗了。
        for (int c : new int[] {100, 300, 900}) {
            list.add(new Scenario("count=1000 数学" + c, 1000, c, ExprKind.MATH));
        }

        // 第五组：满容量 + 真实表达式。这组才是整个 P0 的题眼。
        //
        // 前四组固定 1000 颗，测出来的是「每颗粒子的表达式成本」；
        // 只有在 16384 颗（容量上限）上叠加长表达式，才能回答
        // 「规模和表达力叠加时先崩哪个」——这直接决定 P2（容量）
        // 和 P5（力场）谁先做。
        for (int c : new int[] {300, 900, 2000}) {
            list.add(new Scenario("count=16384 数学" + c, 16384, c, ExprKind.MATH));
        }
        for (int c : new int[] {900}) {
            list.add(new Scenario("count=16384 算术" + c, 16384, c, ExprKind.ARITH));
        }

        // 第六组：真实造型表达式（sphere 全开，1149 字符 / 20 三角 / 49 语句）。
        //
        // 前面所有组都是合成的：MATH 的三角密度是每 45 字符 2 次，而真实造型
        // 是每 57 字符 1 次，用它外推实际效果会高估。这一组直接拿造型库的产出，
        // 于是"预测 4.50ms"和"实测多少"是同一个场景，不需要外推。
        //
        // 两个粒子数各一次：1000 颗回答"日常规模下真实效果贵不贵"，
        // 14359 颗（16384 名义，实际落地受 reservoir 影响）回答"拉满时会不会掉帧"。
        list.add(new Scenario("count=1000 REAL", 1000, 0, ExprKind.REAL));
        list.add(new Scenario("count=16384 REAL", 16384, 0, ExprKind.REAL));

        start(list);
    }

    /** {@code /particlex bench one <count> [chars] [kind]}：跑单个场景。 */
    public static void startOne(int count, int chars, int kind) {
        int n = Math.max(1, Math.min(count, ParticleCap.MAX));
        int c = Math.max(0, chars);
        // REAL 有自己的固定表达式，不靠 chars 决定长短，所以不受 c<=0 影响。
        // （早先写成 c<=0 一律 NONE，结果 `bench one 16384 0 4` 测出来的是"无表达式"，
        // 1.53ms 看起来像真实造型很便宜，实际是那个场景根本没挂表达式。）
        ExprKind k = kind == 4 ? ExprKind.REAL
                : kind == 5 ? ExprKind.REAL_NOBATCH
                : c <= 0 ? ExprKind.NONE : switch (kind) {
            case 2 -> ExprKind.ARITH;
            case 3 -> ExprKind.MATH;
            default -> ExprKind.FILL;
        };
        String label = "count=" + n + (k == ExprKind.REAL ? " REAL" : c <= 0 ? "" : " " + k.name() + " " + c);
        start(List.of(new Scenario(label, n, c, k)));
    }

    /**
     * {@code /particlex bench sample}：只量当前帧时间，不铺粒子、不清粒子。
     *
     * <p>为什么需要它：{@code startSweep}/{@code startOne} 都会先 {@code ParticleRunner.clearAll()}
     * 再自己铺粒子，而自研引擎的粒子不归 {@code ParticleRunner} 管 —— 用它测引擎，
     * 结果是「引擎的粒子还在、bench 又铺了一批原版粒子」，量到的是两者的和。
     */
    public static void startSample(String label) {
        start(List.of(new Scenario(label, -1, 0, ExprKind.NONE)));
    }

    private static void start(List<Scenario> list) {
        stop("重新开始");
        results.clear();
        queue = list;
        cursor = 0;
        beginCurrent();
    }

    /** {@code /particlex bench stop}：中止并清粒子。 */
    public static void stop(String reason) {
        boolean wasRunning = phase != Phase.IDLE;
        phase = Phase.IDLE;
        current = null;
        queue = List.of();
        cursor = 0;
        frameSamples.clear();
        tickSamples.clear();
        wallFrameSamples.clear();
        lastFrameEndNs = -1L;
        tickStartNs = -1L;
        if (wasRunning) {
            // 只采样场景没铺过粒子，别顺手把引擎的粒子也清了
            if (current == null || current.count() >= 0) {
                ParticleRunner.clearAll();
            }
            ClientMessages.warn("基准测试已中止（" + reason + "）。");
        }
        return;
    }

    public static boolean isRunning() {
        return phase != Phase.IDLE;
    }

    /**
     * 把当前结果打成 JSON，给本地 HTTP 通道用。
     *
     * <p>为什么不让外部脚本去抓聊天栏：{@code ChatLog} 是环形缓冲，
     * 中间会被覆盖；而且中文与格式化的百分号在抓取侧还要再解析一遍。
     * 直接给结构化数据，测量脚本就不必理解人类可读文案。
     *
     * <p>手写 JSON 而不是拉一个序列化库：这里只有 11 个字段、没有嵌套、
     * 没有需要转义的用户输入（label 是我们自己拼的 ASCII），
     * 引一个库只为这点东西不值得。
     */
    public static String toJson() {
        StringBuilder sb = new StringBuilder(512);
        sb.append("{\"running\":").append(phase != Phase.IDLE);
        sb.append(",\"phase\":\"").append(phase.name()).append('"');
        sb.append(",\"done\":").append(cursor).append(",\"total\":").append(queue.size());
        if (current != null) {
            sb.append(",\"current\":\"").append(current.label()).append('"');
        }
        sb.append(",\"results\":[");
        for (int i = 0; i < results.size(); i++) {
            Result r = results.get(i);
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"label\":\"").append(r.label()).append('"');
            sb.append(",\"count\":").append(r.count());
            sb.append(",\"chars\":").append(r.chars());
            sb.append(",\"frameMs\":").append(String.format(Locale.ROOT, "%.3f", r.frameMs()));
            sb.append(",\"frameP95Ms\":").append(String.format(Locale.ROOT, "%.3f", r.frameP95Ms()));
            sb.append(",\"tickMs\":").append(String.format(Locale.ROOT, "%.3f", r.tickMs()));
            sb.append(",\"renderUpperMs\":").append(String.format(Locale.ROOT, "%.3f", r.renderUpperMs()));
            sb.append(",\"wallMs\":").append(String.format(Locale.ROOT, "%.3f", r.wallMs()));
            sb.append(",\"wallP95Ms\":").append(String.format(Locale.ROOT, "%.3f", r.wallP95Ms()));
            sb.append(",\"fps\":").append(String.format(Locale.ROOT, "%.1f", r.wallMs() > 0 ? 1000.0 / r.wallMs() : 0.0));
            sb.append(",\"engine\":\"").append(r.engine()).append('"');
            sb.append(",\"managed\":").append(r.managed());
            sb.append(",\"iris\":").append(r.iris());
            sb.append(",\"frames\":").append(r.frames());
            sb.append('}');
        }
        sb.append("]}");
        return sb.toString();
    }

    // ------------------------------------------------------------------ 状态机

    private static void beginCurrent() {
        if (cursor >= queue.size()) {
            finishAll();
            return;
        }
        current = queue.get(cursor);
        frameSamples.clear();
        tickSamples.clear();
        wallFrameSamples.clear();
        lastFrameEndNs = -1L;
        phase = Phase.WARMUP;
        framesLeft = WARMUP_FRAMES;

        // count < 0 是「只采样」场景：不动场上已有的粒子，直接量当前帧时间。
        // 用途是量自研引擎（/particlex engine spawn）或任何外部手段铺出来的粒子 ——
        // 那些粒子不归 ParticleRunner 管，clearAll() 清不掉，强行铺还会把它们叠在一起。
        if (current.count() < 0) {
            ClientMessages.info("… 场景 " + (cursor + 1) + "/" + queue.size() + "：" + current.label()
                    + "（只采样，不动场上粒子）");
            return;
        }

        // 必须先清空再铺。不清的话上一场景的粒子会累积下来：
        // 实测不清时 managed 从 1000 一路涨到 44384，引擎却卡在 15878 ——
        // 后几个场景的新粒子几乎全被 16384 的容量闸门拒掉，
        // 于是「1000 颗 + 不同字符数」测出来的是「1.5 万颗 + 几个新粒子」，
        // 数据全是假的。清理放在铺之前，也顺带让预热帧跑在干净场景上。
        ParticleRunner.clearAll();
        String expr = switch (current.kind()) {
            case NONE -> null;
            case FILL -> fillerExpression(current.chars());
            case ARITH -> arithExpression(current.chars());
            case MATH -> mathExpression(current.chars());
            case REAL, REAL_NOBATCH -> REAL_EXPRESSION;
        };
        // REAL_NOBATCH 要在「编译表达式」的那一刻就把开关关掉：批量化的取舍发生在
        // ExpressionUtil.parse 里，粒子拿到的是编好的 IExecutable，之后再改开关不影响它们。
        boolean wasEnabled = ExpressionUtil.isBatchEnabled();
        if (current.kind() == ExprKind.REAL_NOBATCH) {
            ExpressionUtil.setBatchEnabled(false);
        }
        try {
            spawnShell(current.count(), expr);
        } finally {
            ExpressionUtil.setBatchEnabled(wasEnabled);
        }
        ClientMessages.info("… 场景 " + (cursor + 1) + "/" + queue.size() + "：" + current.label());
    }

    private static void onFrameEnd() {
        if (phase == Phase.IDLE) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        // 关键：喂一次「有输入」给原版的挂机限帧器。
        //
        // FramerateLimitTracker.getThrottleReason() 里，当 inactivityFpsLimit==AFK
        // 且距上次输入超过 60000ms 时返回 SHORT_AFK，而 getFramerateLimit() 对
        // SHORT_AFK 走 Math.min(framerateLimit, 30) —— 直接压到 30fps。
        //
        // 实测代价：不清这个计时，扫描跑到第 6 个场景时（启动后 60 秒）所有场景
        // 一起变成 33.4ms，看起来像"表达式越长越卡"，其实是限帧。第一版就栽在这里。
        // onInputReceived() 只是把 latestInputTime 拨到当下，不写配置、不改选项。
        mc.getFramerateLimitTracker().onInputReceived();

        long nowNs = System.nanoTime();
        long sinceLast = lastFrameEndNs < 0 ? -1L : nowNs - lastFrameEndNs;
        lastFrameEndNs = nowNs;

        if (phase == Phase.WARMUP) {
            if (--framesLeft <= 0) {
                phase = Phase.SAMPLE;
                framesLeft = SAMPLE_FRAMES;
                sampleStartNs = nowNs;
                // 进入采样的第一帧，间隔是跨预热边界的，不能要。
                lastFrameEndNs = -1L;
            }
            return;
        }
        // SAMPLE
        double frameMs = mc.getFrameTimeNs() / 1_000_000.0;
        // 首帧的间隔仍然跨着边界，丢掉；之后每帧都记真实间隔。
        if (framesLeft < SAMPLE_FRAMES) {
            frameSamples.add(frameMs);
            if (sinceLast > 0 && framesLeft < SAMPLE_FRAMES - 1) {
                wallFrameSamples.add(sinceLast / 1_000_000.0);
            }
        }
        if (--framesLeft <= 0) {
            reportCurrent();
            cursor++;
            beginCurrent();
        }
    }

    // ------------------------------------------------------------------ 生成

    /**
     * 在相机前方铺一层斐波那契球壳。
     *
     * <p>用球壳而非实心球：实心球内层粒子被外层完全挡住，画了也不产生片元，
     * 测出来的渲染成本偏低；球壳每个粒子都可见，且表面积随数量增长得比体积慢，
     * 数量翻倍的填充率增幅更接近线性。
     */
    private static void spawnShell(int count, String speedExpression) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            stop("没有玩家（不在世界里）");
            return;
        }
        Vec3 eye = mc.player.getEyePosition();
        Vec3 look = mc.player.getLookAngle();
        Vec3 center = eye.add(look.scale(FORWARD));

        ParticleSpec spec = new ParticleSpec();
        spec.particle = ParticleTypes.END_ROD;
        spec.pos = center;
        spec.group = "bench";
        // -1 表示"寿命无限"：粒子在被清掉之前一直在场，样本才稳定。
        spec.age = -1;
        spec.r = 1.0f;
        spec.g = 1.0f;
        spec.b = 1.0f;
        spec.a = 1.0f;
        if (speedExpression != null && !speedExpression.isEmpty()) {
            spec.speedExpression = speedExpression;
            spec.speedStep = 1.0;
        }

        final double golden = Math.PI * (1.0 + Math.sqrt(5.0));
        for (int i = 0; i < count; i++) {
            double k = (i + 0.5) / count;
            double cosPhi = 1.0 - 2.0 * k;
            double sinPhi = Math.sqrt(Math.max(0.0, 1.0 - cosPhi * cosPhi));
            double theta = golden * i;
            double x = center.x + SHELL_RADIUS * sinPhi * Math.cos(theta);
            double y = center.y + SHELL_RADIUS * cosPhi;
            double z = center.z + SHELL_RADIUS * sinPhi * Math.sin(theta);
            ParticleRunner.spawn(spec, x, y, z, spec.r, spec.g, spec.b, spec.a);
        }
    }

    /**
     * 纯语法开销的对照组：累积式赋值，每条都只加常数。
     *
     * <p><b>为什么必须写成 {@code vx=vx+...} 而不是 {@code vx=vx*0+0.001}：</b>
     * 后者是死存储——每句都覆盖同一个字段，只有最后一句的结果会被读取，
     * JIT 的逃逸分析与死代码消除会把前面全部删掉。第一版就写了 {@code vx=vx*0+0.001}，
     * 结果 900 字符只比 100 字符多 0.08ms，看起来像"字符数不是瓶颈"，
     * 其实是在测"一条赋值 + 21 条被删掉的赋值"。
     * 写成累加后每一句都会影响最终的 vx，消不掉。
     *
     * <p>只写 {@code vx} 一个字段，是为了让"长表达式"真的只是"更长"——
     * 如果换着字段写 {@code size}/{@code light}/{@code alpha}，每多一条赋值就多一次
     * {@code setCustomSize}/{@code setCustomLight}/{@code writeColor} 的副作用，
     * 测出来的就不是"字符数成本"而是"副作用成本"了。
     */
    /**
     * 造型库真实产出的速度表达式（{@code sphere} 全开运动）。
     *
     * <p>来源：{@code buildShapeCommand("sphere", ...)} 输出的指令里最长的那个引号串，
     * 1149 字符、20 次三角函数、49 条语句。参数见生成脚本。
     *
     * <p>它由 {@code web/shapes.js} 自动生成，不是手写的——这一点很要紧：
     * 用它测出来的成本可以直接对应「玩家把滑杆拉满」的真实场景，而不是我编的压力测试。
     * 生成脚本见 {@code _tools/tmp/gen_real_java.mjs}。
     *
     * <p>改这里之前先想清楚：这是<b>测量基准</b>，改它会让历史数据失去可比性。
     */
    /**
     * 真实造型表达式，供 {@link ExprBench} 复用。
     *
     * <p>做成包内可见而不是复制一份：两处各存一份迟早会漂移，而漂移会让
     * 「微基准说省 50%、游戏内说没变」这种结论无从判断是机制问题还是测的不是同一段表达式。
     */
    static final String REAL_EXPRESSION =
            ""
            + "tx=0.3*t;ty=0.2*t+0.4*sin(t*0.05);lx=x-tx;ly=y-ty;lz=z;a1=sin(t*0.3195+1.2*sin(t*0.099+0.7));a2=sin("
            + "t*0.2685+1.2*sin(t*0.075+2.2));a3=sin(t*0.3765+1.2*sin(t*0.09+4.1));ax=a1*abs(a1)+0.35;ay=a2*abs(a2)"
            + "+0.39;az=a3*abs(a3)+0.37;al=sqrt(ax*ax+ay*ay+az*az);ax=ax/al;ay=ay/al;az=az/al;w=0.01+0.02*(0.5+0.5*"
            + "sin(t*0.1365+1.3));n=sqrt(1+w*w);ct=1/n;st=w*ct;crx=ay*lz-az*ly;cry=az*lx-ax*lz;crz=ax*ly-ay*lx;dp=a"
            + "x*lx+ay*ly+az*lz;rx=lx*ct+crx*st+ax*dp*(1-ct);ry=ly*ct+cry*st+ay*dp*(1-ct);rz=lz*ct+crz*st+az*dp*(1-"
            + "ct);rr=max(sqrt(lx*lx+ly*ly+lz*lz),0.001);br=max(sqrt(dx*dx+dy*dy+dz*dz),0.001);sr=1+0.3*(0.65*sin(t"
            + "*0.645)+0.35*sin(t*1.005+1.9));vr=max(min((br*sr-rr)*0.1,br*0.5),-br*0.5);vx=(rx-lx)+lx/rr*vr;vy=(ry"
            + "-ly)+ly/rr*vr;vz=(rz-lz)+lz/rr*vr;vy=vy+0.4*(sin(t*0.05)-sin((t-1)*0.05));vx=vx+0.3;vy=vy+0.2;wp=1.5"
            + "70796*x-t*0.3;wv=0.2*(sin(wp)-sin(wp-0.3));vy=vy+wv;flp=3.2*(sin(1.0*x+0.4)+sin(1.0*z+1.3)+sin(1.0*y"
            + "+2.6));fls=sin(flp+t*0.05);flb=max(fls,0);flb=flb*flb*flb;flh=sin(dx*12.9898+dy*78.233+dz*37.719)*43"
            + "758.5453;flh=flh-floor(flh);flh=sin(flh*6.283185+t*0.135);flh=max(flh,0);flh=flh*flh;alpha=min(0.354"
            + "+0.468*flb+0.372*flh,1);size=1.04+0.9*flb+0.6*flh";

    /**
     * 同样字符数、但**不含三角函数**的算术表达式。
     *
     * <p>为什么要多这一组：{@link #mathExpression} 每 55 个字符就带一对
     * {@code cos}/{@code sin}，所以 2000 字符实际上是「72 次三角函数」。
     * 那样测出来的「每字符成本」把三角函数和算术运算混在一起了，
     * 不能据此判断瓶颈是"字符多"还是"三角多"——而这两者的优化方向完全相反：
     * 前者要靠化简表达式/降更新频率，后者要靠换算法或查表。
     *
     * <p>这一组每句只有加减乘，没有超越函数，字符数与 math 组对齐。
     */
    private static String arithExpression(int chars) {
        if (chars <= 0) {
            return null;
        }
        StringBuilder sb = new StringBuilder(chars + 96);
        int i = 0;
        while (sb.length() < chars) {
            sb.append("vx=vx+(x*0.")
              .append(20 + i % 70)
              .append("+z*0.")
              .append(20 + (i * 3) % 70)
              .append("-y*0.")
              .append(20 + (i * 5) % 70)
              .append(")*0.000001;");
            i++;
        }
        return sb.toString();
    }

    private static String fillerExpression(int chars) {
        if (chars <= 0) {
            return null;
        }
        String unit = "vx=vx+0.00001;";
        StringBuilder sb = new StringBuilder(chars + unit.length());
        while (sb.length() < chars) {
            sb.append(unit);
        }
        return sb.toString();
    }

    /**
     * 造一个指定字符数、且每条语句都是真数学运算的速度表达式。
     *
     * <p>为什么光有 {@link #fillerExpression} 不够：常数累加测出来 900 字符只比
     * 100 字符多零点几毫秒，这不能推出"字符数不是瓶颈"——
     * 它只说明「多写 30 条 VX=VX+0.00001」很便宜。造型库真正生成的是
     * {@code vx=(x*cos(t*0.3)+z*sin(t*0.21))*0.02} 这种，每字符背后是加载、
     * 乘、三角函数、再加。两种成本在 JIT 之后差得很远，必须分开测。
     *
     * <p>同样用累加而非覆盖赋值（理由见 {@link #fillerExpression}）。
     * 每条用不同频率，是为了不让 JIT 把重复子表达式合并：
     * 写 22 条一模一样的 {@code vx=vx+sin(t)} 有可能被公共子表达式消掉，
     * 那就又测成了"只算一次"。
     */
    private static String mathExpression(int chars) {
        if (chars <= 0) {
            return null;
        }
        StringBuilder sb = new StringBuilder(chars + 96);
        int i = 0;
        while (sb.length() < chars) {
            // 频率随 i 变，避免被当成公共子表达式；系数都远小于 1，粒子不会飞走。
            sb.append("vx=vx+(x*cos(t*0.")
              .append(10 + i % 80)
              .append(")+z*sin(t*0.")
              .append(10 + (i * 7) % 80)
              .append("))*0.000001;");
            i++;
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ 报告

    private static void reportCurrent() {
        Minecraft mc = Minecraft.getInstance();
        String engine = mc.particleEngine != null ? mc.particleEngine.countParticles() : "n/a";
        double frameAvg = avg(frameSamples);
        double frameP95 = percentile(frameSamples, 0.95);
        double tickAvg = avg(tickSamples);
        double wallAvg = avg(wallFrameSamples);
        double wallP95 = percentile(wallFrameSamples, 0.95);
        // 渲染成本不能简单用 wall - tick 算。
        //
        // 实测反例：16384 颗 + 4000 字符数学表达式，wall=11.15ms 而 tick=22.72ms
        // —— tick 比整帧还长。原因是 tick 一旦超过 50ms（20TPS 的预算），
        // Minecraft 会在一个渲染帧里补跑多个 tick（catch-up），于是 tickSamples
        // 是一帧内多个 tick 的累加，wall 是这帧的总时长。两者不是同一段时间。
        //
        // 所以只在"一帧一个 tick"的正常情况下相减，超预算时把它标成 0 并单独报出来，
        // 不要给出一个负数或凭空捏一个值。
        double renderUpper = wallAvg > tickAvg ? wallAvg - tickAvg : 0.0;

        ClientMessages.info(String.format(Locale.ROOT,
                "[bench] %s | 真实帧 %.2fms p95 %.2fms (%.0ffps) | tick %.2fms | 渲染(上界) %.2fms",
                current.label(), wallAvg, wallP95, wallAvg > 0 ? 1000.0 / wallAvg : 0.0,
                tickAvg, renderUpper));
        if (renderUpper <= 0.0) {
            // 只在超预算时提示，正常场景不要多打一行。判据是"每帧 tick 数 > 1"，
            // 这比拿 wall<tick 反推更直接：tick 比整帧长必然是多 tick 补跑。
            ClientMessages.info("[bench]   tick 超预算（" + tickSamples.size() + " tick / "
                    + frameSamples.size() + " 帧），渲染成本没法用相减得出。");
        }
        results.add(new Result(
                current.label(), current.count(), current.chars(),
                frameAvg, frameP95, tickAvg, renderUpper, wallAvg, wallP95,
                engine, ParticleRunner.countManaged(), hasIris(), frameSamples.size()));
        ClientMessages.info("[bench]   引擎=" + engine
                + " 自研引擎=" + com.isgk.pc.client.engine.EngineParticles.countManaged()
                + " 托管=" + ParticleRunner.countManaged()
                + " cap=" + ParticleCap.get()
                + " iris=" + (hasIris() ? "on" : "off")
                + " 批量化=" + com.isgk.pc.expr.BatchedExpression.stats()
                + " 样本=" + frameSamples.size() + "帧/" + tickSamples.size() + "tick");
    }

    private static void finishAll() {
        // 只采样场景（count < 0）没铺粒子，也不该替别人清场：
        // 自研引擎的粒子不归 ParticleRunner 管，清不掉，清了反而会误导。
        boolean touchedParticles = current != null && current.count() >= 0;
        phase = Phase.IDLE;
        if (touchedParticles) {
            ClientMessages.info("[bench] 全部场景完成，清粒子。");
            ParticleRunner.clearAll();
        } else {
            ClientMessages.info("[bench] 只采样场景完成，未动场上粒子。");
        }
        current = null;
        queue = List.of();
        cursor = 0;
    }

    private static double avg(List<Double> values) {
        if (values.isEmpty()) {
            return 0.0;
        }
        double sum = 0.0;
        for (double v : values) {
            sum += v;
        }
        return sum / values.size();
    }

    /** 第 p 分位（p 取 0..1）。p95 比均值更能反映"卡不卡"——偶发长帧才是感知到的顿。 */
    private static double percentile(List<Double> values, double p) {
        if (values.isEmpty()) {
            return 0.0;
        }
        List<Double> sorted = new ArrayList<>(values);
        sorted.sort(Double::compare);
        int index = (int) Math.round(p * (sorted.size() - 1));
        return sorted.get(Math.max(0, Math.min(index, sorted.size() - 1)));
    }

    /**
     * 光影是否在跑。
     *
     * <p>用类名探测而不是编译期依赖 Iris：本模组不依赖 Iris，
     * 用户装不装都能启动。类不存在就当没开。
     */
    private static boolean hasIris() {
        try {
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            Object instance = api.getMethod("getInstance").invoke(null);
            Object inUse = api.getMethod("isShaderPackInUse").invoke(instance);
            return Boolean.TRUE.equals(inUse);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }
}
