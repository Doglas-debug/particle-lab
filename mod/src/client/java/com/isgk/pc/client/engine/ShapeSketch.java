package com.isgk.pc.client.engine;

/**
 * 面板缩略图的点集：只算几何，不建粒子、不碰世界。
 *
 * <p>为什么要单独一份而不直接复用 spawn 系列：spawn 要一个 {@code ClientLevel}，
 * 每颗还要 new 一个 {@code EngineParticle} 塞进待加队列 —— 为了画 96 个点把粒子真的生成出来，
 * 代价和副作用都不对（会闪、会进组、要清）。
 *
 * <p>所以这里分成两半，走两条不同的路：
 * <ul>
 *   <li><b>图元</b>（circle…cell24）直接调 {@link EnginePrims#prim} —— 与真正生成是同一份代码，
 *       缩略图和落地看到的是同一个形状，不会漂。</li>
 *   <li><b>六种老形状</b>按 spawnX 的定义式取点，但**省掉抖动项**（shell 本来就不抖；
 *       ring/spiral/nebula 的 ±5%~15% 抖动在 96 个点里看不出来，留着只会让轮廓发毛）。</li>
 * </ul>
 *
 * <p>返回的是**归一化局部坐标**（外接尺寸约 1），由调用方负责投影与缩放。
 */
public final class ShapeSketch {

    private ShapeSketch() {
    }

    private static final double GOLDEN = Math.PI * (1.0 + Math.sqrt(5.0));

    /** 缩略图取多少个点。太少看不出轮廓，太多在 56 像素见方里糊成一团。 */
    public static int samples() {
        return 96;
    }

    /** 这个形状名是不是「图元」那一族（其余六个是 shell/ring/spiral/nebula/heart/star）。 */
    public static boolean isPrimShape(String shape) {
        return "prim".equals(shape);
    }

    /**
     * 第 {@code i} 个采样点的局部坐标，写进 {@code out[0..2]}。
     *
     * @param shape {@code shell/ring/spiral/nebula/heart/star/prim}
     * @param prim  只有 {@code shape == "prim"} 时才看：circle/triangle/…/cell24
     */
    public static void local(String shape, String prim, int i, int n, double[] out) {
        double u = n <= 1 ? 0.0 : (double) i / n;
        switch (shape) {
            case "shell" -> {
                // 斐波那契球：与 spawnShell 同一套参数化（cosPhi 从 1 线性走到 -1）
                double cosPhi = 1.0 - 2.0 * u;
                double sinPhi = Math.sqrt(Math.max(0.0, 1.0 - cosPhi * cosPhi));
                double theta = GOLDEN * i;
                out[0] = sinPhi * Math.cos(theta);
                out[1] = cosPhi;
                out[2] = sinPhi * Math.sin(theta);
            }
            case "ring" -> {
                // 平面圆环，落在 z = 0 的平面上（真正生成时会按 facingBasis 摆到镜头平面）
                double angle = u * Math.PI * 2.0;
                out[0] = Math.cos(angle);
                out[1] = Math.sin(angle);
                out[2] = 0.0;
            }
            case "spiral" -> {
                // 与 spawnSpiral 同式：两臂、2.5 圈、半径 0.42→0.72、纵向 ±0.85
                int arms = 2;
                int arm = i % arms;
                double t = u;
                double angle = t * 2.5 * Math.PI * 2.0 + arm * (Math.PI * 2.0 / arms);
                double r = 0.42 + 0.30 * t;
                out[0] = Math.cos(angle) * r;
                out[2] = Math.sin(angle) * r;
                out[1] = (t - 0.5) * 1.7;
            }
            case "nebula" -> {
                // spawnNebula 是「盘状云」：半径按 |高斯| 撑到 0.66，厚度 ±0.34。
                // 这里用 3 个均匀数的和近似高斯（中心密、边缘稀），够表达轮廓。
                double g1 = noise(i, 31) + noise(i, 32) + noise(i, 33) - 1.5;
                double g2 = noise(i, 41) + noise(i, 42) + noise(i, 43) - 1.5;
                double rr = Math.abs(g1) * 0.66;
                double angle = noise(i, 51) * Math.PI * 2.0;
                out[0] = Math.cos(angle) * rr;
                out[2] = Math.sin(angle) * rr;
                out[1] = g2 * 0.34;
            }
            case "heart" -> {
                double[] lp = EngineParticles.heartLocal(i, 1.0);
                out[0] = lp[0];
                out[1] = lp[1];
                out[2] = 0.0;
            }
            case "star" -> {
                double[] lp = EngineParticles.starLocal(i, n, 5, 1.0);
                out[0] = lp[0];
                out[1] = lp[1];
                out[2] = 0.0;
            }
            case "butterfly" -> {
                // 与真正生成同一份取点：展向 [-1,1]、前后（负=头）。缩略图只要翅膀，
                // 身体和触角在这个尺寸下只是几个杂点，会把轮廓糊掉 —— 遇到非翅膀就往后挪一颗。
                double[] bp = new double[4];
                for (int k = 0; k < 64; k++) {
                    EngineParticles.butterflyPoint(i + k * 1013, n, bp);
                    if (bp[2] < 0.5) {
                        break;
                    }
                }
                out[0] = bp[0];
                out[1] = bp[1];
                out[2] = 0.0;
            }
            default -> EnginePrims.prim(prim, i, n, 1.0, 13, out);
        }
    }

    /**
     * 与 {@code EngineParticles.noise} 同式（xorshift 混合）。这里复制一份是为了让缩略图的
     * 取点不依赖引擎的静态状态 —— 缩略图在没进世界时也可能要画。
     */
    private static double noise(int i, int salt) {
        int h = i * 0x9E3779B1 + salt * 0x85EBCA77;
        h ^= h >>> 15;
        h *= 0x2545F491;
        h ^= h >>> 13;
        return (h & 0xFFFFFF) / (double) 0x1000000;
    }
}