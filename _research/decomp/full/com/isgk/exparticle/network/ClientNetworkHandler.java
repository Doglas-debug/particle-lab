/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.fabricmc.fabric.api.networking.v1.PacketSender
 *  net.minecraft.class_2378
 *  net.minecraft.class_2394
 *  net.minecraft.class_2396
 *  net.minecraft.class_2398
 *  net.minecraft.class_2540
 *  net.minecraft.class_310
 *  net.minecraft.class_634
 *  net.minecraft.class_703
 */
package com.isgk.exparticle.network;

import com.isgk.exparticle.mixin.IParticleMixin;
import com.isgk.exparticle.util.ExpressionUtil;
import com.isgk.exparticle.util.GroupUtil;
import com.isgk.exparticle.util.IExecutable;
import com.isgk.exparticle.util.IParticle;
import com.isgk.exparticle.util.ImageUtil;
import com.isgk.exparticle.util.ParticleStruct;
import com.isgk.exparticle.util.ParticleUtil;
import java.util.Random;
import net.fabricmc.fabric.api.networking.v1.PacketSender;
import net.minecraft.class_2378;
import net.minecraft.class_2394;
import net.minecraft.class_2396;
import net.minecraft.class_2398;
import net.minecraft.class_2540;
import net.minecraft.class_310;
import net.minecraft.class_634;
import net.minecraft.class_703;

public class ClientNetworkHandler {
    private static final Random RANDOM = new Random();

    public static void clearParticle(class_310 client, class_634 handler, class_2540 buf, PacketSender responseSender) {
        client.execute(() -> {
            GroupUtil.clear();
            client.field_1713.method_3045(client.field_1687);
        });
    }

    public static void clearCache(class_310 client, class_634 handler, class_2540 buf, PacketSender responseSender) {
        client.execute(() -> ImageUtil.clear());
    }

    public static void normal(class_310 client, class_634 handler, class_2540 buf, PacketSender responseSender) {
        class_2396 type = (class_2396)class_2378.field_11141.method_10200(buf.readInt());
        if (type == null) {
            type = class_2398.field_11207;
        }
        double x = buf.readDouble();
        double y = buf.readDouble();
        double z = buf.readDouble();
        float red = buf.readFloat();
        float green = buf.readFloat();
        float blue = buf.readFloat();
        float alpha = buf.readFloat();
        double vx = buf.readDouble();
        double vy = buf.readDouble();
        double vz = buf.readDouble();
        double dx = buf.readDouble();
        double dy = buf.readDouble();
        double dz = buf.readDouble();
        int count = buf.readInt();
        int age = buf.readInt();
        String expression = null;
        double step = 0.1;
        if (buf.readBoolean()) {
            expression = buf.method_19772();
            step = buf.readDouble();
        }
        String group = null;
        if (buf.readBoolean()) {
            group = buf.method_19772();
        }
        Object effect = ClientNetworkHandler.readParticleParameters(buf, type);
        String fe = expression;
        double fs = step;
        String fg = group;
        client.execute(() -> {
            for (int i = 0; i < count; ++i) {
                double rx = RANDOM.nextGaussian() * dx;
                double ry = RANDOM.nextGaussian() * dy;
                double rz = RANDOM.nextGaussian() * dz;
                ParticleUtil.spawnParticle(effect, x + rx, y + ry, z + rz, x, y, z, red, green, blue, alpha, vx, vy, vz, age, fe, fs, fg);
            }
        });
    }

