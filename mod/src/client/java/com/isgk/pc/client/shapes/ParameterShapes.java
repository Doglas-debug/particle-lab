package com.isgk.pc.client.shapes;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.isgk.pc.client.shapes.ShapeText.fmt;
import static com.isgk.pc.client.shapes.ShapeText.groupArg;
import static com.isgk.pc.client.shapes.ShapeText.truthy;

/**
 * ColorBlock 引擎（{@code parameter} 那一族指令）的造型库：十八种形状 → 一条可以直接执行的指令。
 *
 * <h2>这是什么</h2>
 * {@code web/shapes.js} 的子集镜像。网页编辑器里的十八种形状靠「公式 + 参数」拼出一条
 * {@code particlex parameter / polar-parameter / conditional} 指令，粒子由游戏里原有的 ColorBlock 通道去铺。
 * 这个类把「拼指令」这一步搬进游戏：不开网页，在面板的库页里也能铺出同样的形状。
 *
 * <h2>搬了什么，没搬什么</h2>
 * 形状自己的参数全部搬了。通用参数只搬三组：
 * <ul>
 *   <li>自转：{@code spin}、{@code spinAxis}、{@code edgeLock}；</li>
 *   <li>流光：{@code glow}、{@code glowSpeed}；</li>
 *   <li>朝向：{@code tiltX/Y/Z}、{@code stand}、{@code facing}。</li>
 * </ul>
 * 外加粒子种类、颜色、透明度、寿命。没搬的是摆动、漂移、散开、爆发、正弦波、混沌换轴、
 * 弹性胀缩、着色过渡、生长 —— 那几项在 JS 里每一项都要再往速度表达式里接一段，这边传了也不会生效。
 * 有一处后果要知道：「混沌球」靠的正是混沌换轴与胀缩，所以在这边它只是一个会转的椭球。
 *
 * <h2>为什么是逐字镜像，而不是另写一套</h2>
 * 同一个形状在网页里和在游戏里必须是同一条指令，否则「网页里调好、进游戏却不一样」。
 * 所以这里不改写公式、不做「等价简化」。{@code test/diff_cb_shapes.mjs} 拿同一批参数
 * 分别让 JS 和这个类各拼一遍，逐字比对。
 *
 * <h2>不依赖游戏类</h2>
 * 这个包里只有纯 Java，对拍脚本用 javac 单独编译，不需要启动游戏或加载模组。
 */
public final class ParameterShapes {
    private ParameterShapes() {
    }

    /** 一条指令和它会铺出的颗数（按条件筛点的形状给 0，那一类铺多少要跑了才知道）。 */
    public record Result(String command, long points) {
    }

    /**
     * 一个可调参数。{@code choices} 为 {@code null} 是数值滑杆；否则是选项芯片，{@code value} 是默认下标。
     */
    public record Param(String key, String label, double min, double max, double step, double value,
                        String[] choices, String[] choiceLabels) {

        public boolean isChoice() {
            return choices != null;
        }

        public String choiceValue(int index) {
            return choices[Math.max(0, Math.min(choices.length - 1, index))];
        }
    }

    /** 调用方给的参数：没给的不放进来，由 {@link #build} 按默认值补。 */
    public static final class Values {
        final Map<String, Double> nums = new HashMap<>();
        final Map<String, String> strs = new HashMap<>();

        public void setNum(String key, double value) {
            nums.put(key, value);
        }

        public void setStr(String key, String value) {
            strs.put(key, value);
        }
    }

    private static final String[] IDS = {
        "sphere", "shell", "cylinder", "torus", "helix", "heart", "rose", "cube", "pyramid",
        "wave", "galaxy", "spiral", "vshape", "chaos", "lightarm", "circle", "polygon", "sine",
    };

    private static final String[] NAMES = {
        "球面", "球壳", "圆柱", "圆环面", "螺旋线", "心形", "玫瑰线", "立方体", "四棱锥",
        "波纹面", "星系", "银河旋臂", "V 形", "混沌球", "光的旋臂", "圆形", "正多边形", "正弦曲线",
    };

    private static final String[] NOTES = {
        "球面或球体：外表面、均匀填实、薄壳，排布可选斐波那契（无接缝）",
        "有厚度的空心球壳",
        "侧面一层，可沿高度扭转",
        "一个实心的「甜甜圈」，或沿两条线绕出来的骨架",
        "弹簧那样的一根或多股线",
        "立起来的心形轮廓，厚度可调",
        "俯视是花瓣的曲线",
        "六个面或十二条棱",
        "四棱锥的面",
        "一块起伏的水面：按「离波面多近」筛格点，波会流动",
        "星点绕银心公转，可向内流",
        "旋臂 + 外围散点，靠密度波成臂",
        "两条斜线拼成的 V",
        "压扁的椭球；混沌翻滚与胀缩没有搬进来，这边只会自转",
        "盘面均匀撒点，旋臂只由亮度构成 —— 星点会「流过」臂，而不是被筛在臂里",
        "一个平面圆：描边或填实，落在 y=0 上",
        "正 N 边形的边或填充，N=3 是三角形、N=5 是五边形",
        "一条沿 x 展开的正弦波，振幅 / 周期 / 相位可调",
    };

