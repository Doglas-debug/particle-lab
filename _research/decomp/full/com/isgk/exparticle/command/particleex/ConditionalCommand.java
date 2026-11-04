/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.brigadier.arguments.ArgumentType
 *  com.mojang.brigadier.arguments.DoubleArgumentType
 *  com.mojang.brigadier.arguments.IntegerArgumentType
 *  com.mojang.brigadier.arguments.StringArgumentType
 *  com.mojang.brigadier.builder.LiteralArgumentBuilder
 *  com.mojang.brigadier.builder.RequiredArgumentBuilder
 *  com.mojang.brigadier.context.CommandContext
 *  io.netty.buffer.Unpooled
 *  net.fabricmc.fabric.api.networking.v1.PlayerLookup
 *  net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
 *  net.minecraft.class_1162
 *  net.minecraft.class_2168
 *  net.minecraft.class_2170
 *  net.minecraft.class_2223
 *  net.minecraft.class_2277
 *  net.minecraft.class_2378
 *  net.minecraft.class_2394
 *  net.minecraft.class_243
 *  net.minecraft.class_2540
 *  net.minecraft.class_2960
 *  net.minecraft.class_3218
 *  net.minecraft.class_3222
 */
package com.isgk.exparticle.command.particleex;

import com.isgk.exparticle.command.argument.Color4ArgumentType;
import com.isgk.exparticle.command.argument.Range3ArgumentType;
import com.isgk.exparticle.command.argument.Speed3ArgumentType;
import com.isgk.exparticle.command.argument.SuggestArgumentType;
import com.isgk.exparticle.command.argument.SuggestDoubleArgumentType;
import com.isgk.exparticle.command.argument.SuggestIntegerArgumentType;
import com.isgk.exparticle.network.NetworkIdentifiers;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.class_1162;
import net.minecraft.class_2168;
import net.minecraft.class_2170;
import net.minecraft.class_2223;
import net.minecraft.class_2277;
import net.minecraft.class_2378;
import net.minecraft.class_2394;
import net.minecraft.class_243;
import net.minecraft.class_2540;
import net.minecraft.class_2960;
import net.minecraft.class_3218;
import net.minecraft.class_3222;

