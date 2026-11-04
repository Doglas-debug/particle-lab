/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.brigadier.CommandDispatcher
 *  com.mojang.brigadier.builder.LiteralArgumentBuilder
 *  net.minecraft.commands.CommandBuildContext
 *  net.minecraft.commands.CommandSourceStack
 *  net.minecraft.commands.Commands
 *  net.neoforged.api.distmarker.Dist
 *  net.neoforged.api.distmarker.OnlyIn
 */
package net.hackermdch.exparticle.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.hackermdch.exparticle.command.particleex.ClearCacheCommand;
import net.hackermdch.exparticle.command.particleex.ClearParticleCommand;
import net.hackermdch.exparticle.command.particleex.ConditionalCommand;
import net.hackermdch.exparticle.command.particleex.CustomConditionalCommand;
import net.hackermdch.exparticle.command.particleex.CustomImageCommand;
import net.hackermdch.exparticle.command.particleex.CustomImageMatrixCommand;
import net.hackermdch.exparticle.command.particleex.CustomNormalCommand;
import net.hackermdch.exparticle.command.particleex.CustomParameterCommand;
import net.hackermdch.exparticle.command.particleex.CustomVideoCommand;
import net.hackermdch.exparticle.command.particleex.CustomVideoMatrixCommand;
import net.hackermdch.exparticle.command.particleex.FunctionListCommand;
import net.hackermdch.exparticle.command.particleex.GlobalVariableCommand;
import net.hackermdch.exparticle.command.particleex.GroupCommand;
import net.hackermdch.exparticle.command.particleex.ImageCommand;
import net.hackermdch.exparticle.command.particleex.ImageMatrixCommand;
import net.hackermdch.exparticle.command.particleex.NormalCommand;
import net.hackermdch.exparticle.command.particleex.ParameterCommand;
import net.hackermdch.exparticle.command.particleex.TextCommand;
import net.hackermdch.exparticle.command.particleex.UserFunctionCommand;
import net.hackermdch.exparticle.command.particleex.VideoCommand;
import net.hackermdch.exparticle.command.particleex.VideoMatrixCommand;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

public class ParticleExCommand {
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context) {
        LiteralArgumentBuilder root = (LiteralArgumentBuilder)Commands.literal((String)"particlex").requires(source -> source.hasPermission(2));
        FunctionListCommand.register((LiteralArgumentBuilder<CommandSourceStack>)root);
        ClearParticleCommand.register((LiteralArgumentBuilder<CommandSourceStack>)root);
        ClearCacheCommand.register((LiteralArgumentBuilder<CommandSourceStack>)root);
        NormalCommand.register((LiteralArgumentBuilder<CommandSourceStack>)root, context);
        ConditionalCommand.register((LiteralArgumentBuilder<CommandSourceStack>)root, context);
        ParameterCommand.register((LiteralArgumentBuilder<CommandSourceStack>)root, context);
        ImageCommand.register((LiteralArgumentBuilder<CommandSourceStack>)root, context);
        ImageMatrixCommand.register((LiteralArgumentBuilder<CommandSourceStack>)root, context);
        VideoCommand.register((LiteralArgumentBuilder<CommandSourceStack>)root, context);
        VideoMatrixCommand.register((LiteralArgumentBuilder<CommandSourceStack>)root, context);
        TextCommand.register((LiteralArgumentBuilder<CommandSourceStack>)root, context);
        GroupCommand.register((LiteralArgumentBuilder<CommandSourceStack>)root);
        GlobalVariableCommand.register((LiteralArgumentBuilder<CommandSourceStack>)root);
        UserFunctionCommand.register((LiteralArgumentBuilder<CommandSourceStack>)root);
        CustomNormalCommand.register((LiteralArgumentBuilder<CommandSourceStack>)root, context);
        CustomConditionalCommand.register((LiteralArgumentBuilder<CommandSourceStack>)root, context);
        CustomParameterCommand.register((LiteralArgumentBuilder<CommandSourceStack>)root, context);
        CustomImageCommand.register((LiteralArgumentBuilder<CommandSourceStack>)root, context);
        CustomImageMatrixCommand.register((LiteralArgumentBuilder<CommandSourceStack>)root, context);
        CustomVideoCommand.register((LiteralArgumentBuilder<CommandSourceStack>)root, context);
        CustomVideoMatrixCommand.register((LiteralArgumentBuilder<CommandSourceStack>)root, context);
        dispatcher.register(root);
    }

    @OnlyIn(value=Dist.CLIENT)
    public static void registerClient(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context) {
        LiteralArgumentBuilder root = Commands.literal((String)"particlex");
        GlobalVariableCommand.Client.register((LiteralArgumentBuilder<CommandSourceStack>)root);
        UserFunctionCommand.Client.register((LiteralArgumentBuilder<CommandSourceStack>)root);
        dispatcher.register(root);
    }
}

