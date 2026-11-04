/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.brigadier.Command
 *  com.mojang.brigadier.arguments.ArgumentType
 *  com.mojang.brigadier.arguments.DoubleArgumentType
 *  com.mojang.brigadier.arguments.IntegerArgumentType
 *  com.mojang.brigadier.arguments.StringArgumentType
 *  com.mojang.brigadier.builder.ArgumentBuilder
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
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.hackermdch.exparticle.command.argument.SuggestDoubleArgumentType;
import net.hackermdch.exparticle.command.argument.SuggestIntegerArgumentType;
import net.hackermdch.exparticle.command.argument.SuggestStringArgumentType;
import net.hackermdch.exparticle.network.CustomParameterPayload;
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

public class CustomParameterCommand {
    public static void register(LiteralArgumentBuilder<CommandSourceStack> parent, CommandBuildContext ctx) {
        LiteralArgumentBuilder customNode = Commands.literal((String)"custom-parameter");
        customNode.then(CustomParameterCommand.buildMode("normal", false, false, ctx));
        customNode.then(CustomParameterCommand.buildMode("polar", true, false, ctx));
        customNode.then(CustomParameterCommand.buildMode("tick", false, true, ctx));
        customNode.then(CustomParameterCommand.buildMode("tick-polar", true, true, ctx));
        parent.then((ArgumentBuilder)customNode);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildMode(String literal, boolean polar, boolean tick, CommandBuildContext ctx) {
        return (LiteralArgumentBuilder)Commands.literal((String)literal).then(Commands.argument((String)"name", (ArgumentType)ParticleArgument.particle((CommandBuildContext)ctx)).then(Commands.argument((String)"pos", (ArgumentType)Vec3Argument.vec3()).then(CustomParameterCommand.buildMainChain(polar, tick))));
    }

    private static ArgumentBuilder<CommandSourceStack, ?> buildMainChain(boolean polar, boolean tick) {
        return Commands.argument((String)"begin", (ArgumentType)SuggestDoubleArgumentType.doubleArg(-1.7976931348623157E308, Double.MAX_VALUE, -10.0)).then(Commands.argument((String)"end", (ArgumentType)SuggestDoubleArgumentType.doubleArg(-1.7976931348623157E308, Double.MAX_VALUE, 10.0)).then(((RequiredArgumentBuilder)Commands.argument((String)"expression", (ArgumentType)SuggestStringArgumentType.argument("null", "\"x,y=t,sin(t); size=cos(t)+1\"", "\"vx=sin(t); vy=cos(t)\"")).executes(CustomParameterCommand.createExecuteCommand(polar, tick, false, false, false))).then(((RequiredArgumentBuilder)Commands.argument((String)"step", (ArgumentType)SuggestDoubleArgumentType.doubleArg(Math.ulp(0.0), Double.MAX_VALUE, 0.1)).executes(CustomParameterCommand.createExecuteCommand(polar, tick, true, false, false))).then(CustomParameterCommand.buildOptionalChain(polar, tick)))));
    }

    private static ArgumentBuilder<CommandSourceStack, ?> buildOptionalChain(boolean polar, boolean tick) {
        ArgumentBuilder chain = tick ? ((RequiredArgumentBuilder)Commands.argument((String)"cpt", (ArgumentType)SuggestIntegerArgumentType.integer(1, Integer.MAX_VALUE, 10)).executes(CustomParameterCommand.createExecuteCommand(polar, tick, true, true, false))).then(CustomParameterCommand.buildSpeedChain(polar, tick)) : CustomParameterCommand.buildSpeedChain(polar, tick);
        return chain;
    }

    private static ArgumentBuilder<CommandSourceStack, ?> buildSpeedChain(boolean polar, boolean tick) {
        return ((RequiredArgumentBuilder)Commands.argument((String)"speedExpression", (ArgumentType)SuggestStringArgumentType.argument("null", "\"(vx,vy,vz)=(x,y,z,1)*(rotateDeg(0,10,0)-identity(4))\"")).executes(CustomParameterCommand.createExecuteCommand(polar, tick, true, tick, true, false))).then(((RequiredArgumentBuilder)Commands.argument((String)"speedStep", (ArgumentType)SuggestDoubleArgumentType.doubleArg(Math.ulp(0.0), Double.MAX_VALUE, 1.0)).executes(CustomParameterCommand.createExecuteCommand(polar, tick, true, tick, true, true))).then(Commands.argument((String)"group", (ArgumentType)SuggestStringArgumentType.argument("null")).executes(CustomParameterCommand.createExecuteCommand(polar, tick, true, tick, true, true, true))));
    }

    private static Command<CommandSourceStack> createExecuteCommand(boolean polar, boolean tick, boolean ... flags) {
        return context -> {
            double step;
            ParticleOptions effect = ParticleArgument.getParticle((CommandContext)context, (String)"name");
            Vec3 pos = Vec3Argument.getVec3((CommandContext)context, (String)"pos");
            double begin = DoubleArgumentType.getDouble((CommandContext)context, (String)"begin");
            double end = DoubleArgumentType.getDouble((CommandContext)context, (String)"end");
            String expression = StringArgumentType.getString((CommandContext)context, (String)"expression");
            double d = step = flags.length > 0 && flags[0] ? DoubleArgumentType.getDouble((CommandContext)context, (String)"step") : 0.1;
            int cpt = flags.length > 1 && flags[1] ? IntegerArgumentType.getInteger((CommandContext)context, (String)"cpt") : (tick ? 10 : 0);
            String speedExpression = flags.length > 2 && flags[2] ? StringArgumentType.getString((CommandContext)context, (String)"speedExpression") : null;
            double speedStep = flags.length > 3 && flags[3] ? DoubleArgumentType.getDouble((CommandContext)context, (String)"speedStep") : 1.0;
            String group = flags.length > 4 && flags[4] ? StringArgumentType.getString((CommandContext)context, (String)"group") : null;
            PacketDistributor.sendToPlayersInDimension((ServerLevel)((CommandSourceStack)context.getSource()).getLevel(), (CustomPacketPayload)new CustomParameterPayload(polar, tick, effect, pos, begin, end, expression, step, cpt, speedExpression, speedStep, group), (CustomPacketPayload[])new CustomPacketPayload[0]);
            return 1;
        };
    }
}

