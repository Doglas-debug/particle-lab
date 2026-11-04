/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  cpw.mods.cl.JarModuleFinder
 *  cpw.mods.cl.ModuleClassLoader
 *  cpw.mods.jarhandling.JarContents
 *  cpw.mods.jarhandling.SecureJar
 *  cpw.mods.modlauncher.Launcher
 *  net.neoforged.api.distmarker.Dist
 *  net.neoforged.bus.api.SubscribeEvent
 *  net.neoforged.fml.common.EventBusSubscriber
 *  net.neoforged.fml.event.lifecycle.FMLClientSetupEvent
 *  org.bytedeco.javacv.FFmpegFrameGrabber
 */
package net.hackermdch.exparticle;

import cpw.mods.cl.JarModuleFinder;
import cpw.mods.cl.ModuleClassLoader;
import cpw.mods.jarhandling.JarContents;
import cpw.mods.jarhandling.SecureJar;
import cpw.mods.modlauncher.Launcher;
import java.lang.invoke.MethodHandles;
import java.lang.module.Configuration;
import java.lang.module.ModuleFinder;
import java.lang.module.ModuleReference;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.FileAttribute;
import java.util.List;
import java.util.Map;
import net.hackermdch.exparticle.ExParticle;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import org.bytedeco.javacv.FFmpegFrameGrabber;

@EventBusSubscriber(modid="exparticle", value={Dist.CLIENT})
public class ExParticleClient {
    private static boolean hasJavaCV = true;

    public static boolean hasJavaCV() {
        return hasJavaCV;
    }

    @SubscribeEvent
    private static void init(FMLClientSetupEvent event) {
        try {
            Path path = Paths.get("./javacv", new String[0]);
            if (Files.exists(path, new LinkOption[0]) && !Files.isDirectory(path, new LinkOption[0])) {
                Files.delete(path);
            }
            if (!Files.exists(path, new LinkOption[0])) {
                Files.createDirectory(path, new FileAttribute[0]);
            }
            ModuleFinder finder = ModuleFinder.of(path);
            List<Path> all = finder.findAll().stream().map(ModuleReference::location).map(u -> Path.of((URI)u.orElseThrow())).toList();
            List<SecureJar> jars = all.stream().map(JarContents::of).map(SecureJar::from).toList();
            ModuleLayer bootstrap = Launcher.class.getModule().getLayer();
            ModuleClassLoader bootstrapMl = (ModuleClassLoader)Launcher.class.getClassLoader();
            Configuration config = bootstrap.configuration().resolveAndBind((ModuleFinder)JarModuleFinder.of((SecureJar[])((SecureJar[])jars.toArray(SecureJar[]::new))), ModuleFinder.ofSystem(), jars.stream().map(SecureJar::name).toList());
            ModuleClassLoader ml = new ModuleClassLoader("LIBRARIES", config, List.of(bootstrap));
            Map loaders = ExParticle.parentLoaders.get(bootstrapMl);
            Map packages = ExParticle.packageLookup.get(ml);
            for (String n : packages.keySet()) {
                loaders.put(n, ml);
            }
            MethodHandles.lookup().ensureInitialized(FFmpegFrameGrabber.class);
        }
        catch (Throwable e) {
            hasJavaCV = false;
            ExParticle.LOGGER.warn("Failed to load JavaCV, video feature has been disabled", e);
        }
    }
}

