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
 *  net.minecraft.network.chat.Component
 *  net.minecraft.network.chat.ComponentSerialization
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
import net.hackermdch.exparticle.util.ParticleUtil;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.jetbrains.annotations.NotNull;

public class TextPayload
implements CustomPacketPayload {
    private static final CustomPacketPayload.Type<TextPayload> TYPE = new CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath((String)"exparticle", (String)"text"));
    private static final StreamCodec<RegistryFriendlyByteBuf, TextPayload> CODEC = StreamCodec.ofMember(TextPayload::write, TextPayload::new);
    private final double x;
    private final double y;
    private final double z;
    private final Component text;
    private final double scaling;
    private final String expression;
    private final double dpb;
    private final double vx;
    private final double vy;
    private final double vz;
    private final int age;
    private final boolean hasSpeedExpression;
    private final String speedExpression;
    private final double speedStep;
    private final String group;
    private final ParticleOptions effect;

    public TextPayload(ParticleOptions effect, Vec3 pos, Component text, double scaling, String expression, double dpb, Vec3 speed, int age, String speedExpression, double speedStep, String group) {
        if (speed == null) {
            speed = Vec3.ZERO;
        }
        this.x = pos.x;
        this.y = pos.y;
        this.z = pos.z;
        this.text = text;
        this.scaling = scaling;
        this.expression = expression;
        this.dpb = dpb;
        this.vx = speed.x;
        this.vy = speed.y;
        this.vz = speed.z;
        this.age = age;
        this.hasSpeedExpression = NetworkUtils.validString(speedExpression);
        this.speedExpression = speedExpression;
        this.speedStep = speedStep;
        this.group = group;
        this.effect = effect;
    }

    private TextPayload(RegistryFriendlyByteBuf buf) {
        ParticleType type = (ParticleType)buf.readById(arg_0 -> ((Registry)BuiltInRegistries.PARTICLE_TYPE).byId(arg_0));
        this.x = buf.readDouble();
        this.y = buf.readDouble();
        this.z = buf.readDouble();
        this.text = (Component)ComponentSerialization.TRUSTED_STREAM_CODEC.decode((Object)buf);
        this.scaling = buf.readDouble();
        this.expression = buf.readUtf();
        this.dpb = buf.readDouble();
        this.vx = buf.readDouble();
        this.vy = buf.readDouble();
        this.vz = buf.readDouble();
        this.age = buf.readInt();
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
        ComponentSerialization.TRUSTED_STREAM_CODEC.encode((Object)buf, (Object)this.text);
        buf.writeDouble(this.scaling);
        buf.writeUtf(this.expression);
        buf.writeDouble(this.dpb);
        buf.writeDouble(this.vx);
        buf.writeDouble(this.vy);
        buf.writeDouble(this.vz);
        buf.writeInt(this.age);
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
        context.enqueueWork(() -> ParticleUtil.spawnTextParticle(this.effect, this.x, this.y, this.z, this.text, this.scaling, this.expression, this.dpb, this.vx, this.vy, this.vz, this.age, this.speedExpression, this.speedStep, this.group));
    }

    @NotNull
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void register(PayloadRegistrar registrar) {
        registrar.playBidirectional(TYPE, CODEC, TextPayload::handle);
    }
}

