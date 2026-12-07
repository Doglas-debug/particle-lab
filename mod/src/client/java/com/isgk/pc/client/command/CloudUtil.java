package com.isgk.pc.client.command;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

/**
 * 点云文件读取。
 *
 * <p>目录 {@code <gameDir>/particleClouds/}。每行一个点，空格或逗号分隔：
 * <pre>
 *   x y z                       位置（白色，默认大小）
 *   x y z r g b                 位置 + 颜色（0~255）
 *   x y z r g b size            位置 + 颜色 + 大小倍率
 *   x y z r g b size alpha      位置 + 颜色 + 大小 + 不透明度（0~1）
 * </pre>
 * {@code #} 开头是注释，空行跳过。坐标是<b>相对锚点的局部坐标（格）</b>：
 * 摆放时 X/Z 会按外接盒居中、Y 以最低点为地面 —— 文件里写 {@code 0 0 0}
 * 就是「地面中心」，建模软件导出的世界坐标也能直接用，不用先自己减一遍。
 *
 * <h2>为什么不用 List&lt;double[]&gt;</h2>
 * 十万点就是十万个数组对象，光对象头就占几 MB，而且每点都要再拆一次箱。
 * 这里按并行数组存，读一次就定型，铺点循环里直接下标取。
 */
public final class CloudUtil {
    public static final File CLOUD_DIR = new File("./particleClouds");

    /** 最多收多少点：与 {@code ParticleCap.MAX} 对齐，再多也铺不出来。 */
    public static final int MAX_POINTS = 131072;

    static {
        // 与 ImageUtil 同一套写法：同名路径是文件时删掉它，目录不存在就建 —— 补全依赖目录存在。
        if (CLOUD_DIR.exists() && CLOUD_DIR.isFile()) {
            CLOUD_DIR.delete();
        }
        if (!CLOUD_DIR.exists()) {
            CLOUD_DIR.mkdirs();
        }
    }

    private CloudUtil() {
    }

    /** 供补全用：目录下的文件名（跳过隐藏文件）。 */
    public static String[] getClouds() {
        String[] names = CLOUD_DIR.list((dir, name) -> new File(dir, name).isFile() && !name.startsWith("."));
        return names == null ? new String[0] : names;
    }

    /** 解析结果：并行数组，铺点循环里按下标直接取。 */
    public static final class Cloud {
        public final int count;
        public final float[] x;
        public final float[] y;
        public final float[] z;
        public final int[] argb;
        public final float[] size;
        private final double minX;
        private final double maxX;
        private final double minY;
        private final double maxY;
        private final double minZ;
        private final double maxZ;
        private final double spacing;

        Cloud(int count, float[] x, float[] y, float[] z, int[] argb, float[] size,
              double minX, double maxX, double minY, double maxY, double minZ, double maxZ,
              double spacing) {
            this.count = count;
            this.x = x;
            this.y = y;
            this.z = z;
            this.argb = argb;
            this.size = size;
            this.minX = minX;
            this.maxX = maxX;
            this.minY = minY;
            this.maxY = maxY;
            this.minZ = minZ;
            this.maxZ = maxZ;
            this.spacing = spacing;
        }

        /** X 方向居中用的偏移：铺的时候要减掉它。 */
        public double centerX() {
            return (minX + maxX) * 0.5;
        }

        /** Z 方向居中用的偏移。 */
        public double centerZ() {
            return (minZ + maxZ) * 0.5;
        }

        /** 最低点当作地面，铺的时候 Y 要减掉它。 */
        public double minY() {
            return minY;
        }

        /** 三个方向半尺寸里最大的那个，用来定取景距离。 */
        public double radius() {
            double halfW = (maxX - minX) * 0.5;
            double halfD = (maxZ - minZ) * 0.5;
            double halfH = (maxY - minY) * 0.5;
            return Math.max(halfW, Math.max(halfD, halfH));
        }

        /** 水平宽度（X 方向，格）。 */
        public double width() {
            return maxX - minX;
        }

        /** 水平深度（Z 方向，格）。 */
        public double depth() {
            return maxZ - minZ;
        }

