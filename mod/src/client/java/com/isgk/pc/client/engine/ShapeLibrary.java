package com.isgk.pc.client.engine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

/**
 * 造型库：18 种参数化形状，网页编辑器 {@code colorBlock} 那套造型的原生移植。
 *
 * <p><b>为什么要有这一层</b>：引擎里原有的六种形状（球壳/环带/螺旋/星云/心形/星形）
 * 是"一条指令一个形状、参数写死"，想调旋臂数、花瓣数、盘厚只能改代码。
 * 这里把「形状」和「参数」拆开：形状是几何骨架，参数是滑杆，
 * 面板块和 {@code /particlex engine shape} 用的是同一份定义，不会出现
 * "面板能做、指令做不到"。
 *
 * <p><b>与网页版的关系</b>：网页版 {@code web/shapes.js} 生成的是老通道
 * {@code parameter} 指令 —— 它必须把整条曲线的采样压进一个 {@code t} 步进的表达式里，
 * 于是有一大堆量化、取整、端点越界的补丁。这里直接在 Java 里按序号算点，
 * 不需要那些补丁，几何也只保留"形状本身"。
 *
 * <p><b>三条约定</b>：
 * <ul>
 *   <li>颗数与半径由调用方给（面板的滑杆、指令的前两个参数），形状自己只吃形状参数；</li>
 *   <li>颜色一律走 {@link EngineParticles#shapeColor(double)}，同一个色带，
 *       十八种形状摆在一起不会一种一个调色板；</li>
 *   <li>需要公转的形状（银河、旋臂、光的旋臂）用 {@link Sink#addOrbit}，
 *       其余用 {@link Sink#add} —— 平白给静态形状加自转会把它揉散。</li>
 * </ul>
 */
public final class ShapeLibrary {

    private ShapeLibrary() {
    }

    // ------------------------------------------------------------------ 参数

    /** 一个可调参数。{@code step} 只影响面板滑杆的粒度，指令里可以给任意值。 */
    public record Param(String key, String label, double min, double max, double step, double def) {
    }

    /** 参数取值：没给的键回落到 {@link Param#def()}。 */
    public static final class Values {
        private final Map<String, Double> given;
        private final Shape shape;

        Values(Shape shape, Map<String, Double> given) {
            this.shape = shape;
            this.given = given == null ? Map.of() : given;
        }

        public double get(String key) {
            Double v = given.get(key);
            if (v != null) {
                return clampTo(key, v);
            }
            for (Param p : shape.params()) {
                if (p.key().equals(key)) {
                    return p.def();
                }
            }
            return 0.0;
        }

        public int getInt(String key) {
            return (int) Math.round(get(key));
        }

        /** 夹到参数声明的区间里：指令能写任何数，越界的旋臂数会算出一堆重合点。 */
        private double clampTo(String key, double v) {
            for (Param p : shape.params()) {
                if (p.key().equals(key)) {
                    return Math.max(p.min(), Math.min(p.max(), v));
                }
            }
            return v;
        }
    }

    // ------------------------------------------------------------------ 形状

    /** 收点的地方：形状只管算位置，怎么变成粒子由调用方决定。{@code u} 是 0..1 的配色进度。 */
    public interface Sink {
        void add(double x, double y, double z, double u);

        /** 带公转的点：{@code speedFactor} 是相对整组自转速度的倍率。 */
        void addOrbit(double x, double y, double z, double u, double speedFactor);

        /** 屏幕平面的两个正交基：前三个是"向右"，后三个是"向上"。 */
        double[] facing();
    }

    /** 一种形状。 */
    public record Shape(String id, String name, String note, String family, Param[] params, Builder builder) {
    }

    /** 形状的几何。实现里**不要**读全局状态，只依赖入参与 {@link Values}。 */
    public interface Builder {
        void build(Sink sink, double radius, int count, Values p);
    }

    private static final List<Shape> SHAPES = new ArrayList<>();
    private static final Map<String, Shape> BY_ID = new LinkedHashMap<>();

    private static void add(Shape shape) {
        SHAPES.add(shape);
        BY_ID.put(shape.id(), shape);
    }

    public static List<Shape> all() {
        return SHAPES;
    }

    public static Shape byId(String id) {
        return id == null ? null : BY_ID.get(id);
    }

    // ------------------------------------------------------------------ 运动

