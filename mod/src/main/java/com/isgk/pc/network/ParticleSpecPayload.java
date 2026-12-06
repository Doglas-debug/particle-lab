package com.isgk.pc.network;

import com.isgk.pc.particle.ParticleSpec;
import com.isgk.pc.particle.ParticleSpecCodec;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 一条粒子指令的同步包。
 *
 * <h2>为什么发的是"指令参数"而不是"粒子"</h2>
 * 原版 {@code ServerLevel.sendParticles} 只能发原版粒子的位置/速度/数量，
 * 发不了表达式、颜色覆盖、custom size —— 也就是说如果服务端替我们生成，
 * 别人看到的会是一堆按原版重力自由落体的点，表达式接管全部丢失。
 *
 * <p>所以这里转发的是 {@link ParticleSpec} 本身：每个客户端各自用它本地的表达式引擎
 * 跑一遍。代价是<b>别人也必须装本模组</b>（没装的人一个粒子都看不到，不是看到错的粒子）；
 * 收益是所有人看到的画面逐帧一致。
 *
 * <h2>为什么发起者本地不再等这个包绕回来</h2>
 * 服务端转发给除发起者外的所有人（见 {@link ParticleLabNet}）。发起者的客户端在发送前
 * 就已经本地跑过一次了，等往返会平白多几十毫秒延迟。代价是发起者的画面比别人早一个 RTT，
 * 在这个用途下（自己放、给别人看）不值得为此多一次重复生成。
 */
public final class ParticleSpecPayload implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<ParticleSpecPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("particle-lab", "spec"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ParticleSpecPayload> CODEC =
            // 成员编码器：write 是实例方法，参数顺序是 (value, buf)，不是 (buf, value)。
            StreamCodec.ofMember(ParticleSpecPayload::write, ParticleSpecPayload::new);

    /** 生成模式，与 {@code ParticleRunner.run(spec, mode)} 的 mode 同名。 */
    public final String mode;
    public final ParticleSpec spec;

    public ParticleSpecPayload(String mode, ParticleSpec spec) {
        this.mode = mode;
        this.spec = spec;
    }

    private ParticleSpecPayload(RegistryFriendlyByteBuf buf) {
        this.mode = buf.readUtf();
        this.spec = ParticleSpecCodec.STREAM_CODEC.decode(buf);
    }

    private void write(RegistryFriendlyByteBuf buf) {
        buf.writeUtf(this.mode);
        ParticleSpecCodec.STREAM_CODEC.encode(buf, this.spec);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
