package com.isgk.pc.expr;

import java.util.HashMap;
import java.util.Map;

/**
 * 带批量化的表达式：把只依赖 {@code t} 的部分每 tick 算一次，全部粒子共用。
 *
 * <h2>为什么需要这一层</h2>
 * {@link ExpressionSplitter} 只负责把一段源码切成批级/粒级两段，它不知道粒子怎么调度。
 * 而真正省钱的前提是「批级那段在同一个 tick 里只跑一次」——如果每颗粒子都调一次批级，
 * 总成本反而比不切更高（多了一次 {@code invokeExact} 与槽位拷贝）。
 *
 * <h2>怎么知道「同一个 tick」</h2>
 * 用 {@code t} 做判据。{@code ParticleMixin.customMove} 每 tick 把 {@code data.t} 设成
 * 该粒子自己的 {@code moveT}，再 {@code += step}。同一次 sweep 生成的粒子 {@code moveT}
 * 序列完全一致，所以它们的 {@code t} 天然相同；分批生成的粒子 {@code t} 不同，会各自重算。
 *
 * <p>缓存按「批级源码」做键、进程内全局共享，所以不同粒子实例（{@code ClassExpression.parse}
 * 每次返回新实例、各有独立 struct）能共用同一份批级结果。这是这套设计能生效的关键：
 * 缓存挂在实例上就永远命中不了，因为每颗粒子一个实例。
 *
 * <p>只在客户端线程使用（粒子 tick 全在渲染线程），所以用普通 {@link HashMap} 而不是并发容器。
 *
 * <h2>实测结论：机制对，但端到端不划算（2026-11-20）</h2>
 * 微基准（{@code /particlex bench expr}，同一段真实造型表达式）：每颗 206.8 → 118.8 ns，省 42.6%。
 * 但游戏内交错对比（{@code bench one 4000 0 4} 开与 {@code 0 5} 关各五次）：tick 中位数
 * 1.79 vs 1.76 ms，差 1.7%，落在噪声里。
 *
 * <p>原因：微基准里所有调用复用同一个 {@link ParticleStruct}，槽位写在同一块缓存行；
 * 真实场景里每颗粒子各有 struct，4000 颗 × 14 个槽位写在分散的堆内存上。
 * 微基准只量了「算术省了多少」，没量「搬运槽位要多少」。
 *
 * <p>要真拿到收益，得让粒级表达式直接从共享 struct 读槽位（而不是每颗拷一份），
 * 那要改 {@code CodeGen} 的取值方式。代码保留：它是正确实现，且 {@code bench expr} 仍在用它度量。
 */
public final class BatchedExpression implements IExecutable {

    /** 批级结果的缓存，按批级源码区分。 */
    private static final Map<String, BatchCache> CACHES = new HashMap<>();

    /**
     * 命中统计，用来确认批量化真的生效而不是悄悄退回了。
     *
     * <p>为什么用普通 long 而不是 {@code AtomicLong}：这两个计数器在热路径上，每颗粒子每 tick 都要自增一次。
     * 实测（光影关、超平坦、平均五次）：用 AtomicLong 时批量化反而比不批量化慢 0.18 ms
     * （4000 颗：1.886 vs 1.710 ms），而微基准说应该快 0.35 ms——差额几乎全是这两个原子自增。
     * 计数器只有诊断用途，不值得在热路径上付出几十 ns/颗的代价。
     *
     * <p>读写都在客户端渲染线程上（粒子 tick 不并发），所以无需原子性；
     * 报告读到一个略旧的值也无所谓。
     */
    private static long totalInvokes;
    private static long batchComputes;

    /** 一份批级结果：算它时的 {@code t} 与它写出来的槽位值。 */
    private static final class BatchCache {
        private final ClassExpression batch;
        private final ParticleStruct holder;
        private double cachedT = Double.NaN;

        private BatchCache(ClassExpression batch) {
            this.batch = batch;
            this.holder = batch.getData();
        }
    }

    private final ClassExpression particle;
    private final BatchCache cache;
    private final int slots;

    private BatchedExpression(ClassExpression particle, BatchCache cache, int slots) {
        this.particle = particle;
        this.cache = cache;
        this.slots = slots;
    }

    /**
     * 尝试构造一个批量化的表达式。
     *
     * @param source 原始表达式源码
     * @return 可切分时返回批量版；不可切分（含解析失败）返回 null，调用方退回普通 {@link ClassExpression}
     */
    public static BatchedExpression tryCreate(String source) {
        ExpressionSplitter.Split split = ExpressionSplitter.split(source);
        if (!split.isAvailable() || !split.hasBatch()) {
            return null;
        }
        BatchCache cache;
        synchronized (CACHES) {
            cache = CACHES.get(split.batchSource());
            if (cache == null) {
                try {
                    cache = new BatchCache(ClassExpression.parse(split.batchSource()));
                } catch (RuntimeException e) {
                    // 切出来的批级源码编不过（例如某个名字在编译期解析不到）。
                    // 这不是致命错误：整条表达式照原样编译仍能工作，只是没有加速。
                    return null;
                }
                CACHES.put(split.batchSource(), cache);
            }
        }
        ClassExpression particle;
        try {
            particle = ClassExpression.parse(split.particleSource());
        } catch (RuntimeException e) {
            return null;
        }
        return new BatchedExpression(particle, cache, split.slotNames().size());
    }

    /** 清掉批级缓存（表达式重新编译、或全局变量变更时调用）。 */
    public static void invalidateAll() {
        synchronized (CACHES) {
            CACHES.clear();
        }
    }

    /** 返回 {@code "命中/总调用"} 形式的统计，用来在报告里确认批量化生效。 */
    public static String stats() {
        long total = totalInvokes;
        long computes = batchComputes;
        if (total == 0) {
            return "0/0";
        }
        return computes + "/" + total + "（批级占比 " + (100 * computes / total) + "%）";
    }

    @Override
    public ParticleStruct getData() {
        return this.particle.getData();
    }

    @Override
    public int invoke() {
        ParticleStruct data = this.particle.getData();
        totalInvokes++;
        // t 变了才重算批级。同一次 sweep 的粒子 t 相同，所以这里是 N 颗一次。
        if (this.cache.cachedT != data.t) {
            this.cache.holder.t = data.t;
            this.cache.batch.invoke();
            this.cache.cachedT = data.t;
            batchComputes++;
        }
        // 把批级结果搬进这颗粒子自己的 struct。必须每颗都搬：粒级表达式读的是
        // 自己 struct 上的 b0..b15，不是共享 holder 上的。
        ExpressionSplitter.broadcast(this.cache.holder, data, this.slots);
        return this.particle.invoke();
    }

}
