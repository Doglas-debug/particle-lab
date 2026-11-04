/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.gson.JsonObject
 *  com.mojang.brigadier.StringReader
 *  com.mojang.brigadier.arguments.ArgumentType
 *  com.mojang.brigadier.arguments.DoubleArgumentType
 *  com.mojang.brigadier.context.CommandContext
 *  com.mojang.brigadier.exceptions.CommandSyntaxException
 *  com.mojang.brigadier.suggestion.Suggestions
 *  com.mojang.brigadier.suggestion.SuggestionsBuilder
 *  net.minecraft.commands.CommandBuildContext
 *  net.minecraft.commands.SharedSuggestionProvider
 *  net.minecraft.commands.synchronization.ArgumentTypeInfo
 *  net.minecraft.commands.synchronization.ArgumentTypeInfo$Template
 *  net.minecraft.network.FriendlyByteBuf
 *  org.jetbrains.annotations.NotNull
 */
package net.hackermdch.exparticle.command.argument;

import com.google.gson.JsonObject;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.util.Collection;
import java.util.concurrent.CompletableFuture;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.synchronization.ArgumentTypeInfo;
import net.minecraft.network.FriendlyByteBuf;
import org.jetbrains.annotations.NotNull;

public class SuggestDoubleArgumentType
implements ArgumentType<Double> {
    private final DoubleArgumentType parser;
    private final double suggest;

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

    public SuggestDoubleArgumentType(double min, double max, double suggest) {
        this.parser = DoubleArgumentType.doubleArg((double)min, (double)max);
        this.suggest = suggest;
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

    public CompletableFuture<Suggestions> listSuggestions(CommandContext context, SuggestionsBuilder builder) {
        if (context.getSource() instanceof SharedSuggestionProvider) {
            return String.valueOf(this.suggest).startsWith(builder.getRemaining()) ? builder.suggest(String.valueOf(this.suggest)).buildFuture() : Suggestions.empty();
        }
        return Suggestions.empty();
    }

    public Collection<String> getExamples() {
        return this.parser.getExamples();
    }

    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof SuggestDoubleArgumentType)) {
            return false;
        }
        SuggestDoubleArgumentType type = (SuggestDoubleArgumentType)other;
        return this.parser.equals((Object)type.parser) && this.suggest == type.suggest;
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
        return this.suggest == 0.0 ? "suggestDouble(" + this.parser.getMinimum() + ", " + this.parser.getMaximum() + ")" : "suggestDouble(" + this.parser.getMinimum() + ", " + this.parser.getMaximum() + ", " + this.suggest + ")";
    }

    public static class Info
    implements ArgumentTypeInfo<SuggestDoubleArgumentType, Template> {
        public void serializeToNetwork(Template template, FriendlyByteBuf buffer) {
            buffer.writeDouble(template.minimum);
            buffer.writeDouble(template.maximum);
            buffer.writeDouble(template.suggest);
        }

        @NotNull
        public Template deserializeFromNetwork(FriendlyByteBuf buffer) {
            return new Template(buffer.readDouble(), buffer.readDouble(), buffer.readDouble());
        }

        public void serializeToJson(Template template, JsonObject json) {
            json.addProperty("min", (Number)template.minimum);
            json.addProperty("max", (Number)template.maximum);
            json.addProperty("suggest", (Number)template.suggest);
        }

        @NotNull
        public Template unpack(SuggestDoubleArgumentType argument) {
            return new Template(argument.getMinimum(), argument.getMaximum(), argument.getSuggest());
        }

        public final class Template
        implements ArgumentTypeInfo.Template<SuggestDoubleArgumentType> {
            private final double minimum;
            private final double maximum;
            private final double suggest;

            public Template(double minimum, double maximum, double suggest) {
                this.minimum = minimum;
                this.maximum = maximum;
                this.suggest = suggest;
            }

            @NotNull
            public SuggestDoubleArgumentType instantiate(@NotNull CommandBuildContext context) {
                return new SuggestDoubleArgumentType(this.minimum, this.maximum, this.suggest);
            }

            @NotNull
            public ArgumentTypeInfo<SuggestDoubleArgumentType, ?> type() {
                return Info.this;
            }
        }
    }
}