    public static void conditional(class_310 client, class_634 handler, class_2540 buf, PacketSender responseSender) {
        class_2396 type = (class_2396)class_2378.field_11141.method_10200(buf.readInt());
        if (type == null) {
            type = class_2398.field_11207;
        }
        double x = buf.readDouble();
        double y = buf.readDouble();
        double z = buf.readDouble();
        float red = buf.readFloat();
        float green = buf.readFloat();
        float blue = buf.readFloat();
        float alpha = buf.readFloat();
        double vx = buf.readDouble();
        double vy = buf.readDouble();
        double vz = buf.readDouble();
        double dx = buf.readDouble();
        double dy = buf.readDouble();
        double dz = buf.readDouble();
        String expression = null;
        double step = 0.1;
        if (buf.readBoolean()) {
            expression = buf.method_19772();
            step = buf.readDouble();
        }
        int age = buf.readInt();
        String speedExpression = null;
        double speedStep = 0.1;
        if (buf.readBoolean()) {
            speedExpression = buf.method_19772();
            speedStep = buf.readDouble();
        }
        String group = null;
        if (buf.readBoolean()) {
            group = buf.method_19772();
        }
        Object effect = ClientNetworkHandler.readParticleParameters(buf, type);
        String fe = expression;
        double fs = step;
        String fse = speedExpression;
        double fss = speedStep;
        String fg = group;
        client.execute(() -> {
            IExecutable exe = ExpressionUtil.prase(fe);
            ParticleStruct data = exe.getData();
            for (double cx = -dx; cx <= dx; cx += fs) {
                for (double cy = -dy; cy <= dy; cy += fs) {
                    for (double cz = -dz; cz <= dz; cz += fs) {
                        data.x = cx;
                        data.y = cy;
                        data.z = cz;
                        data.s1 = Math.atan2(cz, cx);
                        data.s2 = Math.atan2(cy, Math.hypot(cx, cz));
                        data.dis = Math.sqrt(cx * cx + cy * cy + cz * cz);
                        if (Integer.valueOf(exe.invoke()) == 0) continue;
                        ParticleUtil.spawnParticle(effect, x + cx, y + cy, z + cz, x, y, z, red, green, blue, alpha, vx, vy, vz, age, fse, fss, fg);
                    }
                }
            }
        });
    }

    public static void parameter(class_310 client, class_634 handler, class_2540 buf, PacketSender responseSender) {
        boolean polar = buf.readBoolean();
        boolean tick = buf.readBoolean();
        boolean rgba = buf.readBoolean();
        class_2396 type = (class_2396)class_2378.field_11141.method_10200(buf.readInt());
        if (type == null) {
            type = class_2398.field_11207;
        }
        double x = buf.readDouble();
        double y = buf.readDouble();
        double z = buf.readDouble();
        float red = 0.0f;
        float green = 0.0f;
        float blue = 0.0f;
        float alpha = 0.0f;
        if (!rgba) {
            red = buf.readFloat();
            green = buf.readFloat();
            blue = buf.readFloat();
            alpha = buf.readFloat();
        }
        double vx = buf.readDouble();
        double vy = buf.readDouble();
        double vz = buf.readDouble();
        double begin = buf.readDouble();
        double end = buf.readDouble();
        String expression = buf.method_19772();
        double step = buf.readDouble();
        int cpt = 0;
        if (tick) {
            cpt = buf.readInt();
        }
        int age = buf.readInt();
        String speedExpression = null;
        double speedStep = 0.1;
        if (buf.readBoolean()) {
            speedExpression = buf.method_19772();
            speedStep = buf.readDouble();
        }
        String group = null;
        if (buf.readBoolean()) {
            group = buf.method_19772();
        }
        int fcp = cpt;
        float fr = red;
        float fg = green;
        float fb = blue;
        float fa = alpha;
        String fse = speedExpression;
        double fss = speedStep;
        String fgr = group;
        Object effect = ClientNetworkHandler.readParticleParameters(buf, type);
        client.execute(() -> {
            if (tick) {
                if (rgba) {
                    ParticleUtil.spawnTickParticle(effect, x, y, z, vx, vy, vz, begin, end, expression, step, fcp, age, fse, fss, fgr, polar);
                } else {
                    ParticleUtil.spawnTickParticle(effect, x, y, z, fr, fg, fb, fa, vx, vy, vz, begin, end, expression, step, fcp, age, fse, fss, fgr, polar);
                }
            } else {
                IExecutable exe = ExpressionUtil.prase(expression);
                ParticleStruct data = exe.getData();
                for (double t = begin; t <= end; t += step) {
                    double dz;
                    double dy;
                    double dx;
                    data.t = t;
                    exe.invoke();
                    if (polar) {
                        dx = data.dis * Math.cos(data.s2) * Math.cos(data.s1);
                        dy = data.dis * Math.sin(data.s2);
                        dz = data.dis * Math.cos(data.s2) * Math.sin(data.s1);
                    } else {
                        dx = data.x;
                        dy = data.y;
                        dz = data.z;
                    }
                    if (rgba) {
                        ParticleUtil.spawnParticle(effect, x + dx, y + dy, z + dz, x, y, z, (float)data.cr, (float)data.cg, (float)data.cb, (float)data.alpha, vx, vy, vz, age, fse, fss, fgr);
                        continue;
                    }
                    ParticleUtil.spawnParticle(effect, x + dx, y + dy, z + dz, x, y, z, fr, fg, fb, fa, vx, vy, vz, age, fse, fss, fgr);
                }
            }
        });
    }

