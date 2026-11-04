/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.core.Registry
 *  net.minecraft.core.particles.ParticleOptions
 *  net.minecraft.core.particles.ParticleType
 *  net.minecraft.core.registries.BuiltInRegistries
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

import java.util.Random;
import net.hackermdch.exparticle.network.NetworkUtils;
import net.hackermdch.exparticle.util.CustomParticleBuilder;
import net.hackermdch.exparticle.util.ExpressionUtil;
import net.hackermdch.exparticle.util.IExecutable;
import net.hackermdch.exparticle.util.ParticleStruct;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.jetbrains.annotations.NotNull;

public class CustomNormalPayload
implements CustomPacketPayload {
    private static final CustomPacketPayload.Type<CustomNormalPayload> TYPE = new CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath((String)"exparticle", (String)"custom_normal"));
    private static final StreamCodec<RegistryFriendlyByteBuf, CustomNormalPayload> CODEC = StreamCodec.ofMember(CustomNormalPayload::write, CustomNormalPayload::new);
    private static final Random RANDOM = new Random();
    private final double x;
    private final double y;
    private final double z;
    private final String attrExpression;
    private final double dx;
    private final double dy;
    private final double dz;
    private final int count;
    private final boolean hasSpeedExpression;
    private final String speedExpression;
    private final double speedStep;
    private final String group;
    private final ParticleOptions effect;

    public CustomNormalPayload(ParticleOptions effect, Vec3 pos, String attrExpression, Vec3 range, int count, String speedExpression, double speedStep, String group) {
        this.effect = effect;
        this.x = pos.x;
        this.y = pos.y;
        this.z = pos.z;
        this.attrExpression = attrExpression;
        this.dx = range.x;
        this.dy = range.y;
        this.dz = range.z;
        this.count = count;
        this.hasSpeedExpression = NetworkUtils.validString(speedExpression);
        this.speedExpression = speedExpression;
        this.speedStep = speedStep;
        this.group = group;
    }

    private CustomNormalPayload(RegistryFriendlyByteBuf buf) {
        ParticleType type = (ParticleType)buf.readById(arg_0 -> ((Registry)BuiltInRegistries.PARTICLE_TYPE).byId(arg_0));
        this.x = buf.readDouble();
        this.y = buf.readDouble();
        this.z = buf.readDouble();
        this.attrExpression = buf.readUtf();
        this.dx = buf.readDouble();
        this.dy = buf.readDouble();
        this.dz = buf.readDouble();
        this.count = buf.readInt();
        this.hasSpeedExpression = buf.readBoolean();
        this.speedExpression = NetworkUtils.readString((FriendlyByteBuf)buf, this.hasSpeedExpression, null);
        this.speedStep = NetworkUtils.readDouble((FriendlyByteBuf)buf, this.hasSpeedExpression, 1.0);
        this.group = NetworkUtils.readString((FriendlyByteBuf)buf, buf.readBoolean(), null);
        this.effect = (ParticleOptions)type.streamCodec().decode((Object)buf);
    }

    private void write(RegistryFriendlyByteBuf buf) {
        ParticleType type = this.effect.getType();
        buf.writeById(arg_0 -> ((Registry)BuiltInRegistries.PARTICLE_TYPE).getId(arg_0), (Object)type);
        buf.writeDouble(this.x);
        buf.writeDouble(this.y);
        buf.writeDouble(this.z);
        buf.writeUtf(this.attrExpression);
        buf.writeDouble(this.dx);
        buf.writeDouble(this.dy);
        buf.writeDouble(this.dz);
        buf.writeInt(this.count);
        buf.writeBoolean(this.hasSpeedExpression);
        if (this.hasSpeedExpression) {
            buf.writeUtf(this.speedExpression);
            buf.writeDouble(this.speedStep);
        }
        boolean flag = NetworkUtils.validString(this.group);
        buf.writeBoolean(flag);
        if (flag) {
            buf.writeUtf(this.group);
        }
        type.streamCodec().encode((Object)buf, (Object)this.effect);
    }

    private void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            IExecutable attrExe = ExpressionUtil.parse(this.attrExpression);
            boolean hasAttrExpression = attrExe != null;
            ParticleStruct data = hasAttrExpression ? attrExe.getData() : new ParticleStruct();
            for (int i = 0; i < this.count; ++i) {
                if (hasAttrExpression) {
                    attrExe.invoke();
                }
                double rx = RANDOM.nextGaussian() * this.dx;
                double ry = RANDOM.nextGaussian() * this.dy;
                double rz = RANDOM.nextGaussian() * this.dz;
                CustomParticleBuilder.buildParticle(this.effect, this.x + rx, this.y + ry, this.z + rz, this.x, this.y, this.z, this.speedExpression, this.speedStep, this.group, data);
            }
        });
    }

    @NotNull
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void register(PayloadRegistrar registrar) {
        registrar.playBidirectional(TYPE, CODEC, CustomNormalPayload::handle);
    }
}

