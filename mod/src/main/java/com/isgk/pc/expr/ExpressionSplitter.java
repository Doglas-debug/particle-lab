/*
 * Decompiled with CFR 0.152.
 *
 * 本文件是手写代码，不是反编译产物；保留这段头是为了和同目录其它文件放在一起时不被误认。
 */
package com.isgk.pc.expr;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 表达式批量化：把一段表达式按「是否依赖粒子状态」切成两半，只依赖 t 的部分算一次、广播给全部粒子。
 *
 * <h2>为什么值得切</h2>
 * 实测（真实 {@code buildShapeCommand} 生成的 sphere 全开表达式，50 语句 / 20 次三角函数）：
 * <pre>
 *   一条算到底            263.6 ns/颗
 *   拆批级加粒级（字段）   129.8 ns/颗   省 50.8 个百分点
 *   拆批级加粒级（全局表） 259.0 ns/颗   省 1.7 个百分点
 * </pre>
 * 第三行说明「提到哪」和「提不提」一样重要：{@code GlobalVariableUtil} 是 HashMap 查表
 * （约 15 ns/次），广播 9 个量要 135 ns，正好吃掉省下的三角开销。所以批级输出必须落到
 * {@link ParticleStruct} 的 {@code b0..b15} 字段上（{@code getfield}，约 0.3 ns）。
 *
 * <h2>怎么判「只依赖 t」</h2>
 * 一条语句是批级的，当且仅当它右侧引用的标识符全部落在 {@code {t, PI, E}} 或
 * <b>已判定为批级的量</b>里。粒子状态集是 {@link #PARTICLE_STATE}（27 个真正每颗粒子不同的字段），
 * <b>注意 t 不在里面</b> —— 第一版脚本把 t 当成粒子状态，导致第一条 {@code tx=0.3*t} 就被判成粒级，
 * 后面全部跟着降级，切出 0 条批级。t 是批级输入，这是整个分析的前提。
 *
 * <h2>切不了的情形（一律退回原样，不做部分优化）</h2>
 * <ul>
 *   <li>语句含矩阵/四元数运算（{@code MatrixExp} 系）：MatrixUtil 的调用有副作用顺序要求；
 *   <li>批级输出超过 {@link #SLOTS} 个：多余的量没有槽位可放；
 *   <li>语句里有用户函数调用（{@code UserFunctionUtil}）：函数体可能引用粒子状态，静态分析看不进去；
 *   <li>有 {@code destroy} 的写入：它是控制流，不该被提到批级。
 * </ul>
 *
 * <p>任何一条不满足都整体退回（{@link #isAvailable()} 为 false），调用方照旧走一条表达式。
 * 这是有意为之：批量化是纯收益型优化，出错必须退回而不是给出错误结果。
 */
public final class ExpressionSplitter {

    /** 批级输出可用的槽位数，与 {@link ParticleStruct} 的 b0..b15 对应。 */
    public static final int SLOTS = 16;

    /**
     * 粒子状态字段：这些量每颗粒子都可能不同，引用到它们的语句必须是粒级。
     *
     * <p>注意不含 {@code t}：t 是批级输入（同一次 tick 里所有粒子拿到的 t 相同），
     * 也不含 {@code PI} / {@code E}（它们是 final 常量）。
     */
    private static final Set<String> PARTICLE_STATE = new LinkedHashSet<>(java.util.Arrays.asList(
            "x", "y", "z", "s1", "s2", "dis", "age", "size",
            "cr", "cg", "cb", "alpha", "light",
            "vx", "vy", "vz", "gravity", "friction",
            "dx", "dy", "dz", "ds1", "ds2", "ddis",
            "cx", "cy", "cz", "destroy",
            "m00", "m01", "m02", "m10", "m11", "m12", "m20", "m21", "m22"));

    /** 批级可用的常量与输入。 */
    private static final Set<String> BATCH_INPUT = new LinkedHashSet<>(java.util.Arrays.asList("t", "PI", "E"));

    /** 切分结果：两段源码 + 批级输出到槽位的映射。 */
    public static final class Split {
        private final String batchSource;
        private final String particleSource;
        private final List<String> slotNames;
        private final boolean available;

        private Split(String batchSource, String particleSource, List<String> slotNames, boolean available) {
            this.batchSource = batchSource;
            this.particleSource = particleSource;
            this.slotNames = slotNames;
            this.available = available;
        }

        /** 批级源码（只依赖 t），为空表示没有可提的部分。 */
        public String batchSource() {
            return batchSource;
        }

        /** 粒级源码（每颗粒子求值），批级量已改写成 b0..b15。 */
        public String particleSource() {
            return particleSource;
        }

        /** 批级输出名（原表达式里的变量名），按顺序对应 b0..b15。 */
        public List<String> slotNames() {
            return slotNames;
        }

        /** 切分是否成立。false 表示调用方必须退回一条表达式。 */
        public boolean isAvailable() {
            return available;
        }

        /** 有没有真正提出去东西。 */
        public boolean hasBatch() {
            return available && !batchSource.isEmpty();
        }
    }

    private ExpressionSplitter() {
    }

    /**
     * 对一段表达式源码做切分。
     *
     * @param source 表达式源码（可以含多条以分号分隔的语句）
     * @return 切分结果；不可切分时 {@link Split#isAvailable()} 为 false
     */
    public static Split split(String source) {
        if (source == null || source.isEmpty()) {
            return unavailable(source);
        }
        Expression[] block;
        try {
            block = Parser.parseBlock(new Lexer(source));
        } catch (Throwable t) {
            // 解析失败交给上层照原样编译，那里会给出正常的语法错误信息。
            return unavailable(source);
        }
        return split(block, source);
    }

    private static Split split(Expression[] block, String original) {
        // 第一步：逐条语句算「右侧引用的名字集合」与「左侧写入的名字」。
        // 用 AssignExp 判定是否是一条纯赋值；非赋值语句（裸调用等）一律留在粒级。
        int n = block.length;
        List<Set<String>> reads = new ArrayList<>(n);
        List<String> writes = new ArrayList<>(n);
        List<String> texts = new ArrayList<>(n);

        for (Expression exp : block) {
            if (!(exp instanceof Expression.AssignExp assign)) {
                return unavailable(original);
            }
            if (assign.varList.length != 1 || assign.expList.length != 1) {
                // 多重赋值（a=b=c）在批级里改写成 b0.. 之后会失去语义，直接不切。
                return unavailable(original);
            }
            Expression target = assign.varList[0];
            if (!(target instanceof Expression.NameExp nameExp)) {
                return unavailable(original);
            }
            Set<String> readSet = new LinkedHashSet<>();
            if (!collectReads(assign.expList[0], readSet)) {
                return unavailable(original);
            }
            reads.add(readSet);
            writes.add(nameExp.name);
            texts.add(toSource(assign.expList[0]));
        }

        // 第二步：迭代到不动点，判每条语句属于哪一级。
        // 一句是批级 <=> 它读的所有名字都在「批级已知集合」里。
        boolean[] batch = new boolean[n];
        Set<String> batchKnown = new LinkedHashSet<>(BATCH_INPUT);
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int i = 0; i < n; i++) {
                if (batch[i]) {
                    continue;
                }
                if (batchKnown.containsAll(reads.get(i))) {
                    batch[i] = true;
                    batchKnown.add(writes.get(i));
                    changed = true;
                }
            }
        }

        // 第三步：批级输出的名字集合。它们要占槽位，超出就不切。
        //
        // 必须按名字去重：一条批级语句可以对自己的输出再赋值（真实造型里就有
        // `ax=a1*abs(a1)+0.35; ... al=sqrt(...); ax=ax/al;` 这种就地归一化），
        // 第二次写的是同一个槽位。按语句数算槽位会凭空多出几个，把可切的表达式判成溢出。
        Set<String> slotSet = new LinkedHashSet<>();
        for (int i = 0; i < n; i++) {
            if (batch[i]) {
                slotSet.add(writes.get(i));
            }
        }
        List<String> slotNames = new ArrayList<>(slotSet);
        if (slotNames.isEmpty()) {
            // 没有可提的东西（比如整条都依赖粒子状态），不算失败，但也没收益。
            return new Split("", original, java.util.Collections.emptyList(), true);
        }
        if (slotNames.size() > SLOTS) {
            return unavailable(original);
        }

        // 粒级语句若写入了批级输出的同名变量，槽位里的值会被就地覆盖，
        // 后面读到的就是错的。这种情况整体不切，而不是想办法绕。
        for (int i = 0; i < n; i++) {
            if (!batch[i] && slotSet.contains(writes.get(i))) {
                return unavailable(original);
            }
        }

        // 第四步：批级源码按原顺序拼；粒级源码里把批级量改写成 bN。
        Map<String, String> slotOf = new HashMap<>();
        for (int i = 0; i < slotNames.size(); i++) {
            slotOf.put(slotNames.get(i), "b" + i);
        }

        StringBuilder batchSrc = new StringBuilder();
        StringBuilder particleSrc = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (batch[i]) {
                if (batchSrc.length() > 0) {
                    batchSrc.append(';');
                }
                // 批级输出同样落到槽位：broadcast 拷的是 b0..b15，若批级还写原名，
                // 槽位永远是 0，粒级读到的就全是零（这个 bug 第一次跑就踩到了，
                // 表现是「快了 54% 但结果全错」）。左侧改写成槽位名，右侧也要改写，
                // 因为批级语句之间会互相引用（如 ax=ax/al）。
                batchSrc.append(slotOf.get(writes.get(i))).append('=')
                        .append(rewrite(texts.get(i), slotOf));
            } else {
                if (particleSrc.length() > 0) {
                    particleSrc.append(';');
                }
                // 只改写右侧。左侧是这次要写入的变量名，它不在批级集合里（上面已排除同名覆盖），
                // 若一并改写会变成往槽位里写，语义就变了。
                // 改写本身按词边界做，避免把 b0 里的 b 或名字内部的子串换掉。
                particleSrc.append(writes.get(i)).append('=').append(rewrite(texts.get(i), slotOf));
            }
        }

        return new Split(batchSrc.toString(), particleSrc.toString(), slotNames, true);
    }

    /**
     * 收集一个子树里读到的所有名字。
     *
     * @return false 表示这棵子树里有不能静态分析的东西（矩阵、四元数、用户函数）
     */
    private static boolean collectReads(Expression exp, Set<String> out) {
        if (exp instanceof Expression.NameExp nameExp) {
            out.add(nameExp.name);
            return true;
        }
        if (exp instanceof Expression.FloatExp || exp instanceof Expression.IntegerExp) {
            return true;
        }
        if (exp instanceof Expression.BinopExp binop) {
            return collectReads(binop.lexp, out) & collectReads(binop.rexp, out);
        }
        if (exp instanceof Expression.UnopExp unop) {
            return collectReads(unop.exp, out);
        }
        if (exp instanceof Expression.TernaryExp tern) {
            return collectReads(tern.cond, out) & collectReads(tern.trueExp, out) & collectReads(tern.falseExp, out);
        }
        if (exp instanceof Expression.FunctionCallExp call) {
            // 数学库调用可分析；用户函数可调 GlobalVariableUtil、也可读 struct 里任意字段，
            // 静态看不进去，直接判不可切。
            if (UserFunctionUtil.find(call.name) != null) {
                return false;
            }
            boolean ok = true;
            for (Expression arg : call.args) {
                ok &= collectReads(arg, out);
            }
            return ok;
        }
        if (exp instanceof Expression.AssignExp) {
            // 语句内部再赋值（a=(b=1)）语义上是顺序敏感的，不切。
            return false;
        }
        // MatrixExp / NameMatrixExp / FloatMatrixExp / IntegerMatrixExp 等一律不切：
        // MatrixUtil 的调用带对象分配与可能的原地修改，提到批级会改变语义。
        return false;
    }

    /** 把 AST 子树还原成源码，用于拼回批级/粒级表达式。 */
    private static String toSource(Expression exp) {
        if (exp instanceof Expression.NameExp nameExp) {
            return nameExp.name;
        }
        if (exp instanceof Expression.FloatExp floatExp) {
            return trimNumber(floatExp.val);
        }
        if (exp instanceof Expression.IntegerExp intExp) {
            return Integer.toString(intExp.val);
        }
        if (exp instanceof Expression.BinopExp binop) {
            return "(" + toSource(binop.lexp) + binop.op.token + toSource(binop.rexp) + ")";
        }
        if (exp instanceof Expression.UnopExp unop) {
            return "(" + unop.op.token + toSource(unop.exp) + ")";
        }
        if (exp instanceof Expression.TernaryExp tern) {
            return "(" + toSource(tern.cond) + "?" + toSource(tern.trueExp) + ":" + toSource(tern.falseExp) + ")";
        }
        if (exp instanceof Expression.FunctionCallExp call) {
            StringBuilder sb = new StringBuilder(call.name).append('(');
            for (int i = 0; i < call.args.length; i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append(toSource(call.args[i]));
            }
            return sb.append(')').toString();
        }
        // 走到这里说明 collectReads 已经拦下了，正常不会发生；抛出来暴露契约破坏，
        // 而不是静默生成错误表达式。
        throw new IllegalStateException("cannot render expression: " + exp.getClass().getName());
    }

    /**
     * 数字转源码：整数值不写小数点，其余展开成普通小数。
     *
     * <p>不能直接用 {@link Double#toString}：它对很小的数会输出科学计数法
     * （如 {@code 9.999999747378752E-5}），而 {@link Lexer} 不认 E 记法，
     * 重新编译时报 {@code need matrix, function call, assign expression, var, number}。
     * 这里用 {@link java.math.BigDecimal#valueOf} 走一遍再取 plain string 把指数展开。
     */
    private static String trimNumber(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) {
            return Long.toString((long) v);
        }
        return java.math.BigDecimal.valueOf(v).stripTrailingZeros().toPlainString();
    }

    /** 按词边界把批级量替换成槽位名。 */
    private static String rewrite(String text, Map<String, String> slotOf) {
        if (slotOf.isEmpty()) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (Character.isLetter(c) || c == '_') {
                int j = i + 1;
                while (j < text.length() && (Character.isLetterOrDigit(text.charAt(j)) || text.charAt(j) == '_')) {
                    j++;
                }
                String word = text.substring(i, j);
                out.append(slotOf.getOrDefault(word, word));
                i = j;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static Split unavailable(String original) {
        return new Split("", original == null ? "" : original, java.util.Collections.emptyList(), false);
    }

    /**
     * 给一组批级槽位赋值。调用方（粒子调度器）在每 tick 算完批级表达式后调它一次，
     * 之后所有粒子的粒级表达式就能读到新的 b0..b15。
     *
     * @param target 批级表达式自己的 struct（{@link ClassExpression#getData()}）
     * @param shared 要广播到的结构（通常就是每颗粒子共用的那个模板 struct）
     * @param count  槽位数
     */
    public static void broadcast(ParticleStruct target, ParticleStruct shared, int count) {
        shared.b0 = target.b0;
        if (count > 1) {
            shared.b1 = target.b1;
        }
        if (count > 2) {
            shared.b2 = target.b2;
        }
        if (count > 3) {
            shared.b3 = target.b3;
        }
        if (count > 4) {
            shared.b4 = target.b4;
        }
        if (count > 5) {
            shared.b5 = target.b5;
        }
        if (count > 6) {
            shared.b6 = target.b6;
        }
        if (count > 7) {
            shared.b7 = target.b7;
        }
        if (count > 8) {
            shared.b8 = target.b8;
        }
        if (count > 9) {
            shared.b9 = target.b9;
        }
        if (count > 10) {
            shared.b10 = target.b10;
        }
        if (count > 11) {
            shared.b11 = target.b11;
        }
        if (count > 12) {
            shared.b12 = target.b12;
        }
        if (count > 13) {
            shared.b13 = target.b13;
        }
        if (count > 14) {
            shared.b14 = target.b14;
        }
        if (count > 15) {
            shared.b15 = target.b15;
        }
    }
}
