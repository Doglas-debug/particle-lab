package com.isgk.pc.client.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 把一段文字栅格化成位图，供 {@code text} 命令逐像素铺成粒子。
 *
 * <p><b>字形来源</b>：直接用 MC 自己的像素字体资源，而不是系统字体。
 * 26.3 里 {@code Font.drawInBatch} 已经不存在（改成 {@code prepareText} + {@code GlyphVisitor}），
 * 整条字体渲染栈换成了 renderpearl 抽象，照着上游「画进 {@code TextureTarget} 再
 * {@code glReadPixels} 读回」写等于重写一遍渲染管线。这里绕开渲染，只借字形的原始像素：
 * <ul>
 *   <li>ASCII 与拉丁符号取自 {@code assets/minecraft/textures/font/ascii.png}
 *       （字符表在 {@code font/include/default.json} 里，16×16 格、每格 8×8）；</li>
 *   <li>其余字符（汉字等）取自 unifont 的 {@code .hex} 点阵（16×16，落在 assets 的
 *       objects 目录里）；</li>
 *   <li>两条路都取不到时整体退回 {@code java.awt} 绘制 —— 宁可字形不一样，也不能画不出字。</li>
 * </ul>
 *
 * <p><b>度量口径与 MC 一致</b>：一行 {@value #LINE_HEIGHT} 像素高、字形基线在第 7 行；
 * 每个字的步进 = 墨迹宽度 + 1（空格固定 4，取自 {@code include/space.json}）。
 * {@code scaling} 是像素放大倍数，取整数（子系统里没有半个像素的概念，非整数倍会让
 * 8×8 的格子错位、字发糊）。
 */
public final class TextRenderer {
    private static final Logger LOGGER = LoggerFactory.getLogger("particle-lab/text");

    /** 一行文字的高度（像素），与 MC 字体一致。 */
    private static final int LINE_HEIGHT = 9;
    /** ascii.png 里每格的边长（像素）。 */
    private static final int CELL = 8;
    /** 空格步进，来自 font/include/space.json 的 {@code " ": 4}。 */
    private static final int SPACE_ADVANCE = 4;
    /** 缺字字形的步进（原版会画一个空心方框，这里只留位置）。 */
    private static final int MISSING_ADVANCE = 5;

    private static final String ASCII_JSON = "minecraft:font/include/default.json";
    private static final String ASCII_PNG = "minecraft:textures/font/ascii.png";
    private static final String UNIFONT_JP = "minecraft/font/unifont_jp.zip";
    private static final String UNIFONT_ALL = "minecraft/font/unifont.zip";

    /** 加载只尝试一次：失败就一直走系统字体，不再每帧重试。 */
    private static volatile boolean loadAttempted;
    private static volatile Sheet sheet;

    private TextRenderer() {
    }

    /**
     * 把文字画成 ARGB 位图（透明背景 + 不透明白字）。
     *
     * @param text  要画的内容，调用方先 {@code component.getString()}
     * @param scale 字号倍数，{@code <= 0} 时返回 1x1 空图（与上游一致）
     */
    public static BufferedImage toImage(String text, double scale) {
        if (scale <= 0.0 || text == null || text.isEmpty()) {
            return new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        }
        int pixelScale = Math.max(1, (int) Math.round(scale));
        Sheet mc = sheet();
        if (mc != null) {
            BufferedImage image = renderMc(text, pixelScale, mc);
            if (image != null) {
                return image;
            }
        }
        return renderAwt(text, scale);
    }

    /**
     * 当前实际使用的字形来源，仅供调试与日志（{@code mc} / {@code awt}）。
     */
    public static String glyphSource() {
        return sheet() != null ? "mc" : "awt";
    }

    // ------------------------------------------------------------------
    // MC 字体
    // ------------------------------------------------------------------

    /**
     * 用 MC 字体拼一张图。遇到既不在 ascii.png 也没有 unifont 字形的码位时返回 {@code null}，
     * 由调用方整体退回系统字体 —— 混排两种字体比整段不一致更难看。
     */
    private static BufferedImage renderMc(String text, int px, Sheet mc) {
        int width = 0;
        for (int i = 0; i < text.length(); i++) {
            width += advanceAt(text.charAt(i), mc);
        }
        width = Math.max(1, width * px);
        int height = LINE_HEIGHT * px;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);

        int penX = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == ' ') {
                penX += SPACE_ADVANCE;
                continue;
            }
            if (mc.asciiAt(ch) >= 0) {
                int cell = mc.asciiAt(ch);
                int col = cell % 16;
                int row = cell / 16;
                blitAscii(image, mc.cells, col * CELL, row * CELL, penX * px, 0, px);
                penX += mc.asciiAdvance(cell);
                continue;
            }
            Glyph glyph = mc.unifont(ch);
            if (glyph == null) {
                return null;
            }
            blitUnifont(image, glyph, penX * px, 0, px);
            penX += glyph.advance();
            continue;
        }
        return image;
    }

    private static int advanceAt(char ch, Sheet mc) {
        if (ch == ' ') {
            return SPACE_ADVANCE;
        }
        int cell = mc.asciiAt(ch);
        if (cell >= 0) {
            return mc.asciiAdvance(cell);
        }
        Glyph glyph = mc.unifont(ch);
        return glyph == null ? MISSING_ADVANCE : glyph.advance();
    }

    /** 把 ascii.png 的一个 8×8 格按 {@code px} 倍放大画到目标图。 */
    private static void blitAscii(BufferedImage dst, BufferedImage src, int sx, int sy, int dx, int dy, int px) {
        for (int y = 0; y < CELL; y++) {
            for (int x = 0; x < CELL; x++) {
                if ((src.getRGB(sx + x, sy + y) >>> 24) == 0) {
                    continue;
                }
                fillRect(dst, dx + x * px, dy + y * px, px, px);
            }
        }
    }

    /**
     * 把 unifont 的点阵按 2:1 降采样后按 {@code px} 倍画出。
     *
     * <p>MC 的 unihex provider 是 2 倍过采样（{@code getOversample() == 2.0}），
     * 16×16 的点阵实际按 8×8 个逻辑像素渲染，所以横竖都要压一半。
     * 降采样用「或」而不是取平均：笔画只有 1 像素宽，平均会把细横画成半透明，或者干脆消失。
     */
    private static void blitUnifont(BufferedImage dst, Glyph glyph, int dx, int dy, int px) {
        int columns = glyph.width;
        int[] rows = glyph.rows;
        for (int y = 0; y < 8; y++) {
            int upper = rows[y * 2];
            int lower = y * 2 + 1 < 16 ? rows[y * 2 + 1] : 0;
            for (int x = 0; x < columns; x++) {
                int mask = 1 << (columns - 1 - x);
                if ((upper & mask) != 0 || (lower & mask) != 0) {
                    fillRect(dst, dx + x * px, dy + y * px, px, px);
                }
            }
        }
    }

    private static void fillRect(BufferedImage dst, int x, int y, int w, int h) {
        int maxX = Math.min(dst.getWidth(), x + w);
        int maxY = Math.min(dst.getHeight(), y + h);
        for (int yy = Math.max(0, y); yy < maxY; yy++) {
            for (int xx = Math.max(0, x); xx < maxX; xx++) {
                dst.setRGB(xx, yy, 0xFFFFFFFF);
            }
        }
    }

    private static Sheet sheet() {
        if (!loadAttempted) {
            synchronized (TextRenderer.class) {
                if (!loadAttempted) {
                    sheet = load();
                    loadAttempted = true;
                }
            }
        }
        return sheet;
    }

    private static Sheet load() {
        Minecraft minecraft;
        try {
            minecraft = Minecraft.getInstance();
        } catch (Throwable t) {
            return null;
        }
        if (minecraft == null) {
            return null;
        }
        try {
            JsonObject json = readJson(minecraft, ASCII_JSON);
            if (json == null) {
                LOGGER.warn("没有找到 {}，文字改用系统字体", ASCII_JSON);
                return null;
            }
            JsonObject ascii = null;
            int ascent = 7;
            for (JsonElement element : json.getAsJsonArray("providers")) {
                JsonObject provider = element.getAsJsonObject();
                String file = provider.has("file") ? provider.get("file").getAsString() : "";
                if (file.endsWith("ascii.png")) {
                    ascii = provider;
                    ascent = provider.has("ascent") ? provider.get("ascent").getAsInt() : 7;
                    break;
                }
            }
            if (ascii == null || !ascii.has("chars")) {
                LOGGER.warn("{} 里没有 ascii.png 的字符表，文字改用系统字体", ASCII_JSON);
                return null;
            }
            BufferedImage png = readImage(minecraft, ASCII_PNG);
            if (png == null) {
                LOGGER.warn("没有找到 {}，文字改用系统字体", ASCII_PNG);
                return null;
            }
            int[][] codepoints = new int[16][16];
            JsonArray rows = ascii.getAsJsonArray("chars");
            for (int row = 0; row < codepoints.length && row < rows.size(); row++) {
                String line = rows.get(row).getAsString();
                for (int col = 0; col < 16; col++) {
                    codepoints[row][col] = col < line.length() ? line.codePointAt(col) : -1;
                }
            }
            Sheet result = new Sheet(png, codepoints, ascent);
            result.assetsDir = findAssetsDir(minecraft);
            LOGGER.info("文字字形：MC 像素字体（ascii.png {}x{}，unifont 目录 {}）",
                    png.getWidth(), png.getHeight(), result.assetsDir == null ? "未找到" : result.assetsDir);
            return result;
        } catch (Throwable t) {
            LOGGER.warn("读取 MC 字体资源失败，文字改用系统字体", t);
            return null;
        }
    }

    private static JsonObject readJson(Minecraft minecraft, String id) throws IOException {
        Optional<Resource> resource = minecraft.getResourceManager().getResource(ResourceLocation.parse(id));
        if (resource.isEmpty()) {
            return null;
        }
        try (InputStream in = resource.get().open()) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return JsonParser.parseString(text).getAsJsonObject();
        }
    }

    private static BufferedImage readImage(Minecraft minecraft, String id) throws IOException {
        Optional<Resource> resource = minecraft.getResourceManager().getResource(ResourceLocation.parse(id));
        if (resource.isEmpty()) {
            return null;
        }
        try (InputStream in = resource.get().open()) {
            return ImageIO.read(in);
        }
    }

    /**
     * 找 assets 目录。启动器通常把 gameDir 指到版本目录（{@code .minecraft/versions/26.3-...}），
     * 有的指到 {@code .minecraft} 本身，所以从 gameDir 往上逐级试，认 {@code objects/} 与
     * {@code indexes/} 两个目录同时存在。
     */
    private static Path findAssetsDir(Minecraft minecraft) {
        if (minecraft.gameDirectory == null) {
            return null;
        }
        for (Path path = minecraft.gameDirectory.toPath(); path != null; path = path.getParent()) {
            Path assets = path.resolve("assets");
            if (Files.isDirectory(assets.resolve("objects")) && Files.isDirectory(assets.resolve("indexes"))) {
                return assets;
            }
        }
        return null;
    }

    /** 从 assets 索引里查一个对象的实际文件路径（索引记录的是 sha1 前两位/完整 hash）。 */
    private static Path objectPath(Path assetsDir, String assetName) {
        if (assetsDir == null) {
            return null;
        }
        Path indexes = assetsDir.resolve("indexes");
        if (!Files.isDirectory(indexes)) {
            return null;
        }
        try (var stream = Files.list(indexes)) {
            for (Path index : stream.sorted().toList()) {
                try (BufferedReader reader = Files.newBufferedReader(index, StandardCharsets.UTF_8)) {
                    JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
                    JsonObject objects = json.has("objects") ? json.getAsJsonObject("objects") : null;
                    if (objects == null || !objects.has(assetName)) {
                        continue;
                    }
                    String hash = objects.getAsJsonObject(assetName).get("hash").getAsString();
                    Path file = assetsDir.resolve("objects").resolve(hash.substring(0, 2)).resolve(hash);
                    if (Files.isRegularFile(file)) {
                        return file;
                    }
                } catch (RuntimeException | IOException ignored) {
                    // 单个索引文件坏了不影响整体：继续找下一个
                }
            }
        } catch (IOException ignored) {
            return null;
        }
        return null;
    }

    // ------------------------------------------------------------------
    // 系统字体（回退）
    // ------------------------------------------------------------------

    private static BufferedImage renderAwt(String text, double scale) {
        int size = Math.max(1, (int) Math.round(LINE_HEIGHT * scale));
        // 逻辑字体"SansSerif"在任何 JRE 上都有映射，不会因为没有中文字体而抛异常；
        // 中文由 java.awt 的字体回退处理。
        Font font = new Font(Font.SANS_SERIF, Font.PLAIN, size);

        // 先在一张临时画布上量尺寸：FontMetrics 需要 Graphics2D，而尺寸又决定画布大小。
        BufferedImage probe = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        Graphics2D probeGraphics = probe.createGraphics();
        probeGraphics.setFont(font);
        FontMetrics metrics = probeGraphics.getFontMetrics();
        int width = Math.max(1, metrics.stringWidth(text));
        int height = Math.max(1, metrics.getHeight());
        int ascent = metrics.getAscent();
        probeGraphics.dispose();

        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setFont(font);
        // 关闭抗锯齿：粒子是离散像素点，灰边会让字发糊、边缘粒子颜色变淡。
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        graphics.setColor(Color.WHITE);
        graphics.drawString(text, 0, ascent);
        graphics.dispose();
        return image;
    }

    // ------------------------------------------------------------------
    // 字形表
    // ------------------------------------------------------------------

    /** ascii.png 的格子 + 按需加载的 unifont 表。 */
    private static final class Sheet {
        final BufferedImage cells;
        final int[][] codepoints;
        final int ascent;
        Path assetsDir;

        private final Map<Integer, Integer> asciiIndex = new HashMap<>();
        private final Map<Integer, Integer> asciiAdvance = new HashMap<>();
        private Map<Integer, Glyph> unifontJp;
        private Map<Integer, Glyph> unifontAll;

        Sheet(BufferedImage cells, int[][] codepoints, int ascent) {
            this.cells = cells;
            this.codepoints = codepoints;
            this.ascent = ascent;
            for (int row = 0; row < 16; row++) {
                for (int col = 0; col < 16; col++) {
                    int cp = codepoints[row][col];
                    if (cp > 0 && !asciiIndex.containsKey(cp)) {
                        asciiIndex.put(cp, row * 16 + col);
                        asciiAdvance.put(row * 16 + col, inkWidth(col, row) + 1);
                    }
                }
            }
        }

        /** 字符在 ascii.png 里的格子编号（{@code row*16+col}），没有则 -1。 */
        int asciiAt(char ch) {
            Integer cell = asciiIndex.get((int) ch);
            return cell == null ? -1 : cell;
        }

        int asciiAdvance(int cell) {
            return asciiAdvance.getOrDefault(cell, CELL + 1);
        }

        /** 格子里最右一个不透明像素的列号 + 1；整格空时返回 0。 */
        private int inkWidth(int col, int row) {
            int best = 0;
            for (int y = 0; y < CELL; y++) {
                for (int x = 0; x < CELL; x++) {
                    if ((cells.getRGB(col * CELL + x, row * CELL + y) >>> 24) != 0) {
                        best = Math.max(best, x + 1);
                    }
                }
            }
            return best;
        }

        /** unifont 点阵；{@link Glyph#rows()} 是 16 行、每行低位对齐存 {@link Glyph#width()} 个像素。 */
        synchronized Glyph unifont(char ch) {
            int cp = ch;
            if (unifontJp == null) {
                unifontJp = readHex(UNIFONT_JP);
            }
            Glyph glyph = unifontJp.get(cp);
            if (glyph != null) {
                return glyph;
            }
            if (unifontAll == null) {
                unifontAll = readHex(UNIFONT_ALL);
            }
            return unifontAll.get(cp);
        }

        /**
         * 读 unifont 的 hex 文件。每行 {@code 码位:16 进制点阵}，64 个 hex = 16×16，32 个 = 8×16。
         * 这里顺手把每行压成「每两个像素取或」的宽度，省掉渲染时再算。
         */
        private Map<Integer, Glyph> readHex(String assetName) {
            Map<Integer, Glyph> result = new HashMap<>();
            Path file = objectPath(assetsDir, assetName);
            if (file == null) {
                LOGGER.warn("没有找到资产 {}，这部分字改用系统字体", assetName);
                return result;
            }
            try (InputStream in = Files.newInputStream(file);
                 ZipInputStream zip = new ZipInputStream(in)) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    if (!entry.getName().endsWith(".hex")) {
                        continue;
                    }
                    BufferedReader reader = new BufferedReader(new InputStreamReader(zip, StandardCharsets.UTF_8));
                    String line;
                    while ((line = reader.readLine()) != null) {
                        int colon = line.indexOf(':');
                        if (colon <= 0) {
                            continue;
                        }
                        int codepoint;
                        String hex;
                        try {
                            codepoint = Integer.parseInt(line.substring(0, colon).trim(), 16);
                            hex = line.substring(colon + 1).trim();
                        } catch (NumberFormatException e) {
                            continue;
                        }
                        int pixelWidth = hex.length() * 4 / 16;
                        if (pixelWidth != 8 && pixelWidth != 16) {
                            continue;
                        }
                        int nibbles = pixelWidth / 4;
                        int compressed = pixelWidth / 2;
                        int[] rows = new int[16];
                        for (int row = 0; row < 16; row++) {
                            int from = row * nibbles;
                            if (from + nibbles > hex.length()) {
                                break;
                            }
                            int value = Integer.parseInt(hex.substring(from, from + nibbles), 16);
                            int merged = 0;
                            for (int x = 0; x < compressed; x++) {
                                boolean on = ((value >>> (pixelWidth - 1 - x * 2)) & 1) != 0
                                        || ((value >>> (pixelWidth - 2 - x * 2)) & 1) != 0;
                                if (on) {
                                    merged |= 1 << (compressed - 1 - x);
                                }
                            }
                            rows[row] = merged;
                        }
                        result.putIfAbsent(codepoint, new Glyph(rows, compressed));
                    }
                }
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("解析 {} 失败", assetName, e);
            }
            LOGGER.info("unifont {} 载入 {} 个字形", assetName, result.size());
            return result;
        }
    }

    /**
     * unifont 的一个字形：{@code rows} 是 16 行，每行低位对齐存 {@code width} 个像素；
     * {@code width} 是降采样后的逻辑宽度（16 像素点阵 → 8，8 像素 → 4）。
     *
     * <p>advance 用 MC 的 {@code UnihexProvider$Glyph} 口径：原始宽度（= {@code width * 2}）的一半加 1。
     */
    private record Glyph(int[] rows, int width) {
        int advance() {
            return width + 1;
        }
    }
}
