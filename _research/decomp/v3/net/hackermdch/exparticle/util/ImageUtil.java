/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.common.collect.Maps
 *  it.unimi.dsi.fastutil.doubles.Double2ObjectOpenHashMap
 */
package net.hackermdch.exparticle.util;

import com.google.common.collect.Maps;
import it.unimi.dsi.fastutil.doubles.Double2ObjectOpenHashMap;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import javax.imageio.ImageIO;

public class ImageUtil {
    public static final File IMAGE_DIR = new File("./particleImages");
    private static final Map<File, Double2ObjectOpenHashMap<BufferedImage>> IMAGE_BUF = Maps.newHashMap();

    public static BufferedImage readImage(String path, double scaling, boolean buffered) throws IOException {
        return ImageUtil.readImage(new File(IMAGE_DIR, path), scaling, buffered);
    }

    public static BufferedImage readImage(File file, double scaling, boolean buffered) throws IOException {
        BufferedImage resultImage;
        if (buffered) {
            if (IMAGE_BUF.containsKey(file)) {
                Double2ObjectOpenHashMap<BufferedImage> buf = IMAGE_BUF.get(file);
                if (buf.containsKey(scaling)) {
                    resultImage = (BufferedImage)buf.get(scaling);
                } else {
                    BufferedImage image = (BufferedImage)buf.get(1.0);
                    int width = image.getWidth();
                    int height = image.getHeight();
                    int dw = (int)((double)width * scaling);
                    int dh = (int)((double)height * scaling);
                    resultImage = new BufferedImage(dw, dh, image.getType());
                    Graphics2D graphics = resultImage.createGraphics();
                    graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    graphics.drawImage(image, 0, 0, dw, dh, 0, 0, width, height, null);
                    graphics.dispose();
                    buf.put(scaling, (Object)resultImage);
                }
            } else {
                Double2ObjectOpenHashMap buf = new Double2ObjectOpenHashMap();
                BufferedImage image = ImageIO.read(file);
                if (scaling == 1.0) {
                    resultImage = image;
                    buf.put(1.0, (Object)image);
                } else {
                    int width = image.getWidth();
                    int height = image.getHeight();
                    int dw = (int)((double)width * scaling);
                    int dh = (int)((double)height * scaling);
                    resultImage = new BufferedImage(dw, dh, image.getType());
                    Graphics2D graphics = resultImage.createGraphics();
                    graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    graphics.drawImage(image, 0, 0, dw, dh, 0, 0, width, height, null);
                    graphics.dispose();
                    buf.put(1.0, (Object)image);
                    buf.put(scaling, (Object)resultImage);
                }
                IMAGE_BUF.put(file, (Double2ObjectOpenHashMap<BufferedImage>)buf);
            }
        } else {
            BufferedImage bi = ImageIO.read(file);
            int width = bi.getWidth();
            int height = bi.getHeight();
            int dw = (int)((double)width * scaling);
            int dh = (int)((double)height * scaling);
            resultImage = new BufferedImage(dw, dh, bi.getType());
            Graphics2D g = resultImage.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(bi, 0, 0, dw, dh, 0, 0, width, height, null);
            g.dispose();
        }
        return resultImage;
    }

    public static String[] getImages() {
        return (String[])Arrays.stream(Objects.requireNonNull(IMAGE_DIR.listFiles(File::isFile))).map(File::getName).toArray(String[]::new);
    }

    public static void clear() {
        IMAGE_BUF.clear();
    }

    static {
        if (IMAGE_DIR.exists() && IMAGE_DIR.isFile()) {
            IMAGE_DIR.delete();
        }
        if (!IMAGE_DIR.exists()) {
            IMAGE_DIR.mkdirs();
        }
    }
}