    // ---------------------------------------------------------------- 通用参数（子集）
    private static final Param P_PARTICLE = choice("particle", "粒子", new String[] {
        "minecraft:end_rod", "minecraft:dust_plume", "minecraft:electric_spark",
        "minecraft:firefly", "minecraft:snowflake", }, new String[] {
        "末地烛（默认）", "尘柱", "电火花", "萤火", "雪花", }, 0);
    private static final Param P_COLOR = choice("color", "颜色", new String[] {
        "#7fd0ff", "#ff7fd0", "#7fff9e", "#ffe27f", "#ff8f6b", "#c08bff", "#ff5f5f", "#ffffff", },
        new String[] {
            "天蓝（默认）", "粉", "绿", "黄", "橙", "紫", "红", "白", }, 0);
    private static final Param P_ALPHA = num("alpha", "透明度", 0, 1, 0.05, 1);
    private static final Param P_AGE = num("age", "寿命", -1, 600, 20, -1);
    private static final Param P_SPIN = num("spin", "自转", -0.3, 0.3, 0.005, 0);
    private static final Param P_SPIN_AXIS = choice("spinAxis", "自转轴", new String[] {
        "shape", "x", "y", "z", }, new String[] {
        "跟随形状（默认）", "x 轴", "y 轴", "z 轴", }, 0);
    private static final Param P_EDGE_LOCK = num("edgeLock", "边缘静止", 0, 1, 0.05, 0);
    private static final Param P_TILT_X = num("tiltX", "绕 x 倾斜", -180, 180, 5, 0);
    private static final Param P_TILT_Y = num("tiltY", "绕 y 转动", -180, 180, 5, 0);
    private static final Param P_TILT_Z = num("tiltZ", "绕 z 倾斜", -180, 180, 5, 0);
    private static final Param P_STAND = num("stand", "立起来", 0, 180, 5, 0);
    private static final Param P_FACING = num("facing", "朝向", -180, 180, 5, 0);
    private static final Param P_GLOW = num("glow", "流光", 0, 1, 0.05, 0);
    private static final Param P_GLOW_SPEED = num("glowSpeed", "流光速度", -0.5, 0.5, 0.01, 0.05);
    // 着色：让每颗自己算颜色。选非单色会换子命令（parameter → rgba-parameter），
    // 因为 rgba 家族的签名里没有 color 四个数字，颜色只能从表达式里的 cr/cg/cb 来。
    private static final Param P_TINT = choice("tint", "着色", new String[] {"none", "gradient", "rainbow"},
            new String[] {"单色（默认）", "双色渐变", "彩虹"}, 0);
    private static final Param P_COLOR2 = choice("color2", "第二色", new String[] {
        "#7fd0ff", "#ff7fd0", "#7fff9e", "#ffe27f", "#ff8f6b", "#c08bff", "#ff5f5f", "#ffffff", },
        new String[] {
            "天蓝（默认）", "粉", "绿", "黄", "橙", "紫", "红", "白", }, 1);
    private static final Param P_TINT_SPREAD = num("tintSpread", "彩虹圈数", 0.5, 4, 0.5, 1);
    private static final Param P_TINT_LOOP = choice("tintLoop", "渐变闭合", new String[] {"true", "false"},
            new String[] {"首尾相接（默认）", "断开"}, 0);
    private static final Param P_TINT_ANIM = num("tintAnim", "色带流动", -0.3, 0.3, 0.01, 0);

    private static final List<Param> COMMON = List.of(P_PARTICLE, P_COLOR, P_ALPHA, P_AGE, P_SPIN, P_SPIN_AXIS,
            P_EDGE_LOCK, P_TILT_X, P_TILT_Y, P_TILT_Z, P_STAND, P_FACING, P_GLOW, P_GLOW_SPEED,
            P_TINT, P_COLOR2, P_TINT_SPREAD, P_TINT_LOOP, P_TINT_ANIM);

    private static final Map<String, Double> COMMON_NUM = new HashMap<>();
    private static final Map<String, String> COMMON_STR = new HashMap<>();

    static {
        for (Param c : COMMON) {
            if (c.isChoice()) {
                COMMON_STR.put(c.key(), c.choiceValue((int) c.value()));
            } else {
                COMMON_NUM.put(c.key(), c.value());
            }
        }
    }

