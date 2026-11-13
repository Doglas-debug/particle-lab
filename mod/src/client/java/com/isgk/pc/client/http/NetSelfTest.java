package com.isgk.pc.client.http;

import com.isgk.pc.client.command.ParticleRunner;
import com.isgk.pc.network.ParticleSpecPayload;
import com.isgk.pc.particle.ParticleSpec;
import com.isgk.pc.particle.ParticleSpecCodec;
import io.netty.buffer.Unpooled;
import net.minecraft.client.Minecraft;
import net.minecraft.network.RegistryFriendlyByteBuf;

/**
 * 网络链路的本地自检：把一条 spec 编码再解码，比对象是否一致，然后交给生成器。
 *
 * <h2>为什么需要它</h2>
 * 单人游戏里没有第二个玩家，服务端按设计不会把包转回发起者，所以
 * "收到了几包"恒为 0 —— 光看计数器无法区分编码/解码是否真的对得上。
 * 这里绕开网络，直接在同一个进程里走完 codec 的两端。
 *
 * <h2>它能证明什么、不能证明什么</h2>
 * 能证明：字段顺序、可空字符串、粒子类型编码、varInt 与 double 的往返都对。
 * 不能证明：真实网络下的分包、压缩、握手 —— 那些要靠两个人或多客户端。
 */
public final class NetSelfTest {
    private NetSelfTest() {
    }

    /** 把 spec 编码再解码，返回差异描述（空串表示完全一致）。 */
    public static String roundTrip(ParticleSpec spec) {
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registryAccess());
        ParticleSpecCodec.STREAM_CODEC.encode(buf, spec);
        int bytes = buf.readableBytes();
        ParticleSpec back = ParticleSpecCodec.STREAM_CODEC.decode(buf);
        String diff = diff(spec, back);
        return "{\"ok\":" + diff.isEmpty() + ",\"bytes\":" + bytes
                + ",\"diff\":" + DebugServer.quote(diff) + "}";
    }

    /** 编码后再解码的 spec 直接生成一遍，验证"收到别人的包"那条路径能出粒子。 */
    public static String roundTripAndSpawn(ParticleSpec spec, String mode) {
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registryAccess());
        ParticleSpecCodec.STREAM_CODEC.encode(buf, spec);
        ParticleSpec back = ParticleSpecCodec.STREAM_CODEC.decode(buf);
        ParticleRunner.runLocal(back, mode);
        return "{\"ok\":true,\"managed\":" + ParticleRunner.countManaged() + "}";
    }

    private static net.minecraft.core.RegistryAccess registryAccess() {
        return Minecraft.getInstance().level.registryAccess();
    }

    private static String diff(ParticleSpec a, ParticleSpec b) {
        StringBuilder sb = new StringBuilder();
        check(sb, "particle", String.valueOf(a.particle.getType()), String.valueOf(b.particle.getType()));
        check(sb, "pos", a.pos.toString(), b.pos.toString());
        check(sb, "rgba", a.r + "," + a.g + "," + a.b + "," + a.a,
                b.r + "," + b.g + "," + b.b + "," + b.a);
        check(sb, "rgbaFromExpression", a.rgbaFromExpression, b.rgbaFromExpression);
        check(sb, "velocity", a.vx + "," + a.vy + "," + a.vz, b.vx + "," + b.vy + "," + b.vz);
        check(sb, "range", a.rx + "," + a.ry + "," + a.rz, b.rx + "," + b.ry + "," + b.rz);
        check(sb, "count", a.count, b.count);
        check(sb, "attrExpression", a.attrExpression, b.attrExpression);
        check(sb, "expression", a.expression, b.expression);
        check(sb, "begin/end/step", a.begin + "/" + a.end + "/" + a.step,
                b.begin + "/" + b.end + "/" + b.step);
        check(sb, "cpt", a.cpt, b.cpt);
        check(sb, "age", a.age, b.age);
        check(sb, "speedExpression", a.speedExpression, b.speedExpression);
        check(sb, "speedStep", a.speedStep, b.speedStep);
        check(sb, "group", a.group, b.group);
        check(sb, "polar", a.polar, b.polar);
        check(sb, "tick", a.tick, b.tick);
        check(sb, "textContent", a.textContent, b.textContent);
        check(sb, "imagePath", a.imagePath, b.imagePath);
        check(sb, "scaling", a.scaling, b.scaling);
        check(sb, "rotation", a.xRotate + "," + a.yRotate + "," + a.zRotate,
                b.xRotate + "," + b.yRotate + "," + b.zRotate);
        check(sb, "flipMode", a.flipMode, b.flipMode);
        check(sb, "dpb", a.dpb, b.dpb);
        check(sb, "imageMatrix", a.imageMatrix, b.imageMatrix);
        return sb.toString();
    }

    private static void check(StringBuilder sb, String name, Object a, Object b) {
        if (!java.util.Objects.equals(a, b)) {
            sb.append(name).append(": ").append(a).append(" != ").append(b).append("; ");
        }
    }
}
