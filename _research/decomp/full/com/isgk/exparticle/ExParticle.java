/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.brigadier.CommandDispatcher
 *  net.fabricmc.api.ModInitializer
 *  net.fabricmc.fabric.api.command.v1.CommandRegistrationCallback
 *  net.minecraft.class_2168
 */
package com.isgk.exparticle;

import com.isgk.exparticle.ExParticleConfig;
import com.isgk.exparticle.command.ParticleExCommand;
import com.mojang.brigadier.CommandDispatcher;
import java.io.IOException;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v1.CommandRegistrationCallback;
import net.minecraft.class_2168;

public class ExParticle
implements ModInitializer {
    public void onInitialize() {
        try {
            ExParticleConfig.init();
        }
        catch (IOException e) {
            e.printStackTrace();
        }
        CommandRegistrationCallback.EVENT.register((dispatcher, dedicated) -> ParticleExCommand.register((CommandDispatcher<class_2168>)dispatcher));
    }
}

