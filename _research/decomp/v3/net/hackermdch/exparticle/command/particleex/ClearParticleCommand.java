/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.brigadier.builder.LiteralArgumentBuilder
 *  com.mojang.brigadier.context.CommandContext
 *  net.minecraft.commands.CommandSourceStack
 *  net.minecraft.commands.Commands
 *  net.minecraft.network.protocol.common.custom.CustomPacketPayload
 *  net.minecraft.server.level.ServerLevel
 *  net.neoforged.neoforge.network.PacketDistributor
 */
package net.hackermdch.exparticle.command.particleex;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.hackermdch.exparticle.network.ClearParticlePayload;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.network.PacketDistributor;

public class ClearParticleCommand {
    public static void register(LiteralArgumentBuilder<CommandSourceStack> parent) {
        parent.then(Commands.literal((String)"clear-particle").executes(ClearParticleCommand::execute));
    }

    private static int execute(CommandContext<CommandSourceStack> context) {
        PacketDistributor.sendToPlayersInDimension((ServerLevel)((CommandSourceStack)context.getSource()).getLevel(), (CustomPacketPayload)new ClearParticlePayload(), (CustomPacketPayload[])new CustomPacketPayload[0]);
        return 1;
    }
}

