/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.gson.JsonObject
 *  com.mojang.brigadier.StringReader
 *  com.mojang.brigadier.arguments.ArgumentType
 *  com.mojang.brigadier.arguments.IntegerArgumentType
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
import com.mojang.brigadier.arguments.IntegerArgumentType;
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
        if (!(other instanceof SuggestIntegerArgumentType)) {
            return false;
        }
        SuggestIntegerArgumentType type = (SuggestIntegerArgumentType)other;
        return this.parser.equals((Object)type.parser) && this.suggest == type.suggest;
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
        return this.suggest == 0 ? "suggestInteger(" + this.parser.getMinimum() + ", " + this.parser.getMaximum() + ")" : "suggestInteger(" + this.parser.getMinimum() + ", " + this.parser.getMaximum() + ", " + this.suggest + ")";
    }

    public static class Info
    implements ArgumentTypeInfo<SuggestIntegerArgumentType, Template> {
        public void serializeToNetwork(Template template, FriendlyByteBuf buffer) {
            buffer.writeInt(template.minimum);
            buffer.writeInt(template.maximum);
            buffer.writeInt(template.suggest);
        }

        @NotNull
        public Template deserializeFromNetwork(FriendlyByteBuf buffer) {
            return new Template(buffer.readInt(), buffer.readInt(), buffer.readInt());
        }

        public void serializeToJson(Template template, JsonObject json) {
            json.addProperty("min", (Number)template.minimum);
            json.addProperty("max", (Number)template.maximum);
            json.addProperty("suggest", (Number)template.suggest);
        }

        @NotNull
        public Template unpack(SuggestIntegerArgumentType argument) {
            return new Template(argument.getMinimum(), argument.getMaximum(), argument.getSuggest());
        }

        public final class Template
        implements ArgumentTypeInfo.Template<SuggestIntegerArgumentType> {
            private final int minimum;
            private final int maximum;
            private final int suggest;

            public Template(int minimum, int maximum, int suggest) {
                this.minimum = minimum;
                this.maximum = maximum;
                this.suggest = suggest;
            }

            @NotNull
            public SuggestIntegerArgumentType instantiate(@NotNull CommandBuildContext context) {
                return new SuggestIntegerArgumentType(this.minimum, this.maximum, this.suggest);
            }

            @NotNull
            public ArgumentTypeInfo<SuggestIntegerArgumentType, ?> type() {
                return Info.this;
            }
        }
    }
}

