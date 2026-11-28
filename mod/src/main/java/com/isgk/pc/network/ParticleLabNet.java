package com.isgk.pc.network;

import com.isgk.pc.block.ParticleBlockEntity;
import com.isgk.pc.block.ParticleLabBlocks;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * 服务端侧的网络注册与转发。
 *
 * <p><b>服务端不生成任何粒子</b>，它只是把发起者的 {@link ParticleSpecPayload}
 * 原样转给其他人。原因见 {@link ParticleSpecPayload}：粒子是客户端对象，
 * 表达式引擎也只在客户端跑，服务端没有 {@code Minecraft} 实例可用。
 *
 * <p>因此"别人能不能看到"只取决于一件事：<b>对方装没装本模组</b>。
 * 装了就能看到完全一样的画面；没装就一个粒子都看不到（不是看到错的）。
 *
 * <h2>为什么要判断 {@code canSend}</h2>
 * 单人游戏里本模组自己就是"服务端"，一定能发。但在<b>没装模组的服务器</b>上，
 * 服务端不认识这个 payload 类型，直接发会被踢（{@code Unregistered payload}）。
 * 所以发送前必须问一次 {@code canSend}，发不了就静默退回"只有自己看得见"。
 */
public final class ParticleLabNet implements ModInitializer {
    /**
     * 自检开关：把包也回给发起者。
     *
     * <p>单人游戏里没有第二个玩家，正常转发永远不会回到自己身上，"收到了吗"这个问题
     * 在单进程里就无从回答。打开它可以让一次发送完整走一遍
     * 客户端发送 → 服务端接收 → 服务端发送 → 客户端接收 → 生成，
     * 把真实网络路径上的每一跳都跑一遍。
     *
     * <p><b>只能在单进程环境用</b>：专用服务器上客户端设不到这个字段，
     * 打开会导致每个发出的包都绕回来生成两遍。
     */
    public static boolean echoToSender;

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.serverboundPlay().register(ParticleSpecPayload.TYPE, ParticleSpecPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ParticleSpecPayload.TYPE, ParticleSpecPayload.CODEC);

        // 桥只走服务端 → 客户端这一个方向：命令方块在服务端触发，执行在客户端。
        PayloadTypeRegistry.clientboundPlay().register(CommandBridgePayload.TYPE, CommandBridgePayload.CODEC);
        // 常驻租约：run 是一次性执行，keep 是「同一份内容只执行一次、其余时候只续期」。
        PayloadTypeRegistry.clientboundPlay().register(LeasePayload.TYPE, LeasePayload.CODEC);
        CommandBridge.register();

        // 粒子生成器方块：放下、右键开面板、面板参数写回方块，再由方块每 20 tick 经租约下发。
        ParticleLabBlocks.register();
        PayloadTypeRegistry.serverboundPlay().register(SetBlockParamsPayload.TYPE, SetBlockParamsPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(BlockQueryPayload.TYPE, BlockQueryPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(BlockParamsPayload.TYPE, BlockParamsPayload.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(ParticleSpecPayload.TYPE, (payload, context) -> {
            ServerPlayer sender = context.player();
            // 转发给除发起者外的所有人：发起者本地已经跑过了，绕回来只会慢一个 RTT。
            for (ServerPlayer target : sender.level().getServer().getPlayerList().getPlayers()) {
                if (target == sender && !echoToSender) {
                    continue;
                }
                if (ServerPlayNetworking.canSend(target, ParticleSpecPayload.TYPE)) {
                    ServerPlayNetworking.send(target, payload);
                }
            }
        });

        // 面板参数写回方块：只改这一块的数据，不广播。下一 tick 方块自己就会把新租约发出去，
        // 客户端「内容变了」于是重铺 —— 不需要另开一条「重新生成」的指令。
        ServerPlayNetworking.registerGlobalReceiver(SetBlockParamsPayload.TYPE, (payload, context) -> {
            ServerLevel level = context.player().level();
            ServerPlayer sender = context.player();
            context.server().execute(() -> {
                if (level.getBlockEntity(payload.pos) instanceof ParticleBlockEntity entity) {
                    entity.setPanel(payload.panel);
                    entity.setParams(payload.command);
                    entity.setEngine(payload.engine);
                    // 回一声：客户端拿它当「服务端确实存下了」的确认，也顺手把缓存刷成
                    // 服务端那一份（将来两个客户端改同一块时，以最后一次写入为准）。
                    echoBack(sender, entity);
                }
            });
        });

        // 面板打开／重开时问一次参数。方块实体是服务端存档，客户端那份默认不同步，
        // 而「关掉面板再打开参数还在」正是这一条在兜底。
        ServerPlayNetworking.registerGlobalReceiver(BlockQueryPayload.TYPE, (payload, context) -> {
            ServerLevel level = context.player().level();
            ServerPlayer sender = context.player();
            context.server().execute(() -> {
                if (level.getBlockEntity(payload.pos) instanceof ParticleBlockEntity entity) {
                    echoBack(sender, entity);
                }
            });
        });
    }

    /** 把某个方块的现状回给某个玩家；发不出去（对方没装模组）时静默跳过。 */
    private static void echoBack(ServerPlayer player, ParticleBlockEntity entity) {
        if (!ServerPlayNetworking.canSend(player, BlockParamsPayload.TYPE)) {
            return;
        }
        ServerPlayNetworking.send(player, new BlockParamsPayload(entity.getBlockPos(),
                entity.panel(), entity.params(), entity.engine()));
    }
}
