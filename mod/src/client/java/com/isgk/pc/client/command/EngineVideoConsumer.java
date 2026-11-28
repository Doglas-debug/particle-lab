package com.isgk.pc.client.command;

import com.isgk.pc.client.ClientMessages;
import com.isgk.pc.client.engine.EngineParticle;
import com.isgk.pc.client.engine.EngineParticles;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

/**
 * 把视频逐帧铺成自研引擎粒子：首帧铺点，之后只改颜色。
 *
 * <h2>为什么不能每帧重铺</h2>
 * {@code engine image} 那条路每次都会新建一批粒子。视频按 24fps 算，重铺等于每秒生成
 * 几万颗，几秒之后客户端就被自己铺的粒子埋掉。老通道那边也是同一个思路：
 * 首帧建粒子、后续帧改颜色（见 {@link VideoParticleConsumer}）。
 *
 * <h2>位置只算一次</h2>
 * 与老通道视频的差别在这里。老通道每帧按矩阵重算位置，因为它没有力场；引擎粒子
 * 铺出来之后就接力场、表达式、生命周期，重算位置会把那些结果覆盖掉。代价是视频平面
 * 不跟着镜头转 —— 要换朝向先用 {@code engine orient} 摆好，或者重新发一次命令。
 */
final class EngineVideoConsumer implements Predicate<BufferedImage> {
    /** 首帧要铺的粒子数上限，与 {@code engine image} 的铺点上限一致。 */
    private static final int MAX_PIXELS = 16384;
    /** 引擎媒体的固定观感参数，与 {@code spawnEngineBitmap} 保持同一套。 */
    private static final double SIZE_SCALE = 1.6;

    private final Vec3 center;
    private final double scaling;
    private final double dpb;
    private final double rotate;
    private final int flip;
    /** 首帧铺出来的粒子，行优先；{@code null} 表示还没铺过。 */
    private List<EngineParticle> particles;
    private int dw;
    private int dh;

    EngineVideoConsumer(Vec3 center, double scaling, double dpb, double rotate, int flip) {
        this.center = center;
        this.scaling = scaling;
        this.dpb = dpb;
        this.rotate = rotate;
        this.flip = flip;
    }

    @Override
    public boolean test(BufferedImage image) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return false;
        }
        int width = Math.max(1, (int) (image.getWidth() * this.scaling));
        int height = Math.max(1, (int) (image.getHeight() * this.scaling));
        if (this.particles == null) {
            if ((long) width * height > MAX_PIXELS) {
                ClientMessages.warn("视频缩放到 " + width + "x" + height + " 共 " + ((long) width * height)
                        + " 个像素，超过上限 " + MAX_PIXELS + "，请把 scaling 调小。");
                return false;
            }
            List<EngineParticle> spawned = new ArrayList<>();
            int count = EngineParticles.spawnImageCollect(mc.level, this.center, scale(image, width, height),
                    1.0 / this.dpb, MAX_PIXELS, EngineParticles.MODE_BILLBOARD, SIZE_SCALE,
                    EngineParticle.LIGHT_FULL, this.rotate, this.flip, spawned);
            if (count == 0 || spawned.isEmpty()) {
                ClientMessages.warn("视频首帧没有不透明的像素，所以没有铺出任何粒子。");
                return false;
            }
            this.particles = spawned;
            this.dw = width;
            this.dh = height;
            ClientMessages.info("自研引擎：视频首帧 " + width + "x" + height + " → " + count
                    + " 颗，之后逐帧改颜色。");
            return true;
        }
        BufferedImage frame = scale(image, this.dw, this.dh);
        int index = 0;
        for (int row = 0; row < this.dh; row++) {
            for (int col = 0; col < this.dw; col++) {
                int pixel = frame.getRGB(col, row);
                if ((pixel >>> 24) == 0) {
                    continue;
                }
                if (index >= this.particles.size()) {
                    // 首帧到过上限：这些像素本来就没有对应粒子，没有可改的东西
                    return true;
                }
                this.particles.get(index++).setColor(pixel);
            }
        }
        return true;
    }

    /** 与老通道视频同一套缩放（双线性、ARGB），两边的 {@code scaling} 才是同一个意思。 */
    private static BufferedImage scale(BufferedImage image, int width, int height) {
        BufferedImage scaled = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = scaled.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(image, 0, 0, width, height, 0, 0, image.getWidth(), image.getHeight(), null);
        g.dispose();
        return scaled;
    }
}
