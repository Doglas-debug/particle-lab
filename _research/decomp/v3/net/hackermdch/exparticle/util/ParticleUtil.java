/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.common.collect.Queues
 *  com.mojang.blaze3d.platform.NativeImage
 *  net.minecraft.client.Minecraft
 *  net.minecraft.client.particle.Particle
 *  net.minecraft.core.particles.ParticleOptions
 *  net.minecraft.network.chat.Component
 *  net.minecraft.util.FastColor$ABGR32
 *  net.neoforged.neoforge.client.event.ClientTickEvent$Post
 *  net.neoforged.neoforge.client.event.ClientTickEvent$Pre
 */
package net.hackermdch.exparticle.util;

import com.google.common.collect.Queues;
import com.mojang.blaze3d.platform.NativeImage;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Queue;
import java.util.TimerTask;
import java.util.function.Predicate;
import net.hackermdch.exparticle.ExParticle;
import net.hackermdch.exparticle.util.ClientMessageUtil;
import net.hackermdch.exparticle.util.CustomParticleBuilder;
import net.hackermdch.exparticle.util.ExpressionUtil;
import net.hackermdch.exparticle.util.GroupUtil;
import net.hackermdch.exparticle.util.IExecutable;
import net.hackermdch.exparticle.util.ImageUtil;
import net.hackermdch.exparticle.util.MatrixUtil;
import net.hackermdch.exparticle.util.ParticleStruct;
import net.hackermdch.exparticle.util.TextUtil;
import net.hackermdch.exparticle.util.VideoUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FastColor;
import net.neoforged.neoforge.client.event.ClientTickEvent;

public class ParticleUtil {
    private static final Queue<TimerTask> TICK_START_TASKS = Queues.newArrayDeque();
    private static final Queue<TimerTask> TICK_END_TASKS = Queues.newArrayDeque();
    public static final Minecraft CLIENT = Minecraft.getInstance();

    public static Particle spawnParticle(ParticleOptions effect, double x, double y, double z, double cx, double cy, double cz, float red, float green, float blue, float alpha, double vx, double vy, double vz, int age, String expression, double step, String group) {
        try {
            Particle particle = ParticleUtil.CLIENT.particleEngine.createParticle(effect, x, y, z, vx, vy, vz);
            if (particle != null) {
                particle.setManaged(true);
                particle.setColor(red, green, blue);
                particle.alpha = alpha;
                if (vx == 0.0 && vy == 0.0 && vz == 0.0) {
                    particle.setStop(true);
                } else {
                    particle.setStop(false);
                    particle.xd = vx;
                    particle.yd = vy;
                    particle.zd = vz;
                }
                particle.setGravity(0.0f);
                particle.setCenterX(cx);
                particle.setCenterY(cy);
                particle.setCenterZ(cz);
                if (age > 0) {
                    particle.setLifetime(age);
                } else if (age == -1) {
                    particle.setLifetime(Integer.MAX_VALUE);
                }
                if (expression != null && !expression.equals("null")) {
                    particle.setExe(ExpressionUtil.parse(expression));
                    particle.setStep(step);
                    particle.setCustomMove(true);
                }
                GroupUtil.add(group, particle);
            }
            return particle;
        }
        catch (RuntimeException e) {
            ClientMessageUtil.addChatMessage(e);
            return null;
        }
    }

    public static void spawnTickParticle(ParticleOptions effect, double x, double y, double z, float red, float green, float blue, float alpha, double vx, double vy, double vz, double begin, double end, String expression, double step, int cpt, int age, String speedExpression, double speedStep, String group, boolean polar) {
        new TickParticleTask(effect, x, y, z, red, green, blue, alpha, vx, vy, vz, begin, end, expression, step, cpt, age, speedExpression, speedStep, group, polar, false).run();
    }

    public static void spawnTickParticle(ParticleOptions effect, double x, double y, double z, double vx, double vy, double vz, double begin, double end, String expression, double step, int cpt, int age, String speedExpression, double speedStep, String group, boolean polar) {
        new TickParticleTask(effect, x, y, z, 1.0f, 1.0f, 1.0f, 1.0f, vx, vy, vz, begin, end, expression, step, cpt, age, speedExpression, speedStep, group, polar, true).run();
    }

    public static void spawnImageParticle(ParticleOptions effect, double x, double y, double z, String path, double scaling, int xRotate, int yRotate, int zRotate, boolean flip, double dpb, double vx, double vy, double vz, int age, String speedExpression, double speedStep, String group) {
        ParticleUtil.spawnImageParticle(effect, x, y, z, path, scaling, xRotate, yRotate, zRotate, flip, null, dpb, vx, vy, vz, age, speedExpression, speedStep, group);
    }

