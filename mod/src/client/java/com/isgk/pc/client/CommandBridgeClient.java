package com.isgk.pc.client;

import com.isgk.pc.network.CommandBridgePayload;
import com.isgk.pc.network.LeasePayload;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.impl.command.client.ClientCommandInternals;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;

/**
 * 桥的客户端那半：收到服务端转发来的一串指令，用它自己那份指令表解析执行。
 *
 * <h2>为什么用 {@code ClientCommandInternals.executeCommand}</h2>
 * {@code /particlex} 注册在客户端的 {@code CommandDispatcher<FabricClientCommandSource>} 上，
 * 而 {@code ClientCommands.getActiveDispatcher()} 拿到的正是那个 dispatcher。
 * 直接 {@code execute} 也能跑，但错误得自己接；{@code executeCommand} 已经把
 * {@code CommandSyntaxException} 折成聊天栏里的一句人话，行为与玩家自己敲完全一致。
 *
 * <p>第三个参数（restricted source）传 {@code null}：非 null 时它会对多人服上
 * "可能会发给服务器的客户端指令"弹一个确认窗，等玩家点"发送"。命令方块触发的场景
 * 没有人守着屏幕点，传 null 直接执行。字节码里这一点是明确的：
 * {@code aload_2; ifnull -> 直接 execute}。
 *
 * <h2>为什么执行时不再往外广播</h2>
 * {@code /particlex} 的常规路径是 {@code ParticleRunner.run}：本地生成 + 发给服务端转发。
 * 如果桥的指令也走这条路，{@code particlexs run @a ...} 在 N 个玩家上会各自广播一次，
 * 每人最终看到 N 份重叠的粒子。
 *
 * <p>桥的目标选择器（{@code @p} / @a）已经决定了"谁能看到"，所以执行期间把广播关掉，
 * 每人只生成本地那份。想广播就用客户端指令自己敲，或者 {@code particlexs run @a ...}。
 */
public final class CommandBridgeClient {
    /** 桥正在执行指令：此时 {@link ParticleLabClientNet#publish} 直接跳过。 */
    private static boolean executing;

    private CommandBridgeClient() {
    }

    public static boolean isExecuting() {
        return executing;
    }

    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(CommandBridgePayload.TYPE, (payload, context) ->
                context.client().execute(() -> execute(payload.command)));
        // 常驻租约：同一个租约名只在内容变了的时候真的重铺，其余时候只续期（见 LeaseRegistry）。
        ClientPlayNetworking.registerGlobalReceiver(LeasePayload.TYPE, (payload, context) ->
                context.client().execute(() -> LeaseRegistry.keep(payload.leaseId, payload.command, payload.version)));
    }

    /**
     * 用客户端指令表执行一串指令。
     *
     * <p>常驻租约（{@link LeaseRegistry}）也走这里：租约的内容在客户端被当成普通指令执行，
     * 解析语义因此只有一份实现；执行期间 {@link #isExecuting()} 为真，不会再往外广播。
     */
    public static void execute(String raw) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() == null) {
            // 还没进世界（或已经在退出），此时客户端指令表还没建起来
            ClientMessages.warn("收到一条桥指令，但当前不在世界里，已忽略。");
            return;
        }
        String command = raw.trim();
        while (command.startsWith("/")) {
            command = command.substring(1);
        }
        if (command.isEmpty()) {
            return;
        }

        FabricClientCommandSource source = source(mc);
        if (source == null) {
            ClientMessages.warn("收到一条桥指令，但客户端指令表还没就绪，已忽略。");
            return;
        }

        executing = true;
        try {
            ClientCommandInternals.executeCommand(command, source, null);
        } catch (RuntimeException e) {
            // 表达式写错之类都在指令内部处理掉了，走到这里是桥本身出了问题
            ClientMessages.error(e);
        } finally {
            executing = false;
        }
    }

    /**
     * 拿一个能当 {@code FabricClientCommandSource} 用的对象。
     *
     * <p>{@code ClientPacketListener.getSuggestionsProvider()} 返回的
     * {@code ClientSuggestionProvider} 由 fabric-command-api-v2 的 mixin 实现了
     * {@code FabricClientCommandSource}，所以这里直接转，不需要自己造一个。
     */
    private static FabricClientCommandSource source(Minecraft mc) {
        ClientPacketListener connection = mc.getConnection();
        if (connection == null) {
            return null;
        }
        Object provider = connection.getSuggestionsProvider();
        return provider instanceof FabricClientCommandSource src ? src : null;
    }
}
