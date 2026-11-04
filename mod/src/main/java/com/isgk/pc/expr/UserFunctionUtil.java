package com.isgk.pc.expr;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 用户自定义函数的注册表（对应原版 {@code util/UserFunctionUtil}）。
 *
 * <p>去掉原文的两处 MC 依赖：{@code ClientMessageUtil.addChatMessage} 改成 {@link Diag}，
 * {@code ExParticle.LOGGER} 去掉。逻辑逐行保留 —— 包括一个容易漏的点：
 * {@link #find} 里重编译失败时会先 {@code undefine} 再报错，然后返回 null，
 * 调用方于是退回查 java.lang.Math 的重载，不会抛。
 */
public final class UserFunctionUtil {
    private static final Map<String, UserFunction> functions = new HashMap<>();
    private static final Map<String, List<ICacheAble>> handlers = new HashMap<>();

    private UserFunctionUtil() {
    }

    private static void update(String name) {
        List<ICacheAble> list = handlers.remove(name);
        if (list != null) {
            list.forEach(ICacheAble::invalid);
        }
    }

    public static void handle(String name, ICacheAble c) {
        handlers.computeIfAbsent(name, k -> new ArrayList<>()).add(c);
    }

    public static void define(String name, UserFunction function) {
        functions.put(name, function);
        update(name);
    }

    public static void undefine(String name) {
        functions.remove(name);
        update(name);
    }

    public static UserFunction find(String name) {
        UserFunction f = functions.get(name);
        if (f == null) {
            return null;
        }
        try {
            if (f.invalid) {
                f.recompile();
            }
            return f;
        } catch (Throwable e) {
            undefine(name);
            Diag.error(e);
            return null;
        }
    }

    public static List<String> list() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, UserFunction> e : functions.entrySet()) {
            UserFunction f = e.getValue();
            out.add(String.format("%s(%s) => %s", e.getKey(), String.join(",", f.args), f.body));
        }
        return out;
    }

    public static void clear() {
        handlers.values().forEach(l -> l.forEach(ICacheAble::invalid));
        handlers.clear();
        functions.clear();
    }
}
