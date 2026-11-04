/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.brigadier.StringReader
 *  com.mojang.brigadier.arguments.ArgumentType
 *  com.mojang.brigadier.context.CommandContext
 *  com.mojang.brigadier.exceptions.CommandSyntaxException
 *  com.mojang.brigadier.suggestion.Suggestions
 *  com.mojang.brigadier.suggestion.SuggestionsBuilder
 *  net.minecraft.class_2172
 */
package com.isgk.exparticle.command.argument;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.util.Collection;
import java.util.concurrent.CompletableFuture;
import net.minecraft.class_2172;

public class SuggestArgumentType<TT extends ArgumentType<T>, T>
implements ArgumentType<T> {
    private final TT parser;
    private final T[] suggests;

    public SuggestArgumentType(TT parser, T[] suggests) {
        this.parser = parser;
        this.suggests = suggests;
    }

    public static <TT extends ArgumentType<T>, T> SuggestArgumentType<TT, T> argument(TT parser, T[] suggests) {
        return new SuggestArgumentType<TT, T>(parser, suggests);
    }

    public T parse(StringReader reader) throws CommandSyntaxException {
        return (T)this.parser.parse(reader);
    }

    public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
        if (context.getSource() instanceof class_2172) {
            String remaining = builder.getRemaining();
            for (T suggest : this.suggests) {
                String str = suggest.toString();
                if (!str.startsWith(remaining)) continue;
                builder.suggest(str);
            }
            return builder.buildFuture();
        }
        return Suggestions.empty();
    }

    public Collection<String> getExamples() {
        return this.parser.getExamples();
    }
}

