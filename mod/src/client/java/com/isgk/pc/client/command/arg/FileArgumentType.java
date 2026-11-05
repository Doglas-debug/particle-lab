package com.isgk.pc.client.command.arg;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.io.File;
import java.util.concurrent.CompletableFuture;

/**
 * 相对固定根目录的文件名参数，带按目录列举的补全。
 *
 * <p>只做「读一个字符串 + 按目录补全」，不校验存在性 —— 文件不存在时由读图/读视频的代码
 * 报错，那里能给出更具体的消息（例如「不是可识别的图片」）。
 *
 * <p>补全时若文件名含未加引号时不合法的字符（空格、中文等），整个建议加双引号 ——
 * 与 Brigadier 的 {@code StringArgumentType} 行为一致。
 */
public final class FileArgumentType implements ArgumentType<String> {
    private final File root;

    private FileArgumentType(File root) {
        this.root = root;
    }

    public static FileArgumentType file(File root) {
        return new FileArgumentType(root);
    }

    public static String getFile(CommandContext<?> context, String name) {
        return context.getArgument(name, String.class);
    }

    @Override
    public String parse(StringReader reader) throws CommandSyntaxException {
        return reader.readString();
    }

    @Override
    public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
        String remaining = builder.getRemaining().replace("\"", "");
        int slash = remaining.lastIndexOf('/');
        String dirName = remaining.substring(0, slash + 1);
        String prefix = remaining.substring(slash + 1);
        File dir = dirName.isEmpty() ? this.root : new File(this.root, dirName);
        String[] names = dir.list();
        if (names == null) {
            return builder.buildFuture();
        }
        for (String name : names) {
            if (name.startsWith(".") || !name.startsWith(prefix)) {
                continue;
            }
            builder.suggest(quoteIfNeeded(dirName + name));
        }
        return builder.buildFuture();
    }

    private static String quoteIfNeeded(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (!StringReader.isAllowedInUnquotedString(text.charAt(i))) {
                return "\"" + text + "\"";
            }
        }
        return text;
    }
}
