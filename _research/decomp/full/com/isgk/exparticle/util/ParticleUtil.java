/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.common.collect.Queues
 *  net.minecraft.class_2394
 *  net.minecraft.class_310
 *  net.minecraft.class_703
 */
package com.isgk.exparticle.util;

import com.google.common.collect.Queues;
import com.isgk.exparticle.mixin.IParticleMixin;
import com.isgk.exparticle.util.ClientMessageUtil;
import com.isgk.exparticle.util.ExpressionUtil;
import com.isgk.exparticle.util.GroupUtil;
import com.isgk.exparticle.util.IExecutable;
import com.isgk.exparticle.util.IParticle;
import com.isgk.exparticle.util.ImageUtil;
import com.isgk.exparticle.util.MatrixUtil;
import com.isgk.exparticle.util.ParticleStruct;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Queue;
import java.util.TimerTask;
import net.minecraft.class_2394;
import net.minecraft.class_310;
import net.minecraft.class_703;

public class ParticleUtil {
    private static final Queue<TimerTask> TICKSTARTTASKS = Queues.newArrayDeque();
    private static final Queue<TimerTask> TICKENDTASKS = Queues.newArrayDeque();
    private static final class_310 CLIENT = class_310.method_1551();

    public static void spawnParticle(class_2394 effect, double x, double y, double z, double cx, double cy, double cz, float red, float green, float blue, float alpha, double vx, double vy, double vz, int age, String expression, double step, String group) {
        try {
            class_703 particle = ParticleUtil.CLIENT.field_1713.method_3056(effect, x, y, z, vx, vy, vz);
            if (particle != null) {
                particle.method_3084(red, green, blue);
                ((IParticleMixin)particle).setAlpha(alpha);
                if (vx == 0.0 && vy == 0.0 && vz == 0.0) {
                    ((IParticle)particle).setStop(true);
                } else {
                    ((IParticle)particle).setStop(false);
                    ((IParticleMixin)particle).setVelocityX(vx);
                    ((IParticleMixin)particle).setVelocityY(vy);
                    ((IParticleMixin)particle).setVelocityZ(vz);
                }
                ((IParticle)particle).setCenterX(cx);
                ((IParticle)particle).setCenterY(cy);
                ((IParticle)particle).setCenterZ(cz);
                if (age > 0) {
                    particle.method_3077(age);
                } else if (age == -1) {
                    particle.method_3077(Integer.MAX_VALUE);
                }
                if (expression != null && !expression.equals("null")) {
                    ((IParticle)particle).setExe(ExpressionUtil.prase(expression));
                    ((IParticle)particle).setStep(step);
                    ((IParticle)particle).setCustomMove(true);
                }
                GroupUtil.add(group, particle);
            }
        }
        catch (RuntimeException e) {
            ClientMessageUtil.addChatMessage(e);
        }
    }

    public static void spawnTickParticle(class_2394 effect, double x, double y, double z, float red, float green, float blue, float alpha, double vx, double vy, double vz, double begin, double end, String expression, double step, int cpt, int age, String speedExpression, double speedStep, String group, boolean polar) {
        new TickParticleTask(effect, x, y, z, red, green, blue, alpha, vx, vy, vz, begin, end, expression, step, cpt, age, speedExpression, speedStep, group, polar, false).run();
    }

    public static void spawnTickParticle(class_2394 effect, double x, double y, double z, double vx, double vy, double vz, double begin, double end, String expression, double step, int cpt, int age, String speedExpression, double speedStep, String group, boolean polar) {
        new TickParticleTask(effect, x, y, z, 1.0f, 1.0f, 1.0f, 1.0f, vx, vy, vz, begin, end, expression, step, cpt, age, speedExpression, speedStep, group, polar, true).run();
    }

    public static void spawnImageParticle(class_2394 effect, double x, double y, double z, String path, double scaling, int xRotate, int yRotate, int zRotate, boolean flip, double dpb, double vx, double vy, double vz, int age, String speedExpression, double speedStep, String group) {
        ParticleUtil.spawnImageParticle(effect, x, y, z, path, scaling, xRotate, yRotate, zRotate, flip, null, dpb, vx, vy, vz, age, speedExpression, speedStep, group);
    }

    public static void spawnImageParticle(class_2394 effect, double x, double y, double z, String path, double scaling, double[][] matrix, double dpb, double vx, double vy, double vz, int maxAge, String speedExpression, double speedStep, String group) {
        ParticleUtil.spawnImageParticle(effect, x, y, z, path, scaling, 0, 0, 0, false, matrix, dpb, vx, vy, vz, maxAge, speedExpression, speedStep, group);
    }