    public static void image(class_310 client, class_634 handler, class_2540 buf, PacketSender responseSender) {
        class_2396 type = (class_2396)class_2378.field_11141.method_10200(buf.readInt());
        if (type == null) {
            type = class_2398.field_11207;
        }
        double x = buf.readDouble();
        double y = buf.readDouble();
        double z = buf.readDouble();
        String path = buf.method_19772();
        double scaling = buf.readDouble();
        int xRotate = buf.readInt();
        int yRotate = buf.readInt();
        int zRotate = buf.readInt();
        boolean flip = buf.readBoolean();
        double dpb = buf.readDouble();
        double vx = buf.readDouble();
        double vy = buf.readDouble();
        double vz = buf.readDouble();
        int age = buf.readInt();
        String speedExpression = null;
        double speedStep = 0.1;
        if (buf.readBoolean()) {
            speedExpression = buf.method_19772();
            speedStep = buf.readDouble();
        }
        String group = null;
        if (buf.readBoolean()) {
            group = buf.method_19772();
        }
        Object effect = ClientNetworkHandler.readParticleParameters(buf, type);
        String fe = speedExpression;
        double fs = speedStep;
        String fg = group;
        client.execute(() -> ParticleUtil.spawnImageParticle(effect, x, y, z, path, scaling, xRotate, yRotate, zRotate, flip, dpb, vx, vy, vz, age, fe, fs, fg));
    }

    public static void imageMatrix(class_310 client, class_634 handler, class_2540 buf, PacketSender responseSender) {
        class_2396 type = (class_2396)class_2378.field_11141.method_10200(buf.readInt());
        if (type == null) {
            type = class_2398.field_11207;
        }
        double x = buf.readDouble();
        double y = buf.readDouble();
        double z = buf.readDouble();
        String path = buf.method_19772();
        double scaling = buf.readDouble();
        int rows = buf.readInt();
        int cols = buf.readInt();
        double[][] matrix = new double[rows][cols];
        for (int row = 0; row < rows; ++row) {
            for (int col = 0; col < cols; ++col) {
                matrix[row][col] = buf.readDouble();
            }
        }
        double dpb = buf.readDouble();
        double vx = buf.readDouble();
        double vy = buf.readDouble();
        double vz = buf.readDouble();
        int age = buf.readInt();
        String speedExpression = null;
        double speedStep = 0.1;
        if (buf.readBoolean()) {
            speedExpression = buf.method_19772();
            speedStep = buf.readDouble();
        }
        String group = null;
        if (buf.readBoolean()) {
            group = buf.method_19772();
        }
        Object effect = ClientNetworkHandler.readParticleParameters(buf, type);
        String fe = speedExpression;
        double fs = speedStep;
        String fg = group;
        client.execute(() -> ParticleUtil.spawnImageParticle(effect, x, y, z, path, scaling, matrix, dpb, vx, vy, vz, age, fe, fs, fg));
    }

    public static void groupRemove(class_310 client, class_634 handler, class_2540 buf, PacketSender responseSender) {
        double z;
        double y;
        double x;
        String group = buf.method_19772();
        String expression = null;
        if (buf.readBoolean()) {
            expression = buf.method_19772();
        }
        if (buf.readBoolean()) {
            x = buf.readDouble();
            y = buf.readDouble();
            z = buf.readDouble();
        } else {
            x = client.field_1724.method_23317();
            y = client.field_1724.method_23318();
            z = client.field_1724.method_23321();
        }
        String fe = expression;
        double fx = x;
        double fy = y;
        double fz = z;
        client.execute(() -> GroupUtil.remove(group, fe, fx, fy, fz));
    }

