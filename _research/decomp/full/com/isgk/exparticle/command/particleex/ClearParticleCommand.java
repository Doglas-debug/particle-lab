/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.brigadier.builder.LiteralArgumentBuilder
 *  com.mojang.brigadier.context.CommandContext
 *  io.netty.buffer.Unpooled
 *  net.fabricmc.fabric.api.networking.v1.PlayerLookup
 *  net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
 *  net.minecraft.class_2168
 *  net.minecraft.class_2170
 *  net.minecraft.class_2540
 *  net.minecraft.class_2960
 *  net.minecraft.class_3218
 *  net.minecraft.class_3222
 */
package com.isgk.exparticle.command.particleex;

import com.isgk.exparticle.network.NetworkIdentifiers;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.class_2168;
import net.minecraft.class_2170;
import net.minecraft.class_2540;
import net.minecraft.class_2960;
import net.minecraft.class_3218;
import net.minecraft.class_3222;

public class ClearParticleCommand {
    public static void register(LiteralArgumentBuilder<class_2168> rootCommand) {
        rootCommand.then(class_2170.method_9247((String)"clearparticle").executes(ClearParticleCommand::execute));
    }

    private static int execute(CommandContext<class_2168> context) {
        for (class_3222 player : PlayerLookup.world((class_3218)((class_2168)context.getSource()).method_9225())) {
            ServerPlayNetworking.send((class_3222)player, (class_2960)NetworkIdentifiers.CLEAR_PARTICLE_PACKET_ID, (class_2540)new class_2540(Unpooled.buffer()));
        }
        return 1;
    }
}