    // ---------------------------------------------------------------- 十八个形状
    private static final List<List<Param>> PARAMS = List.of(
            List.of(
                    num("radius", "半径", 0.5, 30, 0.5, 5),
                    choice("dist", "排布", new String[] {"fibonacci", "spiral", "grid", "random"},
                            new String[] {"斐波那契（默认）", "螺旋（有接缝）", "经纬网", "随机"}, 0),
                    num("turns", "圈数", 1, 60, 1, 24),
                    num("count", "点数", 100, 6000, 100, 2000),
                    choice("fill", "填充", new String[] {"surface", "volume", "dense", "shell"},
                            new String[] {"只铺表面（默认）", "填实整球", "均匀填实", "薄壳"}, 0)),
            List.of(
                    num("radius", "半径", 0.5, 20, 0.5, 5),
                    num("thick", "厚薄", 0.02, 2, 0.02, 0.4),
                    num("count", "点数", 100, 8000, 100, 3000)),
            List.of(
                    num("radius", "半径", 0.5, 20, 0.5, 4),
                    num("height", "高", 0.5, 40, 0.5, 8),
                    num("rings", "圈数", 2, 200, 1, 40),
                    num("twist", "扭转", 0, 40, 1, 0),
                    num("count", "点数", 100, 8000, 100, 2000)),
            List.of(
                    num("radius", "半径", 1, 20, 0.5, 6),
                    num("tube", "管半径", 0.2, 8, 0.1, 2),
                    choice("mode", "画法", new String[] {"surface", "wire"},
                            new String[] {"按面铺（默认）", "沿两条线绕"}, 0),
                    num("turnsU", "大圈绕数", 1, 60, 1, 17),
                    num("turnsV", "小圈绕数", 1, 200, 1, 61),
                    num("count", "点数", 200, 8000, 100, 3000)),
            List.of(
                    num("radius", "半径", 0.2, 15, 0.2, 3),
                    num("height", "高", 0.5, 40, 0.5, 10),
                    num("turns", "圈数", 1, 60, 1, 8),
                    num("strands", "股数", 1, 12, 1, 1),
                    num("thick", "加粗", 0, 0.6, 0.02, 0),
                    num("count", "点数", 100, 8000, 100, 2000)),
            List.of(
                    num("size", "大小", 1, 40, 0.5, 8),
                    num("depth", "厚度", 0, 1.2, 0.05, 0.45),
                    num("plump", "丰满度", 2, 8, 1, 6),
                    num("count", "点数", 100, 6000, 100, 1200)),
            List.of(
                    num("petals", "花瓣数", 2, 16, 1, 5),
                    num("radius", "半径", 0.5, 20, 0.5, 6),
                    num("height", "高", 0, 10, 0.5, 3),
                    num("base", "花心", 0, 0.9, 0.05, 0.4),
                    num("count", "点数", 100, 6000, 100, 2000)),
            List.of(
                    num("half", "半边长", 0.5, 20, 0.5, 3),
                    choice("dist", "画法", new String[] {"face", "edge", "both"},
                            new String[] {"只铺面（默认）", "只描棱", "面与棱都铺"}, 0),
                    num("count", "点数", 600, 30000, 600, 9600)),
            List.of(
                    num("radius", "底边外接圆", 0.5, 20, 0.5, 5),
                    num("height", "高", 0.5, 30, 0.5, 5),
                    num("count", "点数", 400, 20000, 200, 4000)),
            List.of(
                    num("radius", "半径", 1, 20, 0.5, 8),
                    num("wavelength", "波长", 0.5, 20, 0.5, 4),
                    num("amp", "振幅", 0.1, 8, 0.1, 1.5),
                    num("cross", "交叉波", 0, 1, 0.05, 0.55),
                    num("ripple", "涟漪", 0, 1, 0.05, 0.45),
                    num("jitter", "抖动", 0, 1, 0.05, 0.35),
                    num("flow", "流速", 0, 0.2, 0.005, 0.035),
                    num("count", "每边格点", 10, 90, 2, 50)),
            List.of(
                    num("arms", "旋臂数", 1, 6, 1, 2),
                    num("twist", "缠绕", 1, 22, 0.5, 12),
                    num("radius", "半径", 2, 30, 0.5, 10),
                    num("coreRatio", "银心占比", 0.02, 0.3, 0.005, 0.055),
                    num("count", "点数", 200, 6000, 100, 2000),
                    num("inflow", "内流", 0, 0.02, 0.001, 0.006)),
            List.of(
                    num("radius", "半径", 2, 40, 0.5, 14),
                    num("arms", "旋臂数", 1, 8, 1, 2),
                    num("twist", "缠绕", 0.2, 6, 0.1, 1.4),
                    num("width", "臂宽", 0.04, 1, 0.01, 0.16),
                    num("thick", "厚", 0.05, 3, 0.05, 0.9),
                    num("armRatio", "臂占比", 0.3, 1, 0.05, 0.85),
                    num("count", "点数", 500, 20000, 500, 7000)),
            List.of(
                    num("width", "宽", 0.5, 30, 0.5, 6),
                    num("open", "张角", 0, 5, 0.05, 1),
                    num("count", "点数", 20, 3000, 20, 400)),
            List.of(
                    num("radius", "半径", 2, 20, 0.5, 6),
                    num("count", "点数", 200, 4000, 100, 2000),
                    num("squash", "压扁", 0.2, 1, 0.05, 0.65)),
            List.of(
                    num("radius", "半径", 4, 40, 0.5, 14),
                    num("arms", "旋臂数", 1, 6, 1, 2),
                    num("twist", "缠绕圈数", 0.2, 6, 0.1, 1.6),
                    num("width", "臂宽", 0.15, 1, 0.05, 0.75),
                    num("thick", "盘厚", 0, 2, 0.05, 0.45),
                    num("core", "银心占比", 0.02, 0.4, 0.01, 0.16),
                    num("pattern", "臂转速", 0, 0.3, 0.01, 0.05),
                    num("haze", "星尘底噪", 0, 0.6, 0.01, 0.06),
                    num("volume", "体积感", 0, 1, 0.05, 0.45),
                    num("count", "点数", 300, 6000, 100, 2600)),
            List.of(
                    num("radius", "半径", 0.5, 40, 0.5, 6),
                    choice("fill", "填充", new String[] {"outline", "solid"},
                            new String[] {"只描边（默认）", "填实圆盘"}, 0),
                    num("count", "点数", 60, 6000, 60, 600)),
            List.of(
                    num("sides", "边数", 3, 12, 1, 5),
                    num("radius", "外接半径", 0.5, 40, 0.5, 6),
                    choice("fill", "填充", new String[] {"outline", "solid"},
                            new String[] {"只描边（默认）", "填实"}, 0),
                    num("count", "点数", 60, 6000, 60, 600)),
            List.of(
                    num("length", "长度", 2, 80, 1, 24),
                    num("amp", "振幅", 0, 12, 0.1, 3),
                    num("cycles", "周期数", 0.5, 12, 0.5, 3),
                    num("phase", "相位°", 0, 360, 5, 0),
                    num("count", "点数", 40, 4000, 40, 400),
                    num("flow", "流动速度", 0, 0.4, 0.01, 0)));

