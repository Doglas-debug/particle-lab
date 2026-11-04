/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.brigadier.arguments.ArgumentType
 *  com.mojang.brigadier.arguments.StringArgumentType
 *  com.mojang.brigadier.builder.LiteralArgumentBuilder
 *  com.mojang.brigadier.builder.RequiredArgumentBuilder
 *  com.mojang.brigadier.context.CommandContext
 *  net.minecraft.commands.CommandSourceStack
 *  net.minecraft.commands.Commands
 *  net.minecraft.commands.arguments.coordinates.Vec3Argument
 *  net.minecraft.network.protocol.common.custom.CustomPacketPayload
 *  net.minecraft.server.level.ServerLevel
 *  net.minecraft.world.phys.Vec3
 *  net.neoforged.neoforge.network.PacketDistributor
 */
package net.hackermdch.exparticle.command.particleex;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.hackermdch.exparticle.command.argument.GroupArgumentType;
import net.hackermdch.exparticle.command.argument.GroupChangeTypeArgumentType;
import net.hackermdch.exparticle.command.argument.SuggestStringArgumentType;
import net.hackermdch.exparticle.network.GroupChangePayload;
import net.hackermdch.exparticle.network.GroupRemovePayload;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

public class GroupCommand {
    public static void register(LiteralArgumentBuilder<CommandSourceStack> parent) {
        parent.then(((LiteralArgumentBuilder)Commands.literal((String)"group").then(Commands.literal((String)"remove").then(((RequiredArgumentBuilder)Commands.argument((String)"group", (ArgumentType)GroupArgumentType.group()).executes(context -> GroupCommand.removeExecute((CommandContext<CommandSourceStack>)context, StringArgumentType.getString((CommandContext)context, (String)"group"), null, null))).then(((RequiredArgumentBuilder)Commands.argument((String)"expression", (ArgumentType)SuggestStringArgumentType.argument("\"age>100\"")).executes(context -> GroupCommand.removeExecute((CommandContext<CommandSourceStack>)context, StringArgumentType.getString((CommandContext)context, (String)"group"), StringArgumentType.getString((CommandContext)context, (String)"expression"), null))).then(Commands.argument((String)"pos", (ArgumentType)Vec3Argument.vec3()).executes(context -> GroupCommand.removeExecute((CommandContext<CommandSourceStack>)context, StringArgumentType.getString((CommandContext)context, (String)"group"), StringArgumentType.getString((CommandContext)context, (String)"expression"), Vec3Argument.getVec3((CommandContext)context, (String)"pos")))))))).then(Commands.literal((String)"change").then(Commands.argument((String)"type", (ArgumentType)GroupChangeTypeArgumentType.type()).then(Commands.argument((String)"group", (ArgumentType)GroupArgumentType.group()).then(((RequiredArgumentBuilder)Commands.argument((String)"expression", (ArgumentType)SuggestStringArgumentType.argument("\"vy=0.1\"")).executes(context -> GroupCommand.changeExecute((CommandContext<CommandSourceStack>)context, GroupChangeTypeArgumentType.getType((CommandContext<CommandSourceStack>)context, "type"), StringArgumentType.getString((CommandContext)context, (String)"group"), StringArgumentType.getString((CommandContext)context, (String)"expression"), null, null))).then(((RequiredArgumentBuilder)Commands.argument((String)"conditionalExpression", (ArgumentType)SuggestStringArgumentType.argument("\"age>100\"")).executes(context -> GroupCommand.changeExecute((CommandContext<CommandSourceStack>)context, GroupChangeTypeArgumentType.getType((CommandContext<CommandSourceStack>)context, "type"), StringArgumentType.getString((CommandContext)context, (String)"group"), StringArgumentType.getString((CommandContext)context, (String)"expression"), StringArgumentType.getString((CommandContext)context, (String)"conditionalExpression"), null))).then(Commands.argument((String)"pos", (ArgumentType)Vec3Argument.vec3()).executes(context -> GroupCommand.changeExecute((CommandContext<CommandSourceStack>)context, GroupChangeTypeArgumentType.getType((CommandContext<CommandSourceStack>)context, "type"), StringArgumentType.getString((CommandContext)context, (String)"group"), StringArgumentType.getString((CommandContext)context, (String)"expression"), StringArgumentType.getString((CommandContext)context, (String)"conditionalExpression"), Vec3Argument.getVec3((CommandContext)context, (String)"pos"))))))))));
    }

    private static int removeExecute(CommandContext<CommandSourceStack> context, String group, String expression, Vec3 pos) {
        PacketDistributor.sendToPlayersInDimension((ServerLevel)((CommandSourceStack)context.getSource()).getLevel(), (CustomPacketPayload)new GroupRemovePayload(group, expression, pos), (CustomPacketPayload[])new CustomPacketPayload[0]);
        return 1;
    }

    private static int changeExecute(CommandContext<CommandSourceStack> context, int type, String group, String expression, String conditionalExpression, Vec3 pos) {
        PacketDistributor.sendToPlayersInDimension((ServerLevel)((CommandSourceStack)context.getSource()).getLevel(), (CustomPacketPayload)new GroupChangePayload(type, group, expression, conditionalExpression, pos), (CustomPacketPayload[])new CustomPacketPayload[0]);
        return 1;
    }
}

