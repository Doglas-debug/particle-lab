package com.isgk.exparticle.ref;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** 把 java.lang.Math 的方法表按 getMethods() 原始顺序导出，供 JS 端复刻重载解析。 */
public final class DumpMath {
    public static void main(String[] a) {
        Method[] ms = Math.class.getMethods();
        StringBuilder sb = new StringBuilder("[\n");
        boolean first = true;
        for (Method m : ms) {
            if (!Modifier.isStatic(m.getModifiers())) continue;
            if (!first) sb.append(",\n");
            first = false;
            sb.append("[\"").append(m.getName()).append("\",\"");
            Class<?>[] ps = m.getParameterTypes();
            for (int i = 0; i < ps.length; i++) {
                sb.append(code(ps[i]));
            }
            sb.append("\",\"").append(code(m.getReturnType())).append("\"]");
        }
        sb.append("\n]\n");
        System.out.print(sb);
    }

    private static String code(Class<?> c) {
        if (c == int.class) return "I";
        if (c == long.class) return "J";
        if (c == float.class) return "F";
        if (c == double.class) return "D";
        if (c == boolean.class) return "Z";
        if (c == byte.class) return "B";
        if (c == short.class) return "S";
        if (c == char.class) return "C";
        if (c == void.class) return "V";
        return "L" + c.getName() + ";";
    }
}
