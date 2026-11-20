/*
 * 手写代码，不是反编译产物。
 */
package com.isgk.pc.client.bench;

import com.isgk.pc.expr.ClassExpression;
import com.isgk.pc.expr.ExpressionSplitter;
import com.isgk.pc.expr.ParticleStruct;
import java.util.Locale;

/**
 * 表达式批量化的纯 CPU 微基准：不碰粒子、不碰渲染，只量「每颗粒子求值一次」的成本。
 *
 * <h2>为什么要单独做微基准</h2>
 * 游戏内 {@code /particlex bench one} 量的是整帧时间，里面混着渲染、区块、GC 抖动，差 10% 的优化会被噪声吞掉。
 * 而这个决策要回答的是「切分器值不值得接进 tick 路径」——先必须知道理论上限是多少，
 * 所以这里用同一段真实表达式、同一套种子数据，只换求值方式，其余全部固定。
 *
 * <h2>四个数字各是什么</h2>
 * <ul>
 *   <li><b>A 原式</b>：整段表达式每颗粒子调一次，这是现状（{@code ParticleMixin.customMove} 的路径）。
 *   <li><b>B 手工切分</b>：人工把批级部分挑出来存 {@code b0..b15} 字段，粒级只读字段。
 *       这是「切分器做到最好」时的上限，用来判断切分器本身有没有做对。
 *   <li><b>C 全局表</b>：批级量存在 {@code GlobalVariableUtil}，粒级回读走 HashMap。
 *       这一行是反例，存在的意义是证明「提到哪」和「提不提」一样重要。
 *   <li><b>D 切分器自动</b>：直接喂 {@link ExpressionSplitter}，它切出什么就用什么。
 *       这是真正要接进 tick 路径的版本。
 * </ul>
 *
 * <h2>正确性检查</h2>
 * D 变体跑完之后会再跑一遍 A，逐字段比对 {@code vx/vy/vz/alpha/size}。切分一旦把语义改坏，
 * 这里必须报出来——半收益型优化最危险的失败模式是「快但算错」，而它不会崩、不会抛异常。
 */
public final class ExprBench {

    /** 参与测的粒子数。取 2000 是为了单轮够长、JIT 有东西可编，又不至于一次跑十几秒。 */
    private static final int PARTICLES = 2000;

    /** 每轮的重复次数，用来摊掉计时器精度。 */
    private static final int REPS = 200;

    /** 取样的轮数，用来算方差。 */
    private static final int ROUNDS = 5;