    /** 形状自己带的通用参数默认值（JS 里每个形状的 {@code defaults}）。没有的给空表。 */
    private static final List<Map<String, Double>> SHAPE_NUM = List.of(
            Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(),
            Map.of(), Map.of(),
            Map.of("spin", 0.06, "edgeLock", 0.7),
            Map.of(),
            Map.of("spin", 0.03),
            Map.of("spin", 0.05, "edgeLock", 0.85),
            Map.of(), Map.of(), Map.of());

    /**
     * 流光的相位式（JS 的 {@code FLOW_PHASE}），没有的给 {@code null}。
     * 只有「本身不是亮度构成的形状」才有：光的旋臂自己就在写 alpha，圆 / 多边形 / 正弦不在表里。
     */
    private static final String[] FLOW_PHASE = {
        "flp=3.2*(sin(1.0*x+0.4)+sin(1.0*z+1.3)+sin(1.0*y+2.6))",
        "flp=3.2*(sin(1.0*x+0.4)+sin(1.0*z+1.3)+sin(1.0*y+2.6))",
        "flp=1.6*y+1.8*sin(2.0*x+0.5)+1.8*sin(2.0*z+1.7)",
        "flp=2.6*y+2.0*sin(1.1*x+0.7)+2.0*sin(1.1*z+1.9)",
        "flp=1.2*y+2.2*sin(4.4*x+0.5)+2.2*sin(4.4*z+1.7)",
        "flp=1.6*atan2(y,x)+2.6*sin(1.4*x+0.4)+2.6*sin(1.4*y+2.1)",
        "flp=4*atan2(z,x)+1.5*sqrt(x*x+z*z)",
        "flp=0.9*(x+y+z)",
        "flp=0.9*(x+y+z)",
        "flp=2.4*y",
        "flp=2*atan2(z,x)+2.4*log(max(sqrt(x*x+z*z),0.001))+22*(sqrt(x*x+z*z)-2*atan2(z,x))",
        "flp=2*atan2(z,x)+3*log(max(sqrt(x*x+z*z),0.001))",
        "flp=200*x",
        "flp=0.8*(x+y+z)",
        null,
        null,
        null,
        null,
    };

    private static final List<Map<String, Double>> OWN_NUM = new ArrayList<>();
    private static final List<Map<String, String>> OWN_STR = new ArrayList<>();

    static {
        for (List<Param> params : PARAMS) {
            Map<String, Double> nums = new HashMap<>();
            Map<String, String> strs = new HashMap<>();
            for (Param param : params) {
                if (param.isChoice()) {
                    strs.put(param.key(), param.choiceValue((int) param.value()));
                } else {
                    nums.put(param.key(), param.value());
                }
            }
            OWN_NUM.add(nums);
            OWN_STR.add(strs);
        }
    }

    // ---------------------------------------------------------------- 对外
    public static final int COUNT = IDS.length;

    public static int indexOf(String id) {
        for (int k = 0; k < IDS.length; k++) {
            if (IDS[k].equals(id)) {
                return k;
            }
        }
        return -1;
    }

    public static String id(int shape) {
        return IDS[shape];
    }

    public static String name(int shape) {
        return NAMES[shape];
    }

    public static String note(int shape) {
        return NOTES[shape];
    }

    /** 这个形状能不能加流光（见 {@link #FLOW_PHASE}）。 */
    public static boolean hasFlow(int shape) {
        return FLOW_PHASE[shape] != null;
    }

    /** 形状自己的参数。 */
    public static List<Param> params(int shape) {
        return PARAMS.get(shape);
    }

    /** 通用参数（子集）。顺序就是面板上的顺序。 */
    public static List<Param> commonParams() {
        return COMMON;
    }

    /** 这个形状的通用参数默认值，没有特别指定时用通用默认值。 */
    public static double commonDefault(int shape, String key) {
        Double v = SHAPE_NUM.get(shape).get(key);
        return v != null ? v : COMMON_NUM.getOrDefault(key, 0.0);
    }

    /**
     * 拼指令。
     *
     * @param shape  形状下标
     * @param values 调用方给的参数，缺的按默认值补
     * @param pos    生成位置那三个数。{@code "~ ~ ~"} 是玩家脚下（对着自己发），
     *               写进方块时要换成方块的绝对坐标
     * @param group  组名；{@code null} 表示不指定
     */
    public static Result build(int shape, Values values, String pos, String group) {
        P p = new P(shape, values);
        Body body = ParameterFormulas.build(shape, p);
        String command = cmd(p, body, pos, group);
        String phase = FLOW_PHASE[shape];
        double glow = p.n("glow");
        if (phase != null && glow > 0) {
            command = appendFlow(command, phase, glow, p.n("glowSpeed"));
        }
        return new Result(command, body.points);
    }

    // ---------------------------------------------------------------- 取参数
    // 回退顺序和 JS 的 { ...通用默认值, ...形状默认值, ...形状参数默认值, ...调用方给的 } 一致。
    static final class P {
        final int shape;
        final Values values;

        P(int shape, Values values) {
            this.shape = shape;
            this.values = values;
        }

        double n(String key) {
            Double v = find(key);
            if (v == null) {
                throw unknown(key);
            }
            return v;
        }

        String s(String key) {
            String v = values.strs.get(key);
            if (v == null) {
                v = OWN_STR.get(shape).get(key);
            }
            if (v == null) {
                v = COMMON_STR.get(key);
            }
            if (v == null) {
                throw unknown(key);
            }
            return v;
        }

