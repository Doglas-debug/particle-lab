/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.common.collect.Lists
 *  com.google.common.collect.Maps
 *  net.minecraft.class_703
 */
package com.isgk.exparticle.util;

import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import com.isgk.exparticle.mixin.IParticleMixin;
import com.isgk.exparticle.util.ExpressionUtil;
import com.isgk.exparticle.util.IExecutable;
import com.isgk.exparticle.util.ParticleStruct;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import net.minecraft.class_703;

public class GroupUtil {
    private static final Map<String, List<class_703>> GROUPS = Maps.newHashMap();

    public static void add(String group, class_703 particle) {
        String[] groups;
        if (group == null || group.equals("null")) {
            return;
        }
        for (String str : groups = group.split("|")) {
            if (!GROUPS.containsKey(str)) {
                GROUPS.put(str, Lists.newArrayList());
            }
            GROUPS.get(str).add(particle);
        }
    }

    public static void remove(String group, String expression, double cx, double cy, double cz) {
        String[] groups;
        if (group == null || group.equals("null")) {
            return;
        }
        for (String str : groups = group.split("|")) {
            if (!GROUPS.containsKey(str)) continue;
            List<class_703> particles = GROUPS.get(str);
            if (expression != null && !expression.equals("null")) {
                IExecutable exe = ExpressionUtil.prase(expression);
                ParticleStruct data = exe.getData();
                for (class_703 particle2 : particles) {
                    if (!particle2.method_3086()) continue;
                    double dx = ((IParticleMixin)particle2).getX() - cx;
                    double dy = ((IParticleMixin)particle2).getY() - cy;
                    double dz = ((IParticleMixin)particle2).getZ() - cz;
                    data.x = dx;
                    data.y = dy;
                    data.z = dz;
                    data.s1 = Math.atan2(dz, dx);
                    data.s2 = Math.atan2(dy, Math.hypot(dx, dz));
                    data.dis = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    data.age = ((IParticleMixin)particle2).getAge();
                    if (Integer.valueOf(exe.invoke()) == 0) continue;
                    particle2.method_3085();
                }
                particles.removeIf(particle -> !particle.method_3086());
                continue;
            }
            for (class_703 particle3 : particles) {
                particle3.method_3085();
            }
            particles.clear();
        }
    }

    public static List<class_703> get(String group) {
        String[] groups;
        if (group == null || group.equals("null")) {
            return Collections.emptyList();
        }
        ArrayList particles = Lists.newArrayList();
        for (String str : groups = group.split("|")) {
            if (!GROUPS.containsKey(str)) continue;
            particles.addAll((Collection)GROUPS.get(str));
        }
        return particles;
    }

    public static void clear() {
        for (List<class_703> particles : GROUPS.values()) {
            particles.clear();
        }
        GROUPS.clear();
    }
}