    /** 静止：位置就是形状本身（要动就靠表达式或力场）。 */
    public static final int MOTION_STILL = 0;
    /** 整体旋转：每颗粒子角速度相同，形状刚性转动。 */
    public static final int MOTION_SPIN = 1;
    /** 流动：角速度与半径成反比，内圈追着外圈跑，形状会「卷」起来。 */
    public static final int MOTION_FLOW = 2;

    public static final String[] MOTION_LABELS = {"静止", "旋转", "流动"};

    /** 默认转速（度/秒），与 {@code engine spin} 同一单位。 */
    public static final double DEFAULT_SPIN = 45.0;

    /**
     * 每种形状的默认运动。
     *
     * <p>按形状给默认值的理由：银河、旋臂、光的旋臂这些名字本身就意味着在转，
     * 铺出来一动不动会被当成「没生效」；球面、球壳转起来是看不出来的（对称），
     * 让它们默认转只是白烧 CPU。
     */
    private static final Map<String, Integer> MOTION_DEFAULTS = new LinkedHashMap<>();

    static {
        for (String id : new String[]{"galaxy", "spiral", "lightarm", "wave", "sine", "chaos", "torus"}) {
            MOTION_DEFAULTS.put(id, MOTION_FLOW);
        }
        for (String id : new String[]{"cube", "pyramid", "vshape", "helix", "cylinder", "polygon"}) {
            MOTION_DEFAULTS.put(id, MOTION_SPIN);
        }
    }

    public static int defaultMotion(String id) {
        Integer m = MOTION_DEFAULTS.get(id);
        return m == null ? MOTION_STILL : m;
    }

    // ------------------------------------------------------------------ 生成

    /**
     * 按形状名铺一批，返回实际铺出的颗数（-1 = 没有这个形状）。
     *
     * <p>调用方负责设「当前分组」与清组 —— 与内置形状同一条路径，
     * 否则「先切组再铺」的语义在这里断掉。
     */
    public static int spawn(ClientLevel level, Vec3 center, String id,
                            int count, double radius, Map<String, Double> overrides,
                            int mode, double sizeScale, int lightMode, int motion, double spinSpeed) {
        Shape shape = byId(id);
        if (shape == null) {
            return -1;
        }
        EngineParticles.noteSpawnCenter(center);
        int n = Math.max(1, count);
        Collector sink = new Collector(level, center, mode, sizeScale, lightMode, motion,
                Math.max(0.05, radius), spinSpeed);
        shape.builder().build(sink, Math.max(0.05, radius), n, new Values(shape, overrides));
        return sink.count;
    }

    /** 真正造粒子的地方：所有形状共用，保证尺寸/分组/力场/生命周期与内置形状一致。 */
    private static final class Collector implements Sink {
        private final ClientLevel level;
        private final Vec3 center;
        private final int mode;
        private final double sizeScale;
        private final int lightMode;
        private final int motion;
        private final double radius;
        private final double spinSpeed;
        private double[] basis;
        int count;

        Collector(ClientLevel level, Vec3 center, int mode, double sizeScale, int lightMode,
                  int motion, double radius, double spinSpeed) {
            this.level = level;
            this.center = center;
            this.mode = mode;
            this.sizeScale = sizeScale;
            this.lightMode = lightMode;
            this.motion = motion;
            this.radius = Math.max(0.05, radius);
            this.spinSpeed = spinSpeed;
        }

        /**
         * 这一颗该用多大角速度（rad/tick）。
         *
         * <p>「流动」是 ω ∝ 1/r：外圈走得慢、内圈走得快，臂就一点点卷起来 ——
         * 这是老编辑器里「光的旋臂」那种流动感的来源（它靠的是一个沿曲线移动的发射点，
         * 我们没有发射点，但差速旋转在观感上是同一件事）。上限 2.5 倍是为了不让
         * 半径接近 0 的那几颗转成一片糊。
         */
        private double omegaAt(double r) {
            if (this.motion == MOTION_STILL) {
                return 0.0;
            }
            if (this.motion == MOTION_FLOW) {
                return this.spinSpeed * Math.min(2.5, this.radius / Math.max(1.0, r));
            }
            return this.spinSpeed;
        }