        /** 有这个参数就给值，没有给 {@code null}。{@code p.radius || p.half} 那种链式回退要用。 */
        Double find(String key) {
            Double v = values.nums.get(key);
            if (v == null) {
                v = OWN_NUM.get(shape).get(key);
            }
            if (v == null) {
                v = SHAPE_NUM.get(shape).get(key);
            }
            if (v == null) {
                v = COMMON_NUM.get(key);
            }
            return v;
        }

        private IllegalArgumentException unknown(String key) {
            return new IllegalArgumentException("形状 " + IDS[shape] + " 没有参数 " + key);
        }
    }

    /** 一个形状拼到一半的样子：{@code cmd} 再把它包成完整指令。 */
    static final class Body {
        final String kind;
        String expr;
        double step;
        String speedOverride;
        String speedExtra;
        double edgeR = Double.NaN;
        double rx;
        double ry;
        double rz;
        long points;

        Body(String kind) {
            this.kind = kind;
        }
    }

    private static Param num(String key, String label, double min, double max, double step, double value) {
        return new Param(key, label, min, max, step, value, null, null);
    }

    private static Param choice(String key, String label, String[] values, String[] labels, int def) {
        return new Param(key, label, 0, 0, 0, def, values, labels);
    }

    // ---------------------------------------------------------------- 着色

    /** 单色以外还要不要去算式子算颜色。 */
    private static boolean tintActive(P p) {
        String t = p.s("tint");
        return "gradient".equals(t) || "rainbow".equals(t);
    }

    /** CSS 色相（0..1）：彩虹模式从当前颜色起步，而不是永远从红开始。 */
    private static double hueOf(String hex) {
        double[] c = ShapeText.rgb(hex);
        double mx = Math.max(c[0], Math.max(c[1], c[2]));
        double mn = Math.min(c[0], Math.min(c[1], c[2]));
        double d = mx - mn;
        if (d < 1e-6) {
            return 0;
        }
        double h;
        if (mx == c[0]) {
            h = ((c[1] - c[2]) / d) % 6;
        } else if (mx == c[1]) {
            h = (c[2] - c[0]) / d + 2;
        } else {
            h = (c[0] - c[1]) / d + 4;
        }
        h /= 6;
        return h < 0 ? h + 1 : h;
    }

    /** 起值 + 斜率 × 变量；斜率为 0 时整项省掉，为负时不写成 {@code 1+-0.8*t}。 */
    private static String linearTerm(double base, double delta, String v) {
        if (Math.abs(delta) < 1e-9) {
            return fmt(base);
        }
        return delta > 0 ? fmt(base) + "+" + fmt(delta) + "*" + v : fmt(base) + fmt(delta) + "*" + v;
    }

    /**
     * 着色那几句，接在生成表达式末尾。
     *
     * <p>必须最后写：它要读几何算好之后的 {@code t}（铺点进度），写在前面会被形状
     * 自己的 {@code cr=} 覆盖。{@code alpha} 也要一起写 —— rgba 家族没有 color 参数，
     * 不写就永远是 1，面板上的「透明度」会失效。
     */
    private static String tintLines(P p) {
        if (!tintActive(p)) {
            return "";
        }
        double[] c1 = ShapeText.rgb(p.s("color"));
        if ("gradient".equals(p.s("tint"))) {
            double[] c2 = ShapeText.rgb(p.s("color2"));
            // 往返（默认）两端都是第一色，闭合形状上看不出接缝；断开则是从一色走到另一色
            String mix = "false".equals(p.s("tintLoop")) ? "t" : "0.5-0.5*cos(t*6.283185)";
            return "mix2=" + mix + ";"
                    + "cr=" + linearTerm(c1[0], c2[0] - c1[0], "mix2") + ";"
                    + "cg=" + linearTerm(c1[1], c2[1] - c1[1], "mix2") + ";"
                    + "cb=" + linearTerm(c1[2], c2[2] - c1[2], "mix2") + ";"
                    + "alpha=" + fmt(p.n("alpha"));
        }
        // 彩虹：色轮走整数圈，非整数圈首尾必断（视觉上多一道接缝）
        int turns = (int) Math.max(1, Math.round(p.n("tintSpread") > 0 ? p.n("tintSpread") : 1));
        double k = 6.283185 * turns;
        return "ph=t*" + fmt(k) + "+" + fmt(hueOf(p.s("color")) * 6.283185) + ";"
                + "cr=0.5+0.5*sin(ph);cg=0.5+0.5*sin(ph+2.0944);cb=0.5+0.5*sin(ph+4.1888);"
                + "alpha=" + fmt(p.n("alpha"));
    }

    /**
     * 把几何表达式与着色表达式接起来。
     *
     * <p>连续两个分号会让整条表达式失效（粒子一颗都不生成，也不报错），所以这里
     * 统一丢掉空句并压掉重复分号 —— 倾斜那段自己以分号结尾，直接拼就会踩到。
     */
    private static String joinExpression(String expr, String tint) {
        StringBuilder sb = new StringBuilder();
        if (expr != null && !expr.isEmpty() && !expr.equals(";")) {
            sb.append(expr);
        }
        if (tint != null && !tint.isEmpty() && !tint.equals(";")) {
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(tint);
        }
        return sb.toString().replaceAll(";;+", ";");
    }

