/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.client.Minecraft
 *  net.minecraft.client.particle.Particle
 *  net.minecraft.network.FriendlyByteBuf
 *  net.minecraft.network.RegistryFriendlyByteBuf
 *  net.minecraft.network.codec.StreamCodec
 *  net.minecraft.network.protocol.common.custom.CustomPacketPayload
 *  net.minecraft.network.protocol.common.custom.CustomPacketPayload$Type
 *  net.minecraft.resources.ResourceLocation
 *  net.minecraft.world.phys.Vec3
 *  net.neoforged.neoforge.network.handling.IPayloadContext
 *  net.neoforged.neoforge.network.registration.PayloadRegistrar
 *  org.jetbrains.annotations.NotNull
 */
package net.hackermdch.exparticle.network;

import net.hackermdch.exparticle.network.NetworkUtils;
import net.hackermdch.exparticle.util.ExpressionUtil;
import net.hackermdch.exparticle.util.GroupUtil;
import net.hackermdch.exparticle.util.IExecutable;
import net.hackermdch.exparticle.util.ParticleStruct;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.jetbrains.annotations.NotNull;

public class GroupChangePayload
implements CustomPacketPayload {
    private static final CustomPacketPayload.Type<GroupChangePayload> TYPE = new CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath((String)"exparticle", (String)"group_cache"));
    private static final StreamCodec<RegistryFriendlyByteBuf, GroupChangePayload> CODEC = StreamCodec.ofMember(GroupChangePayload::write, GroupChangePayload::new);
    private final int type;
    private final String group;
    private final String expression;
    private final String conditionalExpression;
    private final boolean hasPos;
    private final double x;
    private final double y;
    private final double z;

    public GroupChangePayload(int type, String group, String expression, String conditionalExpression, Vec3 pos) {
        this.type = type;
        this.group = group;
        this.expression = expression;
        this.conditionalExpression = conditionalExpression;
        this.hasPos = pos != null;
        if (!this.hasPos) {
            pos = Vec3.ZERO;
        }
        this.x = pos.x;
        this.y = pos.y;
        this.z = pos.z;
    }

    private GroupChangePayload(RegistryFriendlyByteBuf buf) {
        Minecraft mc = Minecraft.getInstance();
        assert (mc.player != null);
        this.type = buf.readInt();
        this.group = buf.readUtf();
        this.expression = buf.readUtf();
        this.conditionalExpression = NetworkUtils.readString((FriendlyByteBuf)buf, buf.readBoolean(), null);
        this.hasPos = buf.readBoolean();
        this.x = NetworkUtils.readDouble((FriendlyByteBuf)buf, this.hasPos, mc.player.getX());
        this.y = NetworkUtils.readDouble((FriendlyByteBuf)buf, this.hasPos, mc.player.getY());
        this.z = NetworkUtils.readDouble((FriendlyByteBuf)buf, this.hasPos, mc.player.getZ());
    }

    private void write(RegistryFriendlyByteBuf buf) {
        buf.writeInt(this.type);
        buf.writeUtf(this.group);
        buf.writeUtf(this.expression);
        boolean flag = NetworkUtils.validString(this.conditionalExpression);
        buf.writeBoolean(flag);
        if (flag) {
            buf.writeUtf(this.conditionalExpression);
        }
        buf.writeBoolean(this.hasPos);
        if (this.hasPos) {
            buf.writeDouble(this.x);
            buf.writeDouble(this.y);
            buf.writeDouble(this.z);
        }
    }

    private void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            IExecutable exe = ExpressionUtil.parse(this.expression);
            IExecutable ce = ExpressionUtil.parse(this.conditionalExpression);
            for (Particle particle : GroupUtil.get(this.group)) {
                ParticleStruct data;
                if (ce != null) {
                    data = ce.getData();
                    double dx = particle.x - this.x;
                    double dy = particle.y - this.y;
                    double dz = particle.z - this.z;
                    data.x = dx;
                    data.y = dy;
                    data.z = dz;
                    data.s1 = Math.atan2(dz, dx);
                    data.s2 = Math.atan2(dy, Math.hypot(dx, dz));
                    data.dis = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (ce.invoke() == 0) continue;
                }
                switch (this.type) {
                    case 0: {
                        if (exe == null) break;
                        data = exe.getData();
                        data.x = particle.x - this.x;
                        data.y = particle.y - this.y;
                        data.z = particle.z - this.z;
                        double pvx = data.vx = particle.xd;
                        double pvy = data.vy = particle.yd;
                        double pvz = data.vz = particle.zd;
                        data.cx = particle.getCenterX();
                        data.cy = particle.getCenterY();
                        data.cz = particle.getCenterZ();
                        data.cr = particle.rCol;
                        data.cg = particle.gCol;
                        data.cb = particle.bCol;
                        data.alpha = particle.alpha;
                        exe.invoke();
                        particle.move(data.x - particle.x + this.x, data.y - particle.y + this.y, data.z - particle.z + this.z);
                        particle.setCenterX(data.cx);
                        particle.setCenterY(data.cy);
                        particle.setCenterZ(data.cz);
                        particle.setColor((float)data.cr, (float)data.cg, (float)data.cb);
                        particle.alpha = (float)data.alpha;
                        if (data.vx != pvx || data.vy != pvy || data.vz != pvz) {
                            particle.setStop(data.vx == 0.0 && data.vy == 0.0 && data.vz == 0.0);
                        }
                        particle.xd = data.vx;
                        particle.yd = data.vy;
                        particle.zd = data.vz;
                        break;
                    }
                    case 1: {
                        particle.setCustomMove(exe != null);
                        particle.setExe(ExpressionUtil.parse(this.expression));
                    }
                }
            }
        });
    }

    @NotNull
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void register(PayloadRegistrar registrar) {
        registrar.playBidirectional(TYPE, CODEC, GroupChangePayload::handle);
    }
}

