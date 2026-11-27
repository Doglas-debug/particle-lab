package com.isgk.pc.network;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * 客户端把面板里的参数写回某个粒子生成器方块。
 *
 * <h2>为什么必须过服务端一趟</h2>
 * 参数是方块的存档内容 —— 它属于世界，不属于某个客户端。两个玩家看着同一个方块，
 * 参数必须只有一份，而且重开游戏之后还得在。所以界面在客户端、存档在服务端，
 * 中间这一次 C2S 是绕不过去的。
 *
 * <p>存的是面板导出的那串 {@code particlex engine batch "..." "..."}，也就是
 * <b>真正要执行的指令</b>，而不是 {@code 键=值} 那种面板内部格式 ——
 * 方块发给客户端之后直接交给 {@code LeaseRegistry} 执行，中间不再翻译一次，
 * 少一层翻译就少一处会不一致的地方。
 */
public final class SetBlockParamsPayload implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<SetBlockParamsPayload> TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("particle-lab", "set_block_params"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SetBlockParamsPayload> CODEC =
            StreamCodec.ofMember(SetBlockParamsPayload::write, SetBlockParamsPayload::new);

    /** 方块坐标。 */
    public final BlockPos pos;

    /** 面板参数行（{@code 键=值;...}），只给面板还原滑杆用。 */
    public final String panel;

    /** 要执行的完整指令（含 {@code particlex } 前缀）。 */
    public final String command;

    /**
     * @param panel 面板参数行；重新打开面板时靠它把滑杆拨回去
     * @param command 方块 ticker 要执行的指令
     */
    public SetBlockParamsPayload(BlockPos pos, String panel, String command) {
        this.pos = pos;
        this.panel = panel == null ? "" : panel;
        this.command = command == null ? "" : command;
    }

    private SetBlockParamsPayload(RegistryFriendlyByteBuf buf) {
        this.pos = buf.readBlockPos();
        this.panel = buf.readUtf(CommandBridgePayload.MAX_CHARS);
        this.command = buf.readUtf(CommandBridgePayload.MAX_CHARS);
    }

    private void write(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(this.pos);
        buf.writeUtf(this.panel, CommandBridgePayload.MAX_CHARS);
        buf.writeUtf(this.command, CommandBridgePayload.MAX_CHARS);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}