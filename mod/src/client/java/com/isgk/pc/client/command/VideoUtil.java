package com.isgk.pc.client.command;

import com.isgk.pc.client.ClientMessages;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import org.jcodec.api.MediaInfo;
import org.jcodec.api.awt.AWTFrameGrab;
import org.jcodec.common.DemuxerTrackMeta;
import org.jcodec.common.io.NIOUtils;
import org.jcodec.common.io.SeekableByteChannel;

/**
 * 视频解码：把 MP4/MOV 的每一帧变成 {@link BufferedImage} 喂给粒子生成器。
 *
 * <p><b>与上游的差异是解码器</b>：上游用 JavaCV（FFmpeg 绑定），要随模组带
 * Windows/Linux/macOS 三套 native，加起来比整个模组大两个数量级。这里改用
 * <a href="https://github.com/jcodec/jcodec">jcodec</a> —— 纯 Java 的 H.264/MP4
 * 解码器，约 2MB、零 native。代价是容器与编码受限：只认 MP4/MOV(H.264)、
 * MJPEG、PNG 序列，不认 WebM/VP9/AV1。遇到解不了的格式会明确报错，不会静默不出粒子。
 *
 * <p><b>播放节奏</b>：上游用一个 5 线程池，每个视频占一个线程，按
 * {@code (now - start) > frameIndex * 1000 / fps} 判断"该出下一帧了"，没到就
 * {@code sleep(10)} 空转。这里用单线程 {@link ScheduledExecutorService} 按帧间隔
 * 调度，省掉空转，也天然串行化（同一时刻只有一个视频在推进，同一视频不会重入）。
 */
public final class VideoUtil {
    /** 视频根目录，相对游戏工作目录 —— 与 {@link ImageUtil#IMAGE_DIR} 同一个约定。 */
    public static final File VIDEO_DIR = new File("./particleVideos");

