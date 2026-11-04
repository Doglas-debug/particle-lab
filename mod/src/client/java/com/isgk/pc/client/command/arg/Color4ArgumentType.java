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
 * 四个 [0,1] 浮点组成的颜色，空格分隔。
 *
 * <p>为什么不直接用原版 {@code IntegerArgumentType} 三次：模组里颜色是归一化的，
 * {@code 1 1 1 1} 表示白色而不是 RGB(1,1,1) 的近乎全黑。这个差异对使用者是灾难性的。
 *
 * <p>四个数之间必须恰好一个空格 —— 这是原版模组的语义，照抄是为了让同一句指令
 * 在两个模组里行为一致。
 */
public final class Color4ArgumentType implements ArgumentType<Color4ArgumentType.Color4> {
    private static final Collection<String> EXAMPLES = Arrays.asList(
            "0 0 0 1", "1 1 1 1", "0.5 0.5 0.5 1", "1 0 0 1", "0 1 0 1", "0 0 1 1", "1 1 1 0.5");
    private static final SimpleCommandExceptionType INCOMPLETE =
            new SimpleCommandExceptionType(Component.translatable("argument.color4f.incomplete"));

    public static Color4ArgumentType color4() {
        return new Color4ArgumentType();
    }

    public static Color4 getColor4(CommandContext<?> context, String name) {
        return context.getArgument(name, Color4.class);
    }

    @Override
    public Color4 parse(StringReader reader) throws CommandSyntaxException {
        int start = reader.getCursor();
        float r = readComponent(reader);
        skipSeparator(reader);
        float g = readComponent(reader);
        skipSeparator(reader);
        float b = readComponent(reader);
        skipSeparator(reader);
        float a = readComponent(reader);
        if (reader.getCursor() == start) {
            throw INCOMPLETE.createWithContext(reader);
        }
        return new Color4(r, g, b, a);
    }

    private static float readComponent(StringReader reader) throws CommandSyntaxException {
        int start = reader.getCursor();
        float value = reader.readFloat();
        if (value < 0.0f || value > 1.0f) {
            reader.setCursor(start);
            throw INCOMPLETE.createWithContext(reader);
        }
        return value;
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
        // 颜色是四个数字，没法从补全里"选"，直接给个可用的样例
        return SharedSuggestionProvider.suggest(EXAMPLES, builder);
    }

    @Override
    public Collection<String> getExamples() {
        return EXAMPLES;
    }

    public record Color4(float r, float g, float b, float a) {
    }
}