    public static void spawnImageParticle(ParticleOptions effect, double x, double y, double z, String path, double scaling, double[][] matrix, double dpb, double vx, double vy, double vz, int age, String speedExpression, double speedStep, String group) {
        ParticleUtil.spawnImageParticle(effect, x, y, z, path, scaling, 0, 0, 0, false, matrix, dpb, vx, vy, vz, age, speedExpression, speedStep, group);
    }

    public static void spawnImageParticle(ParticleOptions effect, double x, double y, double z, String path, double scaling, int xRotate, int yRotate, int zRotate, boolean flip, double[][] matrix, double dpb, double vx, double vy, double vz, int age, String speedExpression, double speedStep, String group) {
        try {
            BufferedImage image = ImageUtil.readImage(path, scaling, true);
            int rows = image.getHeight();
            int cols = image.getWidth();
            int[][] rotateFlipMat = ParticleUtil.getRotateFlipMat(xRotate, yRotate, zRotate, flip, rows, cols);
            for (int row = 0; row < rows; ++row) {
                for (int col = 0; col < cols; ++col) {
                    int pixel = image.getRGB(col, row);
                    float alpha = (float)((pixel & 0xFF000000) >>> 24) / 255.0f;
                    float red = (float)((pixel & 0xFF0000) >>> 16) / 255.0f;
                    float green = (float)((pixel & 0xFF00) >>> 8) / 255.0f;
                    float blue = (float)(pixel & 0xFF) / 255.0f;
                    double[][] pos = MatrixUtil.matDiv(MatrixUtil.matMul(rotateFlipMat, (int[][])new int[][]{{col}, {row}, {0}, {1}}), dpb);
                    if (matrix != null) {
                        pos = MatrixUtil.matMul(matrix, pos);
                    }
                    double dx = pos[0][0];
                    double dy = pos[1][0];
                    double dz = pos[2][0];
                    if (alpha == 0.0f) continue;
                    ParticleUtil.spawnParticle(effect, x + dx, y + dy, z + dz, x, y, z, red, green, blue, alpha, vx, vy, vz, age, speedExpression, speedStep, group);
                }
            }
        }
        catch (IOException e) {
            ClientMessageUtil.addChatMessage(e);
        }
    }

    public static void spawnVideoParticle(ParticleOptions effect, double x, double y, double z, String path, double scaling, int xRotate, int yRotate, int zRotate, boolean flip, double dpb, double vx, double vy, double vz, int age, String speedExpression, double speedStep, String group) {
        ParticleUtil.spawnVideoParticle(effect, x, y, z, path, scaling, xRotate, yRotate, zRotate, flip, null, dpb, vx, vy, vz, age, speedExpression, speedStep, group);
    }

    public static void spawnVideoParticle(ParticleOptions effect, double x, double y, double z, String path, double scaling, double[][] matrix, double dpb, double vx, double vy, double vz, int age, String speedExpression, double speedStep, String group) {
        ParticleUtil.spawnVideoParticle(effect, x, y, z, path, scaling, 0, 0, 0, false, matrix, dpb, vx, vy, vz, age, speedExpression, speedStep, group);
    }

    public static void spawnVideoParticle(ParticleOptions effect, double x, double y, double z, String path, double scaling, int xRotate, int yRotate, int zRotate, boolean flip, double[][] matrix, double dpb, double vx, double vy, double vz, int age, String speedExpression, double speedStep, String group) {
        VideoUtil.decoder(path, new VideoConsumer(effect, x, y, z, scaling, xRotate, yRotate, zRotate, flip, matrix, dpb, vx, vy, vz, age, speedExpression, speedStep, group));
    }

