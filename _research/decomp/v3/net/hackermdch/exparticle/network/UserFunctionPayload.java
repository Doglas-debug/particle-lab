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
 */
package net.hackermdch.exparticle.network;

import net.hackermdch.exparticle.util.UserFunction;
import net.hackermdch.exparticle.util.UserFunctionUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.jetbrains.annotations.NotNull;

public class UserFunctionPayload
implements CustomPacketPayload {
    private static final CustomPacketPayload.Type<UserFunctionPayload> TYPE = new CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath((String)"exparticle", (String)"user_function"));
    private static final StreamCodec<RegistryFriendlyByteBuf, UserFunctionPayload> CODEC = StreamCodec.ofMember(UserFunctionPayload::write, UserFunctionPayload::new);
    private final boolean define;
    private final String name;
    private final String args;
    private final String body;

    public UserFunctionPayload(boolean define, String name, String args, String body) {
        this.define = define;
        this.name = name;
        this.args = args;
        this.body = body;
    }

    private UserFunctionPayload(RegistryFriendlyByteBuf buf) {
        this.define = buf.readBoolean();
        this.name = buf.readUtf();
        this.args = this.define ? buf.readUtf() : "";
        this.body = this.define ? buf.readUtf() : "";
    }

    private void write(RegistryFriendlyByteBuf buf) {
        buf.writeBoolean(this.define);
        buf.writeUtf(this.name);
        if (this.define) {
            buf.writeUtf(this.args);
            buf.writeUtf(this.body);
        }
    }

    private void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            if (this.define) {
                UserFunctionUtil.define(this.name, UserFunction.create(this.name, this.args, this.body));
            } else {
                UserFunctionUtil.undefine(this.name);
            }
        });
    }

    @NotNull
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void register(PayloadRegistrar registrar) {
        registrar.playBidirectional(TYPE, CODEC, UserFunctionPayload::handle);
    }
}