        /** 竖直尺寸（最低点到最高点）。 */
        public double height() {
            return maxY - minY;
        }

        /**
         * 相邻点的典型间距（格），抽样估计的中位数。
         *
         * <p>点云没有「每格几颗」这种参数，密疏完全由文件决定。铺的时候要知道点有多密，
         * 才能把颗粒定到「刚好挨着」而不是「一串小点」或「一坨光」。取样 160 个点、
         * 每个只跟最多 2048 个候选比，十万点文件也在 1ms 量级。
         */
        public double spacing() {
            return spacing;
        }
    }

    /**
     * 读一个点云文件。
     *
     * @throws IOException 文件不存在、或某一行既不是 3/6/7/8 个数也不是能解析的数字
     */
    public static Cloud read(String path) throws IOException {
        File file = new File(CLOUD_DIR, path);
        if (!file.isFile()) {
            throw new IOException("找不到点云文件：" + path + "（把它放到 " + CLOUD_DIR.getPath() + " 下）");
        }
        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        int capacity = Math.min(MAX_POINTS, Math.max(256, lines.size()));
        float[] xs = new float[capacity];
        float[] ys = new float[capacity];
        float[] zs = new float[capacity];
        int[] colors = new int[capacity];
        float[] sizes = new float[capacity];
        int n = 0;
        double minX = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        int lineNo = 0;
        for (String raw : lines) {
            lineNo++;
            // 制表符、逗号都当分隔符，统一换成空格再按「一个或多个空格」切。
            // 单空格再 split 会切出空串，所以用正则的 " +"（空格后跟量词，不是转义）。
            String line = raw.replace((char) 9, ' ').replace(',', ' ').trim();
            if (lineNo == 1 && !line.isEmpty() && (int) line.charAt(0) == 0xFEFF) {
                // Windows 记事本存的 UTF-8 带 BOM，第一个 token 会多一个不可见字符
                line = line.substring(1).trim();
            }
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] parts = line.split(" +");
            if (parts.length != 3 && parts.length != 6 && parts.length != 7 && parts.length != 8) {
                throw new IOException("第 " + lineNo + " 行有 " + parts.length
                        + " 个数，只能是 3（位置）/ 6（+颜色）/ 7（+大小）/ 8（+不透明度）");
            }
            double px;
            double py;
            double pz;
            try {
                px = Double.parseDouble(parts[0]);
                py = Double.parseDouble(parts[1]);
                pz = Double.parseDouble(parts[2]);
            } catch (NumberFormatException e) {
                throw new IOException("第 " + lineNo + " 行的坐标不是数字：" + line);
            }
            if (n >= MAX_POINTS) {
                break;
            }
            if (n >= xs.length) {
                int grown = Math.min(MAX_POINTS, xs.length * 2);
                xs = Arrays.copyOf(xs, grown);
                ys = Arrays.copyOf(ys, grown);
                zs = Arrays.copyOf(zs, grown);
                colors = Arrays.copyOf(colors, grown);
                sizes = Arrays.copyOf(sizes, grown);
            }
            int argb = 0xFFFFFFFF;
            float pointSize = 1.0f;
            if (parts.length >= 6) {
                try {
                    int r = clampByte((int) Math.round(Double.parseDouble(parts[3])));
                    int g = clampByte((int) Math.round(Double.parseDouble(parts[4])));
                    int b = clampByte((int) Math.round(Double.parseDouble(parts[5])));
                    int a = 255;
                    if (parts.length == 8) {
                        a = clampByte((int) Math.round(Double.parseDouble(parts[7]) * 255.0));
                    }
                    if (parts.length >= 7) {
                        pointSize = clampSize(Double.parseDouble(parts[6]));
                    }
                    argb = (a << 24) | (r << 16) | (g << 8) | b;
                } catch (NumberFormatException e) {
                    throw new IOException("第 " + lineNo + " 行的颜色/大小不是数字：" + line);
                }
            }
            xs[n] = (float) px;
            ys[n] = (float) py;
            zs[n] = (float) pz;
            colors[n] = argb;
            sizes[n] = pointSize;
            if (px < minX) {
                minX = px;
            }
            if (px > maxX) {
                maxX = px;
            }
            if (py < minY) {
                minY = py;
            }
            if (py > maxY) {
                maxY = py;
            }
            if (pz < minZ) {
                minZ = pz;
            }
            if (pz > maxZ) {
                maxZ = pz;
            }
            n++;
        }
        if (n == 0) {
            return new Cloud(0, new float[0], new float[0], new float[0], new int[0], new float[0],
                    0, 0, 0, 0, 0, 0, 1.0);
        }
        float[] cx = Arrays.copyOf(xs, n);
        float[] cy = Arrays.copyOf(ys, n);
        float[] cz = Arrays.copyOf(zs, n);
        int[] cargb = Arrays.copyOf(colors, n);
        float[] csize = Arrays.copyOf(sizes, n);
        return new Cloud(n, cx, cy, cz, cargb, csize,
                minX, maxX, minY, maxY, minZ, maxZ, estimateSpacing(cx, cy, cz, n));
    }

    /**
     * 估计相邻点间距：随机抽若干点，量它到最近邻的距离，取中位数。
     *
     * <p>为什么是中位数而不是平均：点云常是「表面+线框」混合，线框上的点邻居很少、
     * 最近邻很远；平均会被这些稀疏点拉大，中位数反映的是主体密度。
     *
     * <p>抽样上限两条：最多 128 个样本点、每个样本最多比 4096 个候选。十万点文件
     * 也就 128×4096 = 52 万次距离计算，几十毫秒，只在读文件时算一次。
     */
    private static double estimateSpacing(float[] xs, float[] ys, float[] zs, int n) {
        if (n < 2) {
            return 1.0;
        }
        int samples = Math.min(128, n);
        int stride = Math.max(1, n / 4096);
        double[] best = new double[samples];
        int found = 0;
        for (int s = 0; s < samples; s++) {
            // 抽样位置用固定间隔 + 素数偏移，避免全落在同一段线框上
            int i = (int) ((long) s * n / samples) % n;
            double nearest = Double.POSITIVE_INFINITY;
            double xi = xs[i];
            double yi = ys[i];
            double zi = zs[i];
            for (int j = 0; j < n; j += stride) {
                if (j == i) {
                    continue;
                }
                double dx = xs[j] - xi;
                double dy = ys[j] - yi;
                double dz = zs[j] - zi;
                double d2 = dx * dx + dy * dy + dz * dz;
                if (d2 < nearest) {
                    nearest = d2;
                }
                if (nearest == 0.0) {
                    break;
                }
            }
            if (nearest < Double.POSITIVE_INFINITY) {
                best[found++] = Math.sqrt(nearest);
            }
        }
        if (found == 0) {
            return 1.0;
        }
        Arrays.sort(best, 0, found);
        double median = best[found / 2];
        // 抽样的 stride 会把最近邻拉远（跨 stride 才碰到邻居），补偿回去
        return Math.max(1.0E-4, median / Math.max(1, Math.sqrt(stride)));
    }

    private static int clampByte(int value) {
        if (value < 0) {
            return 0;
        }
        return Math.min(value, 255);
    }

    private static float clampSize(double value) {
        if (value <= 0.0) {
            return 1.0f;
        }
        return (float) Math.min(value, 64.0);
    }

    /**
     * 按点距自动定「每颗大小」。
     *
     * <p>点云和别的形状不同：密疏由文件决定，用固定的 0.10 铺一份稀疏的扫描会变成
     * 一串小点，铺一份密集的会糊成一坨。经验系数 3.7 来自渲染链路的实际倍率：
     * {@code setSize(0.062·s)} → 渲染端 {@code ×2.2 lookSizeMul ×2 光晕层}，
     * 所以颗粒直径 ≈ 0.273·s，令它等于点距就得到 s ≈ 3.7·spacing。
     */
    public static double autoSize(Cloud cloud) {
        double s = cloud.spacing() * 3.7;
        if (s < 0.05) {
            return 0.05;
        }
        return Math.min(s, 8.0);
    }
}
