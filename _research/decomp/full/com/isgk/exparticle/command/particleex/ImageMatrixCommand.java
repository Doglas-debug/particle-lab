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

import com.isgk.exparticle.command.argument.Speed3ArgumentType;
import com.isgk.exparticle.command.argument.SuggestArgumentType;
import com.isgk.exparticle.command.argument.SuggestDoubleArgumentType;
import com.isgk.exparticle.command.argument.SuggestIntegerArgumentType;
import com.isgk.exparticle.network.NetworkIdentifiers;
import com.isgk.exparticle.util.MatrixUtil;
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

public class ImageMatrixCommand {
    public static void register(LiteralArgumentBuilder<class_2168> rootCommand) {
        rootCommand.then(class_2170.method_9247((String)"imagematrix").then(class_2170.method_9244((String)"name", (ArgumentType)class_2223.method_9417()).then(class_2170.method_9244((String)"pos", (ArgumentType)class_2277.method_9737()).then(((RequiredArgumentBuilder)class_2170.method_9244((String)"path", (ArgumentType)StringArgumentType.string()).executes(context -> ImageMatrixCommand.execute((CommandContext<class_2168>)context, class_2223.method_9421((CommandContext)context, (String)"name"), class_2277.method_9736((CommandContext)context, (String)"pos"), StringArgumentType.getString((CommandContext)context, (String)"path"), 0.1, "E3", 10.0, null, 0, null, 1.0, null))).then(((RequiredArgumentBuilder)class_2170.method_9244((String)"scaling", (ArgumentType)SuggestDoubleArgumentType.doubleArg(0.0, Double.MAX_VALUE, 0.1)).executes(context -> ImageMatrixCommand.execute((CommandContext<class_2168>)context, class_2223.method_9421((CommandContext)context, (String)"name"), class_2277.method_9736((CommandContext)context, (String)"pos"), StringArgumentType.getString((CommandContext)context, (String)"path"), DoubleArgumentType.getDouble((CommandContext)context, (String)"scaling"), "E3", 10.0, null, 0, null, 1.0, null))).then(((RequiredArgumentBuilder)class_2170.method_9244((String)"matrix", SuggestArgumentType.argument(StringArgumentType.string(), new String[]{"E3", "E4", "\"(1,0,0,0,,0,1,0,0,,0,0,1,-100,,0,0,0,1)\"", "\"(0.5,-0.5,0.7071,-0.7071,,0.1464466,0.8535534,0.5,-5,,-0.8535534,-0.1464466,0.5,-5,,0,0,0,1)\""})).executes(context -> ImageMatrixCommand.execute((CommandContext<class_2168>)context, class_2223.method_9421((CommandContext)context, (String)"name"), class_2277.method_9736((CommandContext)context, (String)"pos"), StringArgumentType.getString((CommandContext)context, (String)"path"), DoubleArgumentType.getDouble((CommandContext)context, (String)"scaling"), StringArgumentType.getString((CommandContext)context, (String)"matrix"), DoubleArgumentType.getDouble((CommandContext)context, (String)"dpb"), null, 0, null, 1.0, null))).then(((RequiredArgumentBuilder)class_2170.method_9244((String)"dpb", (ArgumentType)SuggestDoubleArgumentType.doubleArg(0.0, Double.MAX_VALUE, 10.0)).executes(context -> ImageMatrixCommand.execute((CommandContext<class_2168>)context, class_2223.method_9421((CommandContext)context, (String)"name"), class_2277.method_9736((CommandContext)context, (String)"pos"), StringArgumentType.getString((CommandContext)context, (String)"path"), DoubleArgumentType.getDouble((CommandContext)context, (String)"scaling"), StringArgumentType.getString((CommandContext)context, (String)"matrix"), DoubleArgumentType.getDouble((CommandContext)context, (String)"dpb"), null, 0, null, 1.0, null))).then(((RequiredArgumentBuilder)class_2170.method_9244((String)"speed", (ArgumentType)Speed3ArgumentType.speed3()).executes(context -> ImageMatrixCommand.execute((CommandContext<class_2168>)context, class_2223.method_9421((CommandContext)context, (String)"name"), class_2277.method_9736((CommandContext)context, (String)"pos"), StringArgumentType.getString((CommandContext)context, (String)"path"), DoubleArgumentType.getDouble((CommandContext)context, (String)"scaling"), StringArgumentType.getString((CommandContext)context, (String)"matrix"), DoubleArgumentType.getDouble((CommandContext)context, (String)"dpb"), Speed3ArgumentType.getSpeed3((CommandContext<class_2168>)context, "speed"), 0, null, 1.0, null))).then(((RequiredArgumentBuilder)class_2170.method_9244((String)"age", (ArgumentType)SuggestIntegerArgumentType.integer(-1, Integer.MAX_VALUE, 0)).executes(context -> ImageMatrixCommand.execute((CommandContext<class_2168>)context, class_2223.method_9421((CommandContext)context, (String)"name"), class_2277.method_9736((CommandContext)context, (String)"pos"), StringArgumentType.getString((CommandContext)context, (String)"path"), DoubleArgumentType.getDouble((CommandContext)context, (String)"scaling"), StringArgumentType.getString((CommandContext)context, (String)"matrix"), DoubleArgumentType.getDouble((CommandContext)context, (String)"dpb"), Speed3ArgumentType.getSpeed3((CommandContext<class_2168>)context, "speed"), IntegerArgumentType.getInteger((CommandContext)context, (String)"age"), null, 1.0, null))).then(((RequiredArgumentBuilder)class_2170.method_9244((String)"speedExpression", SuggestArgumentType.argument(StringArgumentType.string(), new String[]{"null", "\"vy=0.1\"", "\"(vx,vy,vz)=((random(),random(),random())-0.5)*t/100\""})).executes(context -> ImageMatrixCommand.execute((CommandContext<class_2168>)context, class_2223.method_9421((CommandContext)context, (String)"name"), class_2277.method_9736((CommandContext)context, (String)"pos"), StringArgumentType.getString((CommandContext)context, (String)"path"), DoubleArgumentType.getDouble((CommandContext)context, (String)"scaling"), StringArgumentType.getString((CommandContext)context, (String)"matrix"), DoubleArgumentType.getDouble((CommandContext)context, (String)"dpb"), Speed3ArgumentType.getSpeed3((CommandContext<class_2168>)context, "speed"), IntegerArgumentType.getInteger((CommandContext)context, (String)"age"), StringArgumentType.getString((CommandContext)context, (String)"speedExpression"), 1.0, null))).then(((RequiredArgumentBuilder)class_2170.method_9244((String)"speedStep", (ArgumentType)SuggestDoubleArgumentType.doubleArg(Math.ulp(0.0f), Double.MAX_VALUE, 1.0)).executes(context -> ImageMatrixCommand.execute((CommandContext<class_2168>)context, class_2223.method_9421((CommandContext)context, (String)"name"), class_2277.method_9736((CommandContext)context, (String)"pos"), StringArgumentType.getString((CommandContext)context, (String)"path"), DoubleArgumentType.getDouble((CommandContext)context, (String)"scaling"), StringArgumentType.getString((CommandContext)context, (String)"matrix"), DoubleArgumentType.getDouble((CommandContext)context, (String)"dpb"), Speed3ArgumentType.getSpeed3((CommandContext<class_2168>)context, "speed"), IntegerArgumentType.getInteger((CommandContext)context, (String)"age"), StringArgumentType.getString((CommandContext)context, (String)"speedExpression"), DoubleArgumentType.getDouble((CommandContext)context, (String)"speedStep"), null))).then(class_2170.method_9244((String)"group", SuggestArgumentType.argument(StringArgumentType.string(), new String[]{"null"})).executes(context -> ImageMatrixCommand.execute((CommandContext<class_2168>)context, class_2223.method_9421((CommandContext)context, (String)"name"), class_2277.method_9736((CommandContext)context, (String)"pos"), StringArgumentType.getString((CommandContext)context, (String)"path"), DoubleArgumentType.getDouble((CommandContext)context, (String)"scaling"), StringArgumentType.getString((CommandContext)context, (String)"matrix"), DoubleArgumentType.getDouble((CommandContext)context, (String)"dpb"), Speed3ArgumentType.getSpeed3((CommandContext<class_2168>)context, "speed"), IntegerArgumentType.getInteger((CommandContext)context, (String)"age"), StringArgumentType.getString((CommandContext)context, (String)"speedExpression"), DoubleArgumentType.getDouble((CommandContext)context, (String)"speedStep"), StringArgumentType.getString((CommandContext)context, (String)"group")))))))))))))));
    }

