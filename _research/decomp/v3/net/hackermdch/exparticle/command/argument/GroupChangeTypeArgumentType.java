/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.brigadier.ImmutableStringReader
 *  com.mojang.brigadier.Message
 *  com.mojang.brigadier.StringReader
 *  com.mojang.brigadier.arguments.ArgumentType
 *  com.mojang.brigadier.context.CommandContext
 *  com.mojang.brigadier.exceptions.CommandSyntaxException
 *  com.mojang.brigadier.exceptions.SimpleCommandExceptionType
 *  com.mojang.brigadier.suggestion.Suggestions
 *  com.mojang.brigadier.suggestion.SuggestionsBuilder
 *  net.minecraft.commands.CommandSourceStack
 *  net.minecraft.commands.SharedSuggestionProvider
 *  net.minecraft.network.chat.Component
 */
package net.hackermdch.exparticle.command.argument;

import com.mojang.brigadier.ImmutableStringReader;
import com.mojang.brigadier.Message;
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
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;

public class GroupChangeTypeArgumentType
implements ArgumentType<Integer> {
    public static final SimpleCommandExceptionType INVALID_EXCEPTION = new SimpleCommandExceptionType((Message)Component.translatable((String)"argument.group.change.type.invalid"));
    private static final Collection<String> EXAMPLES = Arrays.asList("parameter", "speedexpression");

    public static GroupChangeTypeArgumentType type() {
        return new GroupChangeTypeArgumentType();
    }

    public static int getType(CommandContext<CommandSourceStack> context, String name) throws CommandSyntaxException {
        return (Integer)context.getArgument(name, Integer.class);
    }

    public CompletableFuture<Suggestions> listSuggestions(CommandContext context, SuggestionsBuilder builder) {
        if (context.getSource() instanceof SharedSuggestionProvider) {
            String remaining = builder.getRemaining();
            for (String example : EXAMPLES) {
                if (!example.startsWith(remaining)) continue;
                builder.suggest(example);
            }
            return builder.buildFuture();
        }
        return Suggestions.empty();
    }

    public Integer parse(StringReader reader) throws CommandSyntaxException {
        int start = reader.getCursor();
        return switch (reader.readUnquotedString()) {
            case "parameter" -> 0;
            case "speedexpression" -> 1;
            default -> {
                reader.setCursor(start);
                throw INVALID_EXCEPTION.createWithContext((ImmutableStringReader)reader);
            }
        };
    }

    public Collection<String> getExamples() {
        return EXAMPLES;
    }
}

