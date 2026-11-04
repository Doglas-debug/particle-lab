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
 *  net.minecraft.class_2168
 *  net.minecraft.class_2172
 *  net.minecraft.class_2588
 */
package com.isgk.exparticle.command.argument;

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
import net.minecraft.class_2168;
import net.minecraft.class_2172;
import net.minecraft.class_2588;

public class FlipArgumentType
implements ArgumentType<Integer> {
    public static final SimpleCommandExceptionType INVALID_EXCEPTION = new SimpleCommandExceptionType((Message)new class_2588("argument.flip.invalid"));
    private static final Collection<String> EXAMPLES = Arrays.asList("not", "horizontally", "vertical");

    public static FlipArgumentType flip() {
        return new FlipArgumentType();
    }

    public static int getFlip(CommandContext<class_2168> context, String name) throws CommandSyntaxException {
        return (Integer)context.getArgument(name, Integer.class);
    }

    public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
        if (context.getSource() instanceof class_2172) {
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
        String flip;
        int start = reader.getCursor();
        switch (flip = reader.readUnquotedString()) {
            case "not": {
                return 0;
            }
            case "horizontally": {
                return 1;
            }
            case "vertical": {
                return 2;
            }
        }
        reader.setCursor(start);
        throw INVALID_EXCEPTION.createWithContext((ImmutableStringReader)reader);
    }

    public Collection<String> getExamples() {
        return EXAMPLES;
    }
}