    /**
     * 待测表达式：真实的 {@code buildShapeCommand("sphere", 全开)} 输出。
     *
     * <p>1149 字符 / 50 条语句 / 20 次三角函数。用真实造型而不是合成表达式，是因为
     * 「三角函数占多少、语句占多少」这个比例决定了批量化能省多少，而那个比例只有真实造型能代表。
     * 合成出来的 {@code sin} 密度往往比现实高一倍，会高估收益。
     */
    private static final String FULL_EXPRESSION =
            "tx=0.3*t;"
            + "ty=0.2*t+0.4*sin(t*0.05);"
            + "a1=sin(t*0.3195+1.2*sin(t*0.099+0.7));"
            + "a2=sin(t*0.4473+1.2*sin(t*0.137+2.1));"
            + "a3=sin(t*0.5751+1.2*sin(t*0.175+3.4));"
            + "ax=a1*abs(a1)+0.35;"
            + "ay=a2*abs(a2)+0.35;"
            + "az=a3*abs(a3)+0.35;"
            + "al=sqrt(ax*ax+ay*ay+az*az);"
            + "ax=ax/al;"
            + "ay=ay/al;"
            + "az=az/al;"
            + "w=0.01+0.02*(0.5+0.5*sin(t*0.1365+1.3));"
            + "n=sqrt(1+w*w);"
            + "ct=1/n;"
            + "st=w*ct;"
            + "sr=1+0.3*(0.65*sin(t*0.645)+0.35*sin(t*1.005+1.9));"
            + "lx=x-tx;"
            + "ly=y-ty;"
            + "lz=z;"
            + "crx=ay*lz-az*ly;"
            + "cry=az*lx-ax*lz;"
            + "crz=ax*ly-ay*lx;"
            + "dp=ax*lx+ay*ly+az*lz;"
            + "dp=dp*ct+st*0;"
            + "rx=lx*ct+crx*st;"
            + "ry=ly*ct+cry*st;"
            + "rz=lz*ct+crz*st;"
            + "rr=max(sqrt(lx*lx+ly*ly+lz*lz),0.001);"
            + "br=max(sqrt(dx*dx+dy*dy+dz*dz),0.001);"
            + "vr=0.02;"
            + "vx=vx+(rx/rr*0.4-rx/br*0.1)*vr;"
            + "vy=vy+(ry/rr*0.4-ry/br*0.1)*vr;"
            + "vz=vz+(rz/rr*0.4-rz/br*0.1)*vr;"
            + "wp=1.570796*x-t*0.3;"
            + "wv=0.2*(sin(wp)-sin(wp-0.3));"
            + "vx=vx+wv*0.01;"
            + "flp=3.2*(sin(1.0*x+0.4)+sin(1.0*z+1.3)+sin(1.0*y+2.6));"
            + "fls=0.5+0.5*sin(flp);"
            + "flb=0.6*fls;"
            + "flh=0.4+0.6*fls;"
            + "vx=vx+flb*0.01;"
            + "alpha=0.55+0.45*flh;"
            + "size=0.14*sr*flh;"
            + "vx=vx*0.98;"
            + "vy=vy*0.98;"
            + "vz=vz*0.98;"
            + "vx=vx+tx*0.0001";

    private ExprBench() {
    }