    public static void spawnTextParticle(ParticleOptions effect, double x, double y, double z, Component text, double scaling, String expression, double dpb, double vx, double vy, double vz, int age, String speedExpression, double speedStep, String group) {
        IExecutable exe = ExpressionUtil.parse(expression);
        ParticleStruct data = exe != null ? exe.getData() : new ParticleStruct();
        try (NativeImage img = TextUtil.toImage(text, (float)scaling);){
            int rows = img.getHeight();
            int cols = img.getWidth();
            for (int row = 0; row < rows; ++row) {
                for (int col = 0; col < cols; ++col) {
                    int pixel = img.getPixelRGBA(col, row);
                    float alpha = (float)FastColor.ABGR32.alpha((int)pixel) / 255.0f;
                    float red = (float)FastColor.ABGR32.red((int)pixel) / 255.0f;
                    float green = (float)FastColor.ABGR32.green((int)pixel) / 255.0f;
                    float blue = (float)FastColor.ABGR32.blue((int)pixel) / 255.0f;
                    double[][] pos = MatrixUtil.matDiv((int[][])new int[][]{{col}, {row}, {0}, {1}}, dpb);
                    data.x = pos[0][0];
                    data.y = pos[1][0];
                    data.z = pos[2][0];
                    data.cr = red;
                    data.cg = green;
                    data.cb = blue;
                    data.alpha = alpha;
                    data.vx = vx;
                    data.vy = vy;
                    data.vz = vz;
                    data.age = age;
                    if (exe != null) {
                        exe.invoke();
                    }
                    if (alpha == 0.0f) continue;
                    CustomParticleBuilder.buildParticle(effect, x + data.x, y + data.y, z + data.z, x, y, z, speedExpression, speedStep, group, data);
                }
            }
        }
    }

    public static int[][] getRotateFlipMat(int xRotate, int yRotate, int zRotate, boolean flip, int rows, int cols) {
        int[][] flipMat = new int[][]{{flip ? -1 : 1, 0, 0, flip ? cols - 1 : 0}, {0, -1, 0, rows - 1}, {0, 0, 1, 0}, {0, 0, 0, 1}};
        int[][] zMat = new int[][]{{ParticleUtil.dCos(zRotate), -ParticleUtil.dSin(zRotate), 0, ParticleUtil.xMove(zRotate, rows, cols)}, {ParticleUtil.dSin(zRotate), ParticleUtil.dCos(zRotate), 0, ParticleUtil.yMove(zRotate, rows, cols)}, {0, 0, 1, 0}, {0, 0, 0, 1}};
        int[][] yMat = new int[][]{{ParticleUtil.dCos(yRotate), 0, ParticleUtil.dSin(yRotate), 0}, {0, 1, 0, 0}, {-ParticleUtil.dSin(yRotate), 0, ParticleUtil.dCos(yRotate), 0}, {0, 0, 0, 1}};
        int[][] xMat = new int[][]{{1, 0, 0, 0}, {0, ParticleUtil.dCos(xRotate), ParticleUtil.dSin(xRotate), 0}, {0, -ParticleUtil.dSin(xRotate), ParticleUtil.dCos(xRotate), 0}, {0, 0, 0, 1}};
        return MatrixUtil.matMul((int[][])xMat, MatrixUtil.matMul((int[][])yMat, MatrixUtil.matMul((int[][])zMat, (int[][])flipMat)));
    }

    private static int dSin(int n) {
        return switch (n % 4) {
            case 0, 2 -> 0;
            case 1 -> 1;
            case 3 -> -1;
            default -> n;
        };
    }

    private static int dCos(int n) {
        return switch (n % 4) {
            case 0 -> 1;
            case 1, 3 -> 0;
            case 2 -> -1;
            default -> n;
        };
    }

    private static int xMove(int rotate, int rows, int cols) {
        return switch (rotate % 4) {
            case 0, 3 -> 0;
            case 1 -> rows - 1;
            case 2 -> cols - 1;
            default -> rotate;
        };
    }