    // ---------------------------------------------------------------- 拼指令
    private static String cmd(P p, Body body, String pos, String group) {
        double[] rgb = ShapeText.rgb(p.s("color"));
        String color = fmt(rgb[0]) + " " + fmt(rgb[1]) + " " + fmt(rgb[2]) + " " + fmt(p.n("alpha"));
        boolean polar = body.kind.equals("polar-parameter");

        // JS 的 body.edgeR || p.radius || p.half || p.width || 10
        double edgeR = body.edgeR;
        if (!truthy(edgeR)) {
            edgeR = first(p, "radius", "half", "width");
        }
        if (!truthy(edgeR)) {
            edgeR = 10;
        }

        String speed = speedExpression(p, edgeR, body.speedOverride);
        if (body.speedExtra != null) {
            String base = speed.equals("\"null\"") ? "vx=0;vz=0;vy=0" : speed.substring(1, speed.length() - 1);
            speed = "\"" + base + ";" + body.speedExtra + "\"";
        }

        double[] m = orientOf(p);
        if (body.kind.equals("conditional")) {
            double rx = body.rx;
            double ry = body.ry;
            double rz = body.rz;
            String pre = "";
            if (m != null) {
                // 转过之后，判定盒在世界的三个方向上都要变长，取旋转矩阵每行的绝对值去乘
                double nx = Math.abs(m[0]) * rx + Math.abs(m[1]) * ry + Math.abs(m[2]) * rz;
                double ny = Math.abs(m[3]) * rx + Math.abs(m[4]) * ry + Math.abs(m[5]) * rz;
                double nz = Math.abs(m[6]) * rx + Math.abs(m[7]) * ry + Math.abs(m[8]) * rz;
                rx = nx;
                ry = ny;
                rz = nz;
                // 逆矩阵就是转置：把格点乘 Rᵀ 等于把形状乘 R，所以这里用列
                pre = "_ox=x;_oy=y;_oz=z;x=" + line(m[0], m[3], m[6]) + ";y=" + line(m[1], m[4], m[7])
                        + ";z=" + line(m[2], m[5], m[8]) + ";";
            }
            return "particlex conditional " + p.s("particle") + " " + pos + " " + color + " 0 0 0 "
                    + fmt(rx) + " " + fmt(ry) + " " + fmt(rz) + " \"" + pre + body.expr + "\" "
                    + fmt(body.step) + " " + ShapeText.num(p.n("age")) + " " + speed + " 1.0 "
                    + groupArg(group);
        }

        // 有朝向时，先把点按原样生成到 _ox/_oy/_oz，再整体转过去（正向用行：p' = R·p）；
        // 极坐标的还要把 dis/s1/s2 换算回来 —— 真正决定粒子位置的是这三个量，光改 x/y/z 不生效
        String post = "";
        if (m != null) {
            post = (polar
                    ? "_ox=dis*cos(s2)*cos(s1);_oy=dis*sin(s2);_oz=dis*cos(s2)*sin(s1);"
                    : "_ox=x;_oy=y;_oz=z;")
                    + "x=" + line(m[0], m[1], m[2]) + ";y=" + line(m[3], m[4], m[5]) + ";z=" + line(m[6], m[7], m[8])
                    + ";";
            if (polar) {
                post += "dis=sqrt(x*x+y*y+z*z);s2=atan2(y,sqrt(x*x+z*z));s1=atan2(z,x);";
            }
        }
        String expr = post.isEmpty() ? body.expr : body.expr + ";" + post;
        // 着色不是加参数而是换子命令：rgba 家族的签名里没有 color 四个数字
        boolean tint = tintActive(p);
        String cmdKind = tint ? (polar ? "rgba-polar-parameter" : "rgba-parameter") : body.kind;
        String colorLead = tint ? "" : color + " ";
        String fullExpr = joinExpression(expr, tintLines(p));
        return "particlex " + cmdKind + " " + p.s("particle") + " " + pos + " " + colorLead + "0 0 0 0 1 \""
                + fullExpr + "\" " + fmt(body.step) + " " + ShapeText.num(p.n("age")) + " " + speed + " 1.0 "
                + groupArg(group);
    }

    /** {@code p.radius || p.half || p.width}：头一个「有这个参数且不是 0」的值。 */
    private static double first(P p, String... keys) {
        for (String key : keys) {
            Double v = p.find(key);
            if (v != null && truthy(v)) {
                return v;
            }
        }
        return Double.NaN;
    }

    /**
     * 把矩阵的一行（或一列）写成 {@code a*_ox+b*_oy+c*_oz}。
     * 系数是 0 的项整项省掉（转 90° 时一半是 0，省下来指令短一半）；系数是 ±1 时不写 {@code 1*}；
     * 负数用减号而不是 {@code +-}。全 0 返回 {@code 0}（正交矩阵每行必有非零，保险起见）。
     */
    private static String line(double v0, double v1, double v2) {
        double[] vals = {v0, v1, v2};
        String[] names = {"_ox", "_oy", "_oz"};
        StringBuilder out = new StringBuilder();
        boolean first = true;
        for (int k = 0; k < 3; k++) {
            double v = vals[k];
            if (Math.abs(v) < 1e-12) {
                continue;
            }
            double mag = Math.abs(v);
            String term = Math.abs(mag - 1) < 1e-12 ? names[k] : fmt(mag) + "*" + names[k];
            if (first) {
                if (v < 0) {
                    out.append('-');
                }
                first = false;
            } else {
                out.append(v < 0 ? '-' : '+');
            }
            out.append(term);
        }
        return first ? "0" : out.toString();
    }

