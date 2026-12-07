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
import java.util.function.Supplier;
import net.minecraft.network.chat.Component;

/**
 * 一个「单词」参数：不吞空格，但不限于 ASCII。
 *
 * <p>{@link com.mojang.brigadier.arguments.StringArgumentType#word()} 的解析器只认
 * {@code 0-9A-Za-z_-.+}，中文文件名会在参数位置报「参数后应有空格分隔」——
 * 文件名明明没空格却解析不过。这里按 Brigadier 给引号内字符串的规则走：
 * 一直读到空白为止，其余字符一律接收。语义与 {@code word()} 相同（不跨空格、不需要引号）。
 *
 * <p>补全由调用方给的 {@code supplier} 决定：传 {@code null} 就不补全。
 * 与 {@link FileArgumentType} 的分工是 —— 那个按目录树补全（支持子目录、自动加引号），
 * 这个只补一层扁平的文件名，够用就好。
 */
public final class WordArgumentType implements ArgumentType<String> {
    private static final SimpleCommandExceptionType EMPTY =
            new SimpleCommandExceptionType(Component.literal("要给个名字"));

    private final Supplier<Collection<String>> suggestions;
    private final Collection<String> examples;

    private WordArgumentType(Supplier<Collection<String>> suggestions, Collection<String> examples) {
        this.suggestions = suggestions;
        this.examples = examples;
    }

    /** 不补全的纯单词参数。 */
    public static WordArgumentType word() {
        return new WordArgumentType(null, Arrays.asList("abc"));
    }

    /**
     * 补全 {@code ./particleClouds} 下文件名的单词参数。
     *
     * <p>刻意做成无参工厂：命令规格提取器（{@code tools/extract_cmd_spec.py}）用一个小解释器
     * 求值参数类型工厂调用，遇到 lambda 会解析失败。补全的数据源在 {@link CloudArgument} 里，
     * 这样提取器只需要认识一个零参方法名。
     */
    public static WordArgumentType cloudFiles() {
        return new WordArgumentType(CloudArguments::names, Arrays.asList("cloud.txt"));
    }

    /** 带补全的单词参数；{@code suggestions} 每次补全时现算，目录变了不用重建命令树。 */
    public static WordArgumentType word(Supplier<Collection<String>> suggestions, String... examples) {
        return new WordArgumentType(suggestions, Arrays.asList(examples));
    }

    public static String getWord(CommandContext<?> context, String name) {
        return context.getArgument(name, String.class);
    }

    @Override
    public String parse(StringReader reader) throws CommandSyntaxException {
        int start = reader.getCursor();
        while (reader.canRead() && !Character.isWhitespace(reader.peek())) {
            reader.skip();
        }
        if (reader.getCursor() == start) {
            throw EMPTY.createWithContext(reader);
        }
        return reader.getString().substring(start, reader.getCursor());
    }

    @Override
    public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
        if (this.suggestions != null) {
            Collection<String> names = this.suggestions.get();
            if (names != null) {
                for (String name : names) {
                    if (name.startsWith(builder.getRemaining())) {
                        builder.suggest(name);
                    }
                }
                return builder.buildFuture();
            }
        }
        return net.minecraft.commands.SharedSuggestionProvider.suggest(this.examples, builder);
    }

    @Override
    public Collection<String> getExamples() {
        return this.examples;
    }
}