    private static int yMove(int rotate, int rows, int cols) {
        return switch (rotate % 4) {
            case 0, 1 -> 0;
            case 2 -> rows - 1;
            case 3 -> cols - 1;
            default -> rotate;
        };
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private static void addTask(TimerTask task, boolean start) {
        if (start) {
            Queue<TimerTask> queue = TICK_START_TASKS;
            synchronized (queue) {
                TICK_START_TASKS.add(task);
            }
        }
        Queue<TimerTask> queue = TICK_END_TASKS;
        synchronized (queue) {
            TICK_END_TASKS.add(task);
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public static void onStartClientTick(ClientTickEvent.Pre ignore) {
        Queue<TimerTask> queue = TICK_START_TASKS;
        synchronized (queue) {
            while (!TICK_START_TASKS.isEmpty()) {
                TICK_START_TASKS.poll().run();
            }
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public static void onEndClientTick(ClientTickEvent.Post ignore) {
        Queue<TimerTask> queue = TICK_END_TASKS;
        synchronized (queue) {
            while (!TICK_END_TASKS.isEmpty()) {
                TICK_END_TASKS.poll().run();
            }
        }
    }

    public static void spawnCustomTickParticle(ParticleOptions effect, double x, double y, double z, double begin, double end, String expression, double step, int cpt, String speedExpression, double speedStep, String group, boolean polar) {
        new TickCustomParticleTask(effect, x, y, z, begin, end, expression, step, cpt, speedExpression, speedStep, group, polar).run();
    }

    private static class TickParticleTask
    extends TimerTask {
        private final ParticleOptions particleType;
        private final double x;
        private final double y;
        private final double z;
        private float red;
        private float green;
        private float blue;
        private float alpha;
        private final double vx;
        private final double vy;
        private final double vz;
        private final IExecutable exe;
        private final double step;
        private final int cpt;
        private double t;
        private final double end;
        private final int age;
        private final String speedExpression;
        private final double speedStep;
        private final String group;
        private final boolean polar;
        private final boolean rgba;

        public TickParticleTask(ParticleOptions particleType, double x, double y, double z, float red, float green, float blue, float alpha, double vx, double vy, double vz, double begin, double end, String expression, double step, int cpt, int age, String speedExpression, double speedStep, String group, boolean polar, boolean rgba) {
            this.polar = polar;
            this.rgba = rgba;
            this.particleType = particleType;
            this.x = x;
            this.y = y;
            this.z = z;
            this.vx = vx;
            this.vy = vy;
            this.vz = vz;
            this.t = begin;
            this.end = end;
            this.exe = ExpressionUtil.parse(expression);
            this.step = step;
            this.cpt = cpt;
            this.age = age;
            this.speedExpression = speedExpression;
            this.speedStep = speedStep;
            this.group = group;
            if (!rgba) {
                this.red = red;
                this.green = green;
                this.blue = blue;
                this.alpha = alpha;
            }
        }

        @Override
        public void run() {
            ParticleStruct data = this.exe.getData();
            int i = 0;
            while (i < this.cpt && this.t <= this.end) {
                double dz;
                double dy;
                double dx;
                data.t = this.t;
                this.exe.invoke();
                if (this.polar) {
                    dx = data.dis * Math.cos(data.s2) * Math.cos(data.s1);
                    dy = data.dis * Math.sin(data.s2);
                    dz = data.dis * Math.cos(data.s2) * Math.sin(data.s1);
                } else {
                    dx = data.x;
                    dy = data.y;
                    dz = data.z;
                }
                if (this.rgba) {
                    ParticleUtil.spawnParticle(this.particleType, this.x + dx, this.y + dy, this.z + dz, this.x, this.y, this.z, (float)data.cr, (float)data.cg, (float)data.cb, (float)data.alpha, this.vx, this.vy, this.vz, this.age, this.speedExpression, this.speedStep, this.group);
                } else {
                    ParticleUtil.spawnParticle(this.particleType, this.x + dx, this.y + dy, this.z + dz, this.x, this.y, this.z, this.red, this.green, this.blue, this.alpha, this.vx, this.vy, this.vz, this.age, this.speedExpression, this.speedStep, this.group);
                }
                ++i;
                this.t += this.step;
            }
            if (this.t <= this.end) {
                ParticleUtil.addTask(new TickEndTask(this), false);
            }
        }
    }

    private static class VideoConsumer
    implements Predicate<BufferedImage> {
        private final ParticleOptions effect;
        private final double x;
        private final double y;
        private final double z;
        private final double scaling;
        private final int xRotate;
        private final int yRotate;
        private final int zRotate;
        private final boolean flip;
        private final double[][] matrix;
        private final double dpb;
        private final double vx;
        private final double vy;
        private final double vz;
        private final int age;
        private final String speedExpression;
        private final double speedStep;
        private final String group;
        private int init;
        private Particle[][] particles;

        private VideoConsumer(ParticleOptions effect, double x, double y, double z, double scaling, int xRotate, int yRotate, int zRotate, boolean flip, double[][] matrix, double dpb, double vx, double vy, double vz, int age, String speedExpression, double speedStep, String group) {
            this.effect = effect;
            this.x = x;
            this.y = y;
            this.z = z;
            this.scaling = scaling;
            this.xRotate = xRotate;
            this.yRotate = yRotate;
            this.zRotate = zRotate;
            this.flip = flip;
            this.matrix = matrix;
            this.dpb = dpb;
            this.vx = vx;
            this.vy = vy;
            this.vz = vz;
            this.age = age;
            this.speedExpression = speedExpression;
            this.speedStep = speedStep;
            this.group = group;
        }

        @Override
        public boolean test(BufferedImage image) {
            int width = image.getWidth();
            int height = image.getHeight();
            int dw = (int)((double)width * this.scaling);
            int dh = (int)((double)height * this.scaling);
            BufferedImage result = new BufferedImage(dw, dh, image.getType());
            Graphics2D graphics = result.createGraphics();
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(image, 0, 0, dw, dh, 0, 0, width, height, null);
            graphics.dispose();
            int[][] rotateFlipMat = ParticleUtil.getRotateFlipMat(this.xRotate, this.yRotate, this.zRotate, this.flip, dh, dw);
            if (this.init == 0) {
                this.init = 1;
                this.particles = new Particle[dh][dw];
                CLIENT.execute(() -> {
                    for (int row = 0; row < dh; ++row) {
                        for (int col = 0; col < dw; ++col) {
                            int pixel = result.getRGB(col, row);
                            float red = (float)((pixel & 0xFF0000) >>> 16) / 255.0f;
                            float green = (float)((pixel & 0xFF00) >>> 8) / 255.0f;
                            float blue = (float)(pixel & 0xFF) / 255.0f;
                            double[][] pos = MatrixUtil.matDiv(MatrixUtil.matMul(rotateFlipMat, (int[][])new int[][]{{col}, {row}, {0}, {1}}), this.dpb);
                            if (this.matrix != null) {
                                pos = MatrixUtil.matMul(this.matrix, pos);
                            }
                            double dx = pos[0][0];
                            double dy = pos[1][0];
                            double dz = pos[2][0];
                            this.particles[row][col] = ParticleUtil.spawnParticle(this.effect, this.x + dx, this.y + dy, this.z + dz, this.x, this.y, this.z, red, green, blue, 1.0f, this.vx, this.vy, this.vz, this.age, this.speedExpression, this.speedStep, this.group);
                        }
                    }
                    this.init = 2;
                });
                return true;
            }
            while (this.init != 2) {
                try {
                    Thread.sleep(10L);
                }
                catch (InterruptedException e) {
                    ExParticle.LOGGER.error(e.getMessage(), (Throwable)e);
                }
            }
            boolean alive = false;
            for (int row = 0; row < dh; ++row) {
                for (int col = 0; col < dw; ++col) {
                    if (!this.particles[row][col].isAlive()) continue;
                    int pixel = result.getRGB(col, row);
                    float red = (float)((pixel & 0xFF0000) >>> 16) / 255.0f;
                    float green = (float)((pixel & 0xFF00) >>> 8) / 255.0f;
                    float blue = (float)(pixel & 0xFF) / 255.0f;
                    this.particles[row][col].setColor(red, green, blue);
                    alive = true;
                }
            }
            return alive;
        }
    }

    public static class TickCustomParticleTask
    extends TimerTask {
        private final ParticleOptions particleType;
        private final double x;
        private final double y;
        private final double z;
        private final IExecutable exe;
        private final double step;
        private final int cpt;
        private double t;
        private final double end;
        private final String speedExpression;
        private final double speedStep;
        private final String group;
        private final boolean polar;

        public TickCustomParticleTask(ParticleOptions particleType, double x, double y, double z, double begin, double end, String expression, double step, int cpt, String speedExpression, double speedStep, String group, boolean polar) {
            this.particleType = particleType;
            this.x = x;
            this.y = y;
            this.z = z;
            this.exe = ExpressionUtil.parse(expression);
            this.step = step;
            this.cpt = cpt;
            this.t = begin;
            this.end = end;
            this.speedExpression = speedExpression;
            this.speedStep = speedStep;
            this.group = group;
            this.polar = polar;
        }

        @Override
        public void run() {
            if (this.exe == null) {
                return;
            }
            ParticleStruct data = this.exe.getData();
            for (int i = 0; i < this.cpt && this.t <= this.end; ++i) {
                double dz;
                double dy;
                double dx;
                data.t = this.t;
                this.exe.invoke();
                if (this.polar) {
                    dx = data.dis * Math.cos(data.s2) * Math.cos(data.s1);
                    dy = data.dis * Math.sin(data.s2);
                    dz = data.dis * Math.cos(data.s2) * Math.sin(data.s1);
                } else {
                    dx = data.x;
                    dy = data.y;
                    dz = data.z;
                }
                CustomParticleBuilder.buildParticle(this.particleType, this.x + dx, this.y + dy, this.z + dz, this.x, this.y, this.z, this.speedExpression, this.speedStep, this.group, data);
                this.t += this.step;
            }
            if (this.t <= this.end) {
                ParticleUtil.addTask(new TickEndTask(this), false);
            }
        }
    }

    private static class TickEndTask
    extends TimerTask {
        private final TimerTask nextTask;

        public TickEndTask(TimerTask nextTask) {
            this.nextTask = nextTask;
        }

        @Override
        public void run() {
            ParticleUtil.addTask(this.nextTask, true);
        }
    }
}