    /**
     * 速度表达式（子集：只有自转，外加形状自己给的整段）。
     *
     * <p>静止时是 {@code vx=0;vz=0;vy=0}；一个运动开关都没开时返回 {@code "null"} ——
     * 那表示「不接管速度、走原版 tick」，和「接管但位移为 0」在画面上不一样，不能混。
     */
    private static String speedExpression(P p, double edgeR, String override) {
        List<String> parts = new ArrayList<>();
        boolean writesVy = false;
        double spin = p.n("spin");
        if (override != null) {
            parts.add(override);
        } else if (truthy(spin)) {
            Spin rot = spinRotationLines(p, edgeR, spin);
            parts.addAll(rot.setup);
            parts.addAll(rot.spin);
            writesVy = rot.writesVy;
        } else {
            parts.add("vx=0");
            parts.add("vz=0");
        }
        // writesVy 时 vy 由旋转本身给出（斜轴转、立着的形状），不能再补一句 0；
        // 形状给了自己的速度式时同样不补。
        if (override == null && !writesVy) {
            parts.add("vy=0");
        }
        boolean moving = override != null || truthy(spin);
        if (!moving) {
            return "\"null\"";
        }
        return "\"" + String.join(";", parts) + "\"";
    }

    static final class Spin {
        final List<String> setup = new ArrayList<>();
        final List<String> spin = new ArrayList<>();
        boolean writesVy;
    }

    /**
     * 自转那一段表达式：绕某个单位轴做精确旋转（Rodrigues 的位移形式）。
     *
     * <p>{@code writesVy} 是给调用方看的：轴不是世界 y 时，旋转本身就会产生竖直分量，
     * 这时后面不能再补一句 {@code vy=0}，否则把刚算出来的旋转抹掉了。
     *
     * <p>轴取<b>负方向</b>不是笔误：最早的写法 {@code vx=x*c-z*s; vz=x*s+z*c} 等价于绕
     * (0,−1,0) 转。保持这个符号，老指令逐字不变；x / z 两个轴照这个惯例取负，
     * 于是「正的转速」在所有轴上是同一个手性。
     *
     * <p>{@code spinValue} 单独给：星系那个形状会在 spin 为 0 时自己垫一个 0.03 再调进来
     * （JS 是复制一份参数对象、改掉 spin 再传）。
     */
    static Spin spinRotationLines(P p, double edgeR, double spinValue) {
        String x = "x";
        String y = "y";
        String z = "z";
        String mode = p.s("spinAxis");
        double[] orient = orientOf(p);
        // 'shape' 且没倾斜时，法线就是世界 y，走最早的写法
        boolean plainY = mode.equals("y") || (mode.equals("shape") && orient == null);
        double ax = 0;
        double ay = -1;
        double az = 0;
        if (mode.equals("x")) {
            ax = -1;
            ay = 0;
            az = 0;
        } else if (mode.equals("z")) {
            ax = 0;
            ay = 0;
            az = -1;
        } else if (mode.equals("shape") && orient != null) {
            // 局部 y 轴经倾斜变到世界里的方向 = R·(0,1,0) = R 的第二列
            ax = -orient[1];
            ay = -orient[4];
            az = -orient[7];
        }
        Spin out = new Spin();
        List<String> lines = out.setup;
        double lock = p.n("edgeLock");
        if (truthy(lock)) {
            // 边缘静止要改的是角速度、不是位移：位移乘 g 会让点落在大圆的弦上，每 tick 缩一点，
            // 累积起来整团往中心塌。转速乘 g（a = g·spin）之后每 tick 仍是严格旋转，半径不变，
            // 只是边缘转得慢、中心转得快。
            // 绕 y 轴时半径是到 y 轴的垂直距离；换成任意轴要算到该轴的垂直距离。
            if (plainY) {
                lines.add("r=sqrt(" + x + "*" + x + "+" + z + "*" + z + ")");
            } else {
                lines.add("ax=" + fmt(ax));
                lines.add("ay=" + fmt(ay));
                lines.add("az=" + fmt(az));
                lines.add("dp=ax*" + x + "+ay*" + y + "+az*" + z);
                // |p|² − (p·n)² 再开方；写 max(...,0) 只是防浮点负零
                lines.add("r=sqrt(max(" + x + "*" + x + "+" + y + "*" + y + "+" + z + "*" + z + "-dp*dp,0))");
            }
            lines.add("g=max(min((1-r/" + fmt(edgeR) + ")/" + fmt(lock) + ",1),0)");
            lines.add("a=" + fmt(spinValue) + "*g");
        } else {
            if (!plainY) {
                lines.add("ax=" + fmt(ax));
                lines.add("ay=" + fmt(ay));
                lines.add("az=" + fmt(az));
                lines.add("dp=ax*" + x + "+ay*" + y + "+az*" + z);
            }
            lines.add("a=" + fmt(spinValue));
        }
        // cosθ=1/n、sinθ=a/n，一次开方保证 cos²+sin²=1；速度是「转后的新位置 − 原位置」，
        // 所以 x 方向是 x*c − x，c 里那个 −1 就是减掉的原位置
        lines.add("n=sqrt(1+a*a)");
        lines.add("c=1/n-1");
        lines.add("s=a/n");

        if (plainY) {
            out.spin.add("vx=" + x + "*c-" + z + "*s");
            out.spin.add("vz=" + x + "*s+" + z + "*c");
        } else {
            // 一般轴：v = c·(p − n(n·p)) + s·(n×p)
            //   p − n(n·p) 是 p 垂直于轴的分量（转轴分量不动），n×p 是切向。
            out.spin.add("px=" + x + "-ax*dp");
            out.spin.add("py=" + y + "-ay*dp");
            out.spin.add("pz=" + z + "-az*dp");
            out.spin.add("qx=ay*" + z + "-az*" + y);
            out.spin.add("qy=az*" + x + "-ax*" + z);
            out.spin.add("qz=ax*" + y + "-ay*" + x);
            out.spin.add("vx=px*c+qx*s");
            out.spin.add("vy=py*c+qy*s");
            out.spin.add("vz=pz*c+qz*s");
            out.writesVy = true;
        }
        return out;
    }

