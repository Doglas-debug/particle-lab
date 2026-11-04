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

public class RotateArgumentType
implements ArgumentType<Integer> {
    public static final SimpleCommandExceptionType INVALID_EXCEPTION = new SimpleCommandExceptionType((Message)new class_2588("argument.rotate.invalid"));
    private static final Collection<String> EXAMPLES = Arrays.asList("0", "90", "180", "270");

    public static RotateArgumentType rotate() {
        return new RotateArgumentType();
    }

    public static int getRotate(CommandContext<class_2168> context, String name) throws CommandSyntaxException {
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
        int start = reader.getCursor();
        int deg = reader.readInt();
        if (deg % 90 != 0) {
            reader.setCursor(start);
            throw INVALID_EXCEPTION.createWithContext((ImmutableStringReader)reader);
        }
        return deg / 90;
    }

    public Collection<String> getExamples() {
        return EXAMPLES;
    }
}