        @Override
        public void add(double x, double y, double z, double u) {
            // 造型的 build() 交出的是「相对形状中心」的偏移量，不是世界坐标 ——
            // 入口处统一加中心，别在 18 个 build() 里各加一次。
            EngineParticle p = EngineParticles.newShapeParticle(level, center.x + x, center.y + y,
                    center.z + z, mode, sizeScale, lightMode, count);
            p.setColor(EngineParticles.shapeColor(u));
            // 角速度 0 也要走一遍 setSpin：它顺手把静止位置写进基准，并且让这颗粒子
            // 每 tick 走「重算位置 → setPos」那条路（图片点阵那颗定点像素就是这么做的）。
            p.setSpin(center.x, center.y, center.z, Math.hypot(x, z), Math.atan2(z, x),
                    this.omegaAt(Math.hypot(x, z)), y);
            EngineParticles.decorateShapeParticle(p);
            EngineParticles.submitShapeParticle(p);
            count++;
        }

        @Override
        public void addOrbit(double x, double y, double z, double u, double speedFactor) {
            EngineParticle p = EngineParticles.newShapeParticle(level, center.x + x, center.y + y,
                    center.z + z, mode, sizeScale, lightMode, count);
            p.setColor(EngineParticles.shapeColor(u));
            double rr = Math.hypot(x, z);
            double angle = Math.atan2(z, x);
            // 公转半径由位置自己算，所以花式形状（银河的差速旋臂）只要给倍率就够了
            p.setSpin(center.x, center.y, center.z, rr, angle,
                    this.omegaAt(rr) * speedFactor, y);
            EngineParticles.decorateShapeParticle(p);
            EngineParticles.submitShapeParticle(p);
            count++;
        }

        @Override
        public double[] facing() {
            if (basis == null) {
                basis = EngineParticles.shapeFacingBasis();
            }
            return basis;
        }
    }

    // ------------------------------------------------------------------ 工具

    /** 确定性伪随机，和引擎里 {@code noise(i, salt)} 同一套口径（同 i 每次生成一致）。 */
    private static double rnd(int i, int salt) {
        int h = i * 0x9E3779B1 + salt * 0x85EBCA6B;
        h ^= h >>> 15;
        h *= 0x2545F491;
        h ^= h >>> 13;
        return (h & 0xFFFFFF) / (double) 0x1000000;
    }

    private static double mix(double a, double b, double t) {
        return a + (b - a) * t;
    }

    /** 二维低差异序列（R2）：两个方向的相位不会像纯随机那样扎堆。 */
    private static double r2(int i, double alpha) {
        double v = (i + 0.5) * alpha;
        return v - Math.floor(v);
    }