    /**
     * 解码线程。daemon 保证游戏退出时不会挂住 JVM。
     *
     * <p>单线程而不是上游的 5 线程：粒子的生成必须回到主线程
     * （{@code ParticleEngine.add} 不是线程安全的），真正并行的只有"解码"这一小段，
     * 多线程收益很小；而串行能保证多个视频互不抢粒子，也保证同一视频的
     * {@code scheduleAtFixedRate} 不会在上一帧还没处理完时重入。
     */
    private static final ScheduledExecutorService DECODER =
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "particle-lab-video");
                thread.setDaemon(true);
                return thread;
            });

    static {
        if (VIDEO_DIR.exists() && VIDEO_DIR.isFile()) {
            // 同名路径是个文件（历史遗留）→ 删掉建目录，否则 mkdirs 会失败且没有提示
            VIDEO_DIR.delete();
        }
        if (!VIDEO_DIR.exists()) {
            VIDEO_DIR.mkdirs();
        }
    }

    private VideoUtil() {
    }

    /** {@link #VIDEO_DIR} 下的文件名（跳过隐藏文件），供补全与面板列表用。 */
    public static String[] getVideos() {
        String[] names = VIDEO_DIR.list((dir, name) -> new File(dir, name).isFile() && !name.startsWith("."));
        return names == null ? new String[0] : names;
    }

    /**
     * 播放 {@link #VIDEO_DIR} 下的一个视频，每一帧都交给 {@code consumer}。
     *
     * @param path     相对 {@link #VIDEO_DIR} 的路径
     * @param consumer 每帧回调（在主线程执行）；返回 {@code false} 表示粒子已全部消失，停止播放
     */
    public static void decoder(String path, Predicate<BufferedImage> consumer) {
        File file = new File(VIDEO_DIR, path);
        if (!file.isFile()) {
            ClientMessages.error(new java.io.IOException("找不到视频：" + file.getPath()));
            return;
        }
        SeekableByteChannel channel;
        try {
            channel = NIOUtils.readableChannel(file);
        } catch (java.io.IOException e) {
            ClientMessages.error(e);
            return;
        }
        AWTFrameGrab grabber;
        int totalFrames;
        double fps;
        try {
            grabber = AWTFrameGrab.createAWTFrameGrab(channel);
            DemuxerTrackMeta meta = grabber.getVideoTrack().getMeta();
            totalFrames = meta == null ? -1 : meta.getTotalFrames();
            // jcodec 的 MediaInfo 只有分辨率，没有帧率 —— 帧率只能用
            // "总帧数 / 总时长(秒)" 反算。这是本实现与上游唯一的语义近似：
            // 上游拿的是容器声明的 frame rate，这里拿的是实际平均帧率，
            // 对定帧率视频两者相同，对可变帧率视频这里会更均匀。
            double duration = meta == null ? 0.0 : meta.getTotalDuration();
            if (totalFrames > 0 && duration > 0.0) {
                fps = totalFrames / duration;
            } else {
                fps = 24.0;
            }
            MediaInfo info = grabber.getMediaInfo();
            if (info == null) {
                throw new java.io.IOException("视频没有可用的媒体信息");
            }
        } catch (java.io.IOException | RuntimeException | org.jcodec.api.JCodecException e) {
            closeQuietly(channel);
            ClientMessages.error(new java.io.IOException(
                    "无法解析视频 " + path + "（jcodec 只支持 MP4/MOV(H.264)、MJPEG、PNG 序列）：" + e.getMessage(), e));
            return;
        }
        if (totalFrames <= 0) {
            // 没有帧数元数据时给一个上限，避免流式容器无限播下去
            totalFrames = (int) Math.round(fps * 60.0);
        }
        long intervalMs = Math.max(1L, Math.round(1000.0 / fps));
        ClientMessages.info(String.format(Locale.ROOT, "播放 %s：%d 帧 / %.2f fps", path, totalFrames, fps));
        new FramePlayer(grabber, channel, consumer, totalFrames, intervalMs).schedule();
    }

    /** 一帧一帧推进的状态机，调度与停止都由它自己管。 */
    private static final class FramePlayer {
        /** 等主线程跑完这一帧的上限。超过就放弃播放，避免主线程卡死时永远挂着。 */
        private static final long FRAME_TIMEOUT_SECONDS = 10L;

        private final AWTFrameGrab grabber;
        private final SeekableByteChannel channel;
        private final Predicate<BufferedImage> consumer;
        private final int totalFrames;
        private final long intervalMs;
        private int frame;
        private ScheduledFuture<?> future;

        private FramePlayer(AWTFrameGrab grabber, SeekableByteChannel channel,
                            Predicate<BufferedImage> consumer, int totalFrames, long intervalMs) {
            this.grabber = grabber;
            this.channel = channel;
            this.consumer = consumer;
            this.totalFrames = totalFrames;
            this.intervalMs = intervalMs;
        }

        private void schedule() {
            this.future = DECODER.scheduleAtFixedRate(this::step, 0L, this.intervalMs, TimeUnit.MILLISECONDS);
        }

        /**
         * 播放一帧。
         *
         * <p>三个分支：①已经播完 → 停；②解不出图（帧间损坏/格式不支持）→ 跳过这一帧继续，
         * 而不是中断整段播放；③{@code consumer} 返回 false（粒子全灭）→ 停。
         *
         * <p>回调必须回到主线程：{@code ParticleEngine.createParticle} 会改世界渲染状态。
         * 用 {@link CompletableFuture} 把结果传回来 —— 不等待的话解码线程会以 fps 的速度
         * 把任务堆给主线程，主线程真卡一次就积压几十帧，恢复后一秒内把整段视频糊完。
         */
        private void step() {
            try {
                if (this.frame >= this.totalFrames) {
                    stop();
                    return;
                }
                BufferedImage image;
                try {
                    image = this.grabber.getFrame();
                } catch (java.io.IOException e) {
                    this.frame++;
                    return;
                }
                if (image == null) {
                    this.frame++;
                    return;
                }
                this.frame++;
                Minecraft mc = Minecraft.getInstance();
                CompletableFuture<Boolean> done = new CompletableFuture<>();
                mc.execute(() -> {
                    try {
                        done.complete(this.consumer.test(image));
                    } catch (RuntimeException e) {
                        done.completeExceptionally(e);
                    }
                });
                boolean alive;
                try {
                    alive = done.get(FRAME_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                } catch (TimeoutException e) {
                    // 主线程没在合理时间内跑完：多半是卡在加载世界/切换维度，
                    // 继续等下去只会积压，直接停播并提示
                    ClientMessages.error(new java.io.IOException("视频播放超时：主线程 10 秒没有处理完一帧"));
                    stop();
                    return;
                } catch (ExecutionException e) {
                    ClientMessages.error(e.getCause() instanceof RuntimeException runtime
                            ? runtime : new java.io.IOException("视频帧处理失败", e.getCause()));
                    stop();
                    return;
                }
                if (!alive) {
                    stop();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                stop();
            } catch (RuntimeException e) {
                ClientMessages.error(e);
                stop();
            }
        }

        private void stop() {
            if (this.future != null) {
                this.future.cancel(false);
                this.future = null;
            }
            closeQuietly(this.channel);
        }
    }

    private static void closeQuietly(SeekableByteChannel channel) {
        if (channel != null) {
            try {
                channel.close();
            } catch (java.io.IOException ignored) {
                // 关闭失败不影响已经播出去的帧，也没有补救动作
            }
        }
    }
}
