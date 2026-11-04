package com.isgk.pc.client.command.arg;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.util.Arrays;
import java.util.Collection;
import java.util.concurrent.CompletableFuture;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/**
 * 三个 double 组成的向量，空格分隔。速度与范围共用这一个类型，
 * 区别只在解析后的取值范围检查（范围不能为负），检查由调用方做。
 */
public final class Vec3ArgumentType implements ArgumentType<Vec3ArgumentType.Triple> {
    private static final Collection<String> EXAMPLES = Arrays.asList("0 0 0", "0 0.1 0", "1 1 1");
    private static final SimpleCommandExceptionType INCOMPLETE =
            new SimpleCommandExceptionType(Component.translatable("argument.speed3d.incomplete"));

    private final boolean nonNegative;

    private Vec3ArgumentType(boolean nonNegative) {
        this.nonNegative = nonNegative;
    }

    public static Vec3ArgumentType speed3() {
        return new Vec3ArgumentType(false);
    }

    public static Vec3ArgumentType range3() {
        return new Vec3ArgumentType(true);
    }

    public static Triple get(CommandContext<?> context, String name) {
        return context.getArgument(name, Triple.class);
    }

    public static Vec3 getVec(CommandContext<?> context, String name) {
        Triple t = get(context, name);
        return new Vec3(t.x, t.y, t.z);
    }

    @Override
    public Triple parse(StringReader reader) throws CommandSyntaxException {
        int start = reader.getCursor();
        double x = readComponent(reader);
        skipSeparator(reader);
        double y = readComponent(reader);
        skipSeparator(reader);
        double z = readComponent(reader);
        if (reader.getCursor() == start) {
            throw INCOMPLETE.createWithContext(reader);
        }
        if (this.nonNegative && (x < 0.0 || y < 0.0 || z < 0.0)) {
            reader.setCursor(start);
            throw INCOMPLETE.createWithContext(reader);
        }
        return new Triple(x, y, z);
    }

    private static double readComponent(StringReader reader) throws CommandSyntaxException {
        return reader.readDouble();
    }

    /** 组件之间必须恰好一个空格；最后一个组件之后不吃空格（那是 brigadier 的分隔符）。 */
    private static void skipSeparator(StringReader reader) throws CommandSyntaxException {
        if (!reader.canRead() || reader.peek() != ' ') {
            throw INCOMPLETE.createWithContext(reader);
        }
        reader.skip();
    }

    @Override
    public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
        return SharedSuggestionProvider.suggest(EXAMPLES, builder);
    }

    @Override
    public Collection<String> getExamples() {
        return EXAMPLES;
    }

    public record Triple(double x, double y, double z) {
    }
}
