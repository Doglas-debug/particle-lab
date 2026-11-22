package com.isgk.pc.client.engine;

/**
 * 图元层：形状不是一个个写死的采样函数，而是「图元 + 份额」拼出来的。
 *
 * <p>每个图元是一个纯函数：给它第几颗、总共几颗、半径多少，它就回答这一颗落在哪，
 * 以及该给什么颜色（返回的 polar ∈ [0,1]，交给调用方查色板）。同参数永远同一点，
 * 所以形状可以复现、可以写判据。
 *
 * <p>组合有两种，都支持：
 * <ul>
 *   <li><b>参数化组合</b> —— 一个图元的参数由另一个给出：波面 = 网格 × 正弦、
 *       圆环 = 大圆 × 小圆。这类直接写成一个图元（{@code wave} / {@code torus}）。</li>
 *   <li><b>份额组合</b> —— N 颗按比例分给几个图元：水晶 = 立方体 60% + 三棱锥 40%。</li>
 * </ul>
 *
 * <p>与预览器 {@code preview/forces.js} 的 {@code PRIMS} 一一对应，但有一处**刻意的不同**：
 * 预览器用 {@code mulberry32} 顺序流，这里用 {@link EngineParticles#noise(int, int)} 哈希。
 * 顺序流要求「同一颗顺序调用几次」，而形状是按 {@code i} 并行铺的，用哈希才与顺序无关。
 * 代价是两边不逐点相同，只保证统计分布一致。
 */
final class EnginePrims {

    private EnginePrims() {
    }

    private static final double TAU = Math.PI * 2.0;

    // ---------------------------------------------------------------- 正多边形

    /** 正多边形上的点（局部坐标，外接圆半径 1）。沿**直边**插值，不是按角度撒点。 */
    static void polygonAt(int sides, double pick, double shrink, double[] out) {
        double s2 = TAU / sides;
        double p = pick * sides;
        int e = ((int) Math.floor(p)) % sides;
        if (e < 0) {
            e += sides;
        }
        double t = p - Math.floor(p);
        double a1 = e * s2;
        double a2 = a1 + s2;
        double c1 = Math.cos(a1);
        double v1 = Math.sin(a1);
        double c2 = Math.cos(a2);
        double v2 = Math.sin(a2);
        out[0] = (c1 + (c2 - c1) * t) * shrink;
        out[1] = (v1 + (v2 - v1) * t) * shrink;
    }

    /** 线框上的点：沿 {@code edges[e]} 这条棱走 t。顶点已归一化到外接球半径 1。 */
    static void frameAt(double[][] verts, int[][] edges, double pick, double[] out) {
        int m = edges.length;
        double p = pick * m;
        int e = ((int) Math.floor(p)) % m;
        if (e < 0) {
            e += m;
        }
        double t = p - Math.floor(p);
        double[] a = verts[edges[e][0]];
        double[] b = verts[edges[e][1]];
        for (int k = 0; k < 3; k++) {
            out[k] = a[k] + (b[k] - a[k]) * t;
        }
    }

    // 立方体八个顶点按位编码：k 的第 0/1/2 位对 x/y/z 的正负。
    // 顶点要除以 √3 归一化到外接球半径 1 —— 不归一化的话棱上点到 15.6，
    // 比同样 radius 的球壳大一圈，摆在一起大小对不上。
    private static final double[][] CUBE_VERTS = new double[8][3];
    // 棱表只连「差一位」的两点，正好 12 条。
    private static final int[][] CUBE_EDGES = {
            {0, 1}, {0, 2}, {0, 4}, {1, 3}, {1, 5}, {2, 3}, {2, 6},
            {3, 7}, {4, 5}, {4, 6}, {5, 7}, {6, 7},
    };

    // 正四面体：(1,1,1) 那四个符号组合，模长 √3，同样除以 √3 归一化。
    private static final double[][] TETRA_VERTS = {
            {1, 1, 1}, {1, -1, -1}, {-1, 1, -1}, {-1, -1, 1},
    };
    private static final int[][] TETRA_EDGES = {
            {0, 1}, {0, 2}, {0, 3}, {1, 2}, {1, 3}, {2, 3},
    };

    static {
        double inv = 1.0 / Math.sqrt(3.0);
        for (int k = 0; k < 8; k++) {
            CUBE_VERTS[k][0] = ((k & 1) != 0 ? 1.0 : -1.0) * inv;
            CUBE_VERTS[k][1] = ((k & 2) != 0 ? 1.0 : -1.0) * inv;
            CUBE_VERTS[k][2] = ((k & 4) != 0 ? 1.0 : -1.0) * inv;
        }
        for (int k = 0; k < 4; k++) {
            for (int a = 0; a < 3; a++) {
                TETRA_VERTS[k][a] *= inv;
            }
        }
    }

