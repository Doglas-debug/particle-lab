package com.isgk.pc.network;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端把某个粒子生成器的参数回给客户端。
 *
 * <h2>为什么两串而不是一串</h2>
 * 方块里其实存了两样东西，它们的读者不同：
 * <ul>
 *   <li>{@code panel} —— 面板的 {@code 键=值;键=值} 那一行，<b>只有面板用</b>。
 *       重新打开面板时靠它把几十条滑杆拨回去；</li>
 *   <li>{@code command} —— {@code particlex engine batch "..." "..."}，<b>只有方块的 ticker 用</b>。
 *       每 20 tick 当租约发给附近客户端执行。</li>
 * </ul>
 * 只存 command 的话面板重开就还原不了滑杆（那串是编译后的产物，从里面反推
 * 「半径 3.2、自转 60 度」得把整条批处理指令反过来解析一遍，等于再写一个解析器）；
 * 只存 panel 的话服务端每次下发前都得在服务端重算一遍批处理指令，而面板那一套
 * 指令拼装逻辑全在客户端界面里。两串各存一份，各喂各的读者，没有第三种选择更省。
 */
public final class BlockParamsPayload implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<BlockParamsPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("particle-lab", "block_params"));

    public static final StreamCodec<RegistryFriendlyByteBuf, BlockParamsPayload> CODEC =
            StreamCodec.ofMember(BlockParamsPayload::write, BlockParamsPayload::new);

    public final BlockPos pos;

    /** 面板参数行（{@code 键=值;...}），用于还原滑杆。 */
    public final String panel;

    /** 方块要执行的指令，用于回显与对比。 */
    public final String command;

    /** 方块属于哪套引擎：0 = 自研引擎，1 = 老通道。面板靠它决定要不要落到「轨迹」页。 */
    public final int engine;

    public BlockParamsPayload(BlockPos pos, String panel, String command, int engine) {
        this.pos = pos;
        this.panel = panel == null ? "" : panel;
        this.command = command == null ? "" : command;
        this.engine = engine == 1 ? 1 : 0;
    }

    private BlockParamsPayload(RegistryFriendlyByteBuf buf) {
        this.pos = buf.readBlockPos();
        this.panel = buf.readUtf(CommandBridgePayload.MAX_CHARS);
        this.command = buf.readUtf(CommandBridgePayload.MAX_CHARS);
        this.engine = buf.readVarInt();
    }

    private void write(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(this.pos);
        buf.writeUtf(this.panel, CommandBridgePayload.MAX_CHARS);
        buf.writeUtf(this.command, CommandBridgePayload.MAX_CHARS);
        buf.writeVarInt(this.engine);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}