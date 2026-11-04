/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.common.collect.Maps
 */
package com.isgk.exparticle.util;

import com.google.common.collect.Maps;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import javax.imageio.ImageIO;

public class ImageUtil {
    private static final Map<File, Map<Double, BufferedImage>> IMAGEBUF = Maps.newHashMap();
    private static final File IMAGEDIR = new File("./particleImages");

    public static BufferedImage readImage(String path, double scaling, boolean buffered) throws IOException {
        BufferedImage dbi;
        File imageFile = new File(IMAGEDIR, path);
        if (buffered) {
            if (IMAGEBUF.containsKey(imageFile)) {
                Map<Double, BufferedImage> b = IMAGEBUF.get(imageFile);
                if (b.containsKey(scaling)) {
                    dbi = b.get(scaling);
                } else {
                    BufferedImage bi = b.get(1.0);
                    int width = bi.getWidth();
                    int height = bi.getHeight();
                    int dw = (int)((double)width * scaling);
                    int dh = (int)((double)height * scaling);
                    dbi = new BufferedImage(dw, dh, bi.getType());
                    Graphics2D g = dbi.createGraphics();
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    g.drawImage(bi, 0, 0, dw, dh, 0, 0, width, height, null);
                    g.dispose();
                    b.put(scaling, dbi);
                }
            } else {
                HashMap b = Maps.newHashMap();
                BufferedImage bi = ImageIO.read(imageFile);
                if (scaling == 1.0) {
                    dbi = bi;
                    b.put(1.0, dbi);
                } else {
                    int width = bi.getWidth();
                    int height = bi.getHeight();
                    int dw = (int)((double)width * scaling);
                    int dh = (int)((double)height * scaling);
                    dbi = new BufferedImage(dw, dh, bi.getType());
                    Graphics2D g = dbi.createGraphics();
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    g.drawImage(bi, 0, 0, dw, dh, 0, 0, width, height, null);
                    g.dispose();
                    b.put(scaling, dbi);
                    b.put(1.0, bi);
                    b.put(scaling, dbi);
                }
                IMAGEBUF.put(imageFile, b);
            }
        } else {
            BufferedImage bi = ImageIO.read(imageFile);
            int width = bi.getWidth();
            int height = bi.getHeight();
            int dw = (int)((double)width * scaling);
            int dh = (int)((double)height * scaling);
            dbi = new BufferedImage(dw, dh, bi.getType());
            Graphics2D g = dbi.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(bi, 0, 0, dw, dh, 0, 0, width, height, null);
            g.dispose();
        }
        return dbi;
    }

    public static String[] getImages() {
        return (String[])Arrays.stream(IMAGEDIR.listFiles(file -> file.isFile())).map(file -> file.getName()).toArray(String[]::new);
    }

    public static void clear() {
        IMAGEBUF.clear();
    }

    static {
        if (IMAGEDIR.exists() && IMAGEDIR.isFile()) {
            IMAGEDIR.delete();
        }
        if (!IMAGEDIR.exists()) {
            IMAGEDIR.mkdirs();
        }
    }
}

