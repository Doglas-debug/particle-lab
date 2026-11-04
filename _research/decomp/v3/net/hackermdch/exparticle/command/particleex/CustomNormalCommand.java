/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.brigadier.Command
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

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.hackermdch.exparticle.command.argument.Range3ArgumentType;
import net.hackermdch.exparticle.command.argument.SuggestDoubleArgumentType;
import net.hackermdch.exparticle.command.argument.SuggestIntegerArgumentType;
import net.hackermdch.exparticle.command.argument.SuggestStringArgumentType;
import net.hackermdch.exparticle.network.CustomNormalPayload;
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

public class CustomNormalCommand {
    public static void register(LiteralArgumentBuilder<CommandSourceStack> parent, CommandBuildContext ctx) {
        parent.then(Commands.literal((String)"custom-normal").then(Commands.argument((String)"name", (ArgumentType)ParticleArgument.particle((CommandBuildContext)ctx)).then(Commands.argument((String)"pos", (ArgumentType)Vec3Argument.vec3()).then(Commands.argument((String)"attr", (ArgumentType)SuggestStringArgumentType.argument("null", "\"size=1; cr,cg,cb,alpha=1,1,1,1; age=100\"")).then(Commands.argument((String)"range", (ArgumentType)Range3ArgumentType.range3()).then(((RequiredArgumentBuilder)Commands.argument((String)"count", (ArgumentType)SuggestIntegerArgumentType.integer(0, Integer.MAX_VALUE, 1)).executes(CustomNormalCommand.execute(false, false, false))).then(((RequiredArgumentBuilder)Commands.argument((String)"speedExpression", (ArgumentType)SuggestStringArgumentType.argument("null", "\"vy=0.1\"")).executes(CustomNormalCommand.execute(true, false, false))).then(((RequiredArgumentBuilder)Commands.argument((String)"speedStep", (ArgumentType)SuggestDoubleArgumentType.doubleArg(Math.ulp(0.0), Double.MAX_VALUE, 1.0)).executes(CustomNormalCommand.execute(true, true, false))).then(Commands.argument((String)"group", (ArgumentType)SuggestStringArgumentType.argument("null")).executes(CustomNormalCommand.execute(true, true, true)))))))))));
    }

    private static Command<CommandSourceStack> execute(boolean ... flags) {
        return context -> {
            ParticleOptions effect = ParticleArgument.getParticle((CommandContext)context, (String)"name");
            Vec3 pos = Vec3Argument.getVec3((CommandContext)context, (String)"pos");
            String attrExpression = StringArgumentType.getString((CommandContext)context, (String)"attr");
            Vec3 range = Range3ArgumentType.getRange3((CommandContext<CommandSourceStack>)context, "range");
            int count = IntegerArgumentType.getInteger((CommandContext)context, (String)"count");
            String speedExpression = flags.length > 0 && flags[0] ? StringArgumentType.getString((CommandContext)context, (String)"speedExpression") : null;
            double speedStep = flags.length > 1 && flags[1] ? DoubleArgumentType.getDouble((CommandContext)context, (String)"speedStep") : 1.0;
            String group = flags.length > 2 && flags[2] ? StringArgumentType.getString((CommandContext)context, (String)"group") : null;
            PacketDistributor.sendToPlayersInDimension((ServerLevel)((CommandSourceStack)context.getSource()).getLevel(), (CustomPacketPayload)new CustomNormalPayload(effect, pos, attrExpression, range, count, speedExpression, speedStep, group), (CustomPacketPayload[])new CustomPacketPayload[0]);
            return 1;
        };
    }
}

