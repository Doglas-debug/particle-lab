package com.isgk.pc.network;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 服务端那半条桥：让命令方块也能跑 {@code particlex}。
 *
 * <h2>为什么命令方块直接跑不了</h2>
 * {@code /particlex} 是用 {@code ClientCommandRegistrationCallback} 注册的，只存在于
 * <b>客户端</b>的指令表里。命令方块在服务端执行，服务端的指令表没有这条指令。
 * 实测确认：同一个命令方块里 {@code say} 有输出、{@code particlex} 一点反应都没有。
 *
 * <h2>这条桥做什么</h2>
 * 服务端注册一条 {@code /particlexs run <玩家> <指令...>}，它<b>不解析</b>后面那串指令，
 * 只把它塞进 {@link CommandBridgePayload} 发给目标玩家的客户端，由客户端用自己那份
 * 指令表解析执行。好处是解析语义只有一个实现，服务端不可能和客户端解析得不一致。
 *
 * <h2>用法（命令方块里）</h2>
 * <pre>
 * particlexs run @p particlex normal minecraft:end_rod ~ ~1 ~ 1 1 1 1 0 0 0 0.5 0.5 0.5 1000 40 "null" 1.0 null
 * </pre>
 * 命令方块允许 32500 字符，比聊天框的 256 字符宽 127 倍 —— 这就是「长指令被截断」的解法。
 *
 * <h2>一个必须知道的语义差</h2>
 * 指令里作为坐标参数的 {@code ~ ~1 ~} 在客户端执行时按<b>目标玩家</b>的位置解析，
 * 不是命令方块的位置。想让粒子出现在命令方块处，请写绝对坐标；
 * 或者接受它生成在玩家身上（多数"给玩家挂个特效"的场景正好想要这个）。
 */
public final class CommandBridge {
    /** 服务端指令名。用独立名字而不是复用 {@code particlex}，避免客户端/服务端同名指令互相遮蔽。 */
    public static final String NAME = "particlexs";

    private CommandBridge() {
    }

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dispatcher.register(Commands.literal(NAME)
                        // 命令方块的默认权限等级是 2，与这个要求一致：红石能触发，普通玩家打不出来。
                        .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .then(Commands.literal("run")
                                .then(Commands.argument("targets", EntityArgument.players())
                                        .then(Commands.argument("command", StringArgumentType.greedyString())
                                                .executes(CommandBridge::run))))));
    }

    private static int run(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        Collection<ServerPlayer> targets = EntityArgument.getPlayers(ctx, "targets");
        String raw = StringArgumentType.getString(ctx, "command");

        // 允许写成 "/particlex ..." 也允许 "particlex ..."，客户端统一去斜杠。
        String command = stripSlashes(raw);
        if (command.isEmpty()) {
            source.sendFailure(Component.literal("要执行的指令是空的。"));
            return 0;
        }
        if (command.length() > CommandBridgePayload.MAX_CHARS) {
            source.sendFailure(Component.literal("指令有 " + command.length() + " 个字符，超过上限 "
                    + CommandBridgePayload.MAX_CHARS + "（命令方块输入框的同一上限）。"));
            return 0;
        }

        CommandBridgePayload payload = new CommandBridgePayload(command);
        List<String> skipped = new ArrayList<>();
        int delivered = 0;
        for (ServerPlayer target : targets) {
            if (!ServerPlayNetworking.canSend(target, CommandBridgePayload.TYPE)) {
                skipped.add(target.getScoreboardName());
                continue;
            }
            ServerPlayNetworking.send(target, payload);
            delivered++;
        }

        if (delivered == 0) {
            source.sendFailure(Component.literal("没有一个目标装了这个模组，指令没发出去。"
                    + (skipped.isEmpty() ? "" : "（" + String.join("、", skipped) + "）")));
            return 0;
        }

        // lambda 里只能捕获 effectively final，所以这些都要先落到新局部变量
        final int sent = delivered;
        final String summary = "已把 " + command.length() + " 字符的指令发给 " + sent + " 名玩家"
                + (skipped.isEmpty() ? "" : "（跳过 " + String.join("、", skipped) + "）")
                + "：" + abbreviate(command);
        source.sendSuccess(() -> Component.literal(summary), false);
        return delivered;
    }

    /** 去掉可能存在的多个前导斜杠（玩家从聊天栏复制过来的指令通常带一个）。 */
    private static String stripSlashes(String raw) {
        String command = raw.trim();
        while (command.startsWith("/")) {
            command = command.substring(1);
        }
        return command;
    }

    /** 回显里不要把一整个长指令刷满聊天栏。 */
    private static String abbreviate(String command) {
        return command.length() <= 60 ? command : command.substring(0, 57) + "...";
    }
}
