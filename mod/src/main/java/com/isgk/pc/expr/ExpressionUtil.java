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

    public static IExecutable parse(String expression) {
        if (isAbsent(expression)) {
            return null;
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
