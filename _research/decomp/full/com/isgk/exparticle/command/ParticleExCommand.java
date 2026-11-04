/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.brigadier.CommandDispatcher
 *  com.mojang.brigadier.builder.LiteralArgumentBuilder
 *  net.minecraft.class_2168
 *  net.minecraft.class_2170
 */
package com.isgk.exparticle.command;

import com.isgk.exparticle.command.particleex.ClearCacheCommand;
import com.isgk.exparticle.command.particleex.ClearParticleCommand;
import com.isgk.exparticle.command.particleex.ConditionalCommand;
import com.isgk.exparticle.command.particleex.FunctionListCommand;
import com.isgk.exparticle.command.particleex.GroupCommand;
import com.isgk.exparticle.command.particleex.ImageCommand;
import com.isgk.exparticle.command.particleex.ImageMatrixCommand;
import com.isgk.exparticle.command.particleex.NormalCommand;
import com.isgk.exparticle.command.particleex.ParameterCommand;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.class_2168;
import net.minecraft.class_2170;

public class ParticleExCommand {
    public static void register(CommandDispatcher<class_2168> dispatcher) {
        LiteralArgumentBuilder rootCommand = (LiteralArgumentBuilder)class_2170.method_9247((String)"particleex").requires(source -> source.method_9259(2));
        FunctionListCommand.register((LiteralArgumentBuilder<class_2168>)rootCommand);
        ClearParticleCommand.register((LiteralArgumentBuilder<class_2168>)rootCommand);
        ClearCacheCommand.register((LiteralArgumentBuilder<class_2168>)rootCommand);
        NormalCommand.register((LiteralArgumentBuilder<class_2168>)rootCommand);
        ConditionalCommand.register((LiteralArgumentBuilder<class_2168>)rootCommand);
        ParameterCommand.register((LiteralArgumentBuilder<class_2168>)rootCommand);
        ImageCommand.register((LiteralArgumentBuilder<class_2168>)rootCommand);
        ImageMatrixCommand.register((LiteralArgumentBuilder<class_2168>)rootCommand);
        GroupCommand.register((LiteralArgumentBuilder<class_2168>)rootCommand);
        dispatcher.register(rootCommand);
    }
}

