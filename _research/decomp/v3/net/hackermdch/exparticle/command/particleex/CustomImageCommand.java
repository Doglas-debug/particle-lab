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
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import net.hackermdch.exparticle.command.argument.FileArgumentType;
import net.hackermdch.exparticle.command.argument.FlipArgumentType;
import net.hackermdch.exparticle.command.argument.RotateArgumentType;
import net.hackermdch.exparticle.command.argument.SuggestDoubleArgumentType;
import net.hackermdch.exparticle.command.argument.SuggestStringArgumentType;
import net.hackermdch.exparticle.network.CustomImagePayload;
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

public class CustomImageCommand {
    private static final MethodHandle constructor;

    public static void register(LiteralArgumentBuilder<CommandSourceStack> parent, CommandBuildContext ctx) {
        parent.then(Commands.literal((String)"custom-image").then(Commands.argument((String)"name", (ArgumentType)ParticleArgument.particle((CommandBuildContext)ctx)).then(Commands.argument((String)"pos", (ArgumentType)Vec3Argument.vec3()).then(Commands.argument((String)"path", (ArgumentType)FileArgumentType.file(ImageUtil.IMAGE_DIR)).then(Commands.argument((String)"scaling", (ArgumentType)SuggestDoubleArgumentType.doubleArg(0.0, Double.MAX_VALUE, 0.1)).then(Commands.argument((String)"xRotate", (ArgumentType)RotateArgumentType.rotate()).then(Commands.argument((String)"yRotate", (ArgumentType)RotateArgumentType.rotate()).then(Commands.argument((String)"zRotate", (ArgumentType)RotateArgumentType.rotate()).then(Commands.argument((String)"flip", (ArgumentType)FlipArgumentType.flip()).then(((RequiredArgumentBuilder)Commands.argument((String)"dpb", (ArgumentType)SuggestDoubleArgumentType.doubleArg(0.0, Double.MAX_VALUE, 10.0)).executes(CustomImageCommand.execute(false, false, false, false))).then(((RequiredArgumentBuilder)Commands.argument((String)"attr", (ArgumentType)SuggestStringArgumentType.argument("null", "\"size=0.75\"")).executes(CustomImageCommand.execute(true, false, false, false))).then(((RequiredArgumentBuilder)Commands.argument((String)"speedExpression", (ArgumentType)SuggestStringArgumentType.argument("null", "\"vy=0.1\"")).executes(CustomImageCommand.execute(true, true, false, false))).then(((RequiredArgumentBuilder)Commands.argument((String)"speedStep", (ArgumentType)SuggestDoubleArgumentType.doubleArg(Math.ulp(0.0), Double.MAX_VALUE, 1.0)).executes(CustomImageCommand.execute(true, true, true, false))).then(Commands.argument((String)"group", (ArgumentType)SuggestStringArgumentType.argument("null")).executes(CustomImageCommand.execute(true, true, true, true))))))))))))))));
    }

    static CustomPacketPayload payload(CommandContext<CommandSourceStack> context, boolean a, boolean b, boolean c, boolean d, MethodHandle constructor) throws Throwable {
        String group;
        ParticleOptions effect = ParticleArgument.getParticle(context, (String)"name");
        Vec3 pos = Vec3Argument.getVec3(context, (String)"pos");
        String path = StringArgumentType.getString(context, (String)"path");
        double scaling = DoubleArgumentType.getDouble(context, (String)"scaling");
        int xRotate = RotateArgumentType.getRotate(context, "xRotate");
        int yRotate = RotateArgumentType.getRotate(context, "yRotate");
        int zRotate = RotateArgumentType.getRotate(context, "zRotate");
        int flip = FlipArgumentType.getFlip(context, "flip");
        double dpb = DoubleArgumentType.getDouble(context, (String)"dpb");
        String attrExpression = a ? StringArgumentType.getString(context, (String)"attr") : null;
        String speedExpression = b ? StringArgumentType.getString(context, (String)"speedExpression") : null;
        double speedStep = c ? DoubleArgumentType.getDouble(context, (String)"speedStep") : 1.0;
        String string = group = d ? StringArgumentType.getString(context, (String)"group") : null;
        if (flip == 2) {
            zRotate += 2;
        }
        return constructor.invoke(effect, pos, path, scaling, xRotate, yRotate, zRotate, flip, dpb, attrExpression, speedExpression, speedStep, group);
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
            constructor = MethodHandles.lookup().unreflectConstructor(CustomImagePayload.class.getConstructors()[0]);
        }
        catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        }
    }
}

