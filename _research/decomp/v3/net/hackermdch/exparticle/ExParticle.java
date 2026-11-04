/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.brigadier.CommandDispatcher
 *  cpw.mods.cl.ModuleClassLoader
 *  net.minecraft.commands.CommandSourceStack
 *  net.neoforged.bus.api.IEventBus
 *  net.neoforged.fml.common.Mod
 *  net.neoforged.neoforge.client.event.RegisterClientCommandsEvent
 *  net.neoforged.neoforge.common.NeoForge
 *  net.neoforged.neoforge.event.RegisterCommandsEvent
 *  org.apache.logging.log4j.LogManager
 *  org.apache.logging.log4j.Logger
 */
package net.hackermdch.exparticle;

import com.mojang.brigadier.CommandDispatcher;
import cpw.mods.cl.ModuleClassLoader;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Field;
import java.util.Map;
import net.hackermdch.exparticle.ExParticleConfig;
import net.hackermdch.exparticle.command.ParticleExCommand;
import net.hackermdch.exparticle.command.argument.CustomArgumentTypes;
import net.hackermdch.exparticle.network.Networking;
import net.hackermdch.exparticle.util.ParticleUtil;
import net.minecraft.commands.CommandSourceStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import sun.misc.Unsafe;

@Mod(value="exparticle")
public class ExParticle {
    public static final String MOD_ID = "exparticle";
    public static final Logger LOGGER = LogManager.getLogger();
    static VarHandle packageLookup;
    static VarHandle parentLoaders;

    public ExParticle(IEventBus modBus) {
        try {
            Field unsafeF = Unsafe.class.getDeclaredField("theUnsafe");
            unsafeF.setAccessible(true);
            Unsafe unsafe = (Unsafe)unsafeF.get(null);
            MethodHandles.lookup().ensureInitialized(MethodHandles.Lookup.class);
            Field field = MethodHandles.Lookup.class.getDeclaredField("IMPL_LOOKUP");
            MethodHandles.Lookup lookup = (MethodHandles.Lookup)unsafe.getObject(unsafe.staticFieldBase(field), unsafe.staticFieldOffset(field));
            packageLookup = lookup.findVarHandle(ModuleClassLoader.class, "packageLookup", Map.class);
            parentLoaders = lookup.findVarHandle(ModuleClassLoader.class, "parentLoaders", Map.class);
            ExParticleConfig.init();
        }
        catch (Throwable e) {
            throw new RuntimeException(e);
        }
        Networking.register(modBus);
        CustomArgumentTypes.register(modBus);
        NeoForge.EVENT_BUS.addListener(ExParticle::registerCommands);
        NeoForge.EVENT_BUS.addListener(ExParticle::registerClientCommands);
        NeoForge.EVENT_BUS.addListener(ParticleUtil::onStartClientTick);
        NeoForge.EVENT_BUS.addListener(ParticleUtil::onEndClientTick);
    }

    private static void registerCommands(RegisterCommandsEvent event) {
        ParticleExCommand.register((CommandDispatcher<CommandSourceStack>)event.getDispatcher(), event.getBuildContext());
    }

    private static void registerClientCommands(RegisterClientCommandsEvent event) {
        ParticleExCommand.registerClient((CommandDispatcher<CommandSourceStack>)event.getDispatcher(), event.getBuildContext());
    }
}

