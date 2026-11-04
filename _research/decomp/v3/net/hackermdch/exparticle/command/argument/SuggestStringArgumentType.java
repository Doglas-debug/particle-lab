/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.gson.JsonArray
 *  com.google.gson.JsonElement
 *  com.google.gson.JsonObject
 *  com.mojang.brigadier.StringReader
 *  com.mojang.brigadier.arguments.ArgumentType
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

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.util.concurrent.CompletableFuture;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.synchronization.ArgumentTypeInfo;
import net.minecraft.network.FriendlyByteBuf;
import org.jetbrains.annotations.NotNull;

public class SuggestStringArgumentType
implements ArgumentType<String> {
    private final String[] suggests;

    public static SuggestStringArgumentType argument(String ... suggests) {
        return new SuggestStringArgumentType(suggests);
    }

    private SuggestStringArgumentType(String[] suggests) {
        this.suggests = suggests;
    }

    public String parse(StringReader reader) throws CommandSyntaxException {
        return reader.readString();
    }

    public CompletableFuture<Suggestions> listSuggestions(CommandContext context, SuggestionsBuilder builder) {
        if (context.getSource() instanceof SharedSuggestionProvider) {
            String remaining = builder.getRemaining();
            for (String suggest : this.suggests) {
                if (!suggest.startsWith(remaining)) continue;
                builder.suggest(suggest);
            }
            return builder.buildFuture();
        }
        return Suggestions.empty();
    }

    public static class Info
    implements ArgumentTypeInfo<SuggestStringArgumentType, Template> {
        public void serializeToNetwork(Template template, FriendlyByteBuf buffer) {
            buffer.writeInt(template.suggests.length);
            for (String suggest : template.suggests) {
                buffer.writeUtf(suggest);
            }
        }

        @NotNull
        public Template deserializeFromNetwork(FriendlyByteBuf buffer) {
            String[] suggests = new String[buffer.readInt()];
            for (int i = 0; i < suggests.length; ++i) {
                suggests[i] = buffer.readUtf();
            }
            return new Template(suggests);
        }

        public void serializeToJson(Template template, @NotNull JsonObject json) {
            JsonArray suggests = new JsonArray();
            for (String suggest : template.suggests) {
                suggests.add(suggest);
            }
            json.add("suggests", (JsonElement)suggests);
        }

        @NotNull
        public Template unpack(SuggestStringArgumentType argument) {
            return new Template(argument.suggests);
        }

        public final class Template
        implements ArgumentTypeInfo.Template<SuggestStringArgumentType> {
            private final String[] suggests;

            public Template(String[] suggests) {
                this.suggests = suggests;
            }

            @NotNull
            public SuggestStringArgumentType instantiate(@NotNull CommandBuildContext context) {
                return new SuggestStringArgumentType(this.suggests);
            }

            @NotNull
            public ArgumentTypeInfo<SuggestStringArgumentType, ?> type() {
                return Info.this;
            }
        }
    }
}

