/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.blaze3d.platform.NativeImage
 *  javax.annotation.Nullable
 *  net.minecraft.client.particle.Particle
 *  net.minecraft.core.particles.ParticleOptions
 *  net.minecraft.network.chat.Component
 *  net.minecraft.util.FastColor$ABGR32
 *  net.minecraft.util.RandomSource
 *  net.minecraft.world.phys.Vec3
 *  net.neoforged.api.distmarker.Dist
 *  net.neoforged.api.distmarker.OnlyIn
 *  org.joml.Vector4f
 */
package net.hackermdch.exparticle.api;

import com.mojang.blaze3d.platform.NativeImage;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import net.hackermdch.exparticle.util.IExecutable;
import net.hackermdch.exparticle.util.ImageUtil;
import net.hackermdch.exparticle.util.MatrixUtil;
import net.hackermdch.exparticle.util.ParticleStruct;
import net.hackermdch.exparticle.util.ParticleUtil;
import net.hackermdch.exparticle.util.TextUtil;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FastColor;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.joml.Vector4f;

@OnlyIn(value=Dist.CLIENT)
public class ExParticleApi {
    public static Particle createParticle(ParticleOptions effect, double x, double y, double z, double cx, double cy, double cz, float red, float green, float blue, float alpha, double vx, double vy, double vz, int age, @Nullable IExecutable expression, double step) {
        Particle particle = ParticleUtil.CLIENT.particleEngine.makeParticle(effect, x, y, z, vx, vy, vz);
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
            if (expression != null) {
                particle.setExe(expression);
                particle.setStep(step);
                particle.setCustomMove(true);
            }
        }
        return particle;
    }

    public static Particle createParticleFromData(ParticleOptions effect, double x, double y, double z, double cx, double cy, double cz, IExecutable speedExpression, double speedStep, ParticleStruct data) {
        Particle particle = ExParticleApi.createParticle(effect, x, y, z, cx, cy, cz, (float)data.cr, (float)data.cg, (float)data.cb, (float)data.alpha, data.vx, data.vy, data.vz, (int)data.age, speedExpression, speedStep);
        if (particle != null) {
            particle.setCustomSize(data.size);
            particle.setCustomLight(data.light);
            particle.setGravity((float)data.gravity);
            particle.setFriction((float)data.friction);
        }
        return particle;
    }

    public static List<Particle> genNormal(ParticleOptions effect, RandomSource random, Vec3 pos, Vector4f color, Vec3 speed, Vec3 range, int count, int age, @Nullable IExecutable expression, double step) {
        ArrayList<Particle> ps = new ArrayList<Particle>();
        double x = pos.x;
        double y = pos.y;
        double z = pos.z;
        double vx = speed.x;
        double vy = speed.y;
        double vz = speed.z;
        double dx = range.x;
        double dy = range.y;
        double dz = range.z;
        for (int i = 0; i < count; ++i) {
            double rx = random.nextGaussian() * dx;
            double ry = random.nextGaussian() * dy;
            double rz = random.nextGaussian() * dz;
            ps.add(ExParticleApi.createParticle(effect, x + rx, y + ry, z + rz, x, y, z, color.x, color.y, color.z, color.w, vx, vy, vz, age, expression, step));
        }
        return ps.stream().filter(Objects::nonNull).toList();
    }

    public static List<Particle> genCond(ParticleOptions effect, Vec3 pos, Vector4f color, Vec3 speed, Vec3 range, IExecutable expression, double step, int age, @Nullable IExecutable speedExpression, double speedStep) {
        ArrayList<Particle> ps = new ArrayList<Particle>();
        double x = pos.x;
        double y = pos.y;
        double z = pos.z;
        double vx = speed.x;
        double vy = speed.y;
        double vz = speed.z;
        double dx = range.x;
        double dy = range.y;
        double dz = range.z;
        ParticleStruct data = expression.getData();
        for (double cx = -dx; cx <= dx; cx += step) {
            for (double cy = -dy; cy <= dy; cy += step) {
                for (double cz = -dz; cz <= dz; cz += step) {
                    data.x = cx;
                    data.y = cy;
                    data.z = cz;
                    data.s1 = Math.atan2(cz, cx);
                    data.s2 = Math.atan2(cy, Math.hypot(cx, cz));
                    data.dis = Math.sqrt(cx * cx + cy * cy + cz * cz);
                    if (expression.invoke() == 0) continue;
                    ps.add(ExParticleApi.createParticle(effect, x + cx, y + cy, z + cz, x, y, z, color.x, color.y, color.z, color.w, vx, vy, vz, age, speedExpression, speedStep));
                }
            }
        }
        return ps.stream().filter(Objects::nonNull).toList();
    }

    public static List<Particle> genParameter(ParticleOptions effect, boolean polar, Vec3 pos, @Nullable Vector4f color, Vec3 speed, double begin, double end, IExecutable expression, double step, int age, @Nullable IExecutable speedExpression, double speedStep) {
        ArrayList<Particle> ps = new ArrayList<Particle>();
        double x = pos.x;
        double y = pos.y;
        double z = pos.z;
        double vx = speed.x;
        double vy = speed.y;
        double vz = speed.z;
        ParticleStruct data = expression.getData();
        for (double t = begin; t <= end; t += step) {
            double dz;
            double dy;
            double dx;
            data.t = t;
            expression.invoke();
            if (polar) {
                dx = data.dis * Math.cos(data.s2) * Math.cos(data.s1);
                dy = data.dis * Math.sin(data.s2);
                dz = data.dis * Math.cos(data.s2) * Math.sin(data.s1);
            } else {
                dx = data.x;
                dy = data.y;
                dz = data.z;
            }
            if (color == null) {
                ps.add(ExParticleApi.createParticle(effect, x + dx, y + dy, z + dz, x, y, z, (float)data.cr, (float)data.cg, (float)data.cb, (float)data.alpha, vx, vy, vz, age, speedExpression, speedStep));
                continue;
            }
            ps.add(ExParticleApi.createParticle(effect, x + dx, y + dy, z + dz, x, y, z, color.x, color.y, color.z, color.w, vx, vy, vz, age, speedExpression, speedStep));
        }
        return ps.stream().filter(Objects::nonNull).toList();
    }

    public static List<Particle> genImage(ParticleOptions effect, double x, double y, double z, File file, double scaling, int xRotate, int yRotate, int zRotate, boolean flip, double[][] matrix, double dpb, double vx, double vy, double vz, int age, IExecutable speedExpression, double speedStep) throws IOException {
        ArrayList<Particle> ps = new ArrayList<Particle>();
        BufferedImage image = ImageUtil.readImage(file, scaling, true);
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
                ps.add(ExParticleApi.createParticle(effect, x + dx, y + dy, z + dz, x, y, z, red, green, blue, alpha, vx, vy, vz, age, speedExpression, speedStep));
            }
        }
        return ps.stream().filter(Objects::nonNull).toList();
    }

    public static List<Particle> genText(ParticleOptions effect, Vec3 startPos, Component text, double scaling, @Nullable IExecutable expression, double dpb, Vec3 speed, int age, @Nullable IExecutable speedExpression, double speedStep) {
        ArrayList<Particle> ps = new ArrayList<Particle>();
        double x = startPos.x;
        double y = startPos.y;
        double z = startPos.z;
        double vx = speed.x;
        double vy = speed.y;
        double vz = speed.z;
        ParticleStruct data = expression != null ? expression.getData() : new ParticleStruct();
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
                    if (expression != null) {
                        expression.invoke();
                    }
                    if (alpha == 0.0f) continue;
                    ps.add(ExParticleApi.createParticleFromData(effect, x + data.x, y + data.y, z + data.z, x, y, z, speedExpression, speedStep, data));
                }
            }
        }
        return ps.stream().filter(Objects::nonNull).toList();
    }

    public static void bind(Particle particle, Supplier<Vec3> provider) {
        particle.setBind(provider);
    }
}

