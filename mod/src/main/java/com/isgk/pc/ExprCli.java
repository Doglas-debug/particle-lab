package com.isgk.pc;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * 表达式层的无头验证入口（不进 jar，仅供本地跑）。
 *
 * <p>协议与 P0 的 {@code ref/java/.../RefMain.java} 完全一致，这样可以直接复用 P0 的用例生成器
 * 和 golden 数据：每行 {@code b64(expr) TAB steps TAB dt TAB t0 TAB "25 个初值"}，
 * 输出 {@code OK TAB ret TAB "25 个 raw-bits 十六进制"} 或 {@code ERR TAB 类名: 消息}。
 *
 * <p>存在的意义：表达式层的语义是被十万条对拍钉死的，移植后必须能证明"一条都没变"。
 * 靠游戏里肉眼看粒子形状证明不了这一点。
 *
 * <p>必须是**逐行响应式**的：Java 端读一行、算一行、立刻 flush 一行。
 * 第一版写成"先 readAllBytes 再处理"，对拍脚本按行喂数据时会永远等不到回话（靠 EOF 才启动），
 * 表现为 120 秒后端超时。
 */
public final class ExprCli {
    private static final String[] FIELDS = {
            "x", "y", "z", "s1", "s2", "dis", "t", "cr", "cg", "cb", "alpha",
            "vx", "vy", "vz", "cx", "cy", "cz", "dx", "dy", "dz", "ds1", "ds2",
            "ddis", "age", "destroy"
    };

    private ExprCli() {
    }

    public static void main(String[] args) throws Exception {
        // 有参数时走批处理（方便手工跑文件），无参数时走交互模式
        if (args.length > 0) {
            String text = Files.readString(Path.of(args[0]), StandardCharsets.UTF_8);
            StringBuilder out = new StringBuilder();
            for (String line : text.split("\n")) {
                if (line.isEmpty()) {
                    continue;
                }
                out.append(runLine(line)).append('\n');
            }
            if (args.length > 1) {
                Files.writeString(Path.of(args[1]), out.toString(), StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            } else {
                System.out.print(out);
            }
            return;
        }

        PrintStream out = new PrintStream(System.out, false, StandardCharsets.UTF_8);
        BufferedReader in = new BufferedReader(
                new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line;
        while ((line = in.readLine()) != null) {
            if (line.isEmpty()) {
                continue;
            }
            out.println(runLine(line));
            out.flush();
        }
        out.flush();
    }

    private static String runLine(String line) {
        String[] parts = line.split("\t");
        try {
            String expr = new String(
                    java.util.Base64.getDecoder().decode(parts[0]), StandardCharsets.UTF_8);
            int steps = Integer.parseInt(parts[1]);
            double dt = Double.parseDouble(parts[2]);
            double t0 = Double.parseDouble(parts[3]);

            com.isgk.pc.expr.IExecutable exe = com.isgk.pc.expr.ExpressionUtil.parse(expr);
            com.isgk.pc.expr.ParticleStruct s = exe.getData();

            double[] init = new double[25];
            if (parts.length > 4 && !parts[4].isEmpty()) {
                String[] vals = parts[4].trim().split("\\s+");
                for (int i = 0; i < vals.length && i < 25; ++i) {
                    init[i] = Double.parseDouble(vals[i]);
                }
            }
            for (int i = 0; i < 25; ++i) {
                s.getClass().getField(FIELDS[i]).setDouble(s, init[i]);
            }

            int ret = 0;
            for (int i = 0; i < steps; ++i) {
                s.t = t0 + i * dt;
                ret = exe.invoke();
            }

            StringBuilder sb = new StringBuilder("OK\t").append(ret).append('\t');
            for (int i = 0; i < 25; ++i) {
                if (i > 0) {
                    sb.append(' ');
                }
                double v = s.getClass().getField(FIELDS[i]).getDouble(s);
                sb.append(Long.toHexString(Double.doubleToRawLongBits(v)));
            }
            return sb.toString();
        } catch (Throwable e) {
            // 不剥外层包装：26.3 的 ClassExpression 用 MethodHandle.invokeExact，
            // 原始异常直接传播、外面只包一层 RuntimeException —— 这与 1.16.5 用反射
            // 时必然出现的 InvocationTargetException 是两种形状。如实报出来，
            // 由对拍脚本决定"错误形状不同"算不算失败，而不是在这里抹平。
            String msg = String.valueOf(e.getMessage()).replace('\t', ' ').replace('\n', ' ');
            return "ERR\t" + e.getClass().getSimpleName() + ": " + msg;
        }
    }
}