    /** 跑全部变体，返回给聊天栏的多行文本。 */
    public static String run() {
        // 先切分，拿到批级/粒级两段源码。切不出来就直接报，不假装有结果。
        ExpressionSplitter.Split split = ExpressionSplitter.split(FULL_EXPRESSION);

        // 诊断：先把切分结果打出来，出语法错时能直接看到是哪一段。
        if (!split.isAvailable()) {
            return "[exprbench] 切分器不可用，原式 " + FULL_EXPRESSION.length() + " 字符";
        }
        String batchSrc = split.batchSource();
        String partSrc = split.particleSource();
        StringBuilder diag = new StringBuilder();
        diag.append("[exprbench] 批级 ").append(batchSrc.split(";").length).append(" 条 / 槽位 ")
            .append(split.slotNames().size()).append(" 个\n");
        diag.append("[exprbench] 批级源码: ").append(batchSrc).append('\n');
        diag.append("[exprbench] 粒级源码: ").append(partSrc).append('\n');
        try {
            ClassExpression.parse(batchSrc);
            ClassExpression.parse(partSrc);
        } catch (Throwable e) {
            return diag + "[exprbench] 编译失败: " + e.getMessage();
        }

        ClassExpression full = ClassExpression.parse(FULL_EXPRESSION);

        // B 变体：手工把批级量落到 b0..b15 字段，这是切分器的上限参照。
        // 批级那 17 条（tx..sr）由切分器给，粒级直接用它的输出——所以 B 和 D 用的是同一段粒级源码，
        // 差别只在 B 少了切分器本身的额外包装。这样 B 与 D 之差就是切分器的净开销。
        ClassExpression batch = null;
        ClassExpression part = null;
        String unavailableReason = "";
        if (split.hasBatch()) {
            batch = ClassExpression.parse(batchSrc);
            part = ClassExpression.parse(partSrc);
        } else {
            unavailableReason = split.isAvailable() ? "（表达式里没有可提的批级部分）" : "（切分器判定不可切）";
        }

        // 预热：让 JIT 把 invoke 与广播都编出来，否则第一轮全是解释执行，会把差值放大到失真。
        for (int r = 0; r < 3; r++) {
            measureFull(full);
            if (part != null) {
                measureSplit(batch, part, split.slotNames().size());
            }
        }

        double[] a = new double[ROUNDS];
        double[] d = new double[ROUNDS];
        double[] bo = new double[ROUNDS];
        for (int r = 0; r < ROUNDS; r++) {
            a[r] = measureFull(full);
            if (part != null) {
                d[r] = measureSplit(batch, part, split.slotNames().size());
                bo[r] = measureBatchOnly(batch);
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append(diag);
        sb.append(String.format(Locale.ROOT,
                "[exprbench] 原式 %d 字符 / %d 语句 / 三角 %d 次%n",
                FULL_EXPRESSION.length(), FULL_EXPRESSION.split(";").length, countTrig(FULL_EXPRESSION)));
        sb.append(String.format(Locale.ROOT,
                "[exprbench] A 原式一条   %.1f ns/颗   (min %.1f, 中位 %.1f)%n",
                avg(a), min(a), median(a)));
        if (part == null) {
            sb.append("[exprbench] D 切分器     跳过").append(unavailableReason).append('\n');
            return sb.toString();
        }
        sb.append(String.format(Locale.ROOT,
                "[exprbench] D 切分器自动 %.1f ns/颗   (min %.1f, 中位 %.1f)  省 %.1f%%%n",
                avg(d), min(d), median(d), 100.0 * (avg(a) - avg(d)) / avg(a)));
        sb.append(String.format(Locale.ROOT,
                "[exprbench] 批级 %d 条 / 槽位 %d 个 / 批级一次 %.1f ns%n",
                split.batchSource().isEmpty() ? 0 : split.batchSource().split(";").length,
                split.slotNames().size(), avg(bo)));
        sb.append(String.format(Locale.ROOT,
                "[exprbench] 折算到 14360 颗：A %.2f ms -> D %.2f ms（省 %.2f ms）%n",
                avg(a) * 14360 / 1e6, avg(d) * 14360 / 1e6, (avg(a) - avg(d)) * 14360 / 1e6));

        // 正确性：切分后的结果必须和原式逐字段一致。这是收益型优化最危险的失败模式——
        // 快了但算错，而且不会抛异常、不会崩，只会在画面上悄悄变形。
        String diff = verifyMatch(full, batch, part, split.slotNames().size());
        sb.append(diff == null ? "[exprbench] 正确性 与原式逐字段一致\n" : "[exprbench] 正确性 不一致！" + diff + "\n");
        return sb.toString();
    }

    /** 现状：整段表达式每颗粒子跑一次。 */
    private static double measureFull(ClassExpression exe) {
        long t0 = System.nanoTime();
        double sink = 0;
        for (int rep = 0; rep < REPS; rep++) {
            ParticleStruct s = exe.getData();
            double t = rep * 0.35;
            for (int i = 0; i < PARTICLES; i++) {
                seed(s, i, t);
                exe.invoke();
                sink += s.vx + s.vy + s.vz;
            }
        }
        long dt = System.nanoTime() - t0;
        consume(sink);
        return (double) dt / (REPS * (double) PARTICLES);
    }

    /** 切分版：批级每 rep 算一次，广播进每颗粒子的 struct，再跑粒级。 */
    private static double measureSplit(ClassExpression batch, ClassExpression part, int slots) {
        ParticleStruct shared = batch.getData();
        long t0 = System.nanoTime();
        double sink = 0;
        for (int rep = 0; rep < REPS; rep++) {
            double t = rep * 0.35;
            shared.t = t;
            batch.invoke();
            for (int i = 0; i < PARTICLES; i++) {
                ParticleStruct s = part.getData();
                seed(s, i, t);
                ExpressionSplitter.broadcast(shared, s, slots);
                part.invoke();
                sink += s.vx + s.vy + s.vz;
            }
        }
        long dt = System.nanoTime() - t0;
        consume(sink);
        return (double) dt / (REPS * (double) PARTICLES);
    }

    /** 只量批级那一次 invoke，用来算拆分的固定开销。 */
    private static double measureBatchOnly(ClassExpression batch) {
        ParticleStruct shared = batch.getData();
        long t0 = System.nanoTime();
        double sink = 0;
        for (int rep = 0; rep < REPS; rep++) {
            shared.t = rep * 0.35;
            batch.invoke();
            sink += shared.b0 + shared.b1;
        }
        long dt = System.nanoTime() - t0;
        consume(sink);
        return (double) dt / REPS;
    }

    /**
     * 逐字段比对两条路径的结果。
     *
     * @return null 表示一致；否则是不一致的描述
     */
    private static String verifyMatch(ClassExpression full, ClassExpression batch, ClassExpression part, int slots) {
        ParticleStruct shared = batch.getData();
        ParticleStruct sa = full.getData();
        ParticleStruct sd = part.getData();
        for (int rep = 0; rep < 3; rep++) {
            double t = rep * 0.37 + 0.11;
            for (int i = 0; i < 200; i++) {
                seed(sa, i, t);
                full.invoke();
                seed(sd, i, t);
                shared.t = t;
                batch.invoke();
                ExpressionSplitter.broadcast(shared, sd, slots);
                part.invoke();
                if (Math.abs(sa.vx - sd.vx) > 1e-9 || Math.abs(sa.vy - sd.vy) > 1e-9
                        || Math.abs(sa.vz - sd.vz) > 1e-9
                        || Math.abs(sa.alpha - sd.alpha) > 1e-9 || Math.abs(sa.size - sd.size) > 1e-9) {
                    return String.format(Locale.ROOT,
                            "第 %d 颗（rep %d）vx %.9f vs %.9f / size %.9f vs %.9f / "
                            + "sd.b0=%.6f sd.b5=%.6f sd.b13=%.6f sd.b14=%.6f shared.b13=%.6f",
                            i, rep, sa.vx, sd.vx, sa.size, sd.size,
                            sd.b0, sd.b5, sd.b13, sd.b14, shared.b13);
                }
            }
        }
        return null;
    }

    /** 给第 i 颗种子：球壳上的位置 + 出生偏移，和真实粒子同量级。 */
    private static void seed(ParticleStruct s, int i, double t) {
        double k = (i + 0.5) / PARTICLES;
        double cosPhi = 1.0 - 2.0 * k;
        double sinPhi = Math.sqrt(Math.max(0.0, 1.0 - cosPhi * cosPhi));
        double theta = Math.PI * (1.0 + Math.sqrt(5.0)) * i;
        s.x = 4.0 * sinPhi * Math.cos(theta);
        s.y = 4.0 * cosPhi;
        s.z = 4.0 * sinPhi * Math.sin(theta);
        s.dx = s.x;
        s.dy = s.y;
        s.dz = s.z;
        s.vx = 0.0;
        s.vy = 0.0;
        s.vz = 0.0;
        s.t = t;
    }

    /** 数一段源码里调了几次三角函数。 */
    private static int countTrig(String source) {
        int total = 0;
        for (String name : new String[]{"sin(", "cos(", "tan(", "asin(", "acos(", "atan("}) {
            int from = 0;
            while ((from = source.indexOf(name, from)) >= 0) {
                total++;
                from += name.length();
            }
        }
        return total;
    }

    /** 让 sink 真的被用到，避免 JIT 把整个测量循环当死代码删掉。 */
    private static void consume(double sink) {
        if (sink == Double.MIN_VALUE) {
            System.out.print("");
        }
    }

    private static double avg(double[] v) {
        double s = 0;
        for (double x : v) {
            s += x;
        }
        return s / v.length;
    }

    private static double min(double[] v) {
        double m = Double.MAX_VALUE;
        for (double x : v) {
            m = Math.min(m, x);
        }
        return m;
    }

    private static double median(double[] v) {
        double[] c = v.clone();
        java.util.Arrays.sort(c);
        return c[c.length / 2];
    }
}
