/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.common.base.Strings
 *  com.mojang.brigadier.ImmutableStringReader
 *  com.mojang.brigadier.Message
 *  com.mojang.brigadier.StringReader
 *  com.mojang.brigadier.arguments.ArgumentType
 *  com.mojang.brigadier.arguments.DoubleArgumentType
 *  com.mojang.brigadier.context.CommandContext
 *  com.mojang.brigadier.exceptions.CommandSyntaxException
 *  com.mojang.brigadier.exceptions.SimpleCommandExceptionType
 *  com.mojang.brigadier.suggestion.Suggestions
 *  com.mojang.brigadier.suggestion.SuggestionsBuilder
 *  net.minecraft.class_2168
 *  net.minecraft.class_2170
 *  net.minecraft.class_2172
 *  net.minecraft.class_243
 *  net.minecraft.class_2588
 */
package com.isgk.exparticle.command.argument;

import com.google.common.base.Strings;
import com.mojang.brigadier.ImmutableStringReader;
import com.mojang.brigadier.Message;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.util.Arrays;
import java.util.Collection;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import net.minecraft.class_2168;
import net.minecraft.class_2170;
import net.minecraft.class_2172;
import net.minecraft.class_243;
import net.minecraft.class_2588;

public class Speed3ArgumentType
implements ArgumentType<class_243> {
    public static final SimpleCommandExceptionType INCOMPLETE_EXCEPTION = new SimpleCommandExceptionType((Message)new class_2588("argument.speed3d.incomplete"));
    private static final DoubleArgumentType PARSER = DoubleArgumentType.doubleArg();
    private static final Collection<String> EXAMPLES = Arrays.asList("0 0 0", "0 0.1 0");

    public static Speed3ArgumentType speed3() {
        return new Speed3ArgumentType();
    }

    public static class_243 getSpeed3(CommandContext<class_2168> context, String name) throws CommandSyntaxException {
        return (class_243)context.getArgument(name, class_243.class);
    }

    public class_243 parse(StringReader reader) throws CommandSyntaxException {
        int start = reader.getCursor();
        double vx = PARSER.parse(reader);
        if (!reader.canRead() || reader.peek() != ' ') {
            reader.setCursor(start);
            throw INCOMPLETE_EXCEPTION.createWithContext((ImmutableStringReader)reader);
        }
        reader.skip();
        double vy = PARSER.parse(reader);
        if (!reader.canRead() || reader.peek() != ' ') {
            reader.setCursor(start);
            throw INCOMPLETE_EXCEPTION.createWithContext((ImmutableStringReader)reader);
        }
        reader.skip();
        double vz = PARSER.parse(reader);
        return new class_243(vx, vy, vz);
    }

    public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
        if (context.getSource() instanceof class_2172) {
            String remaining = builder.getRemaining();
            if (Strings.isNullOrEmpty((String)remaining)) {
                builder.suggest("0");
                builder.suggest("0 0");
                builder.suggest("0 0 0");
            } else {
                Predicate predicate = class_2170.method_9238(this::parse);
                CharSequence[] args = remaining.split(" ");
                if (args.length == 1) {
                    if (predicate.test(args[0] + " 0 0")) {
                        builder.suggest((String)args[0] + " 0");
                        builder.suggest((String)args[0] + " 0 0");
                    }
                } else if (args.length == 2 && predicate.test(String.join((CharSequence)" ", args) + " 0")) {
                    builder.suggest(String.join((CharSequence)" ", args) + " 0");
                }
            }
            return builder.buildFuture();
        }
        return Suggestions.empty();
    }

    public Collection<String> getExamples() {
        return EXAMPLES;
    }
}

