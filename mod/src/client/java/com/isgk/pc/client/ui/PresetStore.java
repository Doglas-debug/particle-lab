package com.isgk.pc.client.ui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 面板预设的落盘层：一个 JSON 文件，{@code 名字 → 「键=值;键=值」} 的扁平映射。
 *
 * <p>为什么用扁平字符串而不是结构化的 JSON 对象：预设的本质就是「面板当前那一行参数」，
 * 而那一行已经有一个格式了（紧凑 {@code 键=值}，面板存取页里可以直接粘给别人）。
 * 再定义一套结构化 schema，就得维护两个真相、两套兼容规则，而这两者永远会走散 ——
 * 存进去的键名改了，文件里老预设就静默失效。
 *
 * <p>读不懂的行**保留原文**：面板版本不同，老预设里可能有现在已经没有的键，
 * 丢掉就等于把别人的调好的东西毁了；参数解析本来就会忽略认不出的键。
 *
 * <p>这个类不碰任何 DOM/GUI 状态，只做文件进出 —— 方便在没有界面的情况下验证。
 */
public final class PresetStore {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private PresetStore() {
    }

    public static Path file() {
        return FabricLoader.getInstance().getConfigDir()
                .resolve("particle-lab").resolve("presets.json");
    }

    /** 全部预设，按名字排序。读不到文件时返回空表，不抛。 */
    public static Map<String, String> load() {
        Map<String, String> out = new TreeMap<>();
        Path path = file();
        if (!Files.isRegularFile(path)) {
            return out;
        }
        try {
            String text = Files.readString(path, StandardCharsets.UTF_8);
            JsonElement root = JsonParser.parseString(text);
            if (!root.isJsonObject()) {
                return out;
            }
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject().entrySet()) {
                if (e.getValue().isJsonPrimitive()) {
                    out.put(e.getKey(), e.getValue().getAsString());
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // 文件坏了就当没有：预设是便利功能，不该让面板打不开
            return new TreeMap<>();
        }
        return out;
    }

    /** 写一条，返回是否是覆盖已有名字。 */
    public static boolean save(String name, String params) {
        Map<String, String> all = load();
        boolean existed = all.containsKey(name);
        all.put(name, params);
        write(all);
        return existed;
    }

    /** 删一条，返回是否真的删掉了。 */
    public static boolean delete(String name) {
        Map<String, String> all = load();
        if (all.remove(name) == null) {
            return false;
        }
        write(all);
        return true;
    }

    public static List<String> names() {
        return new ArrayList<>(load().keySet());
    }

    private static void write(Map<String, String> all) {
        JsonObject root = new JsonObject();
        for (Map.Entry<String, String> e : all.entrySet()) {
            root.addProperty(e.getKey(), e.getValue());
        }
        Path path = file();
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(root), StandardCharsets.UTF_8);
        } catch (IOException e) {
            // 写不进去就是写不进去（只读盘/权限），上层会看到列表没变
            throw new IllegalStateException("预设文件写不进去：" + path, e);
        }
    }

    /** 无方块面板上一次的参数行落在这里；与 presets.json 分开，因为它是「自动」的一份。 */
    private static Path lastPanelFile() {
        return FabricLoader.getInstance().getConfigDir()
                .resolve("particle-lab").resolve("panel-last.txt");
    }

    /** 读回上次的面板参数行；没有文件时返回 {@code null}。 */
    public static String lastPanel() {
        Path path = lastPanelFile();
        if (!Files.isRegularFile(path)) {
            return null;
        }
        try {
            return Files.readString(path, StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * 存下这次的面板参数。
     *
     * <p>写失败只打日志不抛：这是「下次打开参数还在」的便利，磁盘出问题不该让面板崩掉，
     * 也不该影响正在调的那些参数（它们已经在引擎里生效了）。
     */
    public static void saveLastPanel(String params) {
        Path path = lastPanelFile();
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, params == null ? "" : params, StandardCharsets.UTF_8);
        } catch (IOException e) {
            System.err.println("[particle-lab] 保存面板参数失败：" + e.getMessage());
        }
    }
}