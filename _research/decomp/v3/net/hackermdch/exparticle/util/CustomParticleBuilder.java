/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.client.particle.Particle
 *  net.minecraft.core.particles.ParticleOptions
 */
package net.hackermdch.exparticle.util;

import net.hackermdch.exparticle.util.ParticleStruct;
import net.hackermdch.exparticle.util.ParticleUtil;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.particles.ParticleOptions;

public class CustomParticleBuilder {
    public static Particle buildParticle(ParticleOptions effect, double x, double y, double z, double cx, double cy, double cz, String speedExpression, double speedStep, String group, ParticleStruct data) {
        Particle particle = ParticleUtil.spawnParticle(effect, x, y, z, cx, cy, cz, (float)data.cr, (float)data.cg, (float)data.cb, (float)data.alpha, data.vx, data.vy, data.vz, (int)data.age, speedExpression, speedStep, group);
        if (particle != null) {
            particle.setCustomSize(data.size);
            particle.setCustomLight(data.light);
            particle.setGravity((float)data.gravity);
            particle.setFriction((float)data.friction);
        }
        return particle;
    }
}

