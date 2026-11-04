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
 *  net.minecraft.commands.CommandBuildContext
 *  net.minecraft.commands.CommandSourceStack
 *  net.minecraft.commands.Commands
 *  net.minecraft.commands.arguments.ParticleArgument
 *  net.minecraft.commands.arguments.coordinates.Vec3Argument
 *  net.minecraft.core.particles.ParticleOptions
 *  net.minecraft.network.protocol.common.custom.CustomPacketPayload
 *  net.minecraft.server.level.ServerLevel
 *  net.minecraft.world.phys.Vec3
 *  net.neoforged.neoforge.network.PacketDistributor
 */
package net.hackermdch.exparticle.command.particleex;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.hackermdch.exparticle.command.argument.FileArgumentType;
import net.hackermdch.exparticle.command.argument.Speed3ArgumentType;
import net.hackermdch.exparticle.command.argument.SuggestDoubleArgumentType;
import net.hackermdch.exparticle.command.argument.SuggestIntegerArgumentType;
import net.hackermdch.exparticle.command.argument.SuggestStringArgumentType;
import net.hackermdch.exparticle.network.ImageMatrixPayload;
import net.hackermdch.exparticle.util.ImageUtil;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ParticleArgument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

public class ImageMatrixCommand {
    public static void register(LiteralArgumentBuilder<CommandSourceStack> parent, CommandBuildContext ctx) {
        parent.then(Commands.literal((String)"image-matrix").then(Commands.argument((String)"name", (ArgumentType)ParticleArgument.particle((CommandBuildContext)ctx)).then(Commands.argument((String)"pos", (ArgumentType)Vec3Argument.vec3()).then(((RequiredArgumentBuilder)Commands.argument((String)"path", (ArgumentType)FileArgumentType.file(ImageUtil.IMAGE_DIR)).executes(context -> ImageMatrixCommand.execute((CommandContext<CommandSourceStack>)context, ParticleArgument.getParticle((CommandContext)context, (String)"name"), Vec3Argument.getVec3((CommandContext)context, (String)"pos"), StringArgumentType.getString((CommandContext)context, (String)"path"), 0.1, "E3", 10.0, null, 0, null, 1.0, null))).then(((RequiredArgumentBuilder)Commands.argument((String)"scaling", (ArgumentType)SuggestDoubleArgumentType.doubleArg(0.0, Double.MAX_VALUE, 0.1)).executes(context -> ImageMatrixCommand.execute((CommandContext<CommandSourceStack>)context, ParticleArgument.getParticle((CommandContext)context, (String)"name"), Vec3Argument.getVec3((CommandContext)context, (String)"pos"), StringArgumentType.getString((CommandContext)context, (String)"path"), DoubleArgumentType.getDouble((CommandContext)context, (String)"scaling"), "E3", 10.0, null, 0, null, 1.0, null))).then(((RequiredArgumentBuilder)Commands.argument((String)"matrix", (ArgumentType)SuggestStringArgumentType.argument("E3", "E4", "\"(1,0,0,0,,0,1,0,0,,0,0,1,-100,,0,0,0,1)\"", "\"(0.5,-0.5,0.7071,-0.7071,,0.1464466,0.8535534,0.5,-5,,-0.8535534,-0.1464466,0.5,-5,,0,0,0,1)\"")).executes(context -> ImageMatrixCommand.execute((CommandContext<CommandSourceStack>)context, ParticleArgument.getParticle((CommandContext)context, (String)"name"), Vec3Argument.getVec3((CommandContext)context, (String)"pos"), StringArgumentType.getString((CommandContext)context, (String)"path"), DoubleArgumentType.getDouble((CommandContext)context, (String)"scaling"), StringArgumentType.getString((CommandContext)context, (String)"matrix"), 10.0, null, 0, null, 1.0, null))).then(((RequiredArgumentBuilder)Commands.argument((String)"dpb", (ArgumentType)SuggestDoubleArgumentType.doubleArg(0.0, Double.MAX_VALUE, 10.0)).executes(context -> ImageMatrixCommand.execute((CommandContext<CommandSourceStack>)context, ParticleArgument.getParticle((CommandContext)context, (String)"name"), Vec3Argument.getVec3((CommandContext)context, (String)"pos"), StringArgumentType.getString((CommandContext)context, (String)"path"), DoubleArgumentType.getDouble((CommandContext)context, (String)"scaling"), StringArgumentType.getString((CommandContext)context, (String)"matrix"), DoubleArgumentType.getDouble((CommandContext)context, (String)"dpb"), null, 0, null, 1.0, null))).then(((RequiredArgumentBuilder)Commands.argument((String)"speed", (ArgumentType)Speed3ArgumentType.speed3()).executes(context -> ImageMatrixCommand.execute((CommandContext<CommandSourceStack>)context, ParticleArgument.getParticle((CommandContext)context, (String)"name"), Vec3Argument.getVec3((CommandContext)context, (String)"pos"), StringArgumentType.getString((CommandContext)context, (String)"path"), DoubleArgumentType.getDouble((CommandContext)context, (String)"scaling"), StringArgumentType.getString((CommandContext)context, (String)"matrix"), DoubleArgumentType.getDouble((CommandContext)context, (String)"dpb"), Speed3ArgumentType.getSpeed3((CommandContext<CommandSourceStack>)context, "speed"), 0, null, 1.0, null))).then(((RequiredArgumentBuilder)Commands.argument((String)"age", (ArgumentType)SuggestIntegerArgumentType.integer(-1, Integer.MAX_VALUE, 0)).executes(context -> ImageMatrixCommand.execute((CommandContext<CommandSourceStack>)context, ParticleArgument.getParticle((CommandContext)context, (String)"name"), Vec3Argument.getVec3((CommandContext)context, (String)"pos"), StringArgumentType.getString((CommandContext)context, (String)"path"), DoubleArgumentType.getDouble((CommandContext)context, (String)"scaling"), StringArgumentType.getString((CommandContext)context, (String)"matrix"), DoubleArgumentType.getDouble((CommandContext)context, (String)"dpb"), Speed3ArgumentType.getSpeed3((CommandContext<CommandSourceStack>)context, "speed"), IntegerArgumentType.getInteger((CommandContext)context, (String)"age"), null, 1.0, null))).then(((RequiredArgumentBuilder)Commands.argument((String)"speedExpression", (ArgumentType)SuggestStringArgumentType.argument("null", "\"vy=0.1\"", "\"(vx,vy,vz)=((random(),random(),random())-0.5)*t/100\"")).executes(context -> ImageMatrixCommand.execute((CommandContext<CommandSourceStack>)context, ParticleArgument.getParticle((CommandContext)context, (String)"name"), Vec3Argument.getVec3((CommandContext)context, (String)"pos"), StringArgumentType.getString((CommandContext)context, (String)"path"), DoubleArgumentType.getDouble((CommandContext)context, (String)"scaling"), StringArgumentType.getString((CommandContext)context, (String)"matrix"), DoubleArgumentType.getDouble((CommandContext)context, (String)"dpb"), Speed3ArgumentType.getSpeed3((CommandContext<CommandSourceStack>)context, "speed"), IntegerArgumentType.getInteger((CommandContext)context, (String)"age"), StringArgumentType.getString((CommandContext)context, (String)"speedExpression"), 1.0, null))).then(((RequiredArgumentBuilder)Commands.argument((String)"speedStep", (ArgumentType)SuggestDoubleArgumentType.doubleArg(Math.ulp(0.0), Double.MAX_VALUE, 1.0)).executes(context -> ImageMatrixCommand.execute((CommandContext<CommandSourceStack>)context, ParticleArgument.getParticle((CommandContext)context, (String)"name"), Vec3Argument.getVec3((CommandContext)context, (String)"pos"), StringArgumentType.getString((CommandContext)context, (String)"path"), DoubleArgumentType.getDouble((CommandContext)context, (String)"scaling"), StringArgumentType.getString((CommandContext)context, (String)"matrix"), DoubleArgumentType.getDouble((CommandContext)context, (String)"dpb"), Speed3ArgumentType.getSpeed3((CommandContext<CommandSourceStack>)context, "speed"), IntegerArgumentType.getInteger((CommandContext)context, (String)"age"), StringArgumentType.getString((CommandContext)context, (String)"speedExpression"), DoubleArgumentType.getDouble((CommandContext)context, (String)"speedStep"), null))).then(Commands.argument((String)"group", (ArgumentType)SuggestStringArgumentType.argument("null")).executes(context -> ImageMatrixCommand.execute((CommandContext<CommandSourceStack>)context, ParticleArgument.getParticle((CommandContext)context, (String)"name"), Vec3Argument.getVec3((CommandContext)context, (String)"pos"), StringArgumentType.getString((CommandContext)context, (String)"path"), DoubleArgumentType.getDouble((CommandContext)context, (String)"scaling"), StringArgumentType.getString((CommandContext)context, (String)"matrix"), DoubleArgumentType.getDouble((CommandContext)context, (String)"dpb"), Speed3ArgumentType.getSpeed3((CommandContext<CommandSourceStack>)context, "speed"), IntegerArgumentType.getInteger((CommandContext)context, (String)"age"), StringArgumentType.getString((CommandContext)context, (String)"speedExpression"), DoubleArgumentType.getDouble((CommandContext)context, (String)"speedStep"), StringArgumentType.getString((CommandContext)context, (String)"group")))))))))))))));
    }

    private static int execute(CommandContext<CommandSourceStack> context, ParticleOptions effect, Vec3 pos, String path, double scaling, String matrixStr, double dpb, Vec3 speed, int age, String speedExpression, double speedStep, String group) {
        PacketDistributor.sendToPlayersInDimension((ServerLevel)((CommandSourceStack)context.getSource()).getLevel(), (CustomPacketPayload)new ImageMatrixPayload(effect, pos, path, scaling, matrixStr, dpb, speed, age, speedExpression, speedStep, group), (CustomPacketPayload[])new CustomPacketPayload[0]);
        return 1;
    }
}

