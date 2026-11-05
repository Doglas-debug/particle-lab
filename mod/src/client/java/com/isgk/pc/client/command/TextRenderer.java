package com.isgk.pc.client.command;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

/**
 * 把一段文字栅格化成位图，供 {@code text} 命令逐像素铺成粒子。
 *
 * <p><b>与原版的差别（有意为之）</b>：上游用 MC 自己的字体 ——
 * {@code Font.drawInBatch} 画进 {@code TextureTarget}，再 {@code glReadPixels} 读回来。
 * 26.3 里这条路径已经不存在：{@code Font} 没有 {@code drawInBatch} 了（改成
 * {@code prepareText} + {@code GlyphVisitor}），{@code RenderSystem.setProjectionMatrix}
 * 的参数从 {@code (Matrix4f, VertexSorting)} 变成 {@code (GpuBufferSlice, ProjectionType)}，
 * 且整个渲染栈换成了 renderpearl 抽象。照着上游写等于重写一遍字体渲染管线。
 *
 * <p>所以这里直接用 {@code java.awt} 画字 —— 和 {@link ImageUtil} 读图用的是同一套 JDK 能力，
 * 不进渲染线程、不碰 GPU、不需要在任何 tick 阶段被调用。代价是字形与游戏内字体不同
 * （等宽无衬线 vs MC 的像素字体），收益是零渲染状态依赖、可在命令执行线程里同步完成。
 * 对"用粒子拼字"这个用途，字形差异不影响可用性。
 */
public final class TextRenderer {
    /**
     * 基准字号。上游按 {@code 9 * scaling} 计算位图高度（MC 字体一行 9 像素），
     * 这里沿用同一个换算，让 {@code scaling} 的含义与原版一致：
     * 放大 scaling 等于提高字的分辨率，再由 {@code dpb} 决定每个像素占多少格。
     */
    private static final int BASE_HEIGHT = 9;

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
        int size = Math.max(1, (int) Math.round(BASE_HEIGHT * scale));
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
}
