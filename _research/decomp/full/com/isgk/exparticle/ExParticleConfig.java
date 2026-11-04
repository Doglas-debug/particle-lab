/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.gson.Gson
 *  net.fabricmc.loader.api.FabricLoader
 */
package com.isgk.exparticle;

import com.google.gson.Gson;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttribute;
import net.fabricmc.loader.api.FabricLoader;

public class ExParticleConfig {
    public static ConfigData config = new ConfigData();

    public static void init() throws IOException {
        Gson gson = new Gson();
        Files.createDirectories(FabricLoader.getInstance().getConfigDir(), new FileAttribute[0]);
        Path file = FabricLoader.getInstance().getConfigDir().resolve("exparticle.json");
        if (!Files.exists(file, new LinkOption[0])) {
            try (BufferedWriter writer = Files.newBufferedWriter(file, new OpenOption[0]);){
                gson.toJson((Object)config, (Appendable)writer);
            }
        }
        try (BufferedReader reader = Files.newBufferedReader(file);){
            config = (ConfigData)gson.fromJson((Reader)reader, ConfigData.class);
        }
    }

    public static class ConfigData {
        public int maxParticleCount = 65536;
        public int maxParticleTickMillis = 1000;
    }
}

