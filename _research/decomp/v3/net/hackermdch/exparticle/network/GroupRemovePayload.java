/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.client.Minecraft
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
import net.hackermdch.exparticle.util.GroupUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.jetbrains.annotations.NotNull;

public class GroupRemovePayload
implements CustomPacketPayload {
    private static final CustomPacketPayload.Type<GroupRemovePayload> TYPE = new CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath((String)"exparticle", (String)"group_remove"));
    private static final StreamCodec<RegistryFriendlyByteBuf, GroupRemovePayload> CODEC = StreamCodec.ofMember(GroupRemovePayload::write, GroupRemovePayload::new);
    private final String group;
    private final String expression;
    private final boolean hasPos;
    private final double x;
    private final double y;
    private final double z;

    public GroupRemovePayload(String group, String expression, Vec3 pos) {
        this.group = group;
        this.expression = expression;
        this.hasPos = pos != null;
        if (!this.hasPos) {
            pos = Vec3.ZERO;
        }
        this.x = pos.x;
        this.y = pos.y;
        this.z = pos.z;
    }

    private GroupRemovePayload(RegistryFriendlyByteBuf buf) {
        Minecraft mc = Minecraft.getInstance();
        assert (mc.player != null);
        this.group = buf.readUtf();
        this.expression = NetworkUtils.readString((FriendlyByteBuf)buf, buf.readBoolean(), null);
        this.hasPos = buf.readBoolean();
        this.x = NetworkUtils.readDouble((FriendlyByteBuf)buf, this.hasPos, mc.player.getX());
        this.y = NetworkUtils.readDouble((FriendlyByteBuf)buf, this.hasPos, mc.player.getY());
        this.z = NetworkUtils.readDouble((FriendlyByteBuf)buf, this.hasPos, mc.player.getZ());
    }

    private void write(RegistryFriendlyByteBuf buf) {
        buf.writeUtf(this.group);
        boolean flag = NetworkUtils.validString(this.expression);
        buf.writeBoolean(flag);
        if (flag) {
            buf.writeUtf(this.expression);
        }
        buf.writeBoolean(this.hasPos);
        if (this.hasPos) {
            buf.writeDouble(this.x);
            buf.writeDouble(this.y);
            buf.writeDouble(this.z);
        }
    }

    private void handle(IPayloadContext context) {
        context.enqueueWork(() -> GroupUtil.remove(this.group, this.expression, this.x, this.y, this.z));
    }

    @NotNull
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void register(PayloadRegistrar registrar) {
        registrar.playBidirectional(TYPE, CODEC, GroupRemovePayload::handle);
    }
}

