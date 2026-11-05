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
 * 带默认值的 double / int 参数。
 *
 * <p>为什么不用 brigadier 自带的 {@code DoubleArgumentType.doubleArg(min, max)}：
 * 那个类型没有"默认值"的概念，而我们希望 {@code particleex parameter ... 0.1} 里
 * 省略掉的参数能回落到模组定义的默认值，而不是报"参数不足"。
 * 这里的做法是 <b>整条链上所有参数都是可选的</b>（{@code .executes()} 挂在每一层），
 * 缺省由调用方从 {@link #getOrDefault} 取。
 */
public final class DefaultedArgumentType {
    private DefaultedArgumentType() {
    }

    public static final class DoubleArg implements ArgumentType<Double> {
        private final double min;
        private final double max;
        private final double defaultValue;
        private final Collection<String> examples;

        private DoubleArg(double min, double max, double defaultValue) {
            this.min = min;
            this.max = max;
            this.defaultValue = defaultValue;
            this.examples = Arrays.asList(format(defaultValue));
        }

        public static DoubleArg of(double min, double max, double defaultValue) {
            return new DoubleArg(min, max, defaultValue);
        }

        /** 可选字符串参数：没给时返回 {@code null}（而不是空串，调用方要靠它区分"没给"）。 */
        public static String getStringOrNull(CommandContext<?> context, String name) {
            try {
                return context.getArgument(name, String.class);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        public static double get(CommandContext<?> context, String name, double fallback) {
            try {
                return context.getArgument(name, Double.class);
            } catch (IllegalArgumentException e) {
                return fallback;
            }
        }

        @Override
        public Double parse(StringReader reader) throws CommandSyntaxException {
            int start = reader.getCursor();
            double value = reader.readDouble();
            if (value < this.min || value > this.max) {
                reader.setCursor(start);
                throw new SimpleCommandExceptionType(
                        Component.literal("Double must be between " + format(this.min) + " and " + format(this.max)))
                        .createWithContext(reader);
            }
            return value;
        }

        @Override
        public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
            return SharedSuggestionProvider.suggest(this.examples, builder);
        }

        @Override
        public Collection<String> getExamples() {
            return this.examples;
        }

        private static String format(double value) {
            return value == Math.rint(value) && !Double.isInfinite(value)
                    ? String.valueOf((long) value)
                    : String.valueOf(value);
        }
    }

    public static final class IntArg implements ArgumentType<Integer> {
        private final int min;
        private final int max;
        private final int defaultValue;
        private final Collection<String> examples;

        private IntArg(int min, int max, int defaultValue) {
            this.min = min;
            this.max = max;
            this.defaultValue = defaultValue;
            this.examples = Arrays.asList(String.valueOf(defaultValue));
        }

        public static IntArg of(int min, int max, int defaultValue) {
            return new IntArg(min, max, defaultValue);
        }

        public static int get(CommandContext<?> context, String name, int fallback) {
            try {
                return context.getArgument(name, Integer.class);
            } catch (IllegalArgumentException e) {
                return fallback;
            }
        }

        @Override
        public Integer parse(StringReader reader) throws CommandSyntaxException {
            int start = reader.getCursor();
            int value = reader.readInt();
            if (value < this.min || value > this.max) {
                reader.setCursor(start);
                throw new SimpleCommandExceptionType(
                        Component.literal("Integer must be between " + this.min + " and " + this.max))
                        .createWithContext(reader);
            }
            return value;
        }

        @Override
        public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
            return SharedSuggestionProvider.suggest(this.examples, builder);
        }

        @Override
        public Collection<String> getExamples() {
            return this.examples;
        }
    }
}