public class ConditionalCommand {
    public static void register(LiteralArgumentBuilder<class_2168> rootCommand) {
        rootCommand.then(class_2170.method_9247((String)"conditional").then(class_2170.method_9244((String)"name", (ArgumentType)class_2223.method_9417()).then(class_2170.method_9244((String)"pos", (ArgumentType)class_2277.method_9737()).then(class_2170.method_9244((String)"color", (ArgumentType)Color4ArgumentType.color4()).then(class_2170.method_9244((String)"speed", (ArgumentType)Speed3ArgumentType.speed3()).then(class_2170.method_9244((String)"range", (ArgumentType)Range3ArgumentType.range3()).then(((RequiredArgumentBuilder)class_2170.method_9244((String)"expression", SuggestArgumentType.argument(StringArgumentType.string(), new String[]{"null", "\"y>0.25|y<-0.25\"", "\"dis>0.5&dis<1\"", "\"s1>0&s1<0.5&s2>0&dis<1\""})).executes(context -> ConditionalCommand.execute((CommandContext<class_2168>)context, class_2223.method_9421((CommandContext)context, (String)"name"), class_2277.method_9736((CommandContext)context, (String)"pos"), Color4ArgumentType.getColor4((CommandContext<class_2168>)context, "color"), Speed3ArgumentType.getSpeed3((CommandContext<class_2168>)context, "speed"), Range3ArgumentType.getRange3((CommandContext<class_2168>)context, "range"), StringArgumentType.getString((CommandContext)context, (String)"expression"), 0.1, 0, null, 1.0, null))).then(((RequiredArgumentBuilder)class_2170.method_9244((String)"step", (ArgumentType)SuggestDoubleArgumentType.doubleArg(Math.ulp(0.0f), Double.MAX_VALUE, 0.1)).executes(context -> ConditionalCommand.execute((CommandContext<class_2168>)context, class_2223.method_9421((CommandContext)context, (String)"name"), class_2277.method_9736((CommandContext)context, (String)"pos"), Color4ArgumentType.getColor4((CommandContext<class_2168>)context, "color"), Speed3ArgumentType.getSpeed3((CommandContext<class_2168>)context, "speed"), Range3ArgumentType.getRange3((CommandContext<class_2168>)context, "range"), StringArgumentType.getString((CommandContext)context, (String)"expression"), DoubleArgumentType.getDouble((CommandContext)context, (String)"step"), 0, null, 1.0, null))).then(((RequiredArgumentBuilder)class_2170.method_9244((String)"age", (ArgumentType)SuggestIntegerArgumentType.integer(-1, Integer.MAX_VALUE, 0)).executes(context -> ConditionalCommand.execute((CommandContext<class_2168>)context, class_2223.method_9421((CommandContext)context, (String)"name"), class_2277.method_9736((CommandContext)context, (String)"pos"), Color4ArgumentType.getColor4((CommandContext<class_2168>)context, "color"), Speed3ArgumentType.getSpeed3((CommandContext<class_2168>)context, "speed"), Range3ArgumentType.getRange3((CommandContext<class_2168>)context, "range"), StringArgumentType.getString((CommandContext)context, (String)"expression"), DoubleArgumentType.getDouble((CommandContext)context, (String)"step"), IntegerArgumentType.getInteger((CommandContext)context, (String)"age"), null, 1.0, null))).then(((RequiredArgumentBuilder)class_2170.method_9244((String)"speedExpression", SuggestArgumentType.argument(StringArgumentType.string(), new String[]{"null", "\"vy=0.1\"", "\"(vx,vy,vz)=((random(),random(),random())-0.5)*t/100\""})).executes(context -> ConditionalCommand.execute((CommandContext<class_2168>)context, class_2223.method_9421((CommandContext)context, (String)"name"), class_2277.method_9736((CommandContext)context, (String)"pos"), Color4ArgumentType.getColor4((CommandContext<class_2168>)context, "color"), Speed3ArgumentType.getSpeed3((CommandContext<class_2168>)context, "speed"), Range3ArgumentType.getRange3((CommandContext<class_2168>)context, "range"), StringArgumentType.getString((CommandContext)context, (String)"expression"), DoubleArgumentType.getDouble((CommandContext)context, (String)"step"), IntegerArgumentType.getInteger((CommandContext)context, (String)"age"), StringArgumentType.getString((CommandContext)context, (String)"speedExpression"), 1.0, null))).then(((RequiredArgumentBuilder)class_2170.method_9244((String)"speedStep", (ArgumentType)SuggestDoubleArgumentType.doubleArg(Math.ulp(0.0f), Double.MAX_VALUE, 1.0)).executes(context -> ConditionalCommand.execute((CommandContext<class_2168>)context, class_2223.method_9421((CommandContext)context, (String)"name"), class_2277.method_9736((CommandContext)context, (String)"pos"), Color4ArgumentType.getColor4((CommandContext<class_2168>)context, "color"), Speed3ArgumentType.getSpeed3((CommandContext<class_2168>)context, "speed"), Range3ArgumentType.getRange3((CommandContext<class_2168>)context, "range"), StringArgumentType.getString((CommandContext)context, (String)"expression"), DoubleArgumentType.getDouble((CommandContext)context, (String)"step"), IntegerArgumentType.getInteger((CommandContext)context, (String)"age"), StringArgumentType.getString((CommandContext)context, (String)"speedExpression"), DoubleArgumentType.getDouble((CommandContext)context, (String)"speedStep"), null))).then(class_2170.method_9244((String)"group", SuggestArgumentType.argument(StringArgumentType.string(), new String[]{"null"})).executes(context -> ConditionalCommand.execute((CommandContext<class_2168>)context, class_2223.method_9421((CommandContext)context, (String)"name"), class_2277.method_9736((CommandContext)context, (String)"pos"), Color4ArgumentType.getColor4((CommandContext<class_2168>)context, "color"), Speed3ArgumentType.getSpeed3((CommandContext<class_2168>)context, "speed"), Range3ArgumentType.getRange3((CommandContext<class_2168>)context, "range"), StringArgumentType.getString((CommandContext)context, (String)"expression"), DoubleArgumentType.getDouble((CommandContext)context, (String)"step"), IntegerArgumentType.getInteger((CommandContext)context, (String)"age"), StringArgumentType.getString((CommandContext)context, (String)"speedExpression"), DoubleArgumentType.getDouble((CommandContext)context, (String)"speedStep"), StringArgumentType.getString((CommandContext)context, (String)"group")))))))))))))));
    }

    private static int execute(CommandContext<class_2168> context, class_2394 effect, class_243 pos, class_1162 color, class_243 speed, class_243 range, String expression, double step, int age, String speedExpression, double speedStep, String group) {
        class_2540 buf = new class_2540(Unpooled.buffer());
        buf.writeInt(class_2378.field_11141.method_10206((Object)effect.method_10295()));
        buf.writeDouble(pos.field_1352);
        buf.writeDouble(pos.field_1351);
        buf.writeDouble(pos.field_1350);
        buf.writeFloat(color.method_4953());
        buf.writeFloat(color.method_4956());
        buf.writeFloat(color.method_4957());
        buf.writeFloat(color.method_23853());
        buf.writeDouble(speed.field_1352);
        buf.writeDouble(speed.field_1351);
        buf.writeDouble(speed.field_1350);
        buf.writeDouble(range.field_1352);
        buf.writeDouble(range.field_1351);
        buf.writeDouble(range.field_1350);
        buf.writeBoolean(expression != null && !expression.equals("null"));
        if (expression != null && !expression.equals("null")) {
            buf.method_10814(expression);
            buf.writeDouble(step);
        }
        buf.writeInt(age);
        buf.writeBoolean(speedExpression != null && !speedExpression.equals("null"));
        if (speedExpression != null && !speedExpression.equals("null")) {
            buf.method_10814(speedExpression);
            buf.writeDouble(speedStep);
        }
        buf.writeBoolean(group != null && !group.equals("null"));
        if (group != null && !group.equals("null")) {
            buf.method_10814(group);
        }
        effect.method_10294(buf);
        for (class_3222 player : PlayerLookup.world((class_3218)((class_2168)context.getSource()).method_9225())) {
            ServerPlayNetworking.send((class_3222)player, (class_2960)NetworkIdentifiers.CONDITIONAL_PACKET_ID, (class_2540)buf);
        }
        return 1;
    }
}

