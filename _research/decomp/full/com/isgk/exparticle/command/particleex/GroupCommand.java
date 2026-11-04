/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.brigadier.arguments.ArgumentType
 *  com.mojang.brigadier.arguments.StringArgumentType
 *  com.mojang.brigadier.builder.LiteralArgumentBuilder
 *  com.mojang.brigadier.builder.RequiredArgumentBuilder
 *  com.mojang.brigadier.context.CommandContext
 *  io.netty.buffer.Unpooled
 *  net.fabricmc.fabric.api.networking.v1.PlayerLookup
 *  net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
 *  net.minecraft.class_2168
 *  net.minecraft.class_2170
 *  net.minecraft.class_2277
 *  net.minecraft.class_243
 *  net.minecraft.class_2540
 *  net.minecraft.class_2960
 *  net.minecraft.class_3218
 *  net.minecraft.class_3222
 */
package com.isgk.exparticle.command.particleex;

import com.isgk.exparticle.command.argument.GroupChangeTypeArgumentType;
import com.isgk.exparticle.command.argument.SuggestArgumentType;
import com.isgk.exparticle.network.NetworkIdentifiers;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.class_2168;
import net.minecraft.class_2170;
import net.minecraft.class_2277;
import net.minecraft.class_243;
import net.minecraft.class_2540;
import net.minecraft.class_2960;
import net.minecraft.class_3218;
import net.minecraft.class_3222;

public class GroupCommand {
    public static void register(LiteralArgumentBuilder<class_2168> rootCommand) {
        rootCommand.then(((LiteralArgumentBuilder)class_2170.method_9247((String)"group").then(class_2170.method_9247((String)"remove").then(((RequiredArgumentBuilder)class_2170.method_9244((String)"group", (ArgumentType)StringArgumentType.string()).executes(context -> GroupCommand.removeExecute((CommandContext<class_2168>)context, StringArgumentType.getString((CommandContext)context, (String)"group"), null, null))).then(((RequiredArgumentBuilder)class_2170.method_9244((String)"expression", SuggestArgumentType.argument(StringArgumentType.string(), new String[]{"\"age>100\""})).executes(context -> GroupCommand.removeExecute((CommandContext<class_2168>)context, StringArgumentType.getString((CommandContext)context, (String)"group"), StringArgumentType.getString((CommandContext)context, (String)"expression"), null))).then(class_2170.method_9244((String)"pos", (ArgumentType)class_2277.method_9737()).executes(context -> GroupCommand.removeExecute((CommandContext<class_2168>)context, StringArgumentType.getString((CommandContext)context, (String)"group"), StringArgumentType.getString((CommandContext)context, (String)"expression"), class_2277.method_9736((CommandContext)context, (String)"pos")))))))).then(class_2170.method_9247((String)"change").then(class_2170.method_9244((String)"type", (ArgumentType)GroupChangeTypeArgumentType.type()).then(class_2170.method_9244((String)"group", (ArgumentType)StringArgumentType.string()).then(((RequiredArgumentBuilder)class_2170.method_9244((String)"expression", SuggestArgumentType.argument(StringArgumentType.string(), new String[]{"\"vy=0.1\""})).executes(context -> GroupCommand.changeExecute((CommandContext<class_2168>)context, GroupChangeTypeArgumentType.getType((CommandContext<class_2168>)context, "type"), StringArgumentType.getString((CommandContext)context, (String)"group"), StringArgumentType.getString((CommandContext)context, (String)"expression"), null, null))).then(((RequiredArgumentBuilder)class_2170.method_9244((String)"conditionalExpression", SuggestArgumentType.argument(StringArgumentType.string(), new String[]{"\"age>100\""})).executes(context -> GroupCommand.changeExecute((CommandContext<class_2168>)context, GroupChangeTypeArgumentType.getType((CommandContext<class_2168>)context, "type"), StringArgumentType.getString((CommandContext)context, (String)"group"), StringArgumentType.getString((CommandContext)context, (String)"expression"), StringArgumentType.getString((CommandContext)context, (String)"conditionalExpression"), null))).then(class_2170.method_9244((String)"pos", (ArgumentType)class_2277.method_9737()).executes(context -> GroupCommand.changeExecute((CommandContext<class_2168>)context, GroupChangeTypeArgumentType.getType((CommandContext<class_2168>)context, "type"), StringArgumentType.getString((CommandContext)context, (String)"group"), StringArgumentType.getString((CommandContext)context, (String)"expression"), StringArgumentType.getString((CommandContext)context, (String)"conditionalExpression"), class_2277.method_9736((CommandContext)context, (String)"pos"))))))))));
    }

    private static int removeExecute(CommandContext<class_2168> context, String group, String expression, class_243 pos) {
        class_2540 buf = new class_2540(Unpooled.buffer());
        buf.method_10814(group);
        buf.writeBoolean(expression != null && !expression.equals("null"));
        if (expression != null && !expression.equals("null")) {
            buf.method_10814(expression);
        }
        buf.writeBoolean(pos != null);
        if (pos != null) {
            buf.writeDouble(pos.field_1352);
            buf.writeDouble(pos.field_1351);
            buf.writeDouble(pos.field_1350);
        }
        for (class_3222 player : PlayerLookup.world((class_3218)((class_2168)context.getSource()).method_9225())) {
            ServerPlayNetworking.send((class_3222)player, (class_2960)NetworkIdentifiers.GROUPREMOVE_PACKET_ID, (class_2540)buf);
        }
        return 1;
    }

    private static int changeExecute(CommandContext<class_2168> context, int type, String group, String expression, String conditionalExpression, class_243 pos) {
        class_2540 buf = new class_2540(Unpooled.buffer());
        buf.writeInt(type);
        buf.method_10814(group);
        buf.method_10814(expression);
        buf.writeBoolean(conditionalExpression != null && !conditionalExpression.equals("null"));
        if (conditionalExpression != null && !conditionalExpression.equals("null")) {
            buf.method_10814(conditionalExpression);
        }
        buf.writeBoolean(pos != null);
        if (pos != null) {
            buf.writeDouble(pos.field_1352);
            buf.writeDouble(pos.field_1351);
            buf.writeDouble(pos.field_1350);
        }
        for (class_3222 player : PlayerLookup.world((class_3218)((class_2168)context.getSource()).method_9225())) {
            ServerPlayNetworking.send((class_3222)player, (class_2960)NetworkIdentifiers.GROUPCHANGE_PACKET_ID, (class_2540)buf);
        }
        return 1;
    }
}