    public static void groupChange(class_310 client, class_634 handler, class_2540 buf, PacketSender responseSender) {
        double z;
        double y;
        double x;
        int type = buf.readInt();
        String group = buf.method_19772();
        String expression = buf.method_19772();
        String conditionalExpression = null;
        if (buf.readBoolean()) {
            conditionalExpression = buf.method_19772();
        }
        if (buf.readBoolean()) {
            x = buf.readDouble();
            y = buf.readDouble();
            z = buf.readDouble();
        } else {
            x = client.field_1724.method_23317();
            y = client.field_1724.method_23318();
            z = client.field_1724.method_23321();
        }
        String fce = conditionalExpression;
        double fx = x;
        double fy = y;
        double fz = z;
        client.execute(() -> {
            IExecutable exe = ExpressionUtil.prase(expression);
            IExecutable cexe = ExpressionUtil.prase(fce);
            for (class_703 particle : GroupUtil.get(group)) {
                ParticleStruct data;
                if (cexe != null) {
                    data = cexe.getData();
                    double dx = ((IParticleMixin)particle).getX() - fx;
                    double dy = ((IParticleMixin)particle).getY() - fy;
                    double dz = ((IParticleMixin)particle).getZ() - fz;
                    data.x = dx;
                    data.y = dy;
                    data.z = dz;
                    data.s1 = Math.atan2(dz, dx);
                    data.s2 = Math.atan2(dy, Math.hypot(dx, dz));
                    data.dis = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (Integer.valueOf(cexe.invoke()) == 0) continue;
                }
                switch (type) {
                    case 0: {
                        if (exe == null) break;
                        data = exe.getData();
                        data.x = ((IParticleMixin)particle).getX() - fx;
                        data.y = ((IParticleMixin)particle).getY() - fy;
                        data.z = ((IParticleMixin)particle).getZ() - fz;
                        double prevx = data.vx = ((IParticleMixin)particle).getVelocityX();
                        double prevy = data.vy = ((IParticleMixin)particle).getVelocityY();
                        double prevz = data.vz = ((IParticleMixin)particle).getVelocityZ();
                        data.cx = ((IParticle)particle).getCenterX();
                        data.cy = ((IParticle)particle).getCenterY();
                        data.cz = ((IParticle)particle).getCenterZ();
                        data.cr = ((IParticleMixin)particle).getColorRed();
                        data.cg = ((IParticleMixin)particle).getColorGreen();
                        data.cb = ((IParticleMixin)particle).getColorBlue();
                        data.alpha = ((IParticleMixin)particle).getColorAlpha();
                        exe.invoke();
                        particle.method_3069(data.x - ((IParticleMixin)particle).getX() + fx, data.y - ((IParticleMixin)particle).getY() + fy, data.z - ((IParticleMixin)particle).getZ() + fz);
                        ((IParticle)particle).setCenterX(data.cx);
                        ((IParticle)particle).setCenterY(data.cy);
                        ((IParticle)particle).setCenterZ(data.cz);
                        particle.method_3084((float)data.cr, (float)data.cg, (float)data.cb);
                        ((IParticleMixin)particle).setAlpha((float)data.alpha);
                        if (data.vx != prevx || data.vy != prevy || data.vz != prevz) {
                            ((IParticle)particle).setStop(data.vx == 0.0 && data.vy == 0.0 && data.vz == 0.0);
                        }
                        ((IParticleMixin)particle).setVelocityX(data.vx);
                        ((IParticleMixin)particle).setVelocityY(data.vy);
                        ((IParticleMixin)particle).setVelocityZ(data.vz);
                        break;
                    }
                    case 1: {
                        ((IParticle)particle).setCustomMove(exe != null);
                        ((IParticle)particle).setExe(ExpressionUtil.prase(expression));
                    }
                }
            }
        });
    }

    private static <T extends class_2394> T readParticleParameters(class_2540 buf, class_2396<T> type) {
        return (T)type.method_10298().method_10297(type, buf);
    }
}

