package com.isgk.pc.network;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端发往客户端的一条"请你在自己的指令表里执行这句"的请求。
 *
 * <h2>为什么需要它</h2>
 * {@code /particlex} 是用 {@code ClientCommandRegistrationCallback} 注册的 —— 它只存在于
 * <b>客户端</b>的指令表里。命令方块跑在服务端，服务端的指令表根本没有这一条，所以
 * 命令方块里写 {@code particlex ...} 只会得到"未知指令"。实测确认过：
 * 同一个命令方块里 {@code say} 有输出、{@code particlex} 一点反应都没有。
 *
 * <p>于是链路变成：命令方块执行 {@code /particlex-s run @p <整条指令>} → 服务端不解析它，
 * 只把字符串原样塞进这个包发给目标玩家的客户端 → 客户端用自己那份指令表解析执行。
 *
 * <h2>为什么不直接发 {@link ParticleSpecPayload}</h2>
 * 那条路要求服务端先解析 {@code particlex} 指令、构造出 {@code ParticleSpec}，
 * 等于把整棵指令树和表达式引擎再在服务端实现一遍。这里转发的是<b>字符串</b>，
 * 解析语义 100% 由客户端那份唯一的实现决定 —— 服务端不可能和客户端解析得不一致。
 *
 * <h2>长度</h2>
 * 命令方块本身允许 32500 字符（{@code AbstractCommandBlockEditScreen} 的
 * {@code EditBox.setMaxLength(32500)}），而 {@code FriendlyByteBuf.writeUtf} 默认上限是
 * 32767 字节。两者已经在同一量级，但中文指令一个字符占 3 字节，所以这里显式把上限
 * 写成 32500 并让超长在服务端就被拒掉（见 {@link CommandBridge}），
 * 而不是等编码时抛异常、且已经发出去一半。
 */
public final class CommandBridgePayload implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<CommandBridgePayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("particle-lab", "bridge"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CommandBridgePayload> CODEC =
            StreamCodec.ofMember(CommandBridgePayload::write, CommandBridgePayload::new);

    /**
     * 单条内层指令的字符上限，对齐命令方块输入框（{@code AbstractCommandBlockEditScreen}
     * 的 {@code commandEdit.setMaxLength(32500)}）。
     *
     * <p>要注意这里有<b>两条不同的限制</b>，别混：
     * <ul>
     *   <li><b>聊天栏 / HTTP {@code /cmd}</b>：指令会被打包进
     *       {@code ServerboundChatCommandPacket}，它的 {@code writeUtf} 默认上限是
     *       <b>32767 字节</b>。超了不是收到错误、而是客户端编码失败<b>直接断线</b>
     *       （实测 {@code String too big (was 33101 characters, max 32767)} → 掉回标题界面）。
     *       这条限制由 {@code serve.mjs} 与 {@code DebugServer} 在各自入口挡在 32000。</li>
     *   <li><b>命令方块</b>：方块里存的字符串由服务端本地执行，<b>根本不过那个数据包</b>，
     *       所以能用到输入框的 32500。</li>
     * </ul>
     * 这里按后者取值：把上限压到 32000 只会白丢命令方块那 500 字符，挡不住聊天栏那条路
     * （玩家直接敲进聊天栏的指令根本不经过本类）。
     */
    public static final int MAX_CHARS = 32500;

    /** 外层包装 {@code particlexs run @p } 的长度估算，用于把"总长"算给用户看。 */
    public static final int WRAPPER_RESERVE = 32;

    /** 要执行的指令，可能带也可能不带前导斜杠；客户端会统一去掉。 */
    public final String command;

    public CommandBridgePayload(String command) {
        this.command = command;
    }

    private CommandBridgePayload(RegistryFriendlyByteBuf buf) {
        this.command = buf.readUtf(MAX_CHARS);
    }

    private void write(RegistryFriendlyByteBuf buf) {
        buf.writeUtf(this.command, MAX_CHARS);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
