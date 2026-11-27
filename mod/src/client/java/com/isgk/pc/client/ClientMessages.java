package com.isgk.pc.client;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * 把模组的报错送到聊天栏。
 *
 * <p>表达式是玩家手写的，写错是常态（少个括号、用了不存在的函数、除零）。
 * 这类错误的正确反馈是"在聊天栏说一句人话"，而不是静默失败或者抛到主循环。
 *
 * <h2>26.3 的聊天栏入口变了</h2>
 * 1.21.x 还是 {@code Minecraft.getInstance().gui.getChat().addMessage(...)}；
 * 26.3 把 {@code Hud.chat} 改成了 private（只有 {@code addMessage(Component, MessageSignature,
 * GuiMessageSource, GuiMessageTag)} 这个四参重载），取而代之的公开入口是
 * {@code Gui.chatListener().handleSystemMessage(Component, boolean)}。
 * 用后者还有一个好处：它会走正常的系统消息管线（含消息延迟队列），
 * 不会因为一次性刷出上百条报错把客户端卡住。
 */
public final class ClientMessages {
    private ClientMessages() {
    }

    /**
     * 静音开关：批量重放同一组命令时（{@code engine reset} 的十六条、recipe 开头那次重置），
     * 每条都回一句「阻力 1.0，作用到 0 颗」只是刷屏。重放方自己负责在结束时给一行汇总。
     */
    private static boolean muted = false;

    public static void mute(boolean value) {
        muted = value;
    }

    public static void error(Throwable t) {
        String msg = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        if (muted) {
            return;
        }
        send("\u00a7c" + msg);
    }

    public static void warn(String msg) {
        if (muted) {
            return;
        }
        send("\u00a7e" + msg);
    }

    public static void info(String msg) {
        if (muted) {
            return;
        }
        send("\u00a7a" + msg);
    }

    private static void send(String text) {
        Minecraft mc = Minecraft.getInstance();
        // gui 在初始化早期为 null（比如客户端入口里就报错），此时只能丢到 stderr
        if (mc == null || mc.gui == null) {
            System.err.println(text);
            return;
        }
        mc.gui.chatListener().handleSystemMessage(Component.literal(text), false);
    }
}