    // ---------------------------------------------------------------- 图元

    /**
     * 平面图形：x-y 平面上，z 只有一点点厚。七成五压轮廓、两成五铺面内。
     *
     * <p>七成五压轮廓是有理由的：图形靠「边缘」读出来。按面积均匀填充时，
     * 内部那团亮得把尖角的细窄处盖掉，看着是一块云（心形/星形都踩过这个坑）。
     */
    static double flatPolygon(int sides, int i, int n, double radius, int salt, double[] out) {
        boolean onEdge = i % 100 < 75;
        double s = onEdge
                ? 0.97 + 0.03 * EngineParticles.noise(i, salt)
                : 0.45 + 0.50 * Math.sqrt(EngineParticles.noise(i, salt + 1));
        polygonAt(sides, (double) i / n, s, out);
        out[0] *= radius;
        out[1] *= radius;
        out[2] = (EngineParticles.noise(i, salt + 2) - 0.5) * radius * 0.04;
        return Math.min(1.0, s);
    }

    /** 线框：沿所有棱均匀分点。棱上再抖一点，否则一条棱只有几十颗会看出串珠。 */
    static double wireAt(double[][] verts, int[][] edges, int i, int n, double radius, int salt, double[] out) {
        frameAt(verts, edges, (double) i / n, out);
        double j = radius * 0.008 * (EngineParticles.noise(i, salt) - 0.5);
        for (int k = 0; k < 3; k++) {
            out[k] = out[k] * radius + j;
        }
        return Math.min(1.0, Math.hypot(Math.hypot(out[0], out[1]), out[2]) / radius);
    }

    /** 正弦：两个周期，沿曲线均分（随机会在拐点处扎堆、在平缓段稀疏）。 */
    static double sine(int i, int n, double radius, int salt, double[] out) {
        double u = (double) i / n;
        double x = (u * 2.0 - 1.0) * radius;
        double y = Math.sin(u * Math.PI * 4.0) * radius * 0.42;
        out[0] = x;
        out[1] = y + (EngineParticles.noise(i, salt) - 0.5) * radius * 0.025;
        out[2] = (EngineParticles.noise(i, salt + 1) - 0.5) * radius * 0.04;
        return Math.min(1.0, Math.abs(y) / (radius * 0.42));
    }

    /** 圆环：大圆 × 小圆，两层参数化组合。 */
    static double torus(int i, int n, double radius, int salt, double[] out) {
        double major = radius * 0.74;
        double minor = radius * 0.17;
        double th = ((double) i / n) * TAU;
        double ph = EngineParticles.noise(i, salt) * TAU;
        double cr = major + minor * Math.cos(ph);
        out[0] = Math.cos(th) * cr;
        out[1] = minor * Math.sin(ph);
        out[2] = Math.sin(th) * cr;
        return Math.min(1.0, Math.hypot(Math.hypot(out[0], out[1]), out[2]) / radius) * 0.6 + 0.2;
    }

    /**
     * 实心球：体积均匀要 r ∝ cbrt(u)，不是 r ∝ u。
     *
     * <p>线性分布会把点全挤到球心附近，看起来是一团实心肉丸子而不是球。
     * 判据是「半径小于 0.5R 的点占 12.5%」—— 线性时会到 50%。
     */
    static double ball(int i, int n, double radius, int salt, double[] out) {
        double r = radius * Math.cbrt((i + 0.5) / n);
        double cosPhi = 1.0 - 2.0 * EngineParticles.noise(i, salt);
        double phi = Math.acos(Math.max(-1.0, Math.min(1.0, cosPhi)));
        double theta = EngineParticles.noise(i, salt + 1) * TAU;
        double sp = Math.sin(phi);
        out[0] = r * sp * Math.cos(theta);
        out[1] = r * cosPhi;
        out[2] = r * sp * Math.sin(theta);
        return Math.min(1.0, r / radius);
    }

    /** 波面：网格 × 正弦，高度由到中心的距离决定。 */
    static double wave(int i, int n, double radius, int salt, double[] out) {
        int g = Math.max(2, (int) Math.ceil(Math.sqrt(n)));
        int ix = i % g;
        int iz = (i / g) % g;
        double x = ((double) ix / (g - 1) - 0.5) * 2.0 * radius;
        double z = ((double) iz / (g - 1) - 0.5) * 2.0 * radius;
        out[0] = x;
        out[1] = Math.sin((Math.hypot(x, z) / radius) * Math.PI * 2.0) * radius * 0.22
                + (EngineParticles.noise(i, salt) - 0.5) * radius * 0.012;
        out[2] = z;
        return Math.min(1.0, Math.hypot(x, z) / radius);
    }

