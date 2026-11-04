/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.brigadier.StringReader
 *  com.mojang.brigadier.arguments.ArgumentType
 *  com.mojang.brigadier.arguments.DoubleArgumentType
 *  com.mojang.brigadier.context.CommandContext
 *  com.mojang.brigadier.exceptions.CommandSyntaxException
 *  com.mojang.brigadier.suggestion.Suggestions
 *  com.mojang.brigadier.suggestion.SuggestionsBuilder
 *  net.minecraft.class_2172
 */
package com.isgk.exparticle.command.argument;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.util.Collection;
import java.util.concurrent.CompletableFuture;
import net.minecraft.class_2172;

public class SuggestDoubleArgumentType
implements ArgumentType<Double> {
    private final DoubleArgumentType parser;
    private final double suggest;

    public SuggestDoubleArgumentType(double min, double max, double suggest) {
        this.parser = DoubleArgumentType.doubleArg((double)min, (double)max);
        this.suggest = suggest;
    }

    public static SuggestDoubleArgumentType doubleArg() {
        return new SuggestDoubleArgumentType(Double.MIN_VALUE, Double.MAX_VALUE, 0.0);
    }

    public static SuggestDoubleArgumentType doubleArg(double min) {
        return new SuggestDoubleArgumentType(min, Double.MAX_VALUE, 0.0);
    }

    public static SuggestDoubleArgumentType doubleArg(double min, double max) {
        return new SuggestDoubleArgumentType(min, max, 0.0);
    }

    public static SuggestDoubleArgumentType doubleArg(double min, double max, double suggest) {
        return new SuggestDoubleArgumentType(min, max, suggest);
    }

    public double getMinimum() {
        return this.parser.getMinimum();
    }

    public double getMaximum() {
        return this.parser.getMaximum();
    }

    public double getSuggest() {
        return this.suggest;
    }

    public Double parse(StringReader reader) throws CommandSyntaxException {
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
        if (!(o instanceof SuggestDoubleArgumentType)) {
            return false;
        }
        SuggestDoubleArgumentType that = (SuggestDoubleArgumentType)o;
        return this.parser.equals((Object)that.parser) && this.suggest == that.suggest;
    }

    public int hashCode() {
        return (int)((double)(31 * this.parser.hashCode()) + this.suggest);
    }

    public String toString() {
        if (this.parser.getMinimum() == Double.MIN_VALUE && this.parser.getMaximum() == Double.MAX_VALUE && this.suggest == 0.0) {
            return "suggestDouble()";
        }
        if (this.parser.getMaximum() == Double.MAX_VALUE && this.suggest == 0.0) {
            return "suggestDouble(" + this.parser.getMinimum() + ")";
        }
        if (this.suggest == 0.0) {
            return "suggestDouble(" + this.parser.getMinimum() + ", " + this.parser.getMaximum() + ")";
        }
        return "suggestDouble(" + this.parser.getMinimum() + ", " + this.parser.getMaximum() + ", " + this.suggest + ")";
    }
}

