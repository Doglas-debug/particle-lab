package com.isgk.pc.client.shapes;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 造型库公用的几个「把数写成表达式里的字」的小工具。
 *
 * <p>逐条对应 {@code web/shapes.js} 顶部的同名函数。这些函数决定指令文本的每一个字符，
 * 所以不能顺手简化：JS 那边改一个取整方式，这里必须跟着改，否则两边生成的指令就不一样。
 * 两边是否还一致，由 {@code test/diff_cb_shapes.mjs} 逐字对拍。
 */
final class ShapeText {
    private ShapeText() {
    }

    /**
     * 六位小数，去掉末尾的 0；非有限数、零与负零都写成 {@code 0}。对应 JS 的 {@code fmt}。
     *
     * <p>必须按这个数的<b>精确值</b>舍入，不能用 {@code %f}：{@code %f} 在值恰好落在舍入中点附近时
     * 会多舍一次。实测 {@code 14.868725*0.06} 的精确值略小于 0.8921235，JS 的 {@code toFixed(6)}
     * 给 0.892123，{@code %f} 给 0.892124。这样的数在滑杆取值里并不罕见（对拍第一轮就抓到几十条），
     * 所以这里用 {@link BigDecimal}，它拿着 double 的精确十进制展开。
     *
     * <p>用 {@link Locale#ROOT} 的地方已经没有了；两边是否逐字相同由对拍脚本拿随机数实际验证。
     */
    static String fmt(double n) {
        if (!Double.isFinite(n) || n == 0.0) {
            return "0";
        }
        return new BigDecimal(n).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    /** 整数的写法。JS 是直接把整数内插进模板，不带 {@code .0}，这里必须一样。 */
    static String i(long value) {
        return Long.toString(value);
    }

    /** JS 的「真」：非零且不是 NaN。JS 里 NaN 是假，Java 里 {@code NaN != 0} 却是真，所以要单独判。 */
    static boolean truthy(double value) {
        return value != 0.0 && !Double.isNaN(value);
    }

    /** JS 内插一个普通数时的写法。取值范围假定在正常区间内（不会碰到科学计数法的换挡点）。 */
    static String num(double value) {
        if (value == Math.rint(value) && Math.abs(value) < 1e15) {
            return i((long) value);
        }
        return Double.toString(value);
    }

    record Quantized(double step, int intervals) {
    }

    /**
     * 把「想要多少个点」换成一组能落回整数序号的步长。对应 JS 的 {@code quantizedPoints}。
     *
     * <p>指令里的步长只写得下六位小数，所以步长先按六位小数量化，再按量化后的值重算段数 ——
     * 这样铺出来的颗数才和要的对得上。
     */
    static Quantized quantizedPoints(double desired) {
        long n = Math.max(1, Math.round(desired));
        double step = parseFixed6(1.0 / n);
        if (!(step > 0)) {
            step = 0.001;
        }
        long rounded = Math.round(1 / step);
        int intervals = (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, rounded));
        if (intervals < 1) {
            intervals = 1;
        }
        double step2 = parseFixed6(1.0 / intervals);
        if (step2 != step) {
            step = step2;
            intervals = (int) Math.max(1, Math.min(Integer.MAX_VALUE, Math.round(1 / step)));
        }
        return new Quantized(step, intervals);
    }

    /** JS 的 {@code Number(x.toFixed(6))}：先按六位小数印出来，再读回成数。 */
    private static double parseFixed6(double value) {
        return Double.parseDouble(fmt(value));
    }

    /** 按序号取点的开头一句。 */
    static String seqIndex(int intervals) {
        return "k=min(floor(t*" + intervals + "+0.5)," + intervals + ");";
    }

    /** 这条指令实际会铺出多少颗。 */
    static long seqCount(double step) {
        return (long) Math.floor(1 / step + 1e-9) + 1;
    }

    record Grid(int cols, int rows, int cells) {
    }

    /**
     * 把 {@code total} 个点排成尽量接近 {@code a:b} 的一张网格，而不是一条长链。
     * 对应 JS 的 {@code gridFit}。格数不能超过点数（否则等距跳格，画面上一条条洞），
     * 行列比例离目标超过 3 倍也不要。
     *
     * <p>格数与比例偏差都相同的两组，先扫到的留着。偏差用 {@link StrictMath#log}：
     * 平局是靠它在末位上分出先后的（6099 个点排成 57×107 还是 107×57 就差在这一位），
     * 而 {@link Math#log} 是虚拟机自己的实现，和浏览器那套不一定逐位相同。
     */
    static Grid gridFit(long total, double a, double b) {
        double ratio = Math.max(1e-6, a / b);
        double mid = Math.max(1, Math.round(Math.sqrt(total * ratio)));
        long lo = Math.max(1, (long) Math.floor(mid * 0.4));
        long hi = Math.max(lo, (long) Math.ceil(mid * 2.5));
        long bestCols = 0;
        long bestRows = 0;
        long bestCells = 0;
        double bestSkew = 0;
        boolean found = false;
        for (long c = lo; c <= hi; c++) {
            long r = Math.max(1, (long) Math.floor((double) total / c));
            long cells = c * r;
            if (cells > total) {
                continue;
            }
            double skew = Math.abs(StrictMath.log(((double) c / r) / ratio));
            if (skew > Math.log(3)) {
                continue;
            }
            if (!found || cells > bestCells || (cells == bestCells && skew < bestSkew)) {
                found = true;
                bestCols = c;
                bestRows = r;
                bestCells = cells;
                bestSkew = skew;
            }
        }
        if (!found) {
            long one = Math.max(1, total);
            return new Grid(1, (int) one, (int) one);
        }
        return new Grid((int) bestCols, (int) bestRows, (int) bestCells);
    }

    /** {@code "#rrggbb"} → 三个 0~1 的分量。对应 JS 的 {@code rgb}。 */
    static double[] rgb(String hex) {
        long n = Long.parseLong(hex.replace("#", ""), 16);
        return new double[] {((n >> 16) & 255) / 255.0, ((n >> 8) & 255) / 255.0, (n & 255) / 255.0};
    }

    /**
     * 组名写进指令时的样子，对应 JS 的 {@code groupArg}：
     * 只含字母数字和 {@code _ . + -} 就裸写，否则加引号并转义；没给名字时用 {@code shape}。
     */
    static String groupArg(String name) {
        if (name == null || name.isEmpty()) {
            return "shape";
        }
        boolean bare = true;
        for (int k = 0; k < name.length() && bare; k++) {
            char c = name.charAt(k);
            bare = (c >= '0' && c <= '9') || (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                    || c == '_' || c == '.' || c == '+' || c == '-';
        }
        if (bare) {
            return name;
        }
        return "\"" + name.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
