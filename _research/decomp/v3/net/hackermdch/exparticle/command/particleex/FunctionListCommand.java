/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.common.collect.ImmutableList
 *  com.google.common.collect.ImmutableList$Builder
 *  com.mojang.brigadier.builder.LiteralArgumentBuilder
 *  com.mojang.brigadier.context.CommandContext
 *  net.minecraft.commands.CommandSourceStack
 *  net.minecraft.commands.Commands
 *  net.minecraft.network.chat.Component
 *  net.minecraft.network.chat.MutableComponent
 *  org.joml.Quaterniond
 */
package net.hackermdch.exparticle.command.particleex;

import com.google.common.collect.ImmutableList;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.lang.reflect.Parameter;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import net.hackermdch.exparticle.util.ExFunctions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.joml.Quaterniond;

public class FunctionListCommand {
    private static final List<Component> functions;

    public static void register(LiteralArgumentBuilder<CommandSourceStack> parent) {
        parent.then(Commands.literal((String)"functions").executes(FunctionListCommand::execute));
    }

    private static int execute(CommandContext<CommandSourceStack> context) {
        for (Component fun : functions) {
            ((CommandSourceStack)context.getSource()).sendSuccess(() -> fun, false);
        }
        return 1;
    }

    static {
        ImmutableList.Builder builder = ImmutableList.builder();
        List<Class<Quaterniond>> allowTypes = List.of(Integer.TYPE, Double.TYPE, int[][].class, double[][].class, Long.TYPE, Quaterniond.class);
        Map<String, String> map = Map.of("arg0", "a", "arg1", "b", "arg2", "c", "arg3", "d", "arg4", "e", "arg5", "f");
        Stream.concat(Arrays.stream(Math.class.getMethods()), Arrays.stream(ExFunctions.class.getMethods())).forEach(m -> {
            if ((m.getModifiers() & 9) != 9 || !allowTypes.contains(m.getReturnType())) {
                return;
            }
            int length = m.getParameterTypes().length;
            MutableComponent com = Component.empty();
            com.append((Component)Component.literal((String)m.getReturnType().getSimpleName()).withColor(12946527));
            com.append(" ");
            com.append((Component)Component.literal((String)m.getName()).withColor(5547979));
            com.append("(");
            for (int i = 0; i < length; ++i) {
                Parameter p = m.getParameters()[i];
                String pn = map.getOrDefault(p.getName(), p.getName());
                Class<?> pt = p.getType();
                if (!allowTypes.contains(pt)) {
                    return;
                }
                String ptn = pt.getSimpleName();
                com.append((Component)Component.literal((String)ptn).withColor(12946527));
                com.append(" ");
                com.append((Component)Component.literal((String)pn).withColor(13073851));
                if (i == length - 1) continue;
                com.append(", ");
            }
            com.append(")");
            builder.add((Object)com);
        });
        functions = builder.build();
    }
}

