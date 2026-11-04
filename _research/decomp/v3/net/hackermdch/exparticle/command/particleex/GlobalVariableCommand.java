/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.brigadier.arguments.ArgumentType
 *  com.mojang.brigadier.arguments.StringArgumentType
 *  com.mojang.brigadier.builder.LiteralArgumentBuilder
 *  com.mojang.brigadier.context.CommandContext
 *  net.minecraft.commands.CommandSourceStack
 *  net.minecraft.commands.Commands
 *  net.minecraft.network.chat.Component
 *  net.minecraft.network.protocol.common.custom.CustomPacketPayload
 *  net.minecraft.server.level.ServerLevel
 *  net.neoforged.api.distmarker.Dist
 *  net.neoforged.api.distmarker.OnlyIn
 *  net.neoforged.neoforge.network.PacketDistributor
 */
package net.hackermdch.exparticle.command.particleex;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.hackermdch.exparticle.command.argument.SuggestStringArgumentType;
import net.hackermdch.exparticle.network.GlobalVariablePayload;
import net.hackermdch.exparticle.util.ExpressionUtil;
import net.hackermdch.exparticle.util.GlobalVariableUtil;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.network.PacketDistributor;

public class GlobalVariableCommand {
    public static void register(LiteralArgumentBuilder<CommandSourceStack> parent) {
        parent.then(((LiteralArgumentBuilder)Commands.literal((String)"global-variable").then(Commands.literal((String)"define").then(Commands.argument((String)"type", (ArgumentType)SuggestStringArgumentType.argument("int", "double", "quat")).then(Commands.argument((String)"name", (ArgumentType)StringArgumentType.word()).then(Commands.argument((String)"value", (ArgumentType)StringArgumentType.string()).executes(context -> GlobalVariableCommand.define((CommandContext<CommandSourceStack>)context, StringArgumentType.getString((CommandContext)context, (String)"type"), StringArgumentType.getString((CommandContext)context, (String)"name"), StringArgumentType.getString((CommandContext)context, (String)"value")))))))).then(Commands.literal((String)"undefine").then(Commands.argument((String)"name", (ArgumentType)StringArgumentType.word()).executes(context -> {
            PacketDistributor.sendToPlayersInDimension((ServerLevel)((CommandSourceStack)context.getSource()).getLevel(), (CustomPacketPayload)new GlobalVariablePayload(2, 0, StringArgumentType.getString((CommandContext)context, (String)"name"), null), (CustomPacketPayload[])new CustomPacketPayload[0]);
            return 1;
        }))));
    }

    private static int define(CommandContext<CommandSourceStack> context, String type, String name, String value) {
        ServerLevel serverLevel = ((CommandSourceStack)context.getSource()).getLevel();
        PacketDistributor.sendToPlayersInDimension((ServerLevel)serverLevel, (CustomPacketPayload)new GlobalVariablePayload(1, switch (type) {
            case "int" -> 1;
            case "double" -> 2;
            case "quat" -> 3;
            default -> throw new IllegalArgumentException();
        }, name, switch (type) {
            case "int" -> Integer.valueOf(Integer.parseInt(value));
            case "double" -> Double.valueOf(Double.parseDouble(value));
            case "quat" -> ExpressionUtil.toQuaternion(value);
            default -> throw new IllegalArgumentException();
        }), (CustomPacketPayload[])new CustomPacketPayload[0]);
        return 1;
    }

    @OnlyIn(value=Dist.CLIENT)
    public static class Client {
        public static void register(LiteralArgumentBuilder<CommandSourceStack> parent) {
            parent.then(Commands.literal((String)"global-variable").then(Commands.literal((String)"peek").then(Commands.argument((String)"name", (ArgumentType)StringArgumentType.word()).executes(context -> {
                ((CommandSourceStack)context.getSource()).sendSystemMessage((Component)Component.literal((String)GlobalVariableUtil.peek(StringArgumentType.getString((CommandContext)context, (String)"name"))));
                return 1;
            }))));
        }
    }
}