    /**
     * 立体心形：心形垫 —— 平面心形沿 z 鼓起，厚度随「离轮廓的远近」收成 0。
     *
     * <p>不能做成绕 Y 轴旋转：旋转体每个 y 只剩一个「最大半径」宽度，顶部凹口会被
     * 抹平，正视图变成水滴。要让凹口留着，只能沿 z 鼓起。
     */
    static double heart3d(int i, int n, double radius, int salt, double[] out) {
        double t = ((double) i / n) * TAU;
        double hx = 16.0 * Math.pow(Math.sin(t), 3.0);
        double hy = 13.0 * Math.cos(t) - 5.0 * Math.cos(2.0 * t)
                - 2.0 * Math.cos(3.0 * t) - Math.cos(4.0 * t);
        double nx = hx / 16.0;
        double ny = (hy + 2.4) / 16.0;
        boolean shell = i % 100 < 75;
        double s = shell
                ? 0.97 + 0.03 * EngineParticles.noise(i, salt)
                : 0.45 + 0.50 * Math.sqrt(EngineParticles.noise(i, salt));
        double cy = -0.22;
        double lx = nx * s * radius;
        double ly = (cy + (ny - cy) * s) * radius;
        double thick = radius * 0.40 * Math.sqrt(Math.max(0.0, 1.0 - s * s));
        double z = shell
                ? (EngineParticles.noise(i, salt + 1) < 0.5 ? -1.0 : 1.0) * thick
                : (EngineParticles.noise(i, salt + 2) * 2.0 - 1.0) * thick;
        out[0] = lx;
        out[1] = ly;
        out[2] = z;
        return Math.min(1.0, Math.hypot(lx, ly) / radius);
    }

    /** 立体星形：五角星沿 z 挤出成宝石，中部厚、五个尖收到 0（厚度 ∝ √(1−r²)）。 */
    static double star3d(int i, int n, double radius, int salt, double[] out) {
        int k = 5;
        double s2 = TAU / k;
        double h = s2 / 2.0;
        double inner = 0.30;
        double pick = EngineParticles.noise(i, salt) * 2.0 * k;
        int edgeIdx = (int) Math.floor(pick);
        double u = pick - edgeIdx;
        boolean outwardFirst = edgeIdx % 2 == 0;
        double a1 = Math.floor(edgeIdx / 2.0) * s2 + (outwardFirst ? 0.0 : h);
        double a2 = a1 + h;
        double r1 = outwardFirst ? 1.0 : inner;
        double r2 = outwardFirst ? inner : 1.0;
        double bx = r1 * Math.cos(a1) + u * (r2 * Math.cos(a2) - r1 * Math.cos(a1));
        double by = r1 * Math.sin(a1) + u * (r2 * Math.sin(a2) - r1 * Math.sin(a1));
        double rr0 = Math.hypot(bx, by);
        double a = Math.atan2(by, bx);
        double thick = radius * 0.26 * Math.sqrt(Math.max(0.0, 1.0 - rr0 * rr0));
        double rr;
        double zz;
        if (i % 10 < 7) {
            rr = radius * rr0 * (0.97 + 0.03 * EngineParticles.noise(i, salt + 1));
            zz = (EngineParticles.noise(i, salt + 2) < 0.5 ? -1.0 : 1.0)
                    * thick * (0.9 + 0.1 * EngineParticles.noise(i, salt + 3));
        } else {
            double f = 0.35 + 0.65 * Math.cbrt(EngineParticles.noise(i, salt + 4));
            rr = radius * rr0 * f;
            zz = (EngineParticles.noise(i, salt + 5) * 2.0 - 1.0) * thick * f;
        }
        out[0] = Math.cos(a) * rr;
        out[1] = Math.sin(a) * rr;
        out[2] = zz;
        return Math.min(1.0, rr0);
    }

    /** 按名字分派。返回该给的颜色参数 polar ∈ [0,1]。 */
    static double prim(String id, int i, int n, double radius, int salt, double[] out) {
        return switch (id) {
            case "circle" -> flatPolygon(48, i, n, radius, salt, out);
            case "triangle" -> flatPolygon(3, i, n, radius, salt, out);
            case "pentagon" -> flatPolygon(5, i, n, radius, salt, out);
            case "sine" -> sine(i, n, radius, salt, out);
            case "cube" -> wireAt(CUBE_VERTS, CUBE_EDGES, i, n, radius, salt, out);
            case "tetra" -> wireAt(TETRA_VERTS, TETRA_EDGES, i, n, radius, salt, out);
            case "torus" -> torus(i, n, radius, salt, out);
            case "ball" -> ball(i, n, radius, salt, out);
            case "wave" -> wave(i, n, radius, salt, out);
            case "heart3d" -> heart3d(i, n, radius, salt, out);
            case "star3d" -> star3d(i, n, radius, salt, out);
            default -> {
                out[0] = 0.0;
                out[1] = 0.0;
                out[2] = 0.0;
                yield 0.5;
            }
        };
    }
}
