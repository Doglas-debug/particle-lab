package com.isgk.pc.particle;

import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

/**
 * {@link ParticleSpec} 的网络编解码。
 *
 * <p>上游 ExParticle 为每种模式各写了一个 {@code *Payload}（一共 23 个），每个都把
 * 自己用得到的那几个字段抄一遍。这里改成<b>一个 codec 覆盖全部字段</b>：spec 本身
 * 就是"一条指令的全部参数"，模式只是决定这些参数怎么用，没必要拆成 23 份。
 *
 * <p>两个必须注意的点：
 * <ol>
 *   <li>{@code particle} 必须走 {@link ParticleTypes#STREAM_CODEC}，因为它要按注册表
 *       索引编码；所以整个 codec 绑在 {@link RegistryFriendlyByteBuf} 上，
 *       而不是裸的 {@code FriendlyByteBuf}。</li>
 *   <li>可空字符串一律 {@code writeBoolean} + {@code writeUtf}，不用 {@code writeUtf(null)} ——
 *       后者会抛 NPE，而 spec 里 {@code expression} 之类的字段在 non-parameter 模式下
 *       本来就是 null。</li>
 * </ol>
 */
public final class ParticleSpecCodec {
    public static final StreamCodec<RegistryFriendlyByteBuf, ParticleSpec> STREAM_CODEC =
            StreamCodec.of(ParticleSpecCodec::encode, ParticleSpecCodec::decode);

    private ParticleSpecCodec() {
    }

    public static void encode(RegistryFriendlyByteBuf buf, ParticleSpec spec) {
        ParticleTypes.STREAM_CODEC.encode(buf, spec.particle);

        buf.writeDouble(spec.pos.x);
        buf.writeDouble(spec.pos.y);
        buf.writeDouble(spec.pos.z);

        buf.writeFloat(spec.r);
        buf.writeFloat(spec.g);
        buf.writeFloat(spec.b);
        buf.writeFloat(spec.a);
        buf.writeBoolean(spec.rgbaFromExpression);

        buf.writeDouble(spec.vx);
        buf.writeDouble(spec.vy);
        buf.writeDouble(spec.vz);

        buf.writeDouble(spec.rx);
        buf.writeDouble(spec.ry);
        buf.writeDouble(spec.rz);
        buf.writeVarInt(spec.count);

        writeString(buf, spec.attrExpression);
        writeString(buf, spec.expression);

        buf.writeDouble(spec.begin);
        buf.writeDouble(spec.end);
        buf.writeDouble(spec.step);
        buf.writeVarInt(spec.cpt);
        buf.writeVarInt(spec.age);

        writeString(buf, spec.speedExpression);
        buf.writeDouble(spec.speedStep);
        writeString(buf, spec.group);

        buf.writeBoolean(spec.polar);
        buf.writeBoolean(spec.tick);

        writeString(buf, spec.textContent);
        writeString(buf, spec.imagePath);
        buf.writeDouble(spec.scaling);
        buf.writeVarInt(spec.xRotate);
        buf.writeVarInt(spec.yRotate);
        buf.writeVarInt(spec.zRotate);
        buf.writeVarInt(spec.flipMode);
        buf.writeDouble(spec.dpb);
        writeString(buf, spec.imageMatrix);
    }

    public static ParticleSpec decode(RegistryFriendlyByteBuf buf) {
        ParticleSpec spec = new ParticleSpec();
        spec.particle = ParticleTypes.STREAM_CODEC.decode(buf);

        spec.pos = new net.minecraft.world.phys.Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());

        spec.r = buf.readFloat();
        spec.g = buf.readFloat();
        spec.b = buf.readFloat();
        spec.a = buf.readFloat();
        spec.rgbaFromExpression = buf.readBoolean();

        spec.vx = buf.readDouble();
        spec.vy = buf.readDouble();
        spec.vz = buf.readDouble();

        spec.rx = buf.readDouble();
        spec.ry = buf.readDouble();
        spec.rz = buf.readDouble();
        spec.count = buf.readVarInt();

        spec.attrExpression = readString(buf);
        spec.expression = readString(buf);

        spec.begin = buf.readDouble();
        spec.end = buf.readDouble();
        spec.step = buf.readDouble();
        spec.cpt = buf.readVarInt();
        spec.age = buf.readVarInt();

        spec.speedExpression = readString(buf);
        spec.speedStep = buf.readDouble();
        spec.group = readString(buf);

        spec.polar = buf.readBoolean();
        spec.tick = buf.readBoolean();

        spec.textContent = readString(buf);
        spec.imagePath = readString(buf);
        spec.scaling = buf.readDouble();
        spec.xRotate = buf.readVarInt();
        spec.yRotate = buf.readVarInt();
        spec.zRotate = buf.readVarInt();
        spec.flipMode = buf.readVarInt();
        spec.dpb = buf.readDouble();
        spec.imageMatrix = readString(buf);
        return spec;
    }

    private static void writeString(RegistryFriendlyByteBuf buf, String value) {
        boolean present = value != null;
        buf.writeBoolean(present);
        if (present) {
            buf.writeUtf(value);
        }
    }

    private static String readString(RegistryFriendlyByteBuf buf) {
        return buf.readBoolean() ? buf.readUtf() : null;
    }
}
