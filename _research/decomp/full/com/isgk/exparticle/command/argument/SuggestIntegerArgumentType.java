/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.brigadier.StringReader
 *  com.mojang.brigadier.arguments.ArgumentType
 *  com.mojang.brigadier.arguments.IntegerArgumentType
 *  com.mojang.brigadier.context.CommandContext
 *  com.mojang.brigadier.exceptions.CommandSyntaxException
 *  com.mojang.brigadier.suggestion.Suggestions
 *  com.mojang.brigadier.suggestion.SuggestionsBuilder
 *  net.minecraft.class_2172
 */
package com.isgk.exparticle.command.argument;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.util.Collection;
import java.util.concurrent.CompletableFuture;
import net.minecraft.class_2172;

public class SuggestIntegerArgumentType
implements ArgumentType<Integer> {
    private final IntegerArgumentType parser;
    private final int suggest;

    public SuggestIntegerArgumentType(int min, int max, int suggest) {
        this.parser = IntegerArgumentType.integer((int)min, (int)max);
        this.suggest = suggest;
    }

    public static SuggestIntegerArgumentType integer() {
        return new SuggestIntegerArgumentType(Integer.MIN_VALUE, Integer.MAX_VALUE, 0);
    }

    public static SuggestIntegerArgumentType integer(int min) {
        return new SuggestIntegerArgumentType(min, Integer.MAX_VALUE, 0);
    }

    public static SuggestIntegerArgumentType integer(int min, int max) {
        return new SuggestIntegerArgumentType(min, max, 0);
    }

    public static SuggestIntegerArgumentType integer(int min, int max, int suggest) {
        return new SuggestIntegerArgumentType(min, max, suggest);
    }

    public int getMinimum() {
        return this.parser.getMinimum();
    }

    public int getMaximum() {
        return this.parser.getMaximum();
    }

    public int getSuggest() {
        return this.suggest;
    }

    public Integer parse(StringReader reader) throws CommandSyntaxException {
        return this.parser.parse(reader);
    }

    public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
        if (context.getSource() instanceof class_2172) {
            return String.valueOf(this.suggest).startsWith(builder.getRemaining()) ? builder.suggest(String.valueOf(this.suggest)).buildFuture() : Suggestions.empty();
        }
        return Suggestions.empty();
    }

    public Collection<String> getExamples() {
        return this.parser.getExamples();
    }

    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SuggestIntegerArgumentType)) {
            return false;
        }
        SuggestIntegerArgumentType that = (SuggestIntegerArgumentType)o;
        return this.parser.equals((Object)that.parser) && this.suggest == that.suggest;
    }

    public int hashCode() {
        return 31 * this.parser.hashCode() + this.suggest;
    }

    public String toString() {
        if (this.parser.getMinimum() == Integer.MIN_VALUE && this.parser.getMaximum() == Integer.MAX_VALUE && this.suggest == 0) {
            return "suggestInteger()";
        }
        if (this.parser.getMaximum() == Integer.MAX_VALUE && this.suggest == 0) {
            return "suggestInteger(" + this.parser.getMinimum() + ")";
        }
        if (this.suggest == 0) {
            return "suggestInteger(" + this.parser.getMinimum() + ", " + this.parser.getMaximum() + ")";
        }
        return "suggestInteger(" + this.parser.getMinimum() + ", " + this.parser.getMaximum() + ", " + this.suggest + ")";
    }
}