    /** 形状整体被转过去的矩阵；没有朝向参数时是 {@code null}。 */
    static double[] orientOf(P p) {
        double stand = p.n("stand");
        double facing = p.n("facing");
        // 两种写法不能混用：stand/facing 有一个非 0 就完全忽略 tiltX/Y/Z
        if (truthy(stand) || truthy(facing)) {
            return orientMatrix(stand, facing);
        }
        double tx = p.n("tiltX");
        double ty = p.n("tiltY");
        double tz = p.n("tiltZ");
        if (truthy(tx) || truthy(ty) || truthy(tz)) {
            return tiltMatrix(tx, ty, tz);
        }
        return null;
    }

    /**
     * R = Rx · Ry · Rz（行主序，作用在列向量上：p' = R·p）。
     *
     * <p>三角函数用 {@link StrictMath}：它和浏览器的 {@code Math.sin/cos} 是同一套算法的移植，
     * 通常逐位相同；{@link Math} 的是虚拟机自己的实现，末位可能差一个，落进六位小数偶尔会差一位。
     */
    private static double[] tiltMatrix(double degX, double degY, double degZ) {
        double rx = (degX * Math.PI) / 180;
        double ry = (degY * Math.PI) / 180;
        double rz = (degZ * Math.PI) / 180;
        double cx = StrictMath.cos(rx);
        double sx = StrictMath.sin(rx);
        double cy = StrictMath.cos(ry);
        double sy = StrictMath.sin(ry);
        double cz = StrictMath.cos(rz);
        double sz = StrictMath.sin(rz);
        return new double[] {
            cy * cz, -cy * sz, sy,
            cx * sz + sx * sy * cz, cx * cz - sx * sy * sz, -sx * cy,
            sx * sz - cx * sy * cz, sx * cz + cx * sy * sz, cx * cy,
        };
    }

    /**
     * R = Ry(facing) · Rx(stand)，等价于「先绕 x 立起来、再绕世界 y 转」。
     * 顺序不能反：反过来先绕 y 转等于绕平躺盘面的法线转，再立起来朝向就不受控了。
     */
    private static double[] orientMatrix(double standDeg, double facingDeg) {
        double st = (standDeg * Math.PI) / 180;
        double fa = (facingDeg * Math.PI) / 180;
        double cs = StrictMath.cos(st);
        double ss = StrictMath.sin(st);
        double cf = StrictMath.cos(fa);
        double sf = StrictMath.sin(fa);
        return new double[] {
            cf, sf * ss, sf * cs,
            0, cs, -ss,
            -sf, cf * ss, cf * cs,
        };
    }

    /**
     * 把流光挂到指令末尾：找到最后一段带引号的内容（速度表达式），在它后面接上亮度那几句。
     * 流光只改亮度与尺寸、不碰几何，所以不必每个形状各写一遍。
     *
     * <p>这里默认「最后一段带引号的内容 = 速度表达式」。手写指令时如果把组名也加了引号
     * （{@code ... "null" 1.0 "my-group"}），最后一段引号就是组名，亮度那几句会接在组名后面 ——
     * 表现是组名被截短、或者整条指令解析报错。{@link #build} 与面板拼的组名一律不加引号，
     * 正常路径碰不到；这条只是给「自己往这个函数里塞指令」的人留个醒。
     */
    private static String appendFlow(String command, String phase, double amt, double speed) {
        int lastStart = -1;
        int lastEnd = -1;
        String lastInner = null;
        int count = 0;
        for (int k = 0; k < command.length(); k++) {
            if (command.charAt(k) != '"') {
                continue;
            }
            int close = command.indexOf('"', k + 1);
            if (close < 0) {
                break;
            }
            count++;
            lastStart = k;
            lastEnd = close;
            lastInner = command.substring(k + 1, close);
            k = close;
        }
        if (count < 2) {
            return command;
        }
        String seed = lastInner.equals("null") ? "vx=0;vy=0;vz=0" : lastInner;
        String lines = phase
                + ";fls=sin(flp+t*" + fmt(speed) + ")"
                + ";flb=max(fls,0)"
                + ";flb=flb*flb*flb"
                + ";flh=sin(dx*12.9898+dy*78.233+dz*37.719)*43758.5453"
                + ";flh=flh-floor(flh)"
                + ";flh=sin(flh*6.283185+t*" + fmt(speed * 2.7) + ")"
                + ";flh=max(flh,0)"
                + ";flh=flh*flh"
                + ";alpha=min(" + fmt(0.15 + 0.34 * amt) + "+" + fmt(0.78 * amt) + "*flb+" + fmt(0.62 * amt) + "*flh,1)"
                + ";size=" + fmt(0.8 + 0.4 * amt) + "+" + fmt(1.5 * amt) + "*flb+" + fmt(1.0 * amt) + "*flh";
        return command.substring(0, lastStart) + "\"" + seed + ";" + lines + "\""
                + command.substring(lastEnd + 1);
    }
}
