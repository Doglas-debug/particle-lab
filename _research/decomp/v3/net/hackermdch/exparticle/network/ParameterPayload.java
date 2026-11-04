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
 *  org.joml.Vector4f
 */
package net.hackermdch.exparticle.network;

import java.util.Objects;
import net.hackermdch.exparticle.network.NetworkUtils;
import net.hackermdch.exparticle.util.ExpressionUtil;
import net.hackermdch.exparticle.util.IExecutable;
import net.hackermdch.exparticle.util.ParticleStruct;
import net.hackermdch.exparticle.util.ParticleUtil;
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
import org.joml.Vector4f;

public class ParameterPayload
implements CustomPacketPayload {
    private static final CustomPacketPayload.Type<ParameterPayload> TYPE = new CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath((String)"exparticle", (String)"parameter"));
    private static final StreamCodec<RegistryFriendlyByteBuf, ParameterPayload> CODEC = StreamCodec.ofMember(ParameterPayload::write, ParameterPayload::new);
    private final boolean polar;
    private final boolean tick;
    private final boolean rgba;
    private final double x;
    private final double y;
    private final double z;
    private final float red;
    private final float green;
    private final float blue;
    private final float alpha;
    private final double vx;
    private final double vy;
    private final double vz;
    private final double begin;
    private final double end;
    private final String expression;
    private final double step;
    private final int cpt;
    private final int age;
    private final boolean hasSpeedExpression;
    private final String speedExpression;
    private final double speedStep;
    private final String group;
    private final ParticleOptions effect;

    public ParameterPayload(boolean polar, boolean tick, boolean rgba, ParticleOptions effect, Vec3 pos, Vector4f color, Vec3 speed, double begin, double end, String expression, double step, int cpt, int age, String speedExpression, double speedStep, String group) {
        if (rgba) {
            color = new Vector4f();
        }
        this.polar = polar;
        this.tick = tick;
        this.rgba = rgba;
        this.x = pos.x;
        this.y = pos.y;
        this.z = pos.z;
        this.red = color.x;
        this.green = color.y;
        this.blue = color.z;
        this.alpha = color.w;
        this.vx = speed.x;
        this.vy = speed.y;
        this.vz = speed.z;
        this.begin = begin;
        this.end = end;
        this.expression = expression;
        this.step = step;
        this.cpt = cpt;
        this.age = age;
        this.hasSpeedExpression = NetworkUtils.validString(speedExpression);
        this.speedExpression = speedExpression;
        this.speedStep = speedStep;
        this.group = group;
        this.effect = effect;
    }

    private ParameterPayload(RegistryFriendlyByteBuf buf) {
        ParticleType type = (ParticleType)buf.readById(arg_0 -> ((Registry)BuiltInRegistries.PARTICLE_TYPE).byId(arg_0));
        this.polar = buf.readBoolean();
        this.tick = buf.readBoolean();
        this.rgba = buf.readBoolean();
        this.x = buf.readDouble();
        this.y = buf.readDouble();
        this.z = buf.readDouble();
        this.red = NetworkUtils.readFloat((FriendlyByteBuf)buf, !this.rgba, 0.0f);
        this.green = NetworkUtils.readFloat((FriendlyByteBuf)buf, !this.rgba, 0.0f);
        this.blue = NetworkUtils.readFloat((FriendlyByteBuf)buf, !this.rgba, 0.0f);
        this.alpha = NetworkUtils.readFloat((FriendlyByteBuf)buf, !this.rgba, 0.0f);
        this.vx = buf.readDouble();
        this.vy = buf.readDouble();
        this.vz = buf.readDouble();
        this.begin = buf.readDouble();
        this.end = buf.readDouble();
        this.expression = buf.readUtf();
        this.step = buf.readDouble();
        this.cpt = NetworkUtils.readInt((FriendlyByteBuf)buf, this.tick, 0);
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
        buf.writeBoolean(this.polar);
        buf.writeBoolean(this.tick);
        buf.writeBoolean(this.rgba);
        buf.writeDouble(this.x);
        buf.writeDouble(this.y);
        buf.writeDouble(this.z);
        if (!this.rgba) {
            buf.writeFloat(this.red);
            buf.writeFloat(this.green);
            buf.writeFloat(this.blue);
            buf.writeFloat(this.alpha);
        }
        buf.writeDouble(this.vx);
        buf.writeDouble(this.vy);
        buf.writeDouble(this.vz);
        buf.writeDouble(this.begin);
        buf.writeDouble(this.end);
        buf.writeUtf(this.expression);
        buf.writeDouble(this.step);
        if (this.tick) {
            buf.writeInt(this.cpt);
        }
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
        context.enqueueWork(() -> {
            if (this.tick) {
                if (this.rgba) {
                    ParticleUtil.spawnTickParticle(this.effect, this.x, this.y, this.z, this.vx, this.vy, this.vz, this.begin, this.end, this.expression, this.step, this.cpt, this.age, this.speedExpression, this.speedStep, this.group, this.polar);
                } else {
                    ParticleUtil.spawnTickParticle(this.effect, this.x, this.y, this.z, this.red, this.green, this.blue, this.alpha, this.vx, this.vy, this.vz, this.begin, this.end, this.expression, this.step, this.cpt, this.age, this.speedExpression, this.speedStep, this.group, this.polar);
                }
            } else {
                IExecutable exe = ExpressionUtil.parse(this.expression);
                ParticleStruct data = Objects.requireNonNull(exe).getData();
                for (double t = this.begin; t <= this.end; t += this.step) {
                    double dz;
                    double dy;
                    double dx;
                    data.t = t;
                    exe.invoke();
                    if (this.polar) {
                        dx = data.dis * Math.cos(data.s2) * Math.cos(data.s1);
                        dy = data.dis * Math.sin(data.s2);
                        dz = data.dis * Math.cos(data.s2) * Math.sin(data.s1);
                    } else {
                        dx = data.x;
                        dy = data.y;
                        dz = data.z;
                    }
                    if (this.rgba) {
                        ParticleUtil.spawnParticle(this.effect, this.x + dx, this.y + dy, this.z + dz, this.x, this.y, this.z, (float)data.cr, (float)data.cg, (float)data.cb, (float)data.alpha, this.vx, this.vy, this.vz, this.age, this.speedExpression, this.speedStep, this.group);
                        continue;
                    }
                    ParticleUtil.spawnParticle(this.effect, this.x + dx, this.y + dy, this.z + dz, this.x, this.y, this.z, this.red, this.green, this.blue, this.alpha, this.vx, this.vy, this.vz, this.age, this.speedExpression, this.speedStep, this.group);
                }
            }
        });
    }

    @NotNull
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void register(PayloadRegistrar registrar) {
        registrar.playBidirectional(TYPE, CODEC, ParameterPayload::handle);
    }
}

