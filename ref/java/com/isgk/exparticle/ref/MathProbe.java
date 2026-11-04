package com.isgk.exparticle.ref;

import java.util.Random;

/** 用固定种子生成输入，输出 Java Math 各函数结果的 raw bits，供 JS 端逐位比对。 */
public final class MathProbe {
    public static void main(String[] a) {
        Random r = new Random(12345L);
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < 200; i++) {
            double x = (r.nextDouble() - 0.5) * 20;
            double y = (r.nextDouble() - 0.5) * 20 + (r.nextInt(7) == 0 ? 0 : 1);
            if (i > 0) sb.append(",");
            sb.append("{\"x\":").append(bits(x)).append(",\"y\":").append(bits(y))
              .append(",\"sin\":").append(bits(Math.sin(x)))
              .append(",\"cos\":").append(bits(Math.cos(x)))
              .append(",\"tan\":").append(bits(Math.tan(x)))
              .append(",\"asin\":").append(bits(Math.asin(x / 20)))
              .append(",\"acos\":").append(bits(Math.acos(x / 20)))
              .append(",\"atan\":").append(bits(Math.atan(x)))
              .append(",\"atan2\":").append(bits(Math.atan2(x, y)))
              .append(",\"exp\":").append(bits(Math.exp(x)))
              .append(",\"log\":").append(bits(Math.log(Math.abs(x) + 1e-9)))
              .append(",\"sqrt\":").append(bits(Math.sqrt(Math.abs(x))))
              .append(",\"cbrt\":").append(bits(Math.cbrt(x)))
              .append(",\"hypot\":").append(bits(Math.hypot(x, y)))
              .append(",\"pow\":").append(bits(Math.pow(Math.abs(x), Math.abs(y))))
              .append(",\"sinh\":").append(bits(Math.sinh(x)))
              .append(",\"expm1\":").append(bits(Math.expm1(x)))
              .append(",\"log1p\":").append(bits(Math.log1p(Math.abs(x))))
              .append("}");
        }
        sb.append("]");
        System.out.println(sb);
    }

    private static String bits(double d) {
        return "\"" + Long.toHexString(Double.doubleToRawLongBits(d)) + "\"";
    }
}