    static {
        // ---------------------------------------------------------- 1 球面
        add(new Shape("sphere", "球面", "斐波那契均匀撒点，前后一样密", "曲面",
                new Param[]{new Param("scatter", "散乱", 0.0, 0.30, 0.01, 0.04)},
                (sink, radius, n, p) -> {
                    double scatter = p.get("scatter");
                    double golden = Math.PI * (1.0 + Math.sqrt(5.0));
                    for (int i = 0; i < n; i++) {
                        double cosPhi = 1.0 - 2.0 * (i + 0.5) / n;
                        double sinPhi = Math.sqrt(Math.max(0.0, 1.0 - cosPhi * cosPhi));
                        double theta = golden * i;
                        // 散乱只加在半径上，不加在角度上：角度一抖，两极会出现空洞
                        double r = radius * (1.0 + (rnd(i, 3) - 0.5) * scatter);
                        sink.add(r * sinPhi * Math.cos(theta),
                                r * cosPhi,
                                r * sinPhi * Math.sin(theta),
                                (cosPhi + 1.0) * 0.5);
                    }
                }));

        // ---------------------------------------------------------- 2 球壳
        add(new Shape("shell", "球壳", "球面加一层厚度，内壁暗外壁亮", "曲面",
                new Param[]{new Param("thickness", "厚度", 0.0, 0.80, 0.02, 0.12)},
                (sink, radius, n, p) -> {
                    double thickness = p.get("thickness");
                    double golden = Math.PI * (1.0 + Math.sqrt(5.0));
                    for (int i = 0; i < n; i++) {
                        double cosPhi = 1.0 - 2.0 * (i + 0.5) / n;
                        double sinPhi = Math.sqrt(Math.max(0.0, 1.0 - cosPhi * cosPhi));
                        double theta = golden * i;
                        double k = rnd(i, 11);
                        double r = radius * (1.0 - thickness * 0.5 + thickness * k);
                        sink.add(r * sinPhi * Math.cos(theta),
                                r * cosPhi,
                                r * sinPhi * Math.sin(theta),
                                0.55 + 0.45 * k);
                    }
                }));

        // ---------------------------------------------------------- 3 圆柱面
        add(new Shape("cylinder", "圆柱面", "一圈一圈叠起来的侧面，上下等宽", "曲面",
                new Param[]{new Param("height", "高度", 0.2, 6.0, 0.1, 2.0),
                        new Param("turns", "圈数", 0.5, 24.0, 0.5, 4.0)},
                (sink, radius, n, p) -> {
                    double height = p.get("height");
                    double turns = p.get("turns");
                    // 纵向层数由「圈数」给，横向列数按周长/高度比反算。
                    // 老写法 rows = n/turns 在 n=1200、turns=4 时只有 4 列 ——
                    // 实测就是一排竖线，看不出圆柱面。
                    double h = height * radius;
                    int rows = Math.max(3, (int) Math.round(turns * 8.0));
                    int cols = Math.max(6, (int) Math.round((double) n / rows));
                    for (int i = 0; i < n; i++) {
                        int row = i % rows;
                        int col = (i / rows) % cols;
                        double theta = (col + 0.5) / cols * Math.PI * 2.0;
                        double y = ((row + 0.5) / rows - 0.5) * h;
                        sink.add(radius * Math.cos(theta), y, radius * Math.sin(theta),
                                (row + 0.5) / rows);
                    }
                }));

        // ---------------------------------------------------------- 4 环面
        add(new Shape("torus", "环面", "甜甜圈：管半径可调，环上均匀", "曲面",
                new Param[]{new Param("tube", "管半径", 0.03, 0.90, 0.01, 0.28)},
                (sink, radius, n, p) -> {
                    double tube = radius * p.get("tube");
                    double big = Math.max(radius * 0.05, radius - tube);
                    for (int i = 0; i < n; i++) {
                        // 两个方向都用低差异序列，避免"一圈一圈"的可见条纹
                        double theta = r2(i, 0.6180339887) * Math.PI * 2.0;
                        double phi = r2(i, 0.7548776662) * Math.PI * 2.0;
                        double rr = big + tube * Math.cos(phi);
                        sink.add(rr * Math.cos(theta), tube * Math.sin(phi), rr * Math.sin(theta),
                                r2(i, 0.5698402910));
                    }
                }));

        // ---------------------------------------------------------- 5 螺旋线
        add(new Shape("helix", "螺旋线", "绕竖直轴上升的弹簧，可拉长可加密", "曲线",
                new Param[]{new Param("height", "高度", 0.2, 8.0, 0.1, 3.0),
                        new Param("turns", "圈数", 0.5, 40.0, 0.5, 4.0)},
                (sink, radius, n, p) -> {
                    double height = p.get("height");
                    double turns = p.get("turns");
                    for (int i = 0; i < n; i++) {
                        double k = n == 1 ? 0.0 : (double) i / (n - 1);
                        double theta = k * turns * Math.PI * 2.0;
                        sink.add(radius * Math.cos(theta), (k - 0.5) * height,
                                radius * Math.sin(theta), k);
                    }
                }));

        // ---------------------------------------------------------- 6 心形
        add(new Shape("heart", "心形", "经典爱心轮廓，可以只画边也可以铺面", "平面",
                new Param[]{new Param("fill", "填充", 0.0, 1.0, 0.05, 0.35)},
                (sink, radius, n, p) -> {
                    double fill = p.get("fill");
                    double[] b = sink.facing();
                    double meanX = 0.0;
                    double meanY = 0.0;
                    for (int i = 0; i < n; i++) {
                        double[] lp = heartPoint(i, n, radius, fill);
                        meanX += lp[0];
                        meanY += lp[1];
                    }
                    meanX /= n;
                    meanY /= n;
                    for (int i = 0; i < n; i++) {
                        double[] lp = heartPoint(i, n, radius, fill);
                        double lx = lp[0] - meanX;
                        double ly = lp[1] - meanY;
                        sink.add(b[0] * lx + b[3] * ly, b[1] * lx + b[4] * ly, b[2] * lx + b[5] * ly,
                                lp[2]);
                    }
                }));

        // ---------------------------------------------------------- 7 玫瑰线
        add(new Shape("rose", "玫瑰线", "花瓣数决定几瓣，奇数瓣会绕一圈", "平面",
                new Param[]{new Param("petals", "花瓣", 2.0, 12.0, 1.0, 5.0),
                        new Param("fill", "填充", 0.0, 1.0, 0.05, 0.25)},
                (sink, radius, n, p) -> {
                    int petals = Math.max(2, p.getInt("petals"));
                    double fill = p.get("fill");
                    double[] b = sink.facing();
                    for (int i = 0; i < n; i++) {
                        double t = (i + 0.5) / n;
                        // 花盘的角度要均匀，半径按玫瑰线走；按 t 直接当角度会让花瓣被拉偏
                        double theta = t * Math.PI * 2.0;
                        double petal = Math.abs(Math.cos(petals * theta * 0.5));
                        double r = radius * mix(1.0, petal, 1.0 - fill * rnd(i, 23));
                        double px = r * Math.cos(theta);
                        double py = r * Math.sin(theta);
                        sink.add(b[0] * px + b[3] * py, b[1] * px + b[4] * py, b[2] * px + b[5] * py,
                                petal);
                    }
                }));

        // ---------------------------------------------------------- 8 立方体表面
        add(new Shape("cube", "立方体表面", "六个面各铺 R×R 方格", "立体",
                new Param[]{new Param("thickness", "壁厚", 0.0, 0.30, 0.01, 0.02)},
                (sink, radius, n, p) -> {
                    double half = radius * 0.57735;   // 立方体顶点到中心的距离 = R 时，边长 = 2R/√3
                    double jitter = p.get("thickness") * radius;
                    for (int i = 0; i < n; i++) {
                        int face = i % 6;
                        int local = i / 6;
                        int total = Math.max(1, (n + 5) / 6);
                        int side = Math.max(1, (int) Math.round(Math.sqrt(total)));
                        int row = local % side;
                        int col = local / side;
                        double a = ((row + 0.5) / side - 0.5) * 2.0 * half;
                        double c = ((col % side + 0.5) / side - 0.5) * 2.0 * half;
                        double jx = (rnd(i, 31) - 0.5) * jitter;
                        double jy = (rnd(i, 32) - 0.5) * jitter;
                        double jz = (rnd(i, 33) - 0.5) * jitter;
                        double x;
                        double y;
                        double z;
                        switch (face) {
                            case 0 -> { x = half; y = a; z = c; }
                            case 1 -> { x = -half; y = a; z = c; }
                            case 2 -> { x = a; y = half; z = c; }
                            case 3 -> { x = a; y = -half; z = c; }
                            case 4 -> { x = a; y = c; z = half; }
                            default -> { x = a; y = c; z = -half; }
                        }
                        sink.add(x + jx, y + jy, z + jz, (a / half + 1.0) * 0.5);
                    }
                }));

        // ---------------------------------------------------------- 9 三棱锥
        add(new Shape("pyramid", "三棱锥", "四个三角面，棱线密度更高", "立体",
                new Param[]{new Param("edges", "棱线加浓", 0.0, 1.0, 0.05, 0.35)},
                (sink, radius, n, p) -> {
                    // 正四面体顶点取立方体四个交错顶点，天然等边
                    double[][] v = {
                            {1, 1, 1}, {1, -1, -1}, {-1, 1, -1}, {-1, -1, 1}};
                    double scale = radius / Math.sqrt(3.0);
                    double edgeWeight = p.get("edges");
                    int[][] faces = {{0, 1, 2}, {0, 1, 3}, {0, 2, 3}, {1, 2, 3}};
                    for (int i = 0; i < n; i++) {
                        int f = i % 4;
                        int[] tri = faces[f];
                        double a;
                        double b;
                        if (rnd(i, 41) < edgeWeight) {
                            // 三分之一的花在棱上：纯面采样会让棱线看不见，四面体读成一颗球
                            int edge = i % 3;
                            a = rnd(i, 42);
                            b = 1.0 - a;
                            if (edge == 1) {
                                a = 0.0;
                                b = rnd(i, 43);
                            } else if (edge == 2) {
                                a = rnd(i, 44);
                                b = 0.0;
                            }
                        } else {
                            a = rnd(i, 45);
                            b = rnd(i, 46);
                            if (a + b > 1.0) {
                                a = 1.0 - a;
                                b = 1.0 - b;
                            }
                        }
                        double c = 1.0 - a - b;
                        double x = (v[tri[0]][0] * a + v[tri[1]][0] * b + v[tri[2]][0] * c) * scale;
                        double y = (v[tri[0]][1] * a + v[tri[1]][1] * b + v[tri[2]][1] * c) * scale;
                        double z = (v[tri[0]][2] * a + v[tri[1]][2] * b + v[tri[2]][2] * c) * scale;
                        sink.add(x, y, z, (y / radius + 1.0) * 0.5);
                    }
                }));

        // ---------------------------------------------------------- 10 波纹面
        add(new Shape("wave", "波纹面", "一张正对镜头的平面，正弦上下起伏", "场与混沌",
                new Param[]{new Param("amplitude", "起伏", 0.0, 1.0, 0.05, 0.22),
                        new Param("waves", "波数", 1.0, 12.0, 0.5, 3.0)},
                (sink, radius, n, p) -> {
                    double amplitude = radius * p.get("amplitude");
                    double waves = p.get("waves");
                    double[] b = sink.facing();
                    // 平面法线 = 右 × 上，起伏沿法线走
                    double nx = b[1] * b[5] - b[2] * b[4];
                    double ny = b[2] * b[3] - b[0] * b[5];
                    double nz = b[0] * b[4] - b[1] * b[3];
                    int side = Math.max(2, (int) Math.round(Math.sqrt(n)));
                    for (int i = 0; i < n; i++) {
                        int row = i % side;
                        int col = i / side;
                        double u = ((col % side) + 0.5) / side - 0.5;
                        double v = ((row + 0.5) / side - 0.5);
                        double px = u * 2.0 * radius;
                        double py = v * 2.0 * radius;
                        double w = Math.sin((u + v) * waves * Math.PI * 2.0) * amplitude;
                        sink.add(b[0] * px + b[3] * py + nx * w,
                                b[1] * px + b[4] * py + ny * w,
                                b[2] * px + b[5] * py + nz * w,
                                (v + 0.5));
                    }
                }));

        // ---------------------------------------------------------- 11 银河卷入
        add(new Shape("galaxy", "银河卷入", "对数螺旋多臂，越靠银心越密", "星系",
                new Param[]{new Param("arms", "旋臂数", 1.0, 6.0, 1.0, 2.0),
                        new Param("twist", "缠绕圈数", 1.0, 22.0, 0.5, 8.0),
                        new Param("coreRatio", "银心占比", 0.02, 0.30, 0.005, 0.055)},
                (sink, radius, n, p) -> {
                    int arms = Math.max(1, p.getInt("arms"));
                    double twist = p.get("twist");
                    double core = p.get("coreRatio");
                    double flat = p.get("flat");
                    int perArm = Math.max(1, (int) Math.ceil((double) n / arms));
                    for (int i = 0; i < n; i++) {
                        int arm = i % arms;
                        int k = i / arms;
                        double u = (k + 0.5) / perArm;             // 0 在外缘、1 在银心
                        // 对数螺旋：半径随 u 指数收缩，越靠里越挤 —— 这是银心"亮"的来源
                        double r = radius * Math.pow(core, u);
                        double ang = arm * Math.PI * 2.0 / arms + twist * u;
                        double y = (rnd(i, 51) - 0.5) * radius * 0.02;
                        // 差速公转：越靠里转得越快（开普勒式的观感，不追求物理精确）
                        double speed = mix(2.2, 0.6, 1.0 - u);
                        sink.addOrbit(r * Math.cos(ang), y, r * Math.sin(ang),
                                mix(0.85, 1.0, 1.0 - u), speed);
                    }
                }));

        // ---------------------------------------------------------- 12 银河旋臂
        add(new Shape("spiral", "银河旋臂", "等宽旋臂，臂上均匀、盘面干净", "星系",
                new Param[]{new Param("arms", "旋臂数", 2.0, 8.0, 1.0, 3.0),
                        new Param("twist", "缠绕圈数", 0.5, 12.0, 0.5, 2.0),
                        new Param("spread", "臂宽", 0.0, 0.6, 0.01, 0.10)},
                (sink, radius, n, p) -> {
                    int arms = Math.max(1, p.getInt("arms"));
                    double twist = p.get("twist");
                    double spread = p.get("spread");
                    double flat = p.get("flat");
                    int perArm = Math.max(1, (int) Math.ceil((double) n / arms));
                    for (int i = 0; i < n; i++) {
                        int arm = i % arms;
                        int k = i / arms;
                        double u = (k + 0.5) / perArm;
                        double r = radius * (0.18 + 0.82 * u);
                        // 臂宽做成沿半径收窄的锥形：外圈散、内圈紧，看起来才像被卷着的
                        double wobble = (rnd(i, 61) - 0.5) * spread * (0.35 + u);
                        double ang = arm * Math.PI * 2.0 / arms + twist * u * Math.PI * 2.0 + wobble;
                        double y = (rnd(i, 62) - 0.5) * radius * 0.03;
                        sink.addOrbit(r * Math.cos(ang), y, r * Math.sin(ang), u, mix(1.6, 0.8, u));
                    }
                }));

        // ---------------------------------------------------------- 13 V 形折线
        add(new Shape("vshape", "V 形折线", "两段直线汇在底部尖点", "曲线",
                new Param[]{new Param("angle", "开口", 10.0, 170.0, 5.0, 60.0)},
                (sink, radius, n, p) -> {
                    double half = Math.toRadians(p.get("angle")) * 0.5;
                    double[] b = sink.facing();
                    for (int i = 0; i < n; i++) {
                        double k = n == 1 ? 0.0 : (double) i / (n - 1);
                        // 从右下往上走到尖点，再从左下往上走：两段等长，尖点在正下方
                        boolean right = i % 2 == 0;
                        double t = (i / 2 + 0.5) / Math.max(1, n / 2);
                        double len = radius * (1.0 - t);
                        double px = (right ? -1.0 : 1.0) * len * Math.sin(half);
                        double py = -radius + len * Math.cos(half);
                        sink.add(b[0] * px + b[3] * py, b[1] * px + b[4] * py, b[2] * px + b[5] * py,
                                right ? 0.25 : 0.75);
                    }
                }));

        // ---------------------------------------------------------- 14 混沌球
        add(new Shape("chaos", "混沌球", "高斯散布的球状云，中心亮外缘淡", "场与混沌",
                new Param[]{new Param("chaos", "混沌度", 0.0, 1.0, 0.05, 0.55),
                        new Param("radiusFill", "云团半径", 0.3, 1.0, 0.05, 0.85)},
                (sink, radius, n, p) -> {
                    double chaos = p.get("chaos");
                    double fill = radius * p.get("radiusFill");
                    for (int i = 0; i < n; i++) {
                        // 四段均匀之和减二近似标准正态：不用 Random，同 i 可复现
                        double gx = rnd(i, 71) + rnd(i, 72) + rnd(i, 73) + rnd(i, 74) - 2.0;
                        double gy = rnd(i, 75) + rnd(i, 76) + rnd(i, 77) + rnd(i, 78) - 2.0;
                        double gz = rnd(i, 79) + rnd(i, 80) + rnd(i, 81) + rnd(i, 82) - 2.0;
                        // chaos 越大越接近满球的均匀分布，越小越贴着球壳
                        double g = Math.sqrt(gx * gx + gy * gy + gz * gz);
                        double shell = mix(1.0, g * 0.42, chaos);
                        double k = Math.min(1.0, shell) * fill;
                        double dist = Math.sqrt(gx * gx + gy * gy + gz * gz);
                        double x;
                        double y;
                        double z;
                        if (dist < 1.0e-6) {
                            x = 0;
                            y = 0;
                            z = 0;
                        } else {
                            x = gx / dist * k;
                            y = gy / dist * k;
                            z = gz / dist * k;
                        }
                        sink.add(x, y, z, 1.0 - Math.min(1.0, k / Math.max(0.001, fill)));
                    }
                }));

        // ---------------------------------------------------------- 15 光的旋臂
        add(new Shape("lightarm", "光的旋臂", "薄盘上的几条旋臂，盘面几乎无厚度", "星系",
                new Param[]{new Param("arms", "旋臂数", 2.0, 6.0, 1.0, 3.0),
                        new Param("thickness", "盘厚", 0.0, 0.30, 0.01, 0.05),
                        new Param("sweep", "旋绕", 0.5, 6.0, 0.25, 2.5)},
                (sink, radius, n, p) -> {
                    int arms = Math.max(1, p.getInt("arms"));
                    double thickness = radius * p.get("thickness");
                    double sweep = p.get("sweep");
                    for (int i = 0; i < n; i++) {
                        int arm = i % arms;
                        double u = (i / (double) n);
                        // sqrt 让点数沿半径均匀（面积均匀），否则外圈稀得像散沙
                        double r = radius * Math.sqrt(u);
                        double ang = arm * Math.PI * 2.0 / arms + sweep * u * Math.PI * 2.0;
                        double y = (rnd(i, 91) - 0.5) * thickness;
                        sink.addOrbit(r * Math.cos(ang), y, r * Math.sin(ang), 1.0 - u,
                                mix(1.8, 0.7, u));
                    }
                }));

        // ---------------------------------------------------------- 16 圆形
        add(new Shape("circle", "圆形", "一个正圆，可以只画边也可以铺面", "平面",
                new Param[]{new Param("fill", "填充", 0.0, 1.0, 0.05, 0.0)},
                (sink, radius, n, p) -> {
                    double fill = p.get("fill");
                    double[] b = sink.facing();
                    for (int i = 0; i < n; i++) {
                        double theta = (i + 0.5) / n * Math.PI * 2.0;
                        // 填充时按 sqrt 往内收：均匀收到 r=0 会让圆心挤成一坨
                        double r = radius * (1.0 - fill * Math.sqrt(rnd(i, 101)));
                        double px = r * Math.cos(theta);
                        double py = r * Math.sin(theta);
                        sink.add(b[0] * px + b[3] * py, b[1] * px + b[4] * py, b[2] * px + b[5] * py,
                                0.5 + 0.5 * Math.cos(theta));
                    }
                }));

        // ---------------------------------------------------------- 17 正多边形
        add(new Shape("polygon", "正多边形", "边数可调的多边形，顶点是明确的折角", "平面",
                new Param[]{new Param("sides", "边数", 3.0, 12.0, 1.0, 6.0),
                        new Param("fill", "填充", 0.0, 1.0, 0.05, 0.0)},
                (sink, radius, n, p) -> {
                    int sides = Math.max(3, p.getInt("sides"));
                    double fill = p.get("fill");
                    double[] b = sink.facing();
                    for (int i = 0; i < n; i++) {
                        // 按边分配：每条边分到 n/sides 颗，顶点处才会有明确的折角
                        int edgeIdx = i % sides;
                        double u = (i / sides + 0.5) / Math.max(1.0, (double) n / sides);
                        double a1 = edgeIdx * Math.PI * 2.0 / sides + Math.PI / 2.0;
                        double a2 = (edgeIdx + 1) * Math.PI * 2.0 / sides + Math.PI / 2.0;
                        double x1 = Math.cos(a1) * radius;
                        double y1 = Math.sin(a1) * radius;
                        double x2 = Math.cos(a2) * radius;
                        double y2 = Math.sin(a2) * radius;
                        double px = mix(x1, x2, u);
                        double py = mix(y1, y2, u);
                        if (fill > 0.0) {
                            double k = 1.0 - fill * Math.sqrt(rnd(i, 111));
                            px *= k;
                            py *= k;
                        }
                        sink.add(b[0] * px + b[3] * py, b[1] * px + b[4] * py, b[2] * px + b[5] * py,
                                u);
                    }
                }));

        // ---------------------------------------------------------- 18 正弦曲线
        add(new Shape("sine", "正弦曲线", "一条横着走的正弦线，周期与振幅可调", "曲线",
                new Param[]{new Param("periods", "周期", 0.5, 12.0, 0.5, 3.0),
                        new Param("amplitude", "振幅", 0.0, 1.0, 0.05, 0.3)},
                (sink, radius, n, p) -> {
                    double periods = p.get("periods");
                    double amplitude = radius * p.get("amplitude");
                    double[] b = sink.facing();
                    for (int i = 0; i < n; i++) {
                        double k = n == 1 ? 0.0 : (double) i / (n - 1);
                        double px = (k - 0.5) * 2.0 * radius;
                        double py = Math.sin(k * periods * Math.PI * 2.0) * amplitude;
                        sink.add(b[0] * px + b[3] * py, b[1] * px + b[4] * py, b[2] * px + b[5] * py,
                                k);
                    }
                }));
    }

    /** 心形第 i 颗的局部坐标（x, y, 配色进度）。{@code fill} 控制轮廓与面内的比例。 */
    private static double[] heartPoint(int i, int n, double radius, double fill) {
        double t = rnd(i, 121) * Math.PI * 2.0;
        double st = Math.sin(t);
        double hx = 16.0 * st * st * st;
        double hy = 13.0 * Math.cos(t) - 5.0 * Math.cos(2.0 * t)
                - 2.0 * Math.cos(3.0 * t) - Math.cos(4.0 * t);
        double nx = hx / 16.0;
        double ny = (hy + 2.4) / 16.0;
        // fill=0 全压在轮廓上；fill=1 时一半的颗数铺进面内
        double s = rnd(i, 122) < fill * 0.5
                ? 0.45 + 0.50 * Math.sqrt(rnd(i, 123))
                : 0.97 + 0.03 * rnd(i, 124);
        double cx = 0.0;
        double cy = -0.22;
        return new double[]{
                (cx + (nx - cx) * s) * radius,
                (cy + (ny - cy) * s) * radius,
                s};
    }
}