package com.isgk.exparticle.ref;

import com.isgk.exparticle.util.ClassExpression;
import com.isgk.exparticle.util.ParticleStruct;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * 参考实现驱动程序：把模组原版的 Lexer/Parser/Optimize/CodeGen（ASM 生成字节码）
 * 原封不动跑起来，用来给 JS 移植版做差分对拍。
 *
 * 协议（每行一个用例，字段用 \t 分隔）：
 *   b64(expression) \t steps \t dt \t t0 \t v0 v1 ... v24
 *   其中 v0..v24 按 FIELDS 顺序给出 ParticleStruct 的初始值（空格分隔）。
 *
 * 输出：
 *   OK  \t ret \t h0 h1 ... h24   （h = Double.doubleToRawLongBits 的十六进制）
 *   ERR \t message
 */
public final class RefMain {

    /** 可写的数值字段，顺序固定，两端必须一致。 */
    static final String[] FIELDS = {
        "x", "y", "z", "s1", "s2", "dis", "t",
        "cr", "cg", "cb", "alpha",
        "vx", "vy", "vz",
        "cx", "cy", "cz",
        "dx", "dy", "dz",
        "ds1", "ds2", "ddis",
        "age", "destory",
    };

    public static void main(String[] args) throws Exception {
        PrintStream out = new PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true, "UTF-8");
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));

        String line;
        while ((line = in.readLine()) != null) {
            if (line.isEmpty()) continue;
            try {
                out.println(runOne(line));
            } catch (Throwable t) {
                String msg = t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage());
                out.println("ERR\t" + msg.replace('\t', ' ').replace('\n', ' '));
            }
        }
    }

    private static String runOne(String line) throws Exception {
        String[] parts = line.split("\t", -1);
        String expr = new String(Base64.getDecoder().decode(parts[0]), StandardCharsets.UTF_8);
        int steps = Integer.parseInt(parts[1]);
        double dt = Double.parseDouble(parts[2]);
        double t0 = Double.parseDouble(parts[3]);
        String[] init = parts.length > 4 && !parts[4].isEmpty() ? parts[4].trim().split("\\s+") : new String[0];
        if (init.length != FIELDS.length) {
            throw new IllegalArgumentException("expected " + FIELDS.length + " init values, got " + init.length);
        }

        ClassExpression exe = ClassExpression.parse(expr);
        ParticleStruct s = exe.getData();
        for (int i = 0; i < FIELDS.length; i++) {
            set(s, FIELDS[i], Double.parseDouble(init[i]));
        }

        int ret = 0;
        for (int i = 0; i < steps; i++) {
            s.t = t0 + i * dt;
            ret = exe.invoke();
        }

        StringBuilder sb = new StringBuilder("OK\t").append(ret).append('\t');
        for (int i = 0; i < FIELDS.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(Long.toHexString(Double.doubleToRawLongBits(get(s, FIELDS[i]))));
        }
        return sb.toString();
    }

    private static void set(ParticleStruct s, String name, double v) {
        switch (name) {
            case "x": s.x = v; break;
            case "y": s.y = v; break;
            case "z": s.z = v; break;
            case "s1": s.s1 = v; break;
            case "s2": s.s2 = v; break;
            case "dis": s.dis = v; break;
            case "t": s.t = v; break;
            case "cr": s.cr = v; break;
            case "cg": s.cg = v; break;
            case "cb": s.cb = v; break;
            case "alpha": s.alpha = v; break;
            case "vx": s.vx = v; break;
            case "vy": s.vy = v; break;
            case "vz": s.vz = v; break;
            case "cx": s.cx = v; break;
            case "cy": s.cy = v; break;
            case "cz": s.cz = v; break;
            case "dx": s.dx = v; break;
            case "dy": s.dy = v; break;
            case "dz": s.dz = v; break;
            case "ds1": s.ds1 = v; break;
            case "ds2": s.ds2 = v; break;
            case "ddis": s.ddis = v; break;
            case "age": s.age = v; break;
            case "destory": s.destory = v; break;
            default: throw new IllegalArgumentException("unknown field " + name);
        }
    }

    private static double get(ParticleStruct s, String name) {
        switch (name) {
            case "x": return s.x;
            case "y": return s.y;
            case "z": return s.z;
            case "s1": return s.s1;
            case "s2": return s.s2;
            case "dis": return s.dis;
            case "t": return s.t;
            case "cr": return s.cr;
            case "cg": return s.cg;
            case "cb": return s.cb;
            case "alpha": return s.alpha;
            case "vx": return s.vx;
            case "vy": return s.vy;
            case "vz": return s.vz;
            case "cx": return s.cx;
            case "cy": return s.cy;
            case "cz": return s.cz;
            case "dx": return s.dx;
            case "dy": return s.dy;
            case "dz": return s.dz;
            case "ds1": return s.ds1;
            case "ds2": return s.ds2;
            case "ddis": return s.ddis;
            case "age": return s.age;
            case "destory": return s.destory;
            default: throw new IllegalArgumentException("unknown field " + name);
        }
    }
}
