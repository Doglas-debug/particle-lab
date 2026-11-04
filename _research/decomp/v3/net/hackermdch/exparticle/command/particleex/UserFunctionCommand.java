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
import java.util.regex.Pattern;
import net.hackermdch.exparticle.command.argument.SuggestStringArgumentType;
import net.hackermdch.exparticle.network.UserFunctionPayload;
import net.hackermdch.exparticle.util.UserFunctionUtil;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.network.PacketDistributor;

public class UserFunctionCommand {
    private static final Pattern validator = Pattern.compile("^[a-zA-Z_][a-zA-Z0-9_]*$");

    public static void register(LiteralArgumentBuilder<CommandSourceStack> parent) {
        parent.then(((LiteralArgumentBuilder)Commands.literal((String)"user-function").then(Commands.literal((String)"define").then(Commands.argument((String)"name", (ArgumentType)StringArgumentType.word()).then(Commands.argument((String)"args", (ArgumentType)SuggestStringArgumentType.argument("\"a,b,c\"")).then(Commands.argument((String)"body", (ArgumentType)SuggestStringArgumentType.argument("\"(a+b)*c\"")).executes(context -> UserFunctionCommand.define((CommandContext<CommandSourceStack>)context, StringArgumentType.getString((CommandContext)context, (String)"name"), StringArgumentType.getString((CommandContext)context, (String)"args"), StringArgumentType.getString((CommandContext)context, (String)"body")))))))).then(Commands.literal((String)"undefine").then(Commands.argument((String)"name", (ArgumentType)StringArgumentType.word()).executes(context -> {
            PacketDistributor.sendToPlayersInDimension((ServerLevel)((CommandSourceStack)context.getSource()).getLevel(), (CustomPacketPayload)new UserFunctionPayload(false, StringArgumentType.getString((CommandContext)context, (String)"name"), null, null), (CustomPacketPayload[])new CustomPacketPayload[0]);
            return 1;
        }))));
    }

    private static int define(CommandContext<CommandSourceStack> context, String name, String args, String body) {
        if (!validator.matcher(name).matches()) {
            ((CommandSourceStack)context.getSource()).sendFailure((Component)Component.translatable((String)"command.user_function.invalid_id", (Object[])new Object[]{name}));
            return -1;
        }
        for (String a : args.split(",")) {
            if (validator.matcher(a.trim()).matches()) continue;
            ((CommandSourceStack)context.getSource()).sendFailure((Component)Component.translatable((String)"command.user_function.invalid_id", (Object[])new Object[]{a.trim()}));
            return -1;
        }
        PacketDistributor.sendToPlayersInDimension((ServerLevel)((CommandSourceStack)context.getSource()).getLevel(), (CustomPacketPayload)new UserFunctionPayload(true, name, args, body), (CustomPacketPayload[])new CustomPacketPayload[0]);
        return 1;
    }

    @OnlyIn(value=Dist.CLIENT)
    public static class Client {
        public static void register(LiteralArgumentBuilder<CommandSourceStack> parent) {
            parent.then(Commands.literal((String)"user-function").then(Commands.literal((String)"list").executes(context -> {
                UserFunctionUtil.list();
                return 1;
            })));
        }
    }
}

