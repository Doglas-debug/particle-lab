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

/**
 * 图像模式的旋转角：命令行写角度（必须是 90 的整数倍），解析成「转了几个 90 度」。
 *
 * <p>归一成四分之一圈，是因为下游的旋转矩阵按 {@code n % 4} 查 {@code dCos/dSin} 的表 ——
 * 矩阵元素永远是 0 或 ±1，不需要三角函数。上游 {@code RotateArgumentType} 同样处理。
 */
public final class RotateArgumentType implements ArgumentType<Integer> {
    private static final SimpleCommandExceptionType INVALID = new SimpleCommandExceptionType(
            Component.translatable("argument.rotate.invalid"));
    private static final Collection<String> EXAMPLES = Arrays.asList("0", "90", "180", "270");

    private RotateArgumentType() {
    }

    public static RotateArgumentType rotate() {
        return new RotateArgumentType();
    }

    public static int getRotate(CommandContext<?> context, String name) {
        return context.getArgument(name, Integer.class);
    }

    @Override
    public Integer parse(StringReader reader) throws CommandSyntaxException {
        int start = reader.getCursor();
        int degrees = reader.readInt();
        if (degrees % 90 != 0) {
            reader.setCursor(start);
            throw INVALID.createWithContext(reader);
        }
        return degrees / 90;
    }

    @Override
    public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
        return SharedSuggestionProvider.suggest(EXAMPLES, builder);
    }

    @Override
    public Collection<String> getExamples() {
        return EXAMPLES;
    }
}
