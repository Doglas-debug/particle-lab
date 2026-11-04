/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.common.util.concurrent.ThreadFactoryBuilder
 *  net.minecraft.ChatFormatting
 *  net.minecraft.network.chat.ClickEvent
 *  net.minecraft.network.chat.ClickEvent$Action
 *  net.minecraft.network.chat.Component
 *  net.minecraft.network.chat.MutableComponent
 *  net.minecraft.network.chat.Style
 *  org.bytedeco.javacv.FFmpegFrameGrabber
 *  org.bytedeco.javacv.Frame
 *  org.bytedeco.javacv.Java2DFrameConverter
 */
package net.hackermdch.exparticle.util;

import com.google.common.util.concurrent.ThreadFactoryBuilder;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.function.Predicate;
import net.hackermdch.exparticle.ExParticleClient;
import net.hackermdch.exparticle.util.ClientMessageUtil;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import org.bytedeco.javacv.FFmpegFrameGrabber;
import org.bytedeco.javacv.Frame;
import org.bytedeco.javacv.Java2DFrameConverter;

public class VideoUtil {
    public static final File VIDEO_DIR = new File("./particleVideos");
    private static final ThreadPoolExecutor VIDEO_DECODER_THREAD_POOL = new ScheduledThreadPoolExecutor(5, new ThreadFactoryBuilder().setNameFormat("Video Decoder #%d").setDaemon(true).setUncaughtExceptionHandler((thread, throwable) -> ClientMessageUtil.addChatMessage(throwable)).build());

    public static void decoder(String path, Predicate<BufferedImage> consumer) {
        if (!ExParticleClient.hasJavaCV()) {
            ClickEvent click = new ClickEvent(ClickEvent.Action.OPEN_URL, "https://github.com/bytedeco/javacv");
            MutableComponent link = Component.literal((String)"JavaCV").withStyle(Style.EMPTY.withClickEvent(click).withUnderlined(Boolean.valueOf(true)).applyFormat(ChatFormatting.BLUE));
            ClientMessageUtil.addChatMessage((Component)Component.translatable((String)"command.video.unavailable", (Object[])new Object[]{link}).withStyle(ChatFormatting.RED));
            return;
        }
        VIDEO_DECODER_THREAD_POOL.execute(() -> {
            try (FFmpegFrameGrabber grabber = new FFmpegFrameGrabber(new File(VIDEO_DIR, path));
                 Java2DFrameConverter converter = new Java2DFrameConverter();){
                grabber.start();
                long startTime = System.currentTimeMillis();
                int count = 0;
                double rate = grabber.getFrameRate();
                int length = grabber.getLengthInVideoFrames() - 1;
                while (count < length) {
                    long curTime = System.currentTimeMillis();
                    if ((double)(curTime - startTime) > (double)(count * 1000) / rate) {
                        Frame frame = grabber.grab();
                        if (frame == null || frame.image == null) continue;
                        if (!consumer.test(converter.convert(frame))) break;
                        ++count;
                        continue;
                    }
                    Thread.sleep(10L);
                }
                grabber.stop();
            }
            catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
    }

    static {
        if (VIDEO_DIR.exists() && VIDEO_DIR.isFile()) {
            VIDEO_DIR.delete();
        }
        if (!VIDEO_DIR.exists()) {
            VIDEO_DIR.mkdirs();
        }
    }
}

