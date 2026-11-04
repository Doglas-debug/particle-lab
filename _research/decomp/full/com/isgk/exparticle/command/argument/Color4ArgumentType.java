/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.common.base.Strings
 *  com.mojang.brigadier.ImmutableStringReader
 *  com.mojang.brigadier.Message
 *  com.mojang.brigadier.StringReader
 *  com.mojang.brigadier.arguments.ArgumentType
 *  com.mojang.brigadier.arguments.FloatArgumentType
 *  com.mojang.brigadier.context.CommandContext
 *  com.mojang.brigadier.exceptions.CommandSyntaxException
 *  com.mojang.brigadier.exceptions.SimpleCommandExceptionType
 *  com.mojang.brigadier.suggestion.Suggestions
 *  com.mojang.brigadier.suggestion.SuggestionsBuilder
 *  net.minecraft.class_1162
 *  net.minecraft.class_2168
 *  net.minecraft.class_2170
 *  net.minecraft.class_2172
 *  net.minecraft.class_2588
 */
package com.isgk.exparticle.command.argument;

import com.google.common.base.Strings;
import com.mojang.brigadier.ImmutableStringReader;
import com.mojang.brigadier.Message;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.util.Arrays;
import java.util.Collection;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import net.minecraft.class_1162;
import net.minecraft.class_2168;
import net.minecraft.class_2170;
import net.minecraft.class_2172;
import net.minecraft.class_2588;

public class Color4ArgumentType
implements ArgumentType<class_1162> {
    public static final SimpleCommandExceptionType INCOMPLETE_EXCEPTION = new SimpleCommandExceptionType((Message)new class_2588("argument.color4f.incomplete"));
    private static final FloatArgumentType PARSER = FloatArgumentType.floatArg((float)0.0f, (float)1.0f);
    private static final Collection<String> EXAMPLES = Arrays.asList("0 0 0 1", "1 1 1 1", "0.5 0.5 0.5 1", "1 0 0 1", "0 1 0 1", "0 0 1 1", "1 1 1 0.5");

    public static Color4ArgumentType color4() {
        return new Color4ArgumentType();
    }

    public static class_1162 getColor4(CommandContext<class_2168> context, String name) throws CommandSyntaxException {
        return (class_1162)context.getArgument(name, class_1162.class);
    }

    public class_1162 parse(StringReader reader) throws CommandSyntaxException {
        int start = reader.getCursor();
        float red = PARSER.parse(reader).floatValue();
        if (!reader.canRead() || reader.peek() != ' ') {
            reader.setCursor(start);
            throw INCOMPLETE_EXCEPTION.createWithContext((ImmutableStringReader)reader);
        }
        reader.skip();
        float green = PARSER.parse(reader).floatValue();
        if (!reader.canRead() || reader.peek() != ' ') {
            reader.setCursor(start);
            throw INCOMPLETE_EXCEPTION.createWithContext((ImmutableStringReader)reader);
        }
        reader.skip();
        float blue = PARSER.parse(reader).floatValue();
        if (!reader.canRead() || reader.peek() != ' ') {
            reader.setCursor(start);
            throw INCOMPLETE_EXCEPTION.createWithContext((ImmutableStringReader)reader);
        }
        reader.skip();
        float alpha = PARSER.parse(reader).floatValue();
        return new class_1162(red, green, blue, alpha);
    }

    public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
        if (context.getSource() instanceof class_2172) {
            String remaining = builder.getRemaining();
            if (Strings.isNullOrEmpty((String)remaining)) {
                builder.suggest("1");
                builder.suggest("1 1");
                builder.suggest("1 1 1");
                builder.suggest("1 1 1 1");
            } else {
                Predicate predicate = class_2170.method_9238(this::parse);
                CharSequence[] args = remaining.split(" ");
                if (args.length == 1) {
                    if (predicate.test(args[0] + " 1 1 1")) {
                        builder.suggest((String)args[0] + " 1");
                        builder.suggest((String)args[0] + " 1 1");
                        builder.suggest((String)args[0] + " 1 1 1");
                    }
                } else if (args.length == 2) {
                    if (predicate.test(String.join((CharSequence)" ", args) + " 1 1")) {
                        builder.suggest(String.join((CharSequence)" ", args) + " 1");
                        builder.suggest(String.join((CharSequence)" ", args) + " 1 1");
                    }
                } else if (args.length == 3 && predicate.test(String.join((CharSequence)" ", args) + " 1")) {
                    builder.suggest(String.join((CharSequence)" ", args) + " 1");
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

