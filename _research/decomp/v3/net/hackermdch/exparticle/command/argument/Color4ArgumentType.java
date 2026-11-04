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
 *  net.minecraft.commands.CommandSourceStack
 *  net.minecraft.commands.Commands
 *  net.minecraft.commands.SharedSuggestionProvider
 *  net.minecraft.network.chat.Component
 *  org.joml.Vector4f
 */
package net.hackermdch.exparticle.command.argument;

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
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import org.joml.Vector4f;

public class Color4ArgumentType
implements ArgumentType<Vector4f> {
    public static final SimpleCommandExceptionType INCOMPLETE_EXCEPTION = new SimpleCommandExceptionType((Message)Component.translatable((String)"argument.color4f.incomplete"));
    private static final FloatArgumentType PARSER = FloatArgumentType.floatArg((float)0.0f, (float)1.0f);
    private static final Collection<String> EXAMPLES = Arrays.asList("0 0 0 1", "1 1 1 1", "0.5 0.5 0.5 1", "1 0 0 1", "0 1 0 1", "0 0 1 1", "1 1 1 0.5");

    public static Color4ArgumentType color4() {
        return new Color4ArgumentType();
    }

    public static Vector4f getColor4(CommandContext<CommandSourceStack> context, String name) {
        return (Vector4f)context.getArgument(name, Vector4f.class);
    }

    public Vector4f parse(StringReader reader) throws CommandSyntaxException {
        int start = reader.getCursor();
        float red = PARSER.parse(reader).floatValue();
        if (reader.canRead() && reader.peek() == ' ') {
            reader.skip();
            float green = PARSER.parse(reader).floatValue();
            if (reader.canRead() && reader.peek() == ' ') {
                reader.skip();
                float blue = PARSER.parse(reader).floatValue();
                if (reader.canRead() && reader.peek() == ' ') {
                    reader.skip();
                    float alpha = PARSER.parse(reader).floatValue();
                    return new Vector4f(red, green, blue, alpha);
                }
                reader.setCursor(start);
                throw INCOMPLETE_EXCEPTION.createWithContext((ImmutableStringReader)reader);
            }
            reader.setCursor(start);
            throw INCOMPLETE_EXCEPTION.createWithContext((ImmutableStringReader)reader);
        }
        reader.setCursor(start);
        throw INCOMPLETE_EXCEPTION.createWithContext((ImmutableStringReader)reader);
    }

    public CompletableFuture<Suggestions> listSuggestions(CommandContext context, SuggestionsBuilder builder) {
        if (context.getSource() instanceof SharedSuggestionProvider) {
            String remaining = builder.getRemaining();
            if (Strings.isNullOrEmpty((String)remaining)) {
                builder.suggest("1");
                builder.suggest("1 1");
                builder.suggest("1 1 1");
                builder.suggest("1 1 1 1");
            } else {
                Predicate predicate = Commands.createValidator(this::parse);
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

