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
import net.hackermdch.exparticle.command.argument.Range3ArgumentType;
import net.hackermdch.exparticle.command.argument.SuggestDoubleArgumentType;
import net.hackermdch.exparticle.command.argument.SuggestStringArgumentType;
import net.hackermdch.exparticle.network.CustomConditionalPayload;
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

public class CustomConditionalCommand {
    public static void register(LiteralArgumentBuilder<CommandSourceStack> parent, CommandBuildContext ctx) {
        parent.then(Commands.literal((String)"custom-conditional").then(Commands.argument((String)"name", (ArgumentType)ParticleArgument.particle((CommandBuildContext)ctx)).then(Commands.argument((String)"pos", (ArgumentType)Vec3Argument.vec3()).then(Commands.argument((String)"attr", (ArgumentType)SuggestStringArgumentType.argument("null", "\"vx=1; friction=0.8\"", "\"vx=1; friction=-0.5\"")).then(Commands.argument((String)"range", (ArgumentType)Range3ArgumentType.range3()).then(((RequiredArgumentBuilder)Commands.argument((String)"condition", (ArgumentType)SuggestStringArgumentType.argument("null", "\"y>0.25|y<-0.25\"", "\"dis>0.5&dis<1\"", "\"s1>0&s1<0.5&s2>0&dis<1\"")).executes(CustomConditionalCommand.execute(false, false, false, false))).then(((RequiredArgumentBuilder)Commands.argument((String)"step", (ArgumentType)SuggestDoubleArgumentType.doubleArg(Math.ulp(0.0), Double.MAX_VALUE, 0.1)).executes(CustomConditionalCommand.execute(true, false, false, false))).then(((RequiredArgumentBuilder)Commands.argument((String)"speedExpression", (ArgumentType)SuggestStringArgumentType.argument("null", "\"(vx,vy,vz)=(x,y,z,1)*(rotateDeg(0,10,0)-identity(4))\"")).executes(CustomConditionalCommand.execute(true, true, false, false))).then(((RequiredArgumentBuilder)Commands.argument((String)"speedStep", (ArgumentType)SuggestDoubleArgumentType.doubleArg(Math.ulp(0.0), Double.MAX_VALUE, 1.0)).executes(CustomConditionalCommand.execute(true, true, true, false))).then(Commands.argument((String)"group", (ArgumentType)SuggestStringArgumentType.argument("null")).executes(CustomConditionalCommand.execute(true, true, true, true))))))))))));
    }

    private static Command<CommandSourceStack> execute(boolean a, boolean b, boolean c, boolean d) {
        return context -> {
            ParticleOptions effect = ParticleArgument.getParticle((CommandContext)context, (String)"name");
            Vec3 pos = Vec3Argument.getVec3((CommandContext)context, (String)"pos");
            String attr = StringArgumentType.getString((CommandContext)context, (String)"attr");
            Vec3 range = Range3ArgumentType.getRange3((CommandContext<CommandSourceStack>)context, "range");
            String cond = StringArgumentType.getString((CommandContext)context, (String)"condition");
            double step = a ? DoubleArgumentType.getDouble((CommandContext)context, (String)"step") : 0.1;
            String speedExpression = b ? StringArgumentType.getString((CommandContext)context, (String)"speedExpression") : null;
            double speedStep = c ? DoubleArgumentType.getDouble((CommandContext)context, (String)"speedStep") : 1.0;
            String group = d ? StringArgumentType.getString((CommandContext)context, (String)"group") : null;
            PacketDistributor.sendToPlayersInDimension((ServerLevel)((CommandSourceStack)context.getSource()).getLevel(), (CustomPacketPayload)new CustomConditionalPayload(effect, pos, attr, range, cond, step, speedExpression, speedStep, group), (CustomPacketPayload[])new CustomPacketPayload[0]);
            return 1;
        };
    }
}

