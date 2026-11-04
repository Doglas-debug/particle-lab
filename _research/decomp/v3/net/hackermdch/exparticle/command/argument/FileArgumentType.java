/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.common.collect.Lists
 *  com.google.gson.JsonObject
 *  com.mojang.brigadier.StringReader
 *  com.mojang.brigadier.arguments.ArgumentType
 *  com.mojang.brigadier.context.CommandContext
 *  com.mojang.brigadier.exceptions.CommandSyntaxException
 *  com.mojang.brigadier.suggestion.Suggestions
 *  com.mojang.brigadier.suggestion.SuggestionsBuilder
 *  net.minecraft.commands.CommandBuildContext
 *  net.minecraft.commands.CommandSourceStack
 *  net.minecraft.commands.SharedSuggestionProvider
 *  net.minecraft.commands.synchronization.ArgumentTypeInfo
 *  net.minecraft.commands.synchronization.ArgumentTypeInfo$Template
 *  net.minecraft.network.FriendlyByteBuf
 *  org.jetbrains.annotations.NotNull
 */
package net.hackermdch.exparticle.command.argument;

import com.google.common.collect.Lists;
import com.google.gson.JsonObject;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.synchronization.ArgumentTypeInfo;
import net.minecraft.network.FriendlyByteBuf;
import org.jetbrains.annotations.NotNull;

public class FileArgumentType
implements ArgumentType<String> {
    private final File path;
    private final List<String> files = Lists.newArrayList();
    private File dir = new File(".");

    public static FileArgumentType file() {
        return FileArgumentType.file("");
    }

    public static FileArgumentType file(String path) {
        return new FileArgumentType(new File(path));
    }

    public static FileArgumentType file(File path) {
        return new FileArgumentType(path);
    }

    public static String getFile(CommandContext<CommandSourceStack> context, String name) {
        return (String)context.getArgument(name, String.class);
    }

    private FileArgumentType(File path) {
        this.path = path;
    }

    public String parse(StringReader reader) throws CommandSyntaxException {
        return reader.readString();
    }

    public CompletableFuture<Suggestions> listSuggestions(CommandContext context, SuggestionsBuilder builder) {
        if (!(context.getSource() instanceof SharedSuggestionProvider)) {
            return Suggestions.empty();
        }
        String remaining = builder.getRemaining();
        File file = new File(this.path, remaining = remaining.replaceAll("\"", ""));
        if (file.isFile()) {
            return Suggestions.empty();
        }
        int index = remaining.lastIndexOf("/");
        String dirName = remaining.substring(0, index + 1);
        File dir = new File(this.path, dirName);
        if (!dir.isDirectory()) {
            return Suggestions.empty();
        }
        if (!this.dir.equals(dir)) {
            this.dir = dir;
            this.files.clear();
            this.files.addAll(Arrays.asList(Objects.requireNonNull(dir.list())));
        }
        String remainingFileName = remaining.substring(index + 1);
        for (String fileName : this.files) {
            if (!fileName.startsWith(remainingFileName)) continue;
            String suggest = dirName + fileName;
            for (char ch : suggest.toCharArray()) {
                if (StringReader.isAllowedInUnquotedString((char)ch)) continue;
                suggest = "\"" + suggest + "\"";
                break;
            }
            builder.suggest(suggest);
        }
        return builder.buildFuture();
    }

    public static class Info
    implements ArgumentTypeInfo<FileArgumentType, Template> {
        public void serializeToNetwork(Template template, FriendlyByteBuf buffer) {
            buffer.writeUtf(template.path.toString());
        }

        @NotNull
        public Template deserializeFromNetwork(FriendlyByteBuf buffer) {
            return new Template(new File(buffer.readUtf()));
        }

        public void serializeToJson(Template template, JsonObject json) {
            json.addProperty("path", template.path.getName());
        }

        @NotNull
        public Template unpack(FileArgumentType argument) {
            return new Template(argument.path);
        }

        public final class Template
        implements ArgumentTypeInfo.Template<FileArgumentType> {
            private final File path;

            public Template(File path) {
                this.path = path;
            }

            @NotNull
            public FileArgumentType instantiate(@NotNull CommandBuildContext context) {
                return new FileArgumentType(this.path);
            }

            @NotNull
            public ArgumentTypeInfo<FileArgumentType, ?> type() {
                return Info.this;
            }
        }
    }
}

