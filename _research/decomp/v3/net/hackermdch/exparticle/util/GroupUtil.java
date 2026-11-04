/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.common.collect.Lists
 *  com.google.common.collect.Maps
 *  net.minecraft.client.particle.Particle
 */
package net.hackermdch.exparticle.util;

import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.hackermdch.exparticle.util.ExpressionUtil;
import net.hackermdch.exparticle.util.IExecutable;
import net.hackermdch.exparticle.util.ParticleStruct;
import net.minecraft.client.particle.Particle;

public class GroupUtil {
    private static final Map<String, List<Particle>> GROUPS = Maps.newHashMap();

    public static String[] getGroups() {
        return (String[])GROUPS.entrySet().stream().filter(entry -> !((List)entry.getValue()).isEmpty()).map(Map.Entry::getKey).toArray(String[]::new);
    }

    public static void add(String group, Particle particle) {
        if (group != null && !group.equals("null")) {
            String[] groups;
            for (String str : groups = group.split("\\|")) {
                if (!GROUPS.containsKey(str)) {
                    GROUPS.put(str, Lists.newArrayList());
                }
                GROUPS.get(str).add(particle);
            }
        }
    }

    public static void remove(String group, String expression, double cx, double cy, double cz) {
        if (group != null && !group.equals("null")) {
            String[] groups;
            for (String str : groups = group.split("\\|")) {
                if (!GROUPS.containsKey(str)) continue;
                List<Particle> particles = GROUPS.get(str);
                if (expression != null && !expression.equals("null")) {
                    IExecutable exe = ExpressionUtil.parse(expression);
                    ParticleStruct data = Objects.requireNonNull(exe).getData();
                    for (Particle particle : particles) {
                        if (!particle.isAlive()) continue;
                        double dx = particle.x - cx;
                        double dy = particle.y - cy;
                        double dz = particle.z - cz;
                        data.x = dx;
                        data.y = dy;
                        data.z = dz;
                        data.s1 = Math.atan2(dz, dx);
                        data.s2 = Math.atan2(dy, Math.hypot(dx, dz));
                        data.dis = Math.sqrt(dx * dx + dy * dy + dz * dz);
                        data.age = particle.age;
                        if (exe.invoke() == 0) continue;
                        particle.remove();
                    }
                    particles.removeIf(p -> !p.isAlive());
                    continue;
                }
                for (Particle particle : particles) {
                    particle.remove();
                }
                particles.clear();
            }
        }
    }

    public static List<Particle> get(String group) {
        if (group != null && !group.equals("null")) {
            String[] groups;
            ArrayList particles = Lists.newArrayList();
            for (String str : groups = group.split("\\|")) {
                if (!GROUPS.containsKey(str)) continue;
                particles.addAll((Collection)GROUPS.get(str));
            }
            return particles;
        }
        return Collections.emptyList();
    }

    public static void clear() {
        for (List<Particle> particles : GROUPS.values()) {
            particles.clear();
        }
        GROUPS.clear();
    }
}