    public static void spawnImageParticle(class_2394 effect, double x, double y, double z, String path, double scaling, int xRotate, int yRotate, int zRotate, boolean flip, double[][] matrix, double dpb, double vx, double vy, double vz, int age, String speedExpression, double speedStep, String group) {
        try {
            BufferedImage dbi = ImageUtil.readImage(path, scaling, true);
            int rows = dbi.getHeight();
            int cols = dbi.getWidth();
            int[][] rotateFlipMat = ParticleUtil.getRotateFlipMat(xRotate, yRotate, zRotate, flip, rows, cols);
            for (int row = 0; row < rows; ++row) {
                for (int col = 0; col < cols; ++col) {
                    int pixel = dbi.getRGB(col, row);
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

    private static int[][] getRotateFlipMat(int xRotate, int yRotate, int zRotate, boolean flip, int rows, int cols) {
        int[][] flipmat = new int[][]{{flip ? -1 : 1, 0, 0, flip ? cols - 1 : 0}, {0, -1, 0, rows - 1}, {0, 0, 1, 0}, {0, 0, 0, 1}};
        int[][] zmat = new int[][]{{ParticleUtil.dcos(zRotate), -ParticleUtil.dsin(zRotate), 0, ParticleUtil.xmove(zRotate, rows, cols)}, {ParticleUtil.dsin(zRotate), ParticleUtil.dcos(zRotate), 0, ParticleUtil.ymove(zRotate, rows, cols)}, {0, 0, 1, 0}, {0, 0, 0, 1}};
        int[][] ymat = new int[][]{{ParticleUtil.dcos(yRotate), 0, ParticleUtil.dsin(yRotate), 0}, {0, 1, 0, 0}, {-ParticleUtil.dsin(yRotate), 0, ParticleUtil.dcos(yRotate), 0}, {0, 0, 0, 1}};
        int[][] xmat = new int[][]{{1, 0, 0, 0}, {0, ParticleUtil.dcos(xRotate), ParticleUtil.dsin(xRotate), 0}, {0, -ParticleUtil.dsin(xRotate), ParticleUtil.dcos(xRotate), 0}, {0, 0, 0, 1}};
        return MatrixUtil.matMul((int[][])xmat, MatrixUtil.matMul((int[][])ymat, MatrixUtil.matMul((int[][])zmat, (int[][])flipmat)));
    }

    private static int dsin(int n) {
        switch (n % 4) {
            case 0: {
                return 0;
            }
            case 1: {
                return 1;
            }
            case 2: {
                return 0;
            }
            case 3: {
                return -1;
            }
        }
        return n;
    }

    private static int dcos(int n) {
        switch (n % 4) {
            case 0: {
                return 1;
            }
            case 1: {
                return 0;
            }
            case 2: {
                return -1;
            }
            case 3: {
                return 0;
            }
        }
        return n;
    }

    private static int xmove(int rotate, int rows, int cols) {
        switch (rotate % 4) {
            case 0: {
                return 0;
            }
            case 1: {
                return rows - 1;
            }
            case 2: {
                return cols - 1;
            }
            case 3: {
                return 0;
            }
        }
        return rotate;
    }

    private static int ymove(int rotate, int rows, int cols) {
        switch (rotate % 4) {
            case 0: {
                return 0;
            }
            case 1: {
                return 0;
            }
            case 2: {
                return rows - 1;
            }
            case 3: {
                return cols - 1;
            }
        }
        return rotate;
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private static void addTask(TimerTask task, boolean start) {
        if (start) {
            Queue<TimerTask> queue = TICKSTARTTASKS;
            synchronized (queue) {
                TICKSTARTTASKS.add(task);
            }
        }
        Queue<TimerTask> queue = TICKENDTASKS;
        synchronized (queue) {
            TICKENDTASKS.add(task);
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public static void onStartClientTick(class_310 client) {
        Queue<TimerTask> queue = TICKSTARTTASKS;
        synchronized (queue) {
            while (!TICKSTARTTASKS.isEmpty()) {
                TICKSTARTTASKS.poll().run();
            }
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public static void onEndClientTick(class_310 client) {
        Queue<TimerTask> queue = TICKENDTASKS;
        synchronized (queue) {
            while (!TICKENDTASKS.isEmpty()) {
                TICKENDTASKS.poll().run();
            }
        }
    }

    private static class TickEndTask
    extends TimerTask {
        private TimerTask nextTask;

        public TickEndTask(TimerTask nextTask) {
            this.nextTask = nextTask;
        }

        @Override
        public void run() {
            ParticleUtil.addTask(this.nextTask, true);
        }
    }

    private static class TickParticleTask
    extends TimerTask {
        private class_2394 particleType;
        private double x;
        private double y;
        private double z;
        private float red;
        private float green;
        private float blue;
        private float alpha;
        private double vx;
        private double vy;
        private double vz;
        private IExecutable exe;
        private double step;
        private int cpt;
        private double t;
        private double end;
        private int age;
        private String speedExpression;
        private double speedStep;
        private String group;
        private boolean polar;
        private boolean rgba;

        public TickParticleTask(class_2394 particleType, double x, double y, double z, float red, float green, float blue, float alpha, double vx, double vy, double vz, double begin, double end, String expression, double step, int cpt, int age, String speedExpression, double speedStep, String group, boolean polar, boolean rgba) {
            this.polar = polar;
            this.rgba = rgba;
            this.particleType = particleType;
            this.x = x;
            this.y = y;
            this.z = z;
            this.t = begin;
            this.end = end;
            this.exe = ExpressionUtil.prase(expression);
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
                this.vx = vx;
                this.vy = vy;
                this.vz = vz;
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
                    double vx = data.vx;
                    double vy = data.vy;
                    double vz = data.vz;
                    ParticleUtil.spawnParticle(this.particleType, this.x + dx, this.y + dy, this.z + dz, this.x, this.y, this.z, (float)data.cr, (float)data.cg, (float)data.cb, (float)data.alpha, vx, vy, vz, this.age, this.speedExpression, this.speedStep, this.group);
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
}

