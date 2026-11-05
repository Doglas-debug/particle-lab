package com.isgk.pc.client.command;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import javax.imageio.ImageIO;

/**
 * 读图并缩放，带缓存。
 *
 * <p>照抄上游 {@code net.hackermdch.exparticle.util.ImageUtil}：只用 {@code java.awt} 与
 * {@code javax.imageio}，不需要 JavaCV。图片放在 {@code <gameDir>/particleImages/} 下，
 * 命令行里的路径相对于该目录。
 *
 * <p>缓存键是「文件 + 缩放比例」两元组。原版用 fastutil 的
 * {@code Double2ObjectOpenHashMap}，这里用 {@code HashMap<Double, BufferedImage>} 表达同一件事 ——
 * 只是查表，不需要基本类型特化的那点性能。
 */
public final class ImageUtil {
    public static final File IMAGE_DIR = new File("./particleImages");
    private static final Map<File, Map<Double, BufferedImage>> CACHE = new HashMap<>();

    static {
        // 原版的静态块：同名路径是文件时删掉它，目录不存在就建。补全列表依赖目录存在才不报 null。
        if (IMAGE_DIR.exists() && IMAGE_DIR.isFile()) {
            IMAGE_DIR.delete();
        }
        if (!IMAGE_DIR.exists()) {
            IMAGE_DIR.mkdirs();
        }
    }

    private ImageUtil() {
    }

    public static BufferedImage readImage(String path, double scaling, boolean buffered) throws IOException {
        return readImage(new File(IMAGE_DIR, path), scaling, buffered);
    }

    public static BufferedImage readImage(File file, double scaling, boolean buffered) throws IOException {
        if (!buffered) {
            BufferedImage image = load(file);
            return scaling == 1.0 ? image : resize(image, scaling);
        }
        Map<Double, BufferedImage> byScaling = CACHE.computeIfAbsent(file, key -> new HashMap<>());
        BufferedImage cached = byScaling.get(scaling);
        if (cached != null) {
            return cached;
        }
        BufferedImage original = byScaling.get(1.0);
        if (original == null) {
            original = load(file);
            byScaling.put(1.0, original);
        }
        BufferedImage scaled = scaling == 1.0 ? original : resize(original, scaling);
        byScaling.put(scaling, scaled);
        return scaled;
    }

    private static BufferedImage load(File file) throws IOException {
        BufferedImage image = ImageIO.read(file);
        if (image == null) {
            throw new IOException("不是可识别的图片：" + file.getName());
        }
        return image;
    }

    private static BufferedImage resize(BufferedImage source, double scaling) {
        int width = source.getWidth();
        int height = source.getHeight();
        // 缩放后可能算出 0 像素宽高（图片很小 + scaling 很小），new BufferedImage(0, 0) 会抛异常。
        int dw = Math.max(1, (int) ((double) width * scaling));
        int dh = Math.max(1, (int) ((double) height * scaling));
        BufferedImage out = new BufferedImage(dw, dh, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = out.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        graphics.drawImage(source, 0, 0, dw, dh, 0, 0, width, height, null);
        graphics.dispose();
        return out;
    }

    /** 供补全用：目录下的文件名（跳过隐藏文件）。 */
    public static String[] getImages() {
        String[] names = IMAGE_DIR.list((dir, name) -> new File(dir, name).isFile() && !name.startsWith("."));
        return names == null ? new String[0] : names;
    }

    public static void clear() {
        CACHE.clear();
    }
}
