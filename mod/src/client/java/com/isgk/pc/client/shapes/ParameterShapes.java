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
    private static final Param P_SPIN = num("spin", "每 tick 自转", -0.3, 0.3, 0.005, 0);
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
    /**
     * 流光的方式。四种都在「不改几何、只改亮度」这条线上，区别只在**相位从哪来**：
     *
     * <ul>
     *   <li>{@code flow} 形状自己的相位函数（球面经度、立方体斜向平面波…）——
     *       亮带贴着图案走，同时把亮部粒子放大，是 2026-11 之前唯一的一种；</li>
     *   <li>{@code sweep} 方位角——一条竖直亮带绕着中心转，像灯塔；</li>
     *   <li>{@code ripple} 到中心的距离——同心环由内向外扩散，像水面涟漪；</li>
     *   <li>{@code pulse} 没有空间项——整团一起亮暗，像呼吸。</li>
     * </ul>
     *
     * <p>后三种**只动 alpha、几乎不动 size**。这不是偷懒：{@code flow} 让亮部的粒子
     * 同时放大到 3.3 倍，半径 5 的球上那一片会挤成一块光斑；只改亮度的流光在小形状
     * 上反而更清楚。默认仍是 {@code flow}，老指令一个字节都不变。
     */
    private static final Param P_GLOW_MODE = choice("glowMode", "流光方式",
            new String[] {"flow", "sweep", "ripple", "pulse"},
            new String[] {"流动亮带（默认）", "绕圈灯塔", "同心涟漪", "整体呼吸"}, 0);
    /** 生长：每秒长出来的颗数。0 = 一次性铺完（默认）。>0 时整条换成 tick 家族。 */
    private static final Param P_GROW = num("grow", "生长速度", 0, 1200, 20, 0);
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

    // ---------------------------------------------------------------- 运动参数
    //
    // 这一组全部走速度表达式：带 speedExpression 的粒子每 tick 是 pos += v，
    // 所以任何周期性运动都能写成「此刻想要的速度」，不需要引擎再开动画通道。
    // 默认全 0 —— 不动它们时，生成的指令与以前逐字节相同。

    /** 混沌换向：旋转轴自己也在变。0 = 定轴自转（默认）。 */
    private static final Param P_CHAOS_WOBBLE = num("chaosWobble", "换向幅度", 0, 1.5, 0.05, 0);
    private static final Param P_CHAOS_SPEED = num("chaosSpeed", "换向快慢", 0.004, 0.08, 0.002, 0.028);
    /** 胀缩：整团按出生半径等比缩放，与自转正交、保形。 */
    private static final Param P_BREATH = num("breath", "胀缩幅度", 0, 0.5, 0.02, 0);
    /** 弹性刚度：胀缩回拉的一阶跟随增益。 */
    private static final Param P_STIFF = num("stiff", "弹性刚度", 0.02, 0.4, 0.01, 0.1);
    private static final Param P_BOB_AMP = num("bobAmp", "上下摆幅", 0, 3, 0.05, 0);
    private static final Param P_BOB_FREQ = num("bobFreq", "摆动快慢", 0.01, 0.3, 0.01, 0.05);
    private static final Param P_RISE = num("rise", "整体上浮", -0.2, 0.2, 0.005, 0);
    private static final Param P_DRIFT = num("drift", "整体平移 X", -0.2, 0.2, 0.005, 0);
    private static final Param P_DRIFT_Z = num("driftZ", "整体平移 Z", -0.2, 0.2, 0.005, 0);
    /** 径向散开：每 tick 沿出生方向往外推多少格。>0 且散开范围 >1 时改成有界胀缩。 */
    private static final Param P_SPREAD = num("spread", "径向散开", 0, 0.2, 0.005, 0);
    private static final Param P_SPREAD_RANGE = num("spreadRange", "散开范围", 0, 4, 0.1, 0);
    private static final Param P_SPREAD_FREQ = num("spreadFreq", "胀缩节奏", 0.01, 0.2, 0.01, 0.05);
    /** 爆发-聚拢：最远散开多少格（单侧振幅），简谐呼吸。 */
    private static final Param P_BURST = num("burst", "爆发幅度", 0, 30, 1, 0);
    private static final Param P_BURST_FREQ = num("burstFreq", "爆发节奏", 0.02, 0.2, 0.01, 0.07);
    /** 散到最远时变淡的比例；只在爆发打开时有意义。 */
    private static final Param P_BURST_FADE = num("burstFade", "散开变淡", 0, 1, 0.1, 0);
    private static final Param P_WAVE_AMP = num("waveAmp", "正弦波幅", 0, 6, 0.25, 0);
    private static final Param P_WAVE_LEN = num("waveLen", "波长", 1, 30, 0.5, 6);
    private static final Param P_WAVE_SPEED = num("waveSpeed", "波速", 0, 0.4, 0.01, 0.12);
    /** 相位沿哪根轴传播。 */
    private static final Param P_WAVE_AXIS = choice("waveAxis", "传播方向", new String[] {"x", "y", "z"},
            new String[] {"沿 X", "沿 Y", "沿 Z"}, 0);
    /** 位移沿哪根轴：常驻「上下」。 */
    private static final Param P_WAVE_DIR = choice("waveDir", "位移方向", new String[] {"x", "y", "z"},
            new String[] {"沿 X", "上下", "沿 Z"}, 1);

    /** 生成位置：相对生成器方块（或者玩家脚下）的三轴偏移，单位格。 */
    private static final Param P_OFF_X = num("offX", "偏移 X", -16, 16, 0.25, 0);
    private static final Param P_OFF_Y = num("offY", "偏移 Y", -16, 16, 0.25, 0);
    private static final Param P_OFF_Z = num("offZ", "偏移 Z", -16, 16, 0.25, 0);

    private static final List<Param> COMMON = List.of(P_PARTICLE, P_COLOR, P_ALPHA, P_AGE,
            P_TILT_X, P_TILT_Y, P_TILT_Z, P_STAND, P_FACING, P_GLOW, P_GLOW_SPEED, P_GLOW_MODE,
            P_TINT, P_COLOR2, P_TINT_SPREAD, P_TINT_LOOP, P_TINT_ANIM, P_GROW);

    /** 运动参数：顺序就是面板上的顺序。 */
    private static final List<Param> MOTION = List.of(P_SPIN, P_SPIN_AXIS, P_EDGE_LOCK,
            P_CHAOS_WOBBLE, P_CHAOS_SPEED, P_BREATH, P_STIFF, P_BOB_AMP, P_BOB_FREQ, P_RISE,
            P_DRIFT, P_DRIFT_Z, P_SPREAD, P_SPREAD_RANGE, P_SPREAD_FREQ,
            P_BURST, P_BURST_FREQ, P_BURST_FADE, P_WAVE_AMP, P_WAVE_LEN, P_WAVE_SPEED, P_WAVE_AXIS, P_WAVE_DIR);

    /** 位置参数：铺在哪由 {@code EditorScreen} 算，{@code build()} 拿到的 pos 里已经算好了。 */
    private static final List<Param> POSITION = List.of(P_OFF_X, P_OFF_Y, P_OFF_Z);

    /** 三组合起来（拼指令、找参数、回默认都要一份「全部通用参数」）。 */
    private static final List<Param> ALL_COMMON = concat(concat(COMMON, MOTION), POSITION);

    private static final Map<String, Double> COMMON_NUM = new HashMap<>();
    private static final Map<String, String> COMMON_STR = new HashMap<>();

    static {
        for (Param c : ALL_COMMON) {
            if (c.isChoice()) {
                COMMON_STR.put(c.key(), c.choiceValue((int) c.value()));
            } else {
                COMMON_NUM.put(c.key(), c.value());
            }
        }
    }

    private static List<Param> concat(List<Param> a, List<Param> b) {
        List<Param> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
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

    /** 通用参数（外观/着色）。顺序就是面板上的顺序。 */
    public static List<Param> commonParams() {
        return COMMON;
    }

    /** 运动参数（自转/混沌/摆动/散开/波）。 */
    public static List<Param> motionParams() {
        return MOTION;
    }

    /** 生成位置三根（偏移 X / 偏移 Y / 偏移 Z）。 */
    public static List<Param> positionParams() {
        return POSITION;
    }

    public static Param offX() {
        return P_OFF_X;
    }

    public static Param offY() {
        return P_OFF_Y;
    }

    public static Param offZ() {
        return P_OFF_Z;
    }

    /** 通用 + 运动：拼指令、按 key 找参数时用这份。 */
    public static List<Param> allCommon() {
        return ALL_COMMON;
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
        String mode = p.s("glowMode");
        // flow 靠形状自己的相位函数，没有相位的形状（光的旋臂那种自带亮度逻辑的）
        // 就还是不给它开；另外三种不依赖相位，任何形状都能用。
        if (glow > 0 && (phase != null || !"flow".equals(mode))) {
            command = appendFlow(command, phase, glow, p.n("glowSpeed"), mode);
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
        // 生长：每秒几颗换成 tick 家族的 cpt（每 tick 几颗），两者差 20 倍；cpt 至少 1，
        // 0 会让 tick 家族一颗都不生成。conditional 没有 tick 变体，保持原样。
        int growCpt = growCptPerTick(p);
        boolean grow = growCpt > 0;
        String cmdKind;
        if (grow) {
            cmdKind = tint
                    ? (polar ? "rgba-tick-polar-parameter" : "rgba-tick-parameter")
                    : (polar ? "tick-polar-parameter" : "tick-parameter");
        } else {
            cmdKind = tint ? (polar ? "rgba-polar-parameter" : "rgba-parameter") : body.kind;
        }
        String colorLead = tint ? "" : color + " ";
        String fullExpr = joinExpression(expr, tintLines(p));
        return "particlex " + cmdKind + " " + p.s("particle") + " " + pos + " " + colorLead + "0 0 0 0 1 \""
                + fullExpr + "\" " + fmt(body.step) + " "
                + (grow ? growCpt + " " : "")
                + ShapeText.num(p.n("age")) + " " + speed + " 1.0 "
                + groupArg(group);
    }

    /** 生长速度（颗/秒）；没设或 ≤0 就是 0。 */
    private static double growRate(P p) {
        Double v = p.find("grow");
        return v != null && v > 0 ? v : 0;
    }

    /** 每秒几颗 → 每 tick 几颗（20 tick/秒），至少 1；不生长返回 0。 */
    private static int growCptPerTick(P p) {
        double perSec = growRate(p);
        if (perSec <= 0) {
            return 0;
        }
        return Math.max(1, (int) Math.round(perSec / 20.0));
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
     * 速度表达式：自转 / 混沌换向+胀缩 / 上下摆 / 平移上浮 / 径向散开 / 爆发 / 正弦波 / 色带流动。
     *
     * <p>顺序不能乱：自转和摆动都会改写 vx/vy/vz，整团平移必须最后加 —— 反过来写会让
     * 平移量被自转公式当成「相对中心的偏移」再转一次，图案一边平移一边被拧成螺旋。
     *
     * <p>一个运动开关都没开时返回 {@code "null"}：那表示「不接管速度、走原版 tick」，
     * 和「接管但位移为 0」在画面上不一样（原版 tick 带摩擦和重力），不能混。
     */
    private static String speedExpression(P p, double edgeR, String override) {
        List<String> parts = new ArrayList<>();
        boolean writesVy = false;
        boolean chaos = chaosActive(p);
        boolean moving = override != null || chaos || truthy(p.n("spin"));

        if (override != null) {
            // 形状自己给了速度式（银河卷入的旋臂内流）：通用自转不参与，两套自转
            // 同时写 vx 只会互相覆盖；混沌仍叠上去，用叠加模式。
            parts.add(override);
            if (chaos) {
                parts.addAll(chaosExpression(p, edgeR, true));
            }
        } else if (chaos) {
            parts.addAll(chaosExpression(p, edgeR, false));
        } else if (truthy(p.n("spin"))) {
            double spin = p.n("spin");
            // 自转读局部坐标：整团平移出去之后，绕世界原点转等于把图案甩到
            // 半径≈平移量的大圆上（质心被卷成螺旋、不跟着 drift 走）。
            String[] tr = translationOf(p);
            String px = "x";
            String py = "y";
            String pz = "z";
            if (tr[0] != null || tr[1] != null || tr[2] != null) {
                if (tr[0] != null) {
                    parts.add("tx=" + tr[0]);
                }
                if (tr[1] != null) {
                    parts.add("ty=" + tr[1]);
                }
                if (tr[2] != null) {
                    parts.add("tz=" + tr[2]);
                }
                parts.add(tr[0] != null ? "lx=x-tx" : "lx=x");
                parts.add(tr[1] != null ? "ly=y-ty" : "ly=y");
                parts.add(tr[2] != null ? "lz=z-tz" : "lz=z");
                px = "lx";
                py = "ly";
                pz = "lz";
            }
            Spin rot = spinRotationLines(p, edgeR, spin, px, py, pz);
            parts.addAll(rot.setup);
            parts.addAll(rot.spin);
            writesVy = rot.writesVy;
        } else {
            parts.add("vx=0");
            parts.add("vz=0");
        }

        double bobAmp = p.n("bobAmp");
        double rise = p.n("rise");
        if (truthy(bobAmp)) {
            moving = true;
            double w = p.n("bobFreq");
            // 一阶跟随对正弦输入的稳态幅度只有 A/sqrt(1+(w/g)²)，生成时先补偿掉
            double g = 0.12;
            // 差分式的三种情形（见 docs/造型库.md）：混沌/自定义速度式下 vy 已被写过，
            // 反馈式里 (y-dy) 混进了旋转与胀缩的位移；同时开 rise 时一阶跟随会把上升
            // 速度完全抵消（数学必然）。这两种情况改成「本 tick 该平移多少」的差分。
            boolean stacked = chaos || override != null || truthy(rise);
            String line = stacked
                    ? fmt(bobAmp) + "*(sin(t*" + fmt(w) + ")-sin((t-1)*" + fmt(w) + "))"
                    : "(" + fmt(bobAmp * Math.sqrt(1 + (p.n("bobFreq") / g) * (p.n("bobFreq") / g)))
                            + "*sin(t*" + fmt(w) + ")-(y-dy))*" + fmt(g);
            // 混沌/自定义速度式下 vy 已经是位移量，必须叠加；只有 rise 时可以直接赋值
            parts.add((chaos || override != null) ? "vy=vy+" + line : "vy=" + line);
        } else if (!chaos && override == null && !writesVy) {
            // writesVy 时 vy 由旋转本身给出（斜轴转、立着的形状），不能再补一句 0
            parts.add("vy=0");
        }

        double drift = p.n("drift");
        double driftZ = p.n("driftZ");
        if (truthy(drift)) {
            moving = true;
            parts.add("vx=vx+" + fmt(drift));
        }
        if (truthy(driftZ)) {
            moving = true;
            parts.add("vz=vz+" + fmt(driftZ));
        }
        if (truthy(rise)) {
            moving = true;
            parts.add("vy=vy+" + fmt(rise));
        }

        double spread = p.n("spread");
        double burst = p.n("burst");
        if (truthy(spread) || truthy(burst)) {
            moving = true;
            // 方向取**出生偏移** dx/dy/dz：按当前位置 x/|x| 推会让速度与位置互相反馈，
            // 实测 400 tick 半径从 3 涨到 1982。出生方向是常数向量，累加出的是稳定振荡。
            parts.add("gr=sqrt(dx*dx+dy*dy+dz*dz)");
            parts.add("gr=max(gr,0.0001)");
            if (truthy(spread)) {
                double range = p.n("spreadRange");
                if (range > 1) {
                    // 有界：朝目标半径一阶跟随，目标在 gr 与 gr*range 之间往返。
                    // 必须沿**当前**半径方向拉 —— 沿出生方向时自转会把跟随力拧出切向分量，
                    // 与自转共振（实测 900 tick 半径涨到 3.6e19）。
                    double sf = p.n("spreadFreq");
                    double w = sf > 0 ? sf : 0.05;
                    double k = Math.min(Math.max(spread, 0.02), 0.6);
                    parts.add("kk=0.5-0.5*cos(t*" + fmt(w) + ")");
                    parts.add("tr=gr*(1+" + fmt(range - 1) + "*kk)");
                    parts.add("cr2=max(sqrt(x*x+y*y+z*z),0.0001)");
                    parts.add("er=tr-cr2");
                    parts.add("vx=vx+x/cr2*er*" + fmt(k));
                    parts.add("vy=vy+y/cr2*er*" + fmt(k));
                    parts.add("vz=vz+z/cr2*er*" + fmt(k));
                } else {
                    parts.add("vx=vx+dx/gr*" + fmt(spread));
                    parts.add("vy=vy+dy/gr*" + fmt(spread));
                    parts.add("vz=vz+dz/gr*" + fmt(spread));
                }
            }
            if (truthy(burst)) {
                // 简谐力：积分一次就是位置 burst/2*(1-cos(wt)) —— 从 0 出发、峰值 burst、
                // 一个周期回 0。把 w 写进系数，burst 才真的是「最远散开多少格」。
                double bf = p.n("burstFreq");
                double w = bf > 0 ? bf : 0.07;
                parts.add("bw=" + fmt(burst * w / 2) + "/gr*sin(t*" + fmt(w) + ")");
                parts.add("vx=vx+dx*bw");
                parts.add("vy=vy+dy*bw");
                parts.add("vz=vz+dz*bw");
                double fade = p.n("burstFade");
                if (fade > 0) {
                    // 按爆发进度（不是半径比）压 alpha：散开是无界的，按半径比会涨到
                    // 几十倍，把整团连同底噪一起压到下限。
                    parts.add("pr=1-(0.5-0.5*cos(t*" + fmt(w) + "))");
                    parts.add("alpha=max(1-" + fmt(Math.min(fade, 1) * 0.85) + "*pr,0.25)");
                }
            }
        }

        double waveAmp = p.n("waveAmp");
        if (truthy(waveAmp)) {
            moving = true;
            // 相位场：每个粒子按自己的位置算相位，位移沿 waveDir、相位沿 waveAxis 传播。
            // 差分式（本 tick 与上一 tick 的相位正弦差），累加后正好是 −cos 型波。
            double len = p.n("waveLen") > 0 ? p.n("waveLen") : 6;
            double spd = p.n("waveSpeed");
            String axis = p.s("waveAxis");
            String dir = p.s("waveDir");
            parts.add("wp=" + fmt(6.283185306 / len) + "*" + axis + "-t*" + fmt(spd));
            parts.add("wv=" + fmt(waveAmp / 2) + "*(sin(wp)-sin(wp-" + fmt(spd) + "))");
            parts.add("v" + dir + "=v" + dir + "+wv");
        }

        double tintAnim = p.n("tintAnim");
        if (tintActive(p) && truthy(tintAnim)) {
            moving = true;
            // 色带流动必须写在速度式里：生成阶段的表达式只在铺点那一刻跑一次，
            // 写在那里面的自定义变量不会保留到速度阶段。相位用位置推导。
            double k = p.n("tintSpread") > 0 ? p.n("tintSpread") : 1;
            parts.add("kph=" + fmt(1.2 * k) + "*(x+0.7*y+z)+t*" + fmt(tintAnim));
            if ("gradient".equals(p.s("tint"))) {
                double[] c1 = ShapeText.rgb(p.s("color"));
                double[] c2 = ShapeText.rgb(p.s("color2"));
                parts.add("mix=0.5+0.5*sin(kph)");
                parts.add("cr=" + linearTerm(c1[0], c2[0] - c1[0], "mix"));
                parts.add("cg=" + linearTerm(c1[1], c2[1] - c1[1], "mix"));
                parts.add("cb=" + linearTerm(c1[2], c2[2] - c1[2], "mix"));
            } else {
                parts.add("cr=0.5+0.5*sin(kph)");
                parts.add("cg=0.5+0.5*sin(kph+2.0944)");
                parts.add("cb=0.5+0.5*sin(kph+4.1888)");
            }
        }

        if (!moving) {
            return "\"null\"";
        }
        return "\"" + String.join(";", parts) + "\"";
    }

    /** 有没有「混沌」这一层：换向或胀缩任一打开。 */
    private static boolean chaosActive(P p) {
        return p.n("chaosWobble") > 0 || p.n("breath") > 0;
    }

    /**
     * 整团平移量（tx/ty/tz 的表达式），没有动的项是 {@code null}。
     *
     * <p>自转与胀缩都要先扣掉它、读局部坐标：整团被平移出去之后，绕世界原点的旋转
     * 与「离世界原点多远」的半径都会把图案甩开、塌成一点。
     */
    private static String[] translationOf(P p) {
        StringBuilder tx = new StringBuilder();
        StringBuilder ty = new StringBuilder();
        StringBuilder tz = new StringBuilder();
        double drift = p.n("drift");
        double driftZ = p.n("driftZ");
        double rise = p.n("rise");
        double bobAmp = p.n("bobAmp");
        if (truthy(drift)) {
            join(tx, fmt(drift) + "*t");
        }
        if (truthy(driftZ)) {
            join(tz, fmt(driftZ) + "*t");
        }
        if (truthy(rise)) {
            join(ty, fmt(rise) + "*t");
        }
        if (truthy(bobAmp)) {
            join(ty, fmt(bobAmp) + "*sin(t*" + fmt(p.n("bobFreq")) + ")");
        }
        return new String[] {emptyToNull(tx), emptyToNull(ty), emptyToNull(tz)};
    }

    private static void join(StringBuilder sb, String term) {
        if (sb.length() > 0) {
            sb.append('+');
        }
        sb.append(term);
    }

    private static String emptyToNull(StringBuilder sb) {
        return sb.length() == 0 ? null : sb.toString();
    }

    /**
     * 混沌：旋转轴每 tick 都在变，外加一层按出生半径等比的弹性胀缩。
     *
     * <p>{@code additive} 为真时叠在已有速度上（形状自带运动体系时用），
     * 否则整套速度由这里给出。
     *
     * <p>只开胀缩（换向幅度 0）时不走旋转：轴恒为世界 y，Rodrigues 退化，
     * 直接写成平面旋转，省掉十几条恒等于常数的语句。
     */
    private static List<String> chaosExpression(P p, double radius, boolean additive) {
        double s = Math.max(p.n("chaosSpeed"), 1e-4);
        double wDepth = 2.4 * p.n("chaosWobble");
        double wAmp = 0.04 * p.n("chaosWobble");
        double base = p.n("spin");
        double b1 = s * 2.15;
        double b2 = s * 3.35;
        double k = p.n("stiff");
        boolean wobble = p.n("chaosWobble") > 0;
        List<String> out = new ArrayList<>();

        String[] tr = translationOf(p);
        boolean local = tr[0] != null || tr[1] != null || tr[2] != null;
        if (local) {
            if (tr[0] != null) {
                out.add("tx=" + tr[0]);
            }
            if (tr[1] != null) {
                out.add("ty=" + tr[1]);
            }
            if (tr[2] != null) {
                out.add("tz=" + tr[2]);
            }
            out.add(tr[0] != null ? "lx=x-tx" : "lx=x");
            out.add(tr[1] != null ? "ly=y-ty" : "ly=y");
            out.add(tr[2] != null ? "lz=z-tz" : "lz=z");
        }
        String px = local ? "lx" : "x";
        String py = local ? "ly" : "y";
        String pz = local ? "lz" : "z";

        if (wobble) {
            // 三条不同频率的正弦，各自再被一条慢正弦调制
            out.add("a1=sin(t*" + fmt(s * 1.065) + "+" + fmt(wDepth) + "*sin(t*" + fmt(s * 0.33) + "+0.7))");
            out.add("a2=sin(t*" + fmt(s * 0.895) + "+" + fmt(wDepth) + "*sin(t*" + fmt(s * 0.25) + "+2.2))");
            out.add("a3=sin(t*" + fmt(s * 1.255) + "+" + fmt(wDepth) + "*sin(t*" + fmt(s * 0.30) + "+4.1))");
            // 先加固定偏置再归一化：三个分量同时接近 0 时模长仍有下界 0.64，
            // 不会除出一个不是单位向量的「轴」（那样 Rodrigues 就不再是旋转）
            out.add("ax=a1*abs(a1)+0.35");
            out.add("ay=a2*abs(a2)+0.39");
            out.add("az=a3*abs(a3)+0.37");
            out.add("al=sqrt(ax*ax+ay*ay+az*az)");
            out.add("ax=ax/al");
            out.add("ay=ay/al");
            out.add("az=az/al");
        }
        out.add(wobble
                ? "w=" + fmt(base) + "+" + fmt(wAmp) + "*(0.5+0.5*sin(t*" + fmt(s * 0.455) + "+1.3))"
                : "w=" + fmt(base));

        double edgeLock = p.n("edgeLock");
        if (truthy(edgeLock)) {
            // 边缘静止固定按**世界 y 轴的垂直距离**算：混沌模式的轴每 tick 都在变，
            // 「到旋转轴的垂直距离」没有稳态，衰减口径会变成抖动
            out.add("ea=sqrt(" + px + "*" + px + "+" + pz + "*" + pz + ")");
            out.add("g=max(min((1-ea/" + fmt(radius) + ")/" + fmt(edgeLock) + ",1),0)");
            out.add("w=w*g");
        }

        if (wobble) {
            out.add("n=sqrt(1+w*w)");
            out.add("ct=1/n");
            out.add("st=w*ct");
            out.add("crx=ay*" + pz + "-az*" + py);
            out.add("cry=az*" + px + "-ax*" + pz);
            out.add("crz=ax*" + py + "-ay*" + px);
            out.add("dp=ax*" + px + "+ay*" + py + "+az*" + pz);
            out.add("rx=" + px + "*ct+crx*st+ax*dp*(1-ct)");
            out.add("ry=" + py + "*ct+cry*st+ay*dp*(1-ct)");
            out.add("rz=" + pz + "*ct+crz*st+az*dp*(1-ct)");
        } else if (truthy(base)) {
            out.add("n=sqrt(1+w*w)");
            out.add("ct=1/n");
            out.add("st=w*ct");
            out.add("rx=" + px + "*ct-" + pz + "*st");
            out.add("ry=" + py);
            out.add("rz=" + pz + "*ct+" + px + "*st");
        }
        boolean identity = !wobble && !truthy(base);

        out.add("rr=max(sqrt(" + px + "*" + px + "+" + py + "*" + py + "+" + pz + "*" + pz + "),0.001)");
        // 胀缩基准用**出生半径**：ddis 只在极坐标形状里有值，用它当基准会把
        // 直角坐标形状一开混沌就拽成一点
        out.add("br=max(sqrt(dx*dx+dy*dy+dz*dz),0.001)");
        out.add("sr=1+" + fmt(p.n("breath")) + "*(0.65*sin(t*" + fmt(b1) + ")+0.35*sin(t*" + fmt(b2) + "+1.9))");
        // 一阶跟随，等效于临界阻尼附近的弹簧；夹在 ±br/2 防过冲飞出
        out.add("vr=max(min((br*sr-rr)*" + fmt(k) + ",br*0.5),-br*0.5)");

        String[] axis = {px, py, pz};
        String[] rot = {"rx", "ry", "rz"};
        String[] vel = {"vx", "vy", "vz"};
        for (int i = 0; i < 3; i++) {
            // 不加外层括号：网页侧就是 `vx=(rx-px)+px/rr*vr`，多包一层虽然算出来一样，
            // 但会让两边拼出来的指令逐字不同（对拍看得见、人看不出）。加法本来就有结合律。
            String body = identity
                    ? axis[i] + "/rr*vr"
                    : "(" + rot[i] + "-" + axis[i] + ")+" + axis[i] + "/rr*vr";
            out.add(vel[i] + "=" + (additive ? vel[i] + "+" : "") + body);
        }
        return out;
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
        return spinRotationLines(p, edgeR, spinValue, "x", "y", "z");
    }

    /** 同上，但几何读数取给定的坐标名 —— 整团被平移时传 {@code lx/ly/lz}，绕局部中心转。 */
    static Spin spinRotationLines(P p, double edgeR, double spinValue, String x, String y, String z) {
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
    private static String appendFlow(String command, String phase, double amt, double speed, String mode) {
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
        String lines = flowLines(phase, amt, speed, mode);
        return command.substring(0, lastStart) + "\"" + seed + ";" + lines + "\""
                + command.substring(lastEnd + 1);
    }

    /**
     * 流光的四套相位。全部只写 {@code alpha}（外加一点 {@code size}），不碰几何。
     *
     * <p>骨架都一样：先算一个 0..1 的亮带系数，再用「暗部基线 + 亮带增益」换出 alpha。
     * 暗部基线必须随强度一起抬——{@code amt=0.9} 时是 0.56，否则整团只剩一条亮带、
     * 其余几乎看不见（这个坑 2026-11-17 踩过）。
     *
     * <p>基线在 2026-12-04 又整体抬了 0.10（{@code 0.15→0.25}）：用户看过四种流光之后说
     * 「那些基础亮度的粒子提亮一点」。抬的是常数项不是斜率，所以暗部每一档都 +0.10，
     * 亮部本来就顶到 1.0 不变，层次只是从 0.61 收到 0.51。
     *
     * <p>四者的差别只有相位来源，也就是「什么东西决定一颗粒子此刻亮不亮」：
     * 形状坐标（flow）、方位角（sweep）、到中心的距离（ripple）、什么都不看（pulse）。
     *
     * @param phase flow 专用的相位片段（{@code flp=...}）；其他模式传 {@code null} 即可
     */
    private static String flowLines(String phase, double amt, double speed, String mode) {
        double base = 0.25 + 0.34 * amt;
        if ("sweep".equals(mode)) {
            // 方位角 s1 是出生时的 atan2(z,x)，不随自转更新 —— 亮带因此留在原始方位，
            // 粒子从它下面转过去。这正是密度波的样子，不是 bug。
            return "flw=sin(s1+t*" + fmt(speed) + ")"
                    + ";flw=max(flw,0)"
                    + ";flw=flw*flw*flw"
                    + ";alpha=min(" + fmt(base) + "+" + fmt(0.78 * amt) + "*flw,1)"
                    // 尺寸只给一点：绕圈灯塔的看点是「亮带扫过去」，不是「粒子胀大」。
                    + ";size=" + fmt(0.9 + 0.2 * amt) + "+" + fmt(0.35 * amt) + "*flw";
        }
        if ("ripple".equals(mode)) {
            // 相位取「到中心的距离 + 一点纵向偏移」，不是纯 dis：
            // 球面/球壳上每颗的 dis 都等于半径，纯 dis 会退化成整团一起亮暗（与 pulse 撞车，
            // 实测 200 颗只有 1 种 alpha）。加上 dy 之后平面形状上仍是同心环，
            // 球面上纵向也有变化（同一球面实测 31 种 alpha）。
            // 环间距 = 2π/1.6 ≈ 3.9 格，与形状尺寸无关；半径越大环越多，本来就该这样。
            return "flr=sin((dis+1.2*dy)*1.6-t*" + fmt(speed * 2.0) + ")"
                    + ";flr=max(flr,0)"
                    + ";flr=flr*flr*flr"
                    + ";alpha=min(" + fmt(base) + "+" + fmt(0.78 * amt) + "*flr,1)"
                    + ";size=" + fmt(0.9 + 0.2 * amt) + "+" + fmt(0.35 * amt) + "*flr";
        }
        if ("pulse".equals(mode)) {
            // 没有任何空间项：整团同亮同暗。尺寸一个字节都不动 —— 这就是给
            // 「半径小、粒子一变大都挤在一起」准备的那一档。
            //
            // 曲线是「抬起来的一半正弦」，不是 max(sin,0)^2：后者一半周期被夹在 0、
            // 另一半从 0 突然爬起来，两端都是折角，呼吸看起来像开关（用户 2026-12-04
            // 「呼吸流光之间的衔接缓一点，有点生硬」）。抬起来之后全程可导，最暗只碰
            // 一个瞬间，最亮同样是一个瞬间，中间是纯粹的缓入缓出。
            // 增益取 1-base 而不是 0.85*amt：整团同时到峰值，一旦超出 1 就会被
            // min(...,1) 压成一段平顶，那又是一处折角（实测峰值连着三个采样点都是 1.0）。
            // 取 1-base 之后峰值正好碰到 1.0，全程是一个完整的正弦，没有任何夹断。
            return "flq=0.5+0.5*sin(t*" + fmt(speed * 2.0) + ")"
                    + ";alpha=" + fmt(base) + "+" + fmt(1.0 - base) + "*flq";
        }
        // flow：原来的那套，一个字都没动。
        return phase
                + ";fls=sin(flp+t*" + fmt(speed) + ")"
                + ";flb=max(fls,0)"
                + ";flb=flb*flb*flb"
                + ";flh=sin(dx*12.9898+dy*78.233+dz*37.719)*43758.5453"
                + ";flh=flh-floor(flh)"
                + ";flh=sin(flh*6.283185+t*" + fmt(speed * 2.7) + ")"
                + ";flh=max(flh,0)"
                + ";flh=flh*flh"
                + ";alpha=min(" + fmt(base) + "+" + fmt(0.78 * amt) + "*flb+" + fmt(0.62 * amt) + "*flh,1)"
                + ";size=" + fmt(0.8 + 0.4 * amt) + "+" + fmt(1.5 * amt) + "*flb+" + fmt(1.0 * amt) + "*flh";
    }
}
