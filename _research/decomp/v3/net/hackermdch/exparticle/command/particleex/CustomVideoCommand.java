/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.brigadier.Command
 *  com.mojang.brigadier.arguments.ArgumentType
 *  com.mojang.brigadier.builder.LiteralArgumentBuilder
 *  com.mojang.brigadier.builder.RequiredArgumentBuilder
 *  com.mojang.brigadier.context.CommandContext
 *  net.minecraft.commands.CommandBuildContext
 *  net.minecraft.commands.CommandSourceStack
 *  net.minecraft.commands.Commands
 *  net.minecraft.commands.arguments.ParticleArgument
 *  net.minecraft.commands.arguments.coordinates.Vec3Argument
 *  net.minecraft.network.protocol.common.custom.CustomPacketPayload
 *  net.minecraft.server.level.ServerLevel
 *  net.neoforged.neoforge.network.PacketDistributor
 */
package net.hackermdch.exparticle.command.particleex;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import net.hackermdch.exparticle.command.argument.FileArgumentType;
import net.hackermdch.exparticle.command.argument.FlipArgumentType;
import net.hackermdch.exparticle.command.argument.RotateArgumentType;
import net.hackermdch.exparticle.command.argument.SuggestDoubleArgumentType;
import net.hackermdch.exparticle.command.argument.SuggestStringArgumentType;
import net.hackermdch.exparticle.command.particleex.CustomImageCommand;
import net.hackermdch.exparticle.network.CustomVideoPayload;
import net.hackermdch.exparticle.util.VideoUtil;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ParticleArgument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.network.PacketDistributor;

public class CustomVideoCommand {
    private static final MethodHandle constructor;

    public static void register(LiteralArgumentBuilder<CommandSourceStack> parent, CommandBuildContext ctx) {
        parent.then(Commands.literal((String)"custom-video").then(Commands.argument((String)"name", (ArgumentType)ParticleArgument.particle((CommandBuildContext)ctx)).then(Commands.argument((String)"pos", (ArgumentType)Vec3Argument.vec3()).then(Commands.argument((String)"path", (ArgumentType)FileArgumentType.file(VideoUtil.VIDEO_DIR)).then(Commands.argument((String)"scaling", (ArgumentType)SuggestDoubleArgumentType.doubleArg(0.0, Double.MAX_VALUE, 0.1)).then(Commands.argument((String)"xRotate", (ArgumentType)RotateArgumentType.rotate()).then(Commands.argument((String)"yRotate", (ArgumentType)RotateArgumentType.rotate()).then(Commands.argument((String)"zRotate", (ArgumentType)RotateArgumentType.rotate()).then(Commands.argument((String)"flip", (ArgumentType)FlipArgumentType.flip()).then(((RequiredArgumentBuilder)Commands.argument((String)"dpb", (ArgumentType)SuggestDoubleArgumentType.doubleArg(0.0, Double.MAX_VALUE, 10.0)).executes(CustomVideoCommand.execute(false, false, false, false))).then(((RequiredArgumentBuilder)Commands.argument((String)"attr", (ArgumentType)SuggestStringArgumentType.argument("null", "\"size=0.75; age=-1\"")).executes(CustomVideoCommand.execute(true, false, false, false))).then(((RequiredArgumentBuilder)Commands.argument((String)"speedExpression", (ArgumentType)SuggestStringArgumentType.argument("null", "\"vy=0.1\"")).executes(CustomVideoCommand.execute(true, true, false, false))).then(((RequiredArgumentBuilder)Commands.argument((String)"speedStep", (ArgumentType)SuggestDoubleArgumentType.doubleArg(Math.ulp(0.0), Double.MAX_VALUE, 1.0)).executes(CustomVideoCommand.execute(true, true, true, false))).then(Commands.argument((String)"group", (ArgumentType)SuggestStringArgumentType.argument("null")).executes(CustomVideoCommand.execute(true, true, true, true))))))))))))))));
    }

    private static Command<CommandSourceStack> execute(boolean a, boolean b, boolean c, boolean d) {
        return context -> {
            try {
                PacketDistributor.sendToPlayersInDimension((ServerLevel)((CommandSourceStack)context.getSource()).getLevel(), (CustomPacketPayload)CustomImageCommand.payload((CommandContext<CommandSourceStack>)context, a, b, c, d, constructor), (CustomPacketPayload[])new CustomPacketPayload[0]);
            }
            catch (Throwable e) {
                throw new RuntimeException(e);
            }
            return 1;
        };
    }

    static {
        try {
            constructor = MethodHandles.lookup().unreflectConstructor(CustomVideoPayload.class.getConstructors()[0]);
        }
        catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        }
    }
}

