/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.brigadier.Command
 *  com.mojang.brigadier.arguments.ArgumentType
 *  com.mojang.brigadier.arguments.DoubleArgumentType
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

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.hackermdch.exparticle.command.argument.FileArgumentType;
import net.hackermdch.exparticle.command.argument.SuggestDoubleArgumentType;
import net.hackermdch.exparticle.command.argument.SuggestStringArgumentType;
import net.hackermdch.exparticle.network.CustomVideoMatrixPayload;
import net.hackermdch.exparticle.util.VideoUtil;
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

public class CustomVideoMatrixCommand {
    public static void register(LiteralArgumentBuilder<CommandSourceStack> parent, CommandBuildContext ctx) {
        parent.then(Commands.literal((String)"custom-video-matrix").then(Commands.argument((String)"name", (ArgumentType)ParticleArgument.particle((CommandBuildContext)ctx)).then(Commands.argument((String)"pos", (ArgumentType)Vec3Argument.vec3()).then(Commands.argument((String)"path", (ArgumentType)FileArgumentType.file(VideoUtil.VIDEO_DIR)).then(Commands.argument((String)"scaling", (ArgumentType)SuggestDoubleArgumentType.doubleArg(0.0, Double.MAX_VALUE, 0.1)).then(Commands.argument((String)"matrix", (ArgumentType)SuggestStringArgumentType.argument("E3", "E4", "\"(1,0,0,0,,0,1,0,0,,0,0,1,-100,,0,0,0,1)\"")).then(((RequiredArgumentBuilder)Commands.argument((String)"dpb", (ArgumentType)SuggestDoubleArgumentType.doubleArg(0.0, Double.MAX_VALUE, 10.0)).executes(CustomVideoMatrixCommand.execute(false, false, false))).then(((RequiredArgumentBuilder)Commands.argument((String)"attr", (ArgumentType)SuggestStringArgumentType.argument("null", "\"size=0.75; age=-1\"")).executes(CustomVideoMatrixCommand.execute(true, false, false))).then(((RequiredArgumentBuilder)Commands.argument((String)"speedExpression", (ArgumentType)SuggestStringArgumentType.argument("null", "\"vy=0.1\"")).executes(CustomVideoMatrixCommand.execute(true, true, false))).then(((RequiredArgumentBuilder)Commands.argument((String)"speedStep", (ArgumentType)SuggestDoubleArgumentType.doubleArg(Math.ulp(0.0), Double.MAX_VALUE, 1.0)).executes(CustomVideoMatrixCommand.execute(true, true, true))).then(Commands.argument((String)"group", (ArgumentType)SuggestStringArgumentType.argument("null")).executes(CustomVideoMatrixCommand.execute(true, true, true, true)))))))))))));
    }

    private static Command<CommandSourceStack> execute(boolean ... flags) {
        return context -> {
            ParticleOptions effect = ParticleArgument.getParticle((CommandContext)context, (String)"name");
            Vec3 pos = Vec3Argument.getVec3((CommandContext)context, (String)"pos");
            String path = StringArgumentType.getString((CommandContext)context, (String)"path");
            double scaling = DoubleArgumentType.getDouble((CommandContext)context, (String)"scaling");
            String matrixStr = StringArgumentType.getString((CommandContext)context, (String)"matrix");
            double dpb = DoubleArgumentType.getDouble((CommandContext)context, (String)"dpb");
            String attrExpression = flags.length > 0 && flags[0] ? StringArgumentType.getString((CommandContext)context, (String)"attr") : null;
            String speedExpression = flags.length > 1 && flags[1] ? StringArgumentType.getString((CommandContext)context, (String)"speedExpression") : null;
            double speedStep = flags.length > 2 && flags[2] ? DoubleArgumentType.getDouble((CommandContext)context, (String)"speedStep") : 1.0;
            String group = flags.length > 3 && flags[3] ? StringArgumentType.getString((CommandContext)context, (String)"group") : null;
            PacketDistributor.sendToPlayersInDimension((ServerLevel)((CommandSourceStack)context.getSource()).getLevel(), (CustomPacketPayload)new CustomVideoMatrixPayload(effect, pos, path, scaling, matrixStr, dpb, attrExpression, speedExpression, speedStep, group), (CustomPacketPayload[])new CustomPacketPayload[0]);
            return 1;
        };
    }
}

