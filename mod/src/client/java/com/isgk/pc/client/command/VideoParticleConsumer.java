package com.isgk.pc.client.command;

import com.isgk.pc.client.ClientMessages;
import com.isgk.pc.client.IColorAccess;
import com.isgk.pc.client.IParticle;
import com.isgk.pc.expr.ExpressionUtil;
import com.isgk.pc.expr.IExecutable;
import com.isgk.pc.expr.ParticleStruct;
import com.isgk.pc.particle.ParticleSpec;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.function.Predicate;
import net.minecraft.client.particle.Particle;

/**
 * 视频的「每帧消费者」：把一帧画面铺成粒子，之后每帧只改颜色。
 *
 * <p><b>这是上游最反直觉的一处设计，照抄不改</b>：视频不是「每帧重新生成一批粒子」，
 * 而是<b>第一帧铺满</b>（每个像素一个粒子，不透明与否都生成），之后每帧只把新帧的
 * 颜色写到对应位置的老粒子上。于是画面能「动」的前提是粒子活得够久 —— 一旦粒子
 * 全部到期消失，视频就结束。<b>寿命（{@code age}）必须足够长</b>，否则只能看到第一帧。
 *
 * <p>上游在首帧用的是 {@code alpha = 1.0f} 而不是像素自身的 alpha，这里保持一致：
 * 否则透明区域根本没有粒子，后面几帧想在那里显色就无处可写。
 *
 * <p>本类的方法只在客户端主线程执行 —— {@link VideoUtil} 用 {@code mc.execute} 把每帧
 * 送回主线程，所以这里的 {@code spawn}/{@code spawnCustom} 不需要额外同步。
 */
final class VideoParticleConsumer implements Predicate<BufferedImage> {
    /** 首帧要铺的粒子数上限。超过就不铺，避免一帧生成几万个粒子把客户端卡死。 */
    private static final int MAX_PIXELS = 20000;

    private final ParticleSpec spec;
    private final boolean custom;
    private final IExecutable attrExe;
    private final ParticleStruct data;
    /** 0 = 还没铺过，1 = 正在铺，2 = 已铺完，可以开始改色。 */
    private int init;
    private Particle[][] particles;
    private int dw;
    private int dh;

    VideoParticleConsumer(ParticleSpec spec, boolean custom) {
        this.spec = spec;
        this.custom = custom;
        this.attrExe = custom ? ExpressionUtil.parse(spec.attrExpression) : null;
        this.data = this.attrExe != null ? this.attrExe.getData() : new ParticleStruct();
    }

    @Override
    public boolean test(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        this.dw = Math.max(1, (int) (width * this.spec.scaling));
        this.dh = Math.max(1, (int) (height * this.spec.scaling));
        BufferedImage scaled = new BufferedImage(this.dw, this.dh, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = scaled.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(image, 0, 0, this.dw, this.dh, 0, 0, width, height, null);
        g.dispose();

        int[][] rotateFlipMat = ParticleRunner.rotateFlipMat(
                this.spec.xRotate, this.spec.yRotate, this.spec.zRotate, this.spec.flipMode, this.dh, this.dw);
        double[][] matrix = this.spec.imageMatrix == null
                ? null : com.isgk.pc.expr.MatrixUtil.toMat(this.spec.imageMatrix);

        if (this.init == 0) {
            this.init = 1;
            if ((long) this.dw * this.dh > MAX_PIXELS) {
                ClientMessages.warn("视频缩放到 " + this.dw + "x" + this.dh + " 共 "
                        + ((long) this.dw * this.dh) + " 个像素，超过上限 " + MAX_PIXELS
                        + "，请把 scaling 调小。");
                this.init = 2;
                return false;
            }
            this.particles = new Particle[this.dh][this.dw];
            for (int row = 0; row < this.dh; row++) {
                for (int col = 0; col < this.dw; col++) {
                    int pixel = scaled.getRGB(col, row);
                    float red = ((pixel & 0xFF0000) >>> 16) / 255.0f;
                    float green = ((pixel & 0xFF00) >>> 8) / 255.0f;
                    float blue = (pixel & 0xFF) / 255.0f;
                    double[][] pos = com.isgk.pc.expr.MatrixUtil.matDiv(
                            com.isgk.pc.expr.MatrixUtil.matMul(rotateFlipMat,
                                    new int[][]{{col}, {row}, {0}, {1}}),
                            this.spec.dpb);
                    if (matrix != null) {
                        pos = com.isgk.pc.expr.MatrixUtil.matMul(matrix, pos);
                    }
                    double x = this.spec.pos.x + pos[0][0];
                    double y = this.spec.pos.y + pos[1][0];
                    double z = this.spec.pos.z + pos[2][0];
                    if (this.custom) {
                        if (this.attrExe != null) {
                            try {
                                this.attrExe.invoke();
                            } catch (RuntimeException e) {
                                ClientMessages.error(e);
                                this.init = 2;
                                return false;
                            }
                        }
                        // 上游在这里用 data2 写颜色，data2 就是 attrExe 的 data；
                        // 也就是说 attr 表达式算出的属性会被像素颜色覆盖掉颜色部分，
                        // 其余属性（size/light/gravity/friction/速度）保留。
                        this.data.cr = red;
                        this.data.cg = green;
                        this.data.cb = blue;
                        this.data.alpha = 1.0;
                        this.particles[row][col] = ParticleRunner.spawnCustom(this.spec, this.data, x, y, z);
                    } else {
                        this.particles[row][col] = ParticleRunner.spawn(this.spec, x, y, z, red, green, blue, 1.0f);
                    }
                }
            }
            this.init = 2;
            return true;
        }

        // 非首帧：把新一帧的颜色写到仍存活的粒子身上。alpha 保持不变（上游 setColor 只改 RGB）。
        boolean alive = false;
        for (int row = 0; row < this.dh; row++) {
            for (int col = 0; col < this.dw; col++) {
                Particle particle = this.particles[row][col];
                if (particle == null || !particle.isAlive()) {
                    continue;
                }
                int pixel = scaled.getRGB(col, row);
                float red = ((pixel & 0xFF0000) >>> 16) / 255.0f;
                float green = ((pixel & 0xFF00) >>> 8) / 255.0f;
                float blue = (pixel & 0xFF) / 255.0f;
                if (particle instanceof IColorAccess color) {
                    color.writeColor(red, green, blue, color.alphaValue());
                } else if (particle instanceof IParticle ip) {
                    ip.setColorAndAlpha(red, green, blue, 1.0f);
                }
                alive = true;
            }
        }
        return alive;
    }
}
