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
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;

/**
 * 只接受固定选项的字符串参数（flip、group change 的 type）。
 *
 * <p>写成通用类而不是两个小类：它们的行为完全相同，只是选项表不同。
 * 原版模组把它们拆成 {@code FlipArgumentType} 与 {@code GroupChangeTypeArgumentType}，
 * 是因为两者要返回不同的枚举；这里返回 {@code String}，调用方 switch 即可。
 */
public final class EnumArgumentType implements ArgumentType<String> {
    private final List<String> choices;
    private final Collection<String> examples;
    private final SimpleCommandExceptionType invalid;

    private EnumArgumentType(String errorKey, List<String> choices) {
        this.choices = List.copyOf(choices);
        this.examples = Arrays.asList(this.choices.get(0));
        this.invalid = new SimpleCommandExceptionType(Component.translatable(errorKey));
    }

    /** 图像模式的水平翻转：{@code not} = 不翻转，{@code horizontally} = 左右翻，{@code vertical} = 上下翻。 */
    public static EnumArgumentType flip() {
        return new EnumArgumentType("argument.flip.invalid", List.of("not", "horizontally", "vertical"));
    }

    /** {@code particleex group change} 的改动类型。 */
    public static EnumArgumentType groupChangeType() {
        return new EnumArgumentType("argument.group.change.type.invalid",
                List.of("parameter", "speedexpression"));
    }

    public static String get(CommandContext<?> context, String name) {
        return context.getArgument(name, String.class);
    }

    @Override
    public String parse(StringReader reader) throws CommandSyntaxException {
        int start = reader.getCursor();
        String value = reader.readUnquotedString();
        if (!this.choices.contains(value)) {
            reader.setCursor(start);
            throw this.invalid.createWithContext(reader);
        }
        return value;
    }

    @Override
    public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
        return SharedSuggestionProvider.suggest(this.choices, builder);
    }

    @Override
    public Collection<String> getExamples() {
        return this.examples;
    }
}