    private static int execute(CommandContext<class_2168> context, class_2394 effect, class_243 pos, String path, double scaling, String matrixStr, double dpb, class_243 speed, int age, String speedExpression, double speedStep, String group) {
        class_2540 buf = new class_2540(Unpooled.buffer());
        buf.writeInt(class_2378.field_11141.method_10206((Object)effect.method_10295()));
        buf.writeDouble(pos.field_1352);
        buf.writeDouble(pos.field_1351);
        buf.writeDouble(pos.field_1350);
        buf.method_10814(path);
        buf.writeDouble(scaling);
        double[][] matrix = MatrixUtil.toMat(matrixStr);
        buf.writeInt(matrix.length);
        buf.writeInt(matrix.length > 0 ? matrix[0].length : 0);
        for (int row = 0; row < matrix.length; ++row) {
            for (int col = 0; col < matrix[0].length; ++col) {
                buf.writeDouble(matrix[row][col]);
            }
        }
        buf.writeDouble(dpb);
        if (speed == null) {
            buf.writeDouble(0.0);
            buf.writeDouble(0.0);
            buf.writeDouble(0.0);
        } else {
            buf.writeDouble(speed.field_1352);
            buf.writeDouble(speed.field_1351);
            buf.writeDouble(speed.field_1350);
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
            ServerPlayNetworking.send((class_3222)player, (class_2960)NetworkIdentifiers.IMAGEMATRIX_PACKET_ID, (class_2540)buf);
        }
        return 1;
    }
}

