package com.isgk.pc.network;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端发往客户端的一份「常驻租约」。
 *
 * <h2>它和 {@link CommandBridgePayload} 的区别</h2>
 * {@code run} 是<b>一次性</b>的：收到就执行一遍。命令方块要是循环跑，每 tick 都会真的重执行，
 * 于是 {@code clear} + {@code ring} 这类写法每 tick 把粒子清空重铺一次 —— 颗数看着稳定，
 * 但那批粒子永远停在出生第一帧，呼吸、自转、下落全没有（实测：循环方块跑 5 秒，
 * {@code engineParticles} 稳定在 100）。
 *
 * <p>{@code keep} 带一个租约号：客户端把它记成一份<b>还活着</b>的租约，
 * 内容没变就只续期、不重铺；客户端一段时间没再收到同一个租约号，就把那一组清掉。
 * 于是「一直存在且真的在动」才有可能。
 *
 * <h2>为什么租约号要写进指令里，而不是服务端从命令方块坐标生成</h2>
 * 从方块坐标生成需要服务端在别处拿到「当前正在执行的方块」——{@code CommandSourceStack}
 * 里有 {@code getServerLevel()} 与位置，但循环方块每 tick 触发时拿到的坐标是稳定的，
 * 而客户端这边一旦换了方块就再也对不上号。写成指令里的一个名字更直白：
 * <b>一个方块一个租约名</b>，名字也是它的组名（客户端内部加 {@code lease-} 前缀）。
 * 同一句话写两个方块，它们会互相覆盖 —— 这是有意为之，重名就是同一个效果。
 *
 * <h2>超时定在哪</h2>
 * 客户端 {@code LeaseRegistry.TTL_TICKS} 决定（默认 60 tick = 3 秒）。选它的理由是
 * 循环命令方块的默认延迟是 0（每 tick 一次），红石中继器做慢速时钟也通常在 1 秒内；
 * 3 秒足够容忍卡顿与丢包，又能在玩家走出选择器范围后及时收手。
 */
public final class LeasePayload implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<LeasePayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("particle-lab", "lease"));

    public static final StreamCodec<RegistryFriendlyByteBuf, LeasePayload> CODEC =
            StreamCodec.ofMember(LeasePayload::write, LeasePayload::new);

    /** 租约名的字符上限。名字还要当组名用，太长会在聊天栏回显里占满一行。 */
    public static final int MAX_ID_CHARS = 64;

    /** 租约名，同时是组名（客户端加 {@code lease-} 前缀）。 */
    public final String leaseId;

    /** 内容变了就重铺，所以这里存的是原文，比较用 {@link String#equals} 而不是哈希。 */
    public final String command;

    /**
     * 触发计数：<b>指令一个字没变</b>，但想让它重放一次的时候靠这个。
     *
     * <p>为什么单开一个字段而不是在指令后面塞个注释：内容比较是
     * {@code command.equals(...)}，塞进指令就等于每次都「内容变了」，那退化成 {@code run}；
     * 而只比内容的话，红石每来一个脉冲（内容当然没变）就什么都不会发生。
     * 两条路必须分开数：内容决定「铺什么」，版本决定「要不要再来一次」。
     *
     * <p>{@code keep} 指令给 0（命令方块每次触发都是同一句话，没有「第几次」的概念）；
     * 方块给它的红石脉冲计数 —— 玩家按下按钮，那个数就 +1，客户端因此重铺整组。
     */
    public final int version;

    public LeasePayload(String leaseId, String command, int version) {
        this.leaseId = leaseId;
        this.command = command;
        this.version = version;
    }

    private LeasePayload(RegistryFriendlyByteBuf buf) {
        this.leaseId = buf.readUtf(MAX_ID_CHARS);
        this.command = buf.readUtf(CommandBridgePayload.MAX_CHARS);
        this.version = buf.readVarInt();
    }

    private void write(RegistryFriendlyByteBuf buf) {
        buf.writeUtf(this.leaseId, MAX_ID_CHARS);
        buf.writeUtf(this.command, CommandBridgePayload.MAX_CHARS);
        buf.writeVarInt(this.version);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}