package com.isgk.pc.expr;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.joml.Quaterniond;

/**
 * 表达式入口（对应原版 {@code util/ExpressionUtil}）。
 *
 * <p>与原版一致：字符串 {@code null}、空串、字面量 {@code "null"} 三种都表示"没有表达式"，
 * 返回 null。这是模组里到处出现 {@code expr != null && !expr.equals("null")} 的根因，
 * 不要改成只判空 —— 命令行里的 null 是玩家真的输进去的四个字母。
 */
public final class ExpressionUtil {
    private static final Pattern RAW = Pattern.compile(
            "^\\(\\s*([^,]+?)\\s*,\\s*([^,]+?)\\s*,\\s*([^,]+?)\\s*,\\s*([^,]+?)\\s*\\)$");
    private static final Pattern EULER = Pattern.compile(
            "^euler\\(\\s*([^,]+?)\\s*,\\s*([^,]+?)\\s*,\\s*([^,]+?)\\s*\\)$");

    private ExpressionUtil() {
    }

    public static boolean isAbsent(String expression) {
        return expression == null || expression.isEmpty() || expression.equals("null");
    }

    /**
     * 编译一段表达式。能切分时自动走批量版，否则退回普通版。
     *
     * <p>批量化对调用方完全透明：返回的 {@link IExecutable} 契约不变
     * （{@code getData()} 拿到的仍是这颗粒子自己的 struct，{@code invoke()} 仍是逐粒子调用）。
     * 省下的是「同一次 tick 里 N 颗粒子重复算同一批只跟时间有关的量」。
     *
     * <p>退回是常态而不是异常：含矩阵、四元数、用户函数、多重赋值、或批级输出超过 16 个的
     * 表达式都切不了，直接编普通版。判定逻辑在 {@link ExpressionSplitter}。
     */
    /**
     * 批量化开关。
     *
     * <p><b>默认关</b>。不是因为实现错了，而是因为实测证明按现在的形态不划算：
     * 微基准说省 42.6%（每颗 206.8 → 118.8 ns），但游戏内交错对比
     * 4000 颗时 tick 中位数 1.79 vs 1.76 ms，差 1.7%，落在噪声里。详见
     * {@link BatchedExpression} 的类注释与 {@code engine/06-路线与验证.md} §1.5.5。
     *
     * <p>一个不提供收益又多一层间接的默认路径，比没有这个功能更糟：它会让以后的
     * 性能归因多一个变量。所以开关留着、默认关着，需要时显式打开重测。
     *
     * <p>存在的意义是两个：①{@code /particlex bench expr} 用 {@link ExpressionSplitter} 直接量切分本身的收益；
     * ②以后若把槽位存储改成「粒级直接从共享 struct 读」（需改 {@code CodeGen} 取值），
     * 这份实现可以直接拿来做对照。
     */
    private static volatile boolean batchEnabled = false;

    public static void setBatchEnabled(boolean enabled) {
        batchEnabled = enabled;
    }

    public static boolean isBatchEnabled() {
        return batchEnabled;
    }

    public static IExecutable parse(String expression) {
        if (isAbsent(expression)) {
            return null;
        }
        if (!batchEnabled) {
            return ClassExpression.parse(expression);
        }
        BatchedExpression batched = BatchedExpression.tryCreate(expression);
        if (batched != null) {
            return batched;
        }
        return ClassExpression.parse(expression);
    }

    public static Quaterniond toQuaternion(String expression) {
        if (expression == null || expression.isEmpty()) {
            return new Quaterniond();
        }
        Matcher m = RAW.matcher(expression);
        if (m.matches()) {
            return new Quaterniond(
                    Double.parseDouble(m.group(1)), Double.parseDouble(m.group(2)),
                    Double.parseDouble(m.group(3)), Double.parseDouble(m.group(4)));
        }
        m = EULER.matcher(expression);
        if (m.matches()) {
            return ExFunctions.e2qd(
                    Double.parseDouble(m.group(1)), Double.parseDouble(m.group(2)),
                    Double.parseDouble(m.group(3)));
        }
        throw new IllegalArgumentException(expression);
    }
}
