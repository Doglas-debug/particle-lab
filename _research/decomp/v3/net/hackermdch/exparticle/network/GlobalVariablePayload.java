/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.network.RegistryFriendlyByteBuf
 *  net.minecraft.network.codec.StreamCodec
 *  net.minecraft.network.protocol.common.custom.CustomPacketPayload
 *  net.minecraft.network.protocol.common.custom.CustomPacketPayload$Type
 *  net.minecraft.resources.ResourceLocation
 *  net.neoforged.neoforge.network.handling.IPayloadContext
 *  net.neoforged.neoforge.network.registration.PayloadRegistrar
 *  org.jetbrains.annotations.NotNull
 *  org.joml.Quaterniond
 */
package net.hackermdch.exparticle.network;

import net.hackermdch.exparticle.util.GlobalVariableUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.jetbrains.annotations.NotNull;
import org.joml.Quaterniond;

public class GlobalVariablePayload
implements CustomPacketPayload {
    private static final CustomPacketPayload.Type<GlobalVariablePayload> TYPE = new CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath((String)"exparticle", (String)"global_variable"));
    private static final StreamCodec<RegistryFriendlyByteBuf, GlobalVariablePayload> CODEC = StreamCodec.ofMember(GlobalVariablePayload::write, GlobalVariablePayload::new);
    private final int op;
    private final int type;
    private final String name;
    private final Object value;

    public GlobalVariablePayload(int op, int type, String name, Object value) {
        this.op = op;
        this.type = type;
        this.name = name;
        this.value = value;
    }

    private GlobalVariablePayload(RegistryFriendlyByteBuf buf) {
        this.op = buf.readInt();
        this.type = buf.readInt();
        this.name = buf.readUtf();
        Object v = null;
        if (this.op == 1) {
            v = switch (this.type) {
                case 1 -> Integer.valueOf(buf.readInt());
                case 2 -> Double.valueOf(buf.readDouble());
                case 3 -> new Quaterniond(buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble());
                default -> throw new IllegalArgumentException();
            };
        }
        this.value = v;
    }

    private void write(RegistryFriendlyByteBuf buf) {
        buf.writeInt(this.op);
        buf.writeInt(this.type);
        buf.writeUtf(this.name);
        if (this.op == 1) {
            switch (this.type) {
                case 1: {
                    buf.writeInt(((Integer)this.value).intValue());
                    break;
                }
                case 2: {
                    buf.writeDouble(((Double)this.value).doubleValue());
                    break;
                }
                case 3: {
                    Quaterniond q = (Quaterniond)this.value;
                    buf.writeDouble(q.x);
                    buf.writeDouble(q.y);
                    buf.writeDouble(q.z);
                    buf.writeDouble(q.w);
                }
            }
        }
    }

    private void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            switch (this.op) {
                case 1: {
                    GlobalVariableUtil.define(this.name, switch (this.type) {
                        case 1 -> GlobalVariableUtil.Type.Integer;
                        case 2 -> GlobalVariableUtil.Type.Double;
                        case 3 -> GlobalVariableUtil.Type.Quaternion;
                        default -> throw new IllegalArgumentException();
                    }, this.value);
                    break;
                }
                case 2: {
                    GlobalVariableUtil.undefine(this.name);
                }
            }
        });
    }

    @NotNull
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void register(PayloadRegistrar registrar) {
        registrar.playBidirectional(TYPE, CODEC, GlobalVariablePayload::handle);
    }
}

