package com.isgk.pc.network;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端打开某个粒子生成器的面板时，问服务端要一次参数。
 *
 * <h2>为什么参数不能直接从客户端方块实体读</h2>
 * 方块实体是<b>服务端</b>的存档内容，客户端那份默认不跟数据同步 —— 要同步就得自己实现
 * {@code getUpdateTag} / {@code getUpdatePacket} 那一套，而它的语义是「方块变了就推给
 * 附近所有客户端」。这里要的恰恰相反：<b>只有正在看这块面板的人</b>需要这串参数，
 * 一条请求一条回复比让所有人常驻同步更省、也更清楚。
 *
 * <p>所以面板打开时发这一条，服务端回 {@link BlockParamsPayload}；面板收到之前先按
 * 客户端缓存显示（同一会话里已经打开过的方块有缓存），收到之后覆盖。
 */
public final class BlockQueryPayload implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<BlockQueryPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("particle-lab", "block_query"));

    public static final StreamCodec<RegistryFriendlyByteBuf, BlockQueryPayload> CODEC =
            StreamCodec.ofMember(BlockQueryPayload::write, BlockQueryPayload::new);

    /** 要查询的方块坐标。 */
    public final BlockPos pos;

    public BlockQueryPayload(BlockPos pos) {
        this.pos = pos;
    }

    private BlockQueryPayload(RegistryFriendlyByteBuf buf) {
        this.pos = buf.readBlockPos();
    }

    private void write(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(this.pos);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}