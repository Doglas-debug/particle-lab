package com.isgk.pc.expr;

import java.util.function.Consumer;

/**
 * 诊断输出的挂钩点。
 *
 * <p>原版这三个类（{@code ClientMessageUtil} / {@code UserFunctionUtil} / {@code ExpressionUtil}）
 * 直接调 {@code Minecraft.getInstance().gui.getChat().addMessage(...)}，把算法层和客户端实例绑死。
 * 移植时改成静态钩子：游戏里注册成"发到聊天栏"，无头测试里注册成"收集到列表"，
 * 算法代码本身因此零改动、也就能在纯 JVM 下跟 P0 的 JS 引擎做差分。
 *
 * <p>钩子为 null 时静默丢弃 —— 表达式报错本来是"玩家看得见"的反馈，
 * 不该因为没人接就把整个编译流程炸掉。
 */
public final class Diag {
    private static volatile Consumer<Throwable> errorSink;
    private static volatile Consumer<String> messageSink;

    private Diag() {
    }

    public static void setErrorSink(Consumer<Throwable> sink) {
        errorSink = sink;
    }

    public static void setMessageSink(Consumer<String> sink) {
        messageSink = sink;
    }

    public static void error(Throwable e) {
        Consumer<Throwable> sink = errorSink;
        if (sink != null) {
            sink.accept(e);
        }
    }

    public static void message(String text) {
        Consumer<String> sink = messageSink;
        if (sink != null) {
            sink.accept(text);
        }
    }

    /** 清空钩子，主要给测试用，避免用例之间串味。 */
    public static void reset() {
        errorSink = null;
        messageSink = null;
    }
}
