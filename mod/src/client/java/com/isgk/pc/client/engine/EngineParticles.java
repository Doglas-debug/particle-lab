package com.isgk.pc.client.engine;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import com.isgk.pc.client.command.CloudUtil;

import java.util.HashMap;
import java.util.Map;

/**
 * 自研粒子引擎的入口。
 *
 * <p>1.21.4 上的挂点只有两个：{@link EngineParticle#getRenderType()} 返回原版的
 * {@code ParticleRenderType.CUSTOM}（让 {@code ParticleEngine} 把我们交给
 * {@code renderCustomParticles}），以及 {@link EngineParticleGroup} 那份自己的清单
 * （承载 {@code /particlex engine} 的按组查询）。
 *
 * <p>26.x 需要的那几个挂点在 1.21.4 全都不存在：{@code ParticleGroupRegistry}（注册口）、
 * {@code ParticleGroup<T>}（组基类 + 容量闸门）、{@code ParticleGroupRenderState}
 * （渲染状态接口）、{@code SubmitNodeCollector}（两段式提交）。所以这一版是
 * "原版管 tick 与生命周期，我们自己管顶点"的分工。
 */
public final class EngineParticles {

    /**
     * 渲染类型：直接用原版的 {@code CUSTOM}。
     *
     * <p>26.x 这里是自建的一条 {@code ParticleRenderType("isgk_engine", "EG")}，靠 Fabric 的
     * {@code ParticleGroupRegistry} 塞进 {@code RENDER_ORDER}。1.21.4 没有那个注册口，
     * {@code RENDER_ORDER} 是写死的不可变 {@code List.of(...)} —— 自建类型进不去就永远不画。
     * 而 {@code CUSTOM} 在原版 {@code ParticleEngine.render} 里被单独取出来走
     * {@code renderCustomParticles}，那条路正是"自己写顶点"的官方口子。
     *
     * <p>副作用：{@code countParticles()} 在 1.21.4 只返回一个总数，不再按缩写分项，
     * 所以 {@code /particlex stats count} 里看不到 "EG" 那一行了 —— 自研引擎的颗数
     * 一律走 {@link EngineParticleGroup#size()}。
     */
    public static final ParticleRenderType RENDER_TYPE = ParticleRenderType.CUSTOM;

    /**
     * 正对相机：quad 永远面向玩家。这是原版粒子的默认观感，保留下来做基准对照。
     *
     * <p>值是 0，因为 {@code /particlex engine spawn} 不写 mode 时默认走它 ——
     * P2′ 时代 0 是「平躺」，P2″ 改成了「正对相机」（更像粒子、更适合当默认）。
     * 平躺挪到 2，要平躺必须显式写。
     */
    public static final int MODE_BILLBOARD = 0;
    /** 竖立：quad 竖直，绕 Y 轴自转到某个固定朝向。原版只有 LOOKAT_XYZ / LOOKAT_Y 两种朝向。 */
    public static final int MODE_UPRIGHT = 1;
    /** 平躺：quad 躺在 XZ 平面上。原版粒子永远朝向相机，画不出这个。 */
    public static final int MODE_FLAT = 2;

    /** 解析好的粒子图集 sprite，惰性初始化；为 null 表示还没解析过。 */
    private static TextureAtlasSprite sprite;
    /** 实际用上的图集 key（或 "missing"），供 {@code /particlex engine info} 输出，便于实测确认。 */
    private static String spriteKey = "(未解析)";

    private EngineParticles() {
    }

    /**
     * 1.21.4 里没有"把自定义组注册进 ParticleEngine"这一步 ——
     * 组对象由我们自己持有，这里只把它建出来（顺带绑好当前世界）。
     *
     * <p>留着这个入口是为了不动 {@code ParticleLabClient} 的初始化顺序：
     * 建组必须在任何 {@code engine spawn} 之前完成，否则第一批粒子的
     * {@code EngineParticleGroup.add} 会落到 null 上。
     */
    public static void register() {
        EngineParticleGroup.instance();
    }

    /**
     * 在球壳上铺 count 个粒子。球壳（而不是实心球）的理由与 BenchRunner 相同：
     * 实心球的内层粒子被外层挡住、不产生片元，测出来的渲染成本会偏低。
     *
     * @return 实际交给引擎的粒子数（{@code ParticleEngine.add} 只入队不判容量，所以恒等于 count）
     */
    /**
     * 让球壳半径随粒子数走，密度大致恒定。
     *
     * <p>固定半径是观感的头号杀手：两万颗挤在半径 4 的球壳上，从 6 格外看，
     * 屏幕上每个像素会叠几十层粒子，无论什么配色都会糊成一片白。
     * 按 {@code sqrt(count)} 放大后，不同规模的球看起来一样透。
     */
    /**
     * 呼吸幅度：0 = 完全静止，0.14 = 每颗沿半径上下浮动 14%。
     *
     * <p>静止时整颗球是死的一个壳，动起来才有"活的光"的感觉，但周期太短也会让人
     * 觉得在闪 —— 所以做成可调的，用来区分"呼吸"和"闪烁"。
     */
    private static float breatheAmplitude = 0.0f;

    public static void setBreatheAmplitude(float amplitude) {
        breatheAmplitude = Math.max(0.0f, Math.min(0.5f, amplitude));
    }

    public static float breatheAmplitude() {
        return breatheAmplitude;
    }

    /**
     * 呼吸周期。0.05 弧度/tick ≈ 1257 tick 一个来回 ≈ 63 秒。
     *
     * <p>提到常量是因为自转形状（环带/螺旋/星云/心形/星形/图元/四维）也要用同一个速度 ——
     * 两边各写一个数字就会变成「球壳呼吸得慢、环带呼吸得快」，而这种不一致很难从画面上
     * 判断是故意的还是写错了。
     */
    private static final float BREATHE_SPEED = 0.05f;

    public static float breatheSpeed() {
        return BREATHE_SPEED;
    }

    /**
     * 改呼吸时也作用到已在场的粒子（同 {@link #applySpinSpeed} 的理由）。
     *
     * <p>返回作用的颗数。之所以必须这么做：呼吸幅度是粒子在生成那一刻拷贝进自己的，
     * 只改静态量的话，面板上拖滑杆对场上那团完全没影响，看起来就是「滑杆坏了」。
     */
    public static int applyBreatheAmplitude(float amplitude) {
        setBreatheAmplitude(amplitude);
        float a = breatheAmplitude;
        return forEachCurrent(p -> p.setBreathe(a, BREATHE_SPEED));
    }

    /** 形状级脉动：半径按正弦起伏。0 = 关。 */
    private static float pulseAmplitude = 0.0f;
    private static float pulseSpeed = 0.05f;

    public static void setPulse(float amplitude, float speed) {
        pulseAmplitude = Math.max(0.0f, Math.min(0.60f, amplitude));
        pulseSpeed = Math.max(0.005f, Math.min(0.40f, speed));
    }

    public static float pulseAmplitude() {
        return pulseAmplitude;
    }

    /**
     * 改脉动并**立刻**作用到已在场的粒子。
     *
     * <p>和 {@link #applyBreatheAmplitude} 同理：脉动是粒子在生成那一刻拷贝进自己的，
     * 只改静态量的话，面板上拖滑杆 / 敲命令对场上那团完全没反应，看起来就是「坏了」。
     * 相位必须保留（见 {@code EngineParticle#setPulseAmp}），否则波纹模式会退化。
     */
    public static int applyPulse(float amplitude, float speed) {
        setPulse(amplitude, speed);
        float a = pulseAmplitude;
        float s = pulseSpeed;
        return forEachCurrent(p -> p.setPulseAmp(a, s));
    }

    /**
     * 切换「整体呼吸 / 波纹」。已经在场的粒子立刻跟着变 —— 相位是现算的
     * （{@code pulsePhaseNow()}），所以这个开关不需要重铺。
     */
    public static void applyPulseWave(boolean wave) {
        setPulseWave(wave);
    }

    /**
     * 脉动速度。补这个读口是为了让面板能「只改幅度、不动速度」——
     * 没有它的话，界面上拖一次幅度滑杆就得把一个自己读不到的值写回去，
     * 等于顺手把用户先前用 {@code engine pulse 0.3 0.2} 设的速度洗成默认值。
     */
    public static float pulseSpeed() {
        return pulseSpeed;
    }

    /**
     * 脉动是「整体一起胀缩」还是「波纹沿形状跑」。
     *
     * <p>实测：波纹模式（相位 = 角度）在幅度 12% 时就把环带拉成一段段波浪，看着是坏了，
     * 不是在呼吸。所以默认走整体呼吸，波纹只作为可选。
     */
    private static boolean pulseWave = false;

    public static void setPulseWave(boolean wave) {
        pulseWave = wave;
    }

    public static boolean pulseWave() {
        return pulseWave;
    }

    /** 把颜色整体压暗/提亮一个系数，用于「颗颗亮度不一样」。 */
    private static int dim(int argb, float factor) {
        int a = (argb >>> 24) & 0xFF;
        int r = Math.round(((argb >> 16) & 0xFF) * factor);
        int g = Math.round(((argb >> 8) & 0xFF) * factor);
        int b = Math.round((argb & 0xFF) * factor);
        return (a << 24) | (Math.min(255, r) << 16) | (Math.min(255, g) << 8) | Math.min(255, b);
    }

    /** 每颗粒子的脉动相位。整体呼吸时全为 0；波纹模式才按角度错开。 */
    private static float pulsePhaseFor(double angle) {
        return pulseWave ? (float) angle : 0.0f;
    }

    public static double shellRadius(int count) {
        return 3.5 + 0.9 * Math.sqrt(Math.max(1, count) / 500.0);
    }

    /**
     * 形状半径的显式值（格），0 = 未指定、由各形状按 {@code size} 自动推。
     *
     * <p>为什么要单独存一份：一条形状指令只有一个 {@code size}，它同时决定半径
     * （{@code shellRadius·√size·1.6}）和每颗粒子大小；面板里这两样是两根独立的滑杆。
     * 写进方块 / 租约时以前只能按「半径优先」反解 {@code size}，于是方块跑出来的每颗
     * 都比面板预览小（400 颗时差 4.3 倍）。有了这个显式值，半径与粒子大小才解耦。</p>
     */
    private static double shapeRadius = 0.0;

    public static double shapeRadius() {
        return shapeRadius;
    }

    /** 0 或负数 = 交回按 size 自动推；其余夹到 0.5..256 格（面板滑杆是 2..60）。 */
    public static void setShapeRadius(double radius) {
        shapeRadius = radius <= 0.0 ? 0.0 : Math.max(0.5, Math.min(256.0, radius));
    }

    // ------------------------------------------------------------------ P5 力场 / P4 生命周期

    /** 力场对「已铺好的粒子」生效：返回实际改到的颗数，0 表示场上没粒子。 */
    public static int applyGravity(double accel) {
        defGravity = accel;
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null) {
            return 0;
        }
        return forEachCurrent(p -> p.setGravityAccel(accel));
    }

    public static int applyDrag(double keep) {
        defDrag = Math.max(0.0, Math.min(1.0, keep));
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null) {
            return 0;
        }
        return forEachCurrent(p -> p.setDrag(keep));
    }

    public static int applyWind(double x, double y, double z) {
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null) {
            return 0;
        }
        return forEachCurrent(p -> p.setWind(x, y, z));
    }

    public static int applyWave(double accel, double speed) {
        defWaveAccel = accel;
        defWaveSpeed = speed;
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null) {
            return 0;
        }
        return forEachCurrent(p -> p.setWave(accel, speed, (float) (noise((int) (accel * 1000.0), 91) * Math.PI * 2.0)));
    }

    /**
     * 引力点的捕获半径（格）：0 = 只吸不捕（弹弓），&gt; 0 时穿过这个球的粒子会被钉在中心。
     *
     * <p>为什么需要它：吸引力的近处加速度极大，粒子会以约 9 格/tick 穿过核心，
     * 靠吸引力在远处按 1/d 衰减根本拉不回来 —— 实测 20 秒后整团飞到 3400 格外，
     * 120 秒 7800 格，永不返回。捕获半径把「吸进去」变成真的进去。
     */
    private static double attractorCapture = 0.0;

    public static void setAttractorCapture(double radius) {
        attractorCapture = Math.max(0.0, Math.min(64.0, radius));
    }

    public static double attractorCapture() {
        return attractorCapture;
    }

    // 力场作用域：整组力场只在以 (zoneX, zoneY, zoneZ) 为心、zoneRadius 为半径的球内生效。
    private static boolean zoneOn;
    private static double zoneX;
    private static double zoneY;
    private static double zoneZ;
    private static double zoneRadius = 8.0;
    private static double zoneSoft = 0.35;

    /**
     * 力场作用域：让重力和引力这些「没有自己中心」的力也能只作用于一片区域。
     *
     * <p>为什么需要它：涡流有 pivot、引力点有中心，天生能"只卷一个形状"；但重力与风
     * 是全局的 —— 展示墙上想给某个形状单独加一点下沉，就会把六个形状一起压下去。
     * 作用域球把整组力场裁到一块空间里。
     */
    public static int setZone(Vec3 center, double radius, double soft) {
        zoneOn = true;
        zoneX = center.x;
        zoneY = center.y;
        zoneZ = center.z;
        zoneRadius = radius;
        zoneSoft = Math.max(0.0, Math.min(1.0, soft));
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null) {
            return 0;
        }
        return forEachCurrent(p -> p.setZone(true, zoneX, zoneY, zoneZ, zoneRadius, zoneSoft));
    }

    /** 关掉作用域，恢复「全场」行为。 */
    public static int clearZone() {
        zoneOn = false;
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null) {
            return 0;
        }
        return forEachCurrent(p -> p.setZone(false, 0.0, 0.0, 0.0, 0.0, 0.0));
    }

    public static boolean zoneOn() {
        return zoneOn;
    }

    public static double zoneRadius() {
        return zoneRadius;
    }

    // 自转速度（弧度/tick）：所有形状共用，新生成的自带这个值。默认 0 = 不自转。
    // 以前每种造型把自己的转速写死在 spawn* 里（ring 0.030、heart 0.002 …），
    // 于是「换个形状，转法就变了」，而且没有任何命令能改。
    /** 全局色调：色相旋转（度）与饱和度倍率。{@code engine color reset} 归零。 */
    private static float tintHue = 0.0f;
    private static float tintSat = 1.0f;

    public static void setTint(float hueDegrees, float saturation) {
        tintHue = hueDegrees;
        tintSat = Math.max(0.0f, Math.min(4.0f, saturation));
    }

    public static int applyTint(float hueDegrees, float saturation) {
        setTint(hueDegrees, saturation);
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null) {
            return 0;
        }
        float h = tintHue;
        float s = tintSat;
        return forEachCurrent(p -> p.setTint(h, s));
    }

    public static float tintHue() {
        return tintHue;
    }

    public static float tintSaturation() {
        return tintSat;
    }

    private static double spinSpeed = 0.0;

    /**
     * 四维形体的全局转角（弧度）。三轴各转一个「不可公度」的速度，所以整团不会周期性
     * 回到同一姿势 —— 如果三轴速度相等，你会看到它转一会儿「弹回去」，很怪。
     *
     * <p>为什么是全局：一颗一累加的话转速会乘上粒子数（一万颗时一秒几十圈）。
     * 转角在这里每 tick 推进一次，所有 4D 粒子共用。
     */
    private static double rot4dXw = 0.0;
    private static double rot4dYw = 0.0;
    private static double rot4dZw = 0.0;
    /** 三个转角速度（弧度/tick）。与预览器 preview/sim.js 同值。 */
    private static final double ROT4D_XW_SPEED = 0.0130;
    private static final double ROT4D_YW_SPEED = 0.0091;
    private static final double ROT4D_ZW_SPEED = 0.0053;
    private static EnginePrims.Rot4d rot4dCache = EnginePrims.rot4d(0.0, 0.0, 0.0);

    /**
     * 四维转速倍率（1.0 = 与预览器同速）。
     *
     * <p>三个转角速度原本是编译期常量 —— 面板上没有可调的东西，想看清「超立方体在转」
     * 就只能等。这里加一个倍率而不是三条独立速度：三条相对快慢是刻意互质的
     * （0.0130 / 0.0091 / 0.0053），拆开调会丢掉「不会周期性回到自己」这个性质。
     */
    private static double rot4dSpeedMul = 1.0;

    public static double rot4dSpeedMul() {
        return rot4dSpeedMul;
    }

    public static void setRot4dSpeedMul(double value) {
        rot4dSpeedMul = Math.max(0.0, Math.min(4.0, value));
    }

    /** 由 ParticleRunner 每 tick 调一次：推进一步并刷新三角缓存。 */
    public static void advance4d() {
        rot4dXw += ROT4D_XW_SPEED * rot4dSpeedMul;
        rot4dYw += ROT4D_YW_SPEED * rot4dSpeedMul;
        rot4dZw += ROT4D_ZW_SPEED * rot4dSpeedMul;
        // 三个角都归到 [0, 2π)：不归的话跑几小时后 double 精度会掉，
        // 而 cos/sin 本身是周期函数，归约不改变结果。
        rot4dXw %= Math.PI * 2.0;
        rot4dYw %= Math.PI * 2.0;
        rot4dZw %= Math.PI * 2.0;
        rot4dCache = EnginePrims.rot4d(rot4dXw, rot4dYw, rot4dZw);
    }

    /** 当前转角缓存。整团共用一份，逐颗 tick 只读不写。 */
    public static EnginePrims.Rot4d rot4d() {
        return rot4dCache;
    }

    /** 转角归零。预览器里「回 0」的语义，游戏端给测试用。 */
    public static void reset4d() {
        rot4dXw = 0.0;
        rot4dYw = 0.0;
        rot4dZw = 0.0;
        rot4dCache = EnginePrims.rot4d(0.0, 0.0, 0.0);
    }

    public static void setSpinSpeed(double value) {
        spinSpeed = Math.max(-0.5, Math.min(0.5, value));
    }

    public static double spinSpeed() {
        return spinSpeed;
    }

    /** 改速度时也作用到已在场的粒子：否则会让人以为「设置丢了、换形状才生效」。 */
    public static int applySpinSpeed(double value) {
        setSpinSpeed(value);
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null) {
            return 0;
        }
        double v = spinSpeed;
        return forEachCurrent(p -> p.setSpinSpeed(v));
    }

    // 自转轴：所有「绕世界轴公转」的形状共用（平面图元自带朝向基，不受影响）。
    private static double spinAxisX = 0.0;
    private static double spinAxisY = 1.0;
    private static double spinAxisZ = 0.0;

    /**
     * 把「形状自转」的轴换到任意方向。
     *
     * <p>已有的粒子会就地重投影（位置不跳），之后新生成的形状也继承这个轴。
     * 平面图元（圆形/三角/五边/正弦/心形/星形）用的是朝镜头的基，与这条命令无关 ——
     * 它们本来就正对视野，再绕世界轴倾一下只会变成一个歪的平面。
     */
    public static int setSpinAxis(double x, double y, double z) {
        double len = Math.sqrt(x * x + y * y + z * z);
        if (len < 1.0E-9) {
            x = 0.0;
            y = 1.0;
            z = 0.0;
            len = 1.0;
        }
        spinAxisX = x / len;
        spinAxisY = y / len;
        spinAxisZ = z / len;
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null) {
            return 0;
        }
        double ax = spinAxisX;
        double ay = spinAxisY;
        double az = spinAxisZ;
        return forEachCurrent(p -> p.setSpinAxis(ax, ay, az));
    }

    public static double spinAxisX() {
        return spinAxisX;
    }

    public static double spinAxisY() {
        return spinAxisY;
    }

    public static double spinAxisZ() {
        return spinAxisZ;
    }

    /** 把全局自转轴套到一颗刚设好公转的粒子上（轴仍是 Y 时什么都不做）。 */
    private static void applySpinAxis(EngineParticle p) {
        if (spinAxisX == 0.0 && spinAxisY == 1.0 && spinAxisZ == 0.0) {
            return;
        }
        p.setSpinAxis(spinAxisX, spinAxisY, spinAxisZ);
    }


    // ---------------------------------------------------------------- 力场默认值
    //
    // 力场原本只有一种用法：对「已经在场」的粒子施加（apply 全是 forEachCurrent）。
    // 面板要的是「先调好力场再铺」，所以这里多存一份默认值 —— apply 顺手记下来，
    // create() 让新粒子继承，「先设再铺」和「先铺再设」于是得到同一个结果。
    //
    // 吸引点是唯一的例外：世界坐标里的一个点当默认值会立刻过期（人一走开就吸到别处）。
    // 默认吸引点的中心取**这一批粒子的生成中心**，也就是「吸向形状中心」——
    // 环带会一边转一边往里塌，这才是引力在预览里该有的样子。
    /**
     * 相机位置，每 tick 由 {@code ParticleRunner.onStartTick()} 更新一次。
     *
     * <p>不在逐颗 tick 里去读 {@code Minecraft.getInstance()}：一万颗粒子一 tick 就是一万次
     * 静态调用加一次 {@code getEyePosition()} 的分量计算，而这个值一 tick 只变一次。
     */
    private static double viewX;
    private static double viewY;
    private static double viewZ;
    private static boolean viewValid;

    /** 分组名 → {near, far}。没记过的分组等于没设显示距离。 */
    private static final Map<String, double[]> RANGE_BY_GROUP = new HashMap<>();

    /** 由 {@code ParticleRunner.onStartTick()} 每 tick 调一次。 */
    public static void updateViewPoint() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            viewValid = false;
            return;
        }
        Vec3 eye = mc.player.getEyePosition();
        viewX = eye.x;
        viewY = eye.y;
        viewZ = eye.z;
        viewValid = true;
    }

    /** 到相机位置的平方距离。没有相机（单人读档的那一瞬）时返回 0，等于不挂起。 */
    public static double viewDistanceSq(double x, double y, double z) {
        if (!viewValid) {
            return 0.0;
        }
        double dx = x - viewX;
        double dy = y - viewY;
        double dz = z - viewZ;
        return dx * dx + dy * dy + dz * dz;
    }

    /**
     * 给当前分组设显示距离，并立刻作用到它已有的粒子。
     *
     * <p>{@code near <= 0 && far <= 0} 等于关闭。{@code far <= near} 时按 {@code near * 1.25}
     * 补一个淡出带 —— 没有带子就是硬切，玩家走两步整团会闪一下。
     *
     * @return 作用到的颗数
     */
    public static int applyRange(double near, double far) {
        return applyRangeFor(currentGroup == null ? "default" : currentGroup, near, far);
    }

    /**
     * 给<b>指定分组</b>设显示距离。
     *
     * <p>为什么要有这个重载：面板有自己的组名（{@code panel}），而「当前组」是客户端的一个
     * 全局状态 —— 面板开着的时候它可能还停在别处。只给 applyRange 的话，面板写进 A 组、
     * 自己再从 B 组读回来永远是 0（实测就是这样，滑杆显示 24 格，导出的却是 0）。
     */
    public static int applyRangeFor(String group, double near, double far) {
        if (near <= 0.0 && far <= 0.0) {
            RANGE_BY_GROUP.remove(group);
        } else {
            double hi = far > near ? far : near * 1.25;
            RANGE_BY_GROUP.put(group, new double[]{near, hi});
        }
        EngineParticleGroup current = EngineParticleGroup.current();
        if (current == null) {
            return 0;
        }
        double[] value = RANGE_BY_GROUP.getOrDefault(group, new double[]{0.0, 0.0});
        return current.forEachIn(group, p -> p.setRange(value[0], value[1]));
    }

    /** 这个分组的近端距离，0 = 没设。 */
    public static double rangeNearOf(String group) {
        double[] value = RANGE_BY_GROUP.get(group);
        return value == null ? 0.0 : value[0];
    }

    /** 这个分组的远端距离，0 = 没设。 */
    public static double rangeFarOf(String group) {
        double[] value = RANGE_BY_GROUP.get(group);
        return value == null ? 0.0 : value[1];
    }

    /** 当前分组里被显示距离挂起了几颗。 */
    public static int countSuspended() {
        EngineParticleGroup current = EngineParticleGroup.current();
        if (current == null) {
            return 0;
        }
        int[] counter = {0};
        current.forEachIn(currentGroup, p -> {
            if (p.isSuspended()) {
                counter[0]++;
            }
        });
        return counter[0];
    }

    private static double defGravity = 0.0;
    private static double defDrag = 1.0;
    private static double defWaveAccel = 0.0;
    private static double defWaveSpeed = 0.15;
    private static double defVortexStrength = 0.0;
    private static double defVortexRadius = 0.6;
    // 涡流轴：面板固定世界 Y，但指令给的可能是任意轴，存下来新粒子才跟得上。
    private static double defVortexAxisX = 0.0;
    private static double defVortexAxisY = 1.0;
    private static double defVortexAxisZ = 0.0;
    private static double defAttractStrength = 0.0;
    // 当前这批粒子的生成中心：create() 拿它当默认吸引点。
    private static double spawnCenterX;
    private static double spawnCenterY;
    private static double spawnCenterZ;

    public static double defaultGravity() {
        return defGravity;
    }

    public static double defaultDrag() {
        return defDrag;
    }

    public static double defaultWaveAccel() {
        return defWaveAccel;
    }

    public static double defaultVortexStrength() {
        return defVortexStrength;
    }

    public static Vec3 defaultVortexAxis() {
        return new Vec3(defVortexAxisX, defVortexAxisY, defVortexAxisZ);
    }

    public static double defaultAttractStrength() {
        return defAttractStrength;
    }

    /** 把力场默认值退回「没有力场」。已经在场的粒子不受影响。 */
    public static void clearFieldDefaults() {
        defGravity = 0.0;
        defDrag = 1.0;
        defWaveAccel = 0.0;
        defWaveSpeed = 0.15;
        defVortexStrength = 0.0;
        defVortexRadius = 0.6;
        defVortexAxisX = 0.0;
        defVortexAxisY = 1.0;
        defVortexAxisZ = 0.0;
        defAttractStrength = 0.0;
    }

    /**
     * 一份「默认值」的快照：{@link EngineDefaults#scope} 进去时抄一份，出来时还回去。
     *
     * <p>为什么写在这个类里、挨着字段：这些量散在三个段落（运动 / 力场 / 寿命 / 表达式 / 朝向 / 亮度），
     * 新加一个默认值而忘了登记，干扰就会悄悄回来 —— 面板关掉重开、别的生成器重铺，都会改到它。
     * {@code test/check_engine_scope.mjs} 把可变静态字段和这里逐个比对，多一个就报错。
     *
     * <p>不抄的只有运行期的东西：四维转角与它的缓存、取景缓存、贴图缓存、{@code lastCreated}；
     * 另有两项每帧被全场读、还原了效果就没了的开关也不抄 —— {@code rot4dSpeedMul}（四维形体共用一组全局转角）
     * 和 {@code pulseWave}。它们是全世界的设置，不在一份效果里。
     */
    public record Defaults(
            float breatheAmplitude,
            float pulseAmplitude, float pulseSpeed,
            double attractorCapture,
            boolean zoneOn, double zoneX, double zoneY, double zoneZ, double zoneRadius, double zoneSoft,
            float tintHue, float tintSat,
            double spinSpeed,
            double spinAxisX, double spinAxisY, double spinAxisZ,
            double defGravity, double defDrag, double defWaveAccel, double defWaveSpeed,
            double defVortexStrength, double defVortexRadius,
            double defVortexAxisX, double defVortexAxisY, double defVortexAxisZ,
            double defAttractStrength,
            double spawnCenterX, double spawnCenterY, double spawnCenterZ,
            int defLifeTicks, float defLifeFadeIn, float defLifeFadeOut,
            float defLifeStart, float defLifeEnd, int defLifeCurve,
            String expressionSource, com.isgk.pc.expr.IExecutable expressionCompiled,
            int expressionMode, double expressionStep,
            boolean orientFixed, double orientX, double orientY, double orientZ,
            String currentGroup,
            float targetLuminance,
            double shapeRadius) {
    }

    /** 抄下全部默认值与当前组。与 {@link #restoreDefaults} 成对，只由 {@code EngineDefaults.scope} 调。 */
    public static Defaults captureDefaults() {
        return new Defaults(breatheAmplitude,
                pulseAmplitude, pulseSpeed,
                attractorCapture,
                zoneOn, zoneX, zoneY, zoneZ, zoneRadius, zoneSoft,
                tintHue, tintSat,
                spinSpeed,
                spinAxisX, spinAxisY, spinAxisZ,
                defGravity, defDrag, defWaveAccel, defWaveSpeed,
                defVortexStrength, defVortexRadius,
                defVortexAxisX, defVortexAxisY, defVortexAxisZ,
                defAttractStrength,
                spawnCenterX, spawnCenterY, spawnCenterZ,
                defLifeTicks, defLifeFadeIn, defLifeFadeOut,
                defLifeStart, defLifeEnd, defLifeCurve,
                expressionSource, expressionCompiled,
                expressionMode, expressionStep,
                orientFixed, orientX, orientY, orientZ,
                currentGroup,
                targetLuminance,
                shapeRadius);
    }

    /** 把 {@link #captureDefaults} 抄的那份还回去。直接写字段而不走各个 setter：setter 会顺带推给在场粒子。 */
    public static void restoreDefaults(Defaults d) {
        breatheAmplitude = d.breatheAmplitude();
        pulseAmplitude = d.pulseAmplitude();
        pulseSpeed = d.pulseSpeed();
        attractorCapture = d.attractorCapture();
        zoneOn = d.zoneOn();
        zoneX = d.zoneX();
        zoneY = d.zoneY();
        zoneZ = d.zoneZ();
        zoneRadius = d.zoneRadius();
        zoneSoft = d.zoneSoft();
        tintHue = d.tintHue();
        tintSat = d.tintSat();
        spinSpeed = d.spinSpeed();
        spinAxisX = d.spinAxisX();
        spinAxisY = d.spinAxisY();
        spinAxisZ = d.spinAxisZ();
        defGravity = d.defGravity();
        defDrag = d.defDrag();
        defWaveAccel = d.defWaveAccel();
        defWaveSpeed = d.defWaveSpeed();
        defVortexStrength = d.defVortexStrength();
        defVortexRadius = d.defVortexRadius();
        defVortexAxisX = d.defVortexAxisX();
        defVortexAxisY = d.defVortexAxisY();
        defVortexAxisZ = d.defVortexAxisZ();
        defAttractStrength = d.defAttractStrength();
        spawnCenterX = d.spawnCenterX();
        spawnCenterY = d.spawnCenterY();
        spawnCenterZ = d.spawnCenterZ();
        defLifeTicks = d.defLifeTicks();
        defLifeFadeIn = d.defLifeFadeIn();
        defLifeFadeOut = d.defLifeFadeOut();
        defLifeStart = d.defLifeStart();
        defLifeEnd = d.defLifeEnd();
        defLifeCurve = d.defLifeCurve();
        expressionSource = d.expressionSource();
        expressionCompiled = d.expressionCompiled();
        expressionMode = d.expressionMode();
        expressionStep = d.expressionStep();
        orientFixed = d.orientFixed();
        orientX = d.orientX();
        orientY = d.orientY();
        orientZ = d.orientZ();
        currentGroup = d.currentGroup();
        targetLuminance = d.targetLuminance();
        shapeRadius = d.shapeRadius();
    }

    /**
     * 让场上粒子和之后新铺的粒子都吸向 center。
     *
     * <p>这个名字里的「中心」是形状中心，不是世界原点：给它的是这一批粒子的生成中心，
     * 所以环带会一边转一边往自己中间塌。引力点会被记成默认值，之后每一次铺都自带这份引力。
     */
    public static int applyAttractToCenter(Vec3 center, double strength) {
        defAttractStrength = strength;
        if (center == null) {
            return 0;
        }
        double capture = attractorCapture;
        return forEachCurrent(p -> p.setAttractor(center.x, center.y, center.z, strength, capture));
    }

    public static int applyVortex(Vec3 axis, double strength, double radius) {
        defVortexStrength = strength;
        defVortexRadius = radius;
        defVortexAxisX = axis.x;
        defVortexAxisY = axis.y;
        defVortexAxisZ = axis.z;
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null) {
            return 0;
        }
        return forEachCurrent(p -> p.setVortex(axis.x, axis.y, axis.z, strength, radius));
    }

    /**
     * 给全场粒子开关碰撞。{@code bounce} 是法向反弹系数、{@code scatter} 是切向散开幅度。
     *
     * <p>代价见 {@link EngineParticle#stepCollide}：每颗每 tick 要分配几个对象，
     * 上万颗时建议只在验证时打开。
     */
    public static int applyCollide(boolean on, double bounce, double scatter, double contactFriction) {
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null) {
            return 0;
        }
        return forEachCurrent(p -> p.setCollide(on, bounce, scatter, contactFriction));
    }

    /** 全场累计撞击次数；没有粒子时返回 -1。 */
    public static int totalHits() {
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null) {
            return -1;
        }
        int[] sum = new int[]{0};
        forEachCurrent(p -> sum[0] += p.hits());
        return sum[0];
    }

    /**
     * 涡流，轴过 {@code pivot} 且只作用于 {@code radius} 内的粒子 —— 让一组涡流只卷一个形状。
     *
     * <p>没有这道半径过滤的话，展示墙上六个形状会被同一个涡流一起卷走；
     * 而没有 pivot 的话，离世界原点远的那个形状会被拉到世界轴上去（见 EngineParticle#setVortex）。
     *
     * <p><b>默认值先写、再看场上有没有粒子。</b>批量指令里 {@code vortex} 排在 {@code clear}
     * 之后、铺点之前 —— 那一刻场上必然 0 颗（新粒子还在待加队列里）。只写场上的话，面板里
     * 调好的涡流写进方块就整条消失；而预览走的是 {@link #applyVortex(Vec3, double, double)}，
     * 它一直会记默认值，于是表现成「预览里有涡流、方块上没有」。
     * {@code pivot} 为 {@code null}（没有粒子可算中心）时同样先记默认值再返回 0。
     */
    public static int applyVortexAround(Vec3 axis, double strength, double radius, Vec3 pivot, double reach) {
        defVortexStrength = strength;
        defVortexRadius = radius;
        defVortexAxisX = axis.x;
        defVortexAxisY = axis.y;
        defVortexAxisZ = axis.z;
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null || pivot == null) {
            return 0;
        }
        double r2 = reach * reach;
        return forEachCurrent(p -> {
            double dx = p.xPos() - pivot.x;
            double dy = p.yPos() - pivot.y;
            double dz = p.zPos() - pivot.z;
            if (dx * dx + dy * dy + dz * dz > r2) {
                return;
            }
            p.setVortex(axis.x, axis.y, axis.z, strength, radius, pivot.x, pivot.y, pivot.z);
        });
    }

    /** 场上粒子的包围盒中心；没有粒子时返回 {@code null}。 */
    public static Vec3 centerOf() {
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null) {
            return null;
        }
        double[] box = new double[]{Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE,
                -Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        int[] count = new int[]{0};
        forEachCurrent(p -> {
            count[0]++;
            box[0] = Math.min(box[0], p.xPos());
            box[1] = Math.min(box[1], p.yPos());
            box[2] = Math.min(box[2], p.zPos());
            box[3] = Math.max(box[3], p.xPos());
            box[4] = Math.max(box[4], p.yPos());
            box[5] = Math.max(box[5], p.zPos());
        });
        if (count[0] == 0) {
            return null;
        }
        return new Vec3((box[0] + box[3]) * 0.5, (box[1] + box[4]) * 0.5, (box[2] + box[5]) * 0.5);
    }

    /** 清掉所有力场（保位置不动，只撤加速度），返回处理颗数。 */
    public static int clearForces() {
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null) {
            return 0;
        }
        return forEachCurrent(p -> {
            p.setGravityAccel(0.0);
            p.setDrag(1.0);
            p.setWind(0.0, 0.0, 0.0);
            p.setWave(0.0, 0.0, 0.0);
            p.setAttractor(0.0, 0.0, 0.0, 0.0, 0.0);
            p.setVortex(0.0, 0.0, 0.0, 0.0, 1.0);
            p.setZone(false, 0.0, 0.0, 0.0, 0.0, 0.0);
        });
    }

    /**
     * 生命周期曲线：给在场每颗粒子设寿命与首尾尺寸。
     *
     * <p>用它之后「散开变淡」和「呼吸」可以同时开 —— 前者是 alpha 乘子、后者是半径，
     * 两者不再抢同一个字段。串在表达式里做的话，最后写的那个赢。
     */
    public static int applyLife(int ticks, float fadeIn, float fadeOut, float startScale, float endScale) {
        return applyLife(ticks, fadeIn, fadeOut, startScale, endScale, EngineParticle.CURVE_LINEAR);
    }

    /** 带缓动曲线的版本，{@code curve} 见 {@link EngineParticle#CURVE_LINEAR}。 */
    public static int applyLife(int ticks, float fadeIn, float fadeOut, float startScale, float endScale,
                                int curve) {
        setLifeDefault(ticks, fadeIn, fadeOut, startScale, endScale, curve);
        return forEachCurrent(p -> p.setLife(ticks, fadeIn, fadeOut, startScale, endScale, curve));
    }

    // ---------------------------------------------------------------- 生命周期默认值
    //
    // 和力场默认值同一个道理：面板上拖「生命周期」时场上通常还没有粒子，
    // 只推给当前粒子的话，拖完再铺又回到「不朽」，看起来就是滑杆没接上。
    // -1 tick 是「不朽」（EngineParticle.lifeTicks 的约定），所以默认值也用它。
    private static int defLifeTicks = -1;
    private static float defLifeFadeIn = 0.0f;
    private static float defLifeFadeOut = 0.0f;
    private static float defLifeStart = 1.0f;
    private static float defLifeEnd = 1.0f;
    private static int defLifeCurve = EngineParticle.CURVE_LINEAR;

    public static void setLifeDefault(int ticks, float fadeIn, float fadeOut,
                                      float startScale, float endScale, int curve) {
        defLifeTicks = ticks;
        defLifeFadeIn = fadeIn;
        defLifeFadeOut = fadeOut;
        defLifeStart = startScale;
        defLifeEnd = endScale;
        defLifeCurve = curve;
    }

    public static int defaultLifeTicks() {
        return defLifeTicks;
    }

    public static float defaultLifeEndScale() {
        return defLifeEnd;
    }

    /**
     * 把一条表达式派给在场每颗粒子，返回处理颗数。
     *
     * <p>表达式给的是<b>速度增量</b>，不是绝对速度，所以它能和重力、自转同时开；
     * 原版粒子里表达式是唯一的位置来源，于是任何造型都被它冲掉。
     */
    public static int expressionMode() {
        return expressionMode;
    }

    public static boolean expressionOffsetMode() {
        return expressionMode != 0;
    }

    /**
     * 设表达式的用法。全局值是给之后新生成的继承的；当前组里在场的粒子逐颗改过去。
     *
     * <p>不再「全局值没变就返回」：作用域出来时会把全局值还原，面板每推一次参数，全局值都可能是
     * 还原前的旧值 —— 只比较全局值的话，面板切了模式、场上那批却一动不动。
     */
    public static void setExpressionMode(int mode) {
        int clamped = Math.max(0, Math.min(2, mode));
        boolean changed = expressionMode != clamped;
        expressionMode = clamped;
        // 换模式时清掉上一条轨迹留下的位移，否则粒子会停在旧终点上等新表达式接管
        forEachCurrent(p -> {
            if (changed || p.exprMode() != clamped) {
                p.clearExprOffset();
            }
            p.setExprMode(clamped);
        });
    }

    public static void setExpressionOffsetMode(boolean offset) {
        setExpressionMode(offset ? 1 : 0);
    }

    public static int applyExpression(String source, double step) {
        if (source == null || source.isEmpty() || "null".equals(source)) {
            return 0;
        }
        // 只编译一次，所有粒子共享同一个隐藏类（ClassExpression 内部按表达式原文缓存）
        com.isgk.pc.expr.IExecutable compiled = com.isgk.pc.expr.ExpressionUtil.parse(source);
        if (compiled == null) {
            // -1 与「场上 0 颗」必须分开：前者不能记进组状态（记了以后每颗新粒子都编译失败），
            // 后者要记（模板型效果就是把表达式排在铺点之前）。
            return -1;
        }
        // 先记默认值、再看场上有没有组：进世界后的第一批粒子生成之前组还不存在，
        // 先判组的话这批粒子一颗都带不上表达式。
        expressionSource = source;
        expressionStep = step;
        expressionCompiled = compiled;
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null) {
            return 0;
        }
        final double finalStep = step;
        return forEachCurrent(p -> p.setExpression(compiled, finalStep));
    }

    public static int clearExpression() {
        // 先把组状态清掉：只清在场粒子的活，之后铺的还是带着旧表达式（继承语义的另一面）。
        expressionSource = "(无)";
        expressionStep = 1.0;
        expressionCompiled = null;
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null) {
            return 0;
        }
        return forEachCurrent(p -> p.setExpression(null, 1.0));
    }

    private static String expressionSource = "(无)";
    /** 编译好的表达式，{@code create()} 用它给新粒子挂上（与 spin/breathe/life 的继承语义一致）。 */
    private static com.isgk.pc.expr.IExecutable expressionCompiled;

    /**
     * 表达式模式：0 = 速度增量（原语义），1 = 位置偏移，2 = 绝对位置。
     *
     * <p>三种不共存 —— 同一个表达式里既写位置又写速度是能跑的，但位置每 tick 被重设，
     * 速度积分出来的位移会被它盖住，看起来像「速度没生效」，所以只给一个开关。
     */
    private static int expressionMode = 0;
    private static double expressionStep = 1.0;

    public static String expressionSource() {
        return expressionSource;
    }

    public static double expressionStep() {
        return expressionStep;
    }

    /**
     * 力场可加性自检：把「单独开 A」「单独开 B」「同时开」三条轨迹算出来，返回一行结论。
     *
     * <p>之所以要能自检，是因为判据是「同时开 == 各自之和」，而这在白盒里是个等式，
     * 在截图里却看不出来 —— 两个力叠在一起，肉眼只能判断"像不像"，判断不了"是不是和"。
     * 直接跑 {@link EngineForces#simulate} 就能给出数值证据。
     */
    /**
     * 可加性自检：把「哪些力可加、哪些不可加」变成两条会红的判据。
     *
     * <p>可加的只有<b>既与位置无关、又与速度无关</b>的力：重力、风、正弦波。
     * 它们在 {@link EngineForces#accumulate} 里都往同一个 {@code ax/ay/az} 上累加，
     * 所以「两种同时开 == 各自位移之和」是构造出来的性质、残差必然为 0。
     * 一旦有人把某个力改成「直接覆盖速度」或「直接写位置」，这条立刻变红。
     *
     * <p>不可加的有两类，<b>必须</b>不可加：
     * <ul>
     *   <li><b>位置相关</b>（吸引点、涡流的径向项）：别的力把粒子挪走之后，
     *       它看到的距离就变了，力本身跟着变 —— 轨迹一变，位移就不可能等于各自之和。
     *       实测「重力+吸引」残差 7.2e1 格，这个数是<b>对的</b>，不是 bug。</li>
     *   <li><b>乘法</b>（阻力）：0.9×0.9=0.81 不等于 0.9+0.9。</li>
     * </ul>
     * 把这些算进「可加」是假命题。所以这里对它们做<b>反向判据</b>：
     * 必须显著不为 0，否则说明该力悄悄退化了（比如吸引点算错成常量力）。
     */
    public static String verifyAdditivity() {
        int ticks = 60;
        StringBuilder log = new StringBuilder();
        boolean allPass = true;

        // ① 可加：重力 + 风
        EngineForces.Config g = EngineForces.Config.NONE.withGravity(0.05);
        EngineForces.Config w = EngineForces.Config.NONE.withWind(0.03, 0.0, -0.02);
        EngineForces.Config gw = EngineForces.Config.NONE.withGravity(0.05).withWind(0.03, 0.0, -0.02);
        allPass &= checkAdditive(log, "重力+风", g, w, gw, ticks);

        // ② 可加：风 + 正弦波（波是位移，走另一条加法路径）
        EngineForces.Config wave = EngineForces.Config.NONE.withWave(0.10, 0.08);
        EngineForces.Config wv = EngineForces.Config.NONE.withWind(0.03, 0.0, -0.02).withWave(0.10, 0.08);
        allPass &= checkAdditive(log, "风+波", w, wave, wv, ticks);

        // ③ 不可加（位置相关）：重力 + 吸引点，必须显著不为 0
        EngineForces.Config at = EngineForces.Config.NONE.withAttractor(4.0, 2.0, 4.0, 0.30);
        EngineForces.Config gat = EngineForces.Config.NONE.withGravity(0.05)
                .withAttractor(4.0, 2.0, 4.0, 0.30);
        allPass &= checkNotAdditive(log, "重力+吸引(位置相关)", g, at, gat, ticks);

        // ④ 不可加（乘法）：阻力，必须显著不为 0
        EngineForces.Config drag = new EngineForces.Config(0, 0, 0, 0, 0, 0, 0,
                false, 0, 0, 0, 0, false, 0, 0, 0, 0, 1.0, 0, 0, 0, 0.90);
        EngineForces.Config gd = new EngineForces.Config(0.05, 0, 0, 0, 0, 0, 0,
                false, 0, 0, 0, 0, false, 0, 0, 0, 0, 1.0, 0, 0, 0, 0.90);
        allPass &= checkNotAdditive(log, "阻力(乘法)", g, drag, gd, ticks);

        log.append("\n§7可加 = 位置无关且速度无关；位置相关与乘法力按设计不可加，反向判据要求它们显著偏离。");
        return log.toString();
    }

    private static double[] residual(EngineForces.Config a, EngineForces.Config b,
                                     EngineForces.Config ab, int ticks) {
        double[] ra = EngineForces.simulate(a, ticks, 0.0, 0.0, 0.0);
        double[] rb = EngineForces.simulate(b, ticks, 0.0, 0.0, 0.0);
        double[] rab = EngineForces.simulate(ab, ticks, 0.0, 0.0, 0.0);
        double worst = 0.0;
        for (int i = 0; i < 6; i++) {
            worst = Math.max(worst, Math.abs(rab[i] - (ra[i] + rb[i])));
        }
        return new double[]{worst, rab[4]};
    }

    private static boolean checkAdditive(StringBuilder log, String label,
                                         EngineForces.Config a, EngineForces.Config b,
                                         EngineForces.Config ab, int ticks) {
        double[] r = residual(a, b, ab, ticks);
        boolean pass = r[0] < 1.0E-9;
        log.append(String.format("\n%s可加 %s：残差 %.3e → %s",
                pass ? "§a" : "§c", label, r[0], pass ? "通过" : "不通过"));
        return pass;
    }

    private static boolean checkNotAdditive(StringBuilder log, String label,
                                            EngineForces.Config a, EngineForces.Config b,
                                            EngineForces.Config ab, int ticks) {
        double[] r = residual(a, b, ab, ticks);
        // 阈值取 1e-3 格：只要不是严格相等就算"如预期地不可加"。
        // 真正要防的是"这个力退化成了与位置无关的常量力"，那时残差会变成 0。
        boolean pass = r[0] > 1.0E-3;
        log.append(String.format("\n%s不可加 %s：残差 %.3e（%.1f 格）→ %s",
                pass ? "§a" : "§c", label, r[0], Math.abs(r[1]),
                pass ? "如预期" : "异常：该力似乎退化成常量力"));
        return pass;
    }

    public static int spawnShell(ClientLevel level, Vec3 center, double radius, int count, int mode,
                                 double sizeScale, int lightMode) {
        // 记下这一批的生成中心：默认引力以它为心（吸向形状中心，不是世界原点）。
        spawnCenterX = center.x;
        spawnCenterY = center.y;
        spawnCenterZ = center.z;
        if (count <= 0) {
            return 0;
        }
        double golden = Math.PI * (1.0 + Math.sqrt(5.0));
        for (int i = 0; i < count; i++) {
            double k = count == 1 ? 0.0 : (double) i / (count - 1);
            double cosPhi = 1.0 - 2.0 * k;
            double sinPhi = Math.sqrt(Math.max(0.0, 1.0 - cosPhi * cosPhi));
            double theta = golden * i;
            // 壳层不加抖动：抖出来的厚度在投影下就是一层凹凸不平的麻点，
            // 颗粒感没增加多少，整齐度先毁了。要厚度应该显式给两层不同半径的壳。
            double shell = radius;
            double x = center.x + shell * sinPhi * Math.cos(theta);
            double y = center.y + shell * cosPhi;
            double z = center.z + shell * sinPhi * Math.sin(theta);
            // 必须走 create()，不要直接 new：create() 里那一整段才是「新粒子继承当前状态」的地方
            // （分组、作用域、亮度增益、显示距离、表达式、生命周期、重力/阻力/波动/涡流/引力、UV、贴图自转）。
            // 直接 new 的后果是「先调力场再铺球壳」一条都不生效 —— 而且不报错，只是粒子不动。
            EngineParticle p = create(level, x, y, z, mode, sizeScale, lightMode, i);
            // 全壳同尺寸同亮度。之前让赤道大而实、两极小而虚，想做出层次，
            // 实际看着就是"密度不均、有地方凸出来" —— 层次交给颜色和光晕，尺寸一律对齐。
            // （尺寸、光照、UV、贴图自转现在由 create() 一并给出，这里不再重复设。）
            // 呼吸：每颗粒子沿自己那条半径缓慢进出，相位各不相同。
            // 幅度 9%、周期约 6 秒 —— 只在整体上"涌动"，不会让球壳散架。
            p.setOrbit(center.x, center.y, center.z,
                    sinPhi * Math.cos(theta), cosPhi, sinPhi * Math.sin(theta),
                    shell, (float) (noise(i, 4) * Math.PI * 2.0), breatheAmplitude, 0.05f);
            p.setPulse(pulseAmplitude, pulseSpeed, pulsePhaseFor(theta));
            // 冷极（淡青）→ 赤道（金橙）→ 暖极（品红）的三段渐变，再叠一点逐颗色相扰动。
            // 不用 HSV 绕圈：色相环首尾都是红，贴在球面上就是一道接缝，
            // 而那道接缝在球壳正对相机时正好落在画面中央，整颗球看着就是一团红。
            // 色相沿南北极走（k 从 0 到 1），不是沿 |cosPhi| —— 球面上 |cosPhi| 大部分区域都接近 1，
            // 用它当色相参数会让整颗球落在渐变的一端，看上去是一片单色。
            // 球壳用暖色系（暖白→金→橙红），不用整条色相环：
            // 色相环铺到球面上，前后两层混在一起看就是"一把彩纸"，读不出"一团光"。
            // 形状（环带/螺旋/心形/星形）仍用 rampColor 的全色相 —— 那里轮廓清楚，彩虹是加分。
            p.setColor(dim(warmRamp((float) k, 0.95f), 0.78f + 0.44f * noise(i, 7)));
            Minecraft.getInstance().particleEngine.add(p);
        }
        return count;
    }

    /** 新粒子的公共初始化：朝向、尺寸、光照、UV、贴图自转。位置由调用方（或 setSpin）决定。 */
    /** 临时排障：最近一次 create() 出来的粒子，`engine lastp` 读它。 */
    public static EngineParticle lastCreated;

    private static EngineParticle create(ClientLevel level, double x, double y, double z, int mode,
                                         double sizeScale, int lightMode, int index) {
        EngineParticle p = new EngineParticle(level, x, y, z, mode);
        lastCreated = p;
        // 新粒子继承当前分组：这样「先切组再生成」的粒子一定落在目标组里。
        p.setGroup(currentGroup);
        // 表达式原点是「形状中心」，不是粒子自己的出生点：环带/螺旋在 create() 之后
        // 立刻 setSpin 把粒子挪到圆环上，用那时的位置当原点，x/y/z 相减恒为 0。
        p.setExprCenter(spawnCenterX, spawnCenterY, spawnCenterZ);
        // 新粒子继承当前作用域：否则「先开作用域再生成」的那批粒子会不受限制。
        p.setZone(zoneOn, zoneX, zoneY, zoneZ, zoneRadius, zoneSoft);
        p.setRollSpeed((float) ((index % 17) * 0.004 + 0.002));
        p.setSize(0.062f * (float) sizeScale);
        p.setLightMode(lightMode);
        // 生成时就带上当前亮度增益，这样「先调 lum 再 spawn」与
        // 「先 spawn 再调 lum」看到的是同一个颜色（否则后者要靠 applyLuminance 补救）。
        p.setColorGain(gain());
        // 显示距离是分组级的设置，新粒子要继承，否则「先设好距离再铺」不生效。
        p.setRange(rangeNearOf(currentGroup), rangeFarOf(currentGroup));
        if (expressionCompiled != null) {
            p.setExpression(expressionCompiled, expressionStep);
        }
        p.setLife(defLifeTicks, defLifeFadeIn, defLifeFadeOut, defLifeStart, defLifeEnd, defLifeCurve);
        // 力场默认值：没有这一段，「先调力场再铺」就只是调了个寂寞（apply 只打场上粒子）。
        p.setGravityAccel(defGravity);
        p.setDrag(defDrag);
        if (defWaveAccel != 0.0) {
            // 相位按 index 散开，否则整团一起上下抖，看起来像整体平移而不是波。
            p.setWave(defWaveAccel, defWaveSpeed, (float) (noise(index, 91) * Math.PI * 2.0));
        }
        if (defVortexStrength != 0.0) {
            // 枢轴必须是这一批的生成中心（spawnCenter*），不能用五参版那份「粒子自己脚下」：
            // vortexAngleStep 先算「到轴的垂直距离 rlen」，绕自己转时 rlen≈0 直接返回 0 ——
            // 手感上就是「先设涡流再铺点，铺出来的粒子一动不动」，而且不报错。
            // 用生成中心才对得上指令层 applyVortexAround 的语义（轴过整团中心，整团一起卷）。
            p.setVortex(defVortexAxisX, defVortexAxisY, defVortexAxisZ,
                    defVortexStrength, defVortexRadius,
                    spawnCenterX, spawnCenterY, spawnCenterZ);
        }
        if (defAttractStrength != 0.0) {
            p.setAttractor(spawnCenterX, spawnCenterY, spawnCenterZ, defAttractStrength, attractorCapture);
        }
        TextureAtlasSprite tex = sprite();
        if (tex != null) {
            p.setUv(tex.getU0(), tex.getU1(), tex.getV0(), tex.getV1());
        } else {
            p.setUv(0.0f, 1.0f, 0.0f, 1.0f);
        }
        // 26.x 里这步由 ParticleGroup 自动完成（ParticleEngine.add 会按 render type 找组），
        // 1.21.4 没有那套映射，组是我们自己持有的 —— 不在这里登记，group list / 颗数 /
        // 着色 / 清空这些按组工作的命令就全都看不见粒子。
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null) {
            group = EngineParticleGroup.instance();
        }
        group.add(p);
        return p;
    }

    /**
     * 屏幕平面的一组正交基：u 向右、v 向上，都垂直于视线。
     *
     * <p>叉积顺序是 {@code look × 世界上方}，不是 {@code 世界上方 × look}。写反会把
     * 整个屏幕平面转 180°：{@code look=(0,0,-1)} 时前者给 {@code (1,0,0)}，后者给 {@code (-1,0,0)}。
     * 中心对称的圆形看不出差别，但心形会上下颠倒、三角形的尖会朝左 —— 2026-11-22 实机截图确认过。
     */
    // 平面图形的朝向：默认「生成时正对玩家视线」，也可以钉一个固定方向。
    // 只影响**之后生成**的平面图形 —— 位置在生成时就烤进 (半径, 相位) 了，
    // 已经在场的粒子不会自己转过来（要变就重新 spawn）。
    private static boolean orientFixed = false;
    private static double orientX = 0.0;
    private static double orientY = 0.0;
    private static double orientZ = 1.0;

    /**
     * 钉住平面图形的朝向。{@code (0,0,0)} 或不调用 = 跟随玩家视线（默认）。
     * 参数是**法线**：{@code (0,1,0)} 让心形平躺在地上（俯视读），{@code (0,0,1)} 面朝世界 +Z。
     */
    public static void setOrient(double x, double y, double z) {
        double len = Math.sqrt(x * x + y * y + z * z);
        if (len < 1.0E-9) {
            orientFixed = false;
            return;
        }
        orientFixed = true;
        orientX = x / len;
        orientY = y / len;
        orientZ = z / len;
    }

    public static void clearOrient() {
        orientFixed = false;
    }

    public static boolean orientFixed() {
        return orientFixed;
    }

    public static double[] orientAxis() {
        return new double[]{orientX, orientY, orientZ};
    }

    private static double[] facingBasis() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        net.minecraft.world.phys.Vec3 worldUp = new net.minecraft.world.phys.Vec3(0.0, 1.0, 0.0);
        net.minecraft.world.phys.Vec3 normal;
        if (orientFixed) {
            // 固定朝向：法线就是用户给的向量（+Z 就是「面朝世界 +Z 看过去」）
            normal = new net.minecraft.world.phys.Vec3(orientX, orientY, orientZ);
        } else if (mc.player == null) {
            return new double[]{1.0, 0.0, 0.0, 0.0, 1.0, 0.0};
        } else {
            // 默认：正对玩家视线。法线 = 视线反向（从形状指向玩家）
            normal = mc.player.getLookAngle().scale(-1.0);
        }
        if (normal.lengthSqr() < 1.0E-9) {
            normal = new net.minecraft.world.phys.Vec3(0.0, 0.0, 1.0);
        }
        normal = normal.normalize();
        net.minecraft.world.phys.Vec3 right = worldUp.cross(normal);
        if (right.lengthSqr() < 1.0E-6) {
            // 法线正好竖直时 up×n 退化成零向量：换一个参考方向，平面仍然立得住
            right = new net.minecraft.world.phys.Vec3(1.0, 0.0, 0.0).cross(normal);
            if (right.lengthSqr() < 1.0E-6) {
                right = new net.minecraft.world.phys.Vec3(0.0, 0.0, 1.0).cross(normal);
            }
        }
        right = right.normalize();
        net.minecraft.world.phys.Vec3 up = normal.cross(right).normalize();
        return new double[]{right.x, right.y, right.z, up.x, up.y, up.z};
    }

    /** 四段均匀分布之和减二，近似标准正态。省一个 Random，也保证同一个 i 每次生成一致。 */
    private static double gauss(int i, int salt) {
        return (noise(i, salt) + noise(i, salt + 1) + noise(i, salt + 2) + noise(i, salt + 3)) - 2.0;
    }

    /**
     * 环带：一圈粒子绕同一根轴公转，半径与高度各自加一点厚度。
     *
     * <p><b>角速度必须完全一致</b>。这里原本给每颗乘了 0.85~1.15 的随机倍率，理由是
     * 「同速转起来像刚体，加点差异才活」—— 那是错的：倍率差异会让相位随时间线性拉开，
     * 0.02 弧度/tick 的转速只要二十几秒，整圈就被抹成一个均匀盘面，与网页版对不上
     * （网页版整圈同速）。要「活」应该加在半径、厚度、明暗上，不能加在角速度上。
     */
    public static int spawnRing(ClientLevel level, Vec3 center, double radius, int count, int mode,
                                double sizeScale, int lightMode, double speed) {
        // 记下这一批的生成中心：默认引力以它为心（吸向形状中心，不是世界原点）。
        spawnCenterX = center.x;
        spawnCenterY = center.y;
        spawnCenterZ = center.z;
        int n = Math.max(1, count);
        // 环带做成「正对镜头」的竖直圆环：水平环从地面平视过去是侧着的一条线，什么都看不出。
        // u = 视线×世界上方（屏幕右），v = u×视线（屏幕上），两者张开的就是屏幕平面。
        double[] basis = facingBasis();
        for (int i = 0; i < n; i++) {
            double base = (double) i / n;
            double angle = base * Math.PI * 2.0 + (noise(i, 11) - 0.5) * 0.06;
            double r = radius * (1.0 + (noise(i, 12) - 0.5) * 0.10);
            double height = (noise(i, 13) - 0.5) * radius * 0.14;
            EngineParticle p = create(level, center.x, center.y, center.z, mode, sizeScale, lightMode, i);
            p.setColor(rampColor((float) base + (noise(i, 14) - 0.5f) * 0.05f, 0.95f, 0.10f));
            p.setSpinBasis(basis[0], basis[1], basis[2], basis[3], basis[4], basis[5]);
            p.setSpin(center.x, center.y, center.z, r, angle, speed, height);
            p.setBreathe(breatheAmplitude, BREATHE_SPEED);
            p.setPulse(pulseAmplitude, pulseSpeed, pulsePhaseFor(angle));
            Minecraft.getInstance().particleEngine.add(p);
        }
        return n;
    }

    /**
     * 螺旋：一条或多条绕轴上升的臂，半径随圈数张开。
     *
     * <p>用「半径 + 角度 + 高度」三件事描述一颗，转起来就是一条绕轴旋进的带子；
     * 每颗的公转角速度相同，所以整条臂保持形状，不会自己绞在一起。
     */
    public static int spawnSpiral(ClientLevel level, Vec3 center, double radius, int count, int arms,
                                  int turns, int mode, double sizeScale, int lightMode, double speed) {
        // 记下这一批的生成中心：默认引力以它为心（吸向形状中心，不是世界原点）。
        spawnCenterX = center.x;
        spawnCenterY = center.y;
        spawnCenterZ = center.z;
        int n = Math.max(1, count);
        int armCount = Math.max(1, arms);
        for (int i = 0; i < n; i++) {
            double t = n == 1 ? 0.0 : (double) i / (n - 1);
            int arm = i % armCount;
            double angle = t * turns * Math.PI * 2.0 + arm * (Math.PI * 2.0 / armCount)
                    + (noise(i, 21) - 0.5) * 0.05;
            // 半径只轻微外扩（0.42R→0.72R）：第一版从 0.10R 长到 1.00R，投影出来是个实心圆锥，
            // 看着像"叠了一圈圈环"，没有螺旋的斜线感。
            double r = radius * (0.42 + 0.30 * t) * (1.0 + (noise(i, 22) - 0.5) * 0.05);
            double height = (t - 0.5) * radius * 1.7 + (noise(i, 23) - 0.5) * radius * 0.03;
            EngineParticle p = create(level, center.x, center.y, center.z, mode, sizeScale, lightMode, i);
            p.setColor(rampColor((float) t + (noise(i, 24) - 0.5f) * 0.05f, 0.95f, 0.10f));
            // 差速旋臂：每条臂自己的角速度不同（第一条 1.0 倍，后面每条快 18%）。
            // 同速的话整条螺旋是刚体，转起来像一张贴图在转；差速才会让臂与臂之间慢慢错开。
            double armSpeed = speed * (1.0 + 0.18 * arm);
            p.setSpin(center.x, center.y, center.z, r, angle, armSpeed, height);
            p.setBreathe(breatheAmplitude, BREATHE_SPEED);
            applySpinAxis(p);
            p.setPulse(pulseAmplitude, pulseSpeed, pulsePhaseFor(angle));
            Minecraft.getInstance().particleEngine.add(p);
        }
        return n;
    }

    /**
     * 星云：三维高斯散布的云团，内圈转得快、外圈慢（差速旋转）。
     *
     * <p>差速是关键 —— 同速旋转看着像一张贴图在转；差速会让云团逐层错开，
     * 才有一点"星云"该有的剪切感。速度差很小（内圈约 1.6 倍），久了也不会散架。
     */
    public static int spawnNebula(ClientLevel level, Vec3 center, double radius, int count, int mode,
                                  double sizeScale, int lightMode, double speed) {
        // 记下这一批的生成中心：默认引力以它为心（吸向形状中心，不是世界原点）。
        spawnCenterX = center.x;
        spawnCenterY = center.y;
        spawnCenterZ = center.z;
        int n = Math.max(1, count);
        for (int i = 0; i < n; i++) {
            double rr = Math.abs(gauss(i, 31)) * radius * 0.66;
            rr = Math.min(rr, radius * 1.00);
            double height = gauss(i, 41) * radius * 0.34;
            double angle = noise(i, 51) * Math.PI * 2.0;
            double fraction = rr / Math.max(0.001, radius);
            double localSpeed = speed * (1.6 - 1.2 * fraction);
            EngineParticle p = create(level, center.x, center.y, center.z, mode, sizeScale, lightMode, i);
            // 中心亮、外缘淡：没有这个梯度时整团是一块均匀的亮斑，看着像一坨而不是星云
            float alpha = 0.30f + 0.65f * (1.0f - (float) fraction);
            p.setColor(rampColor((float) fraction * 0.85f + (noise(i, 61) - 0.5f) * 0.10f, alpha, 0.10f));
            p.setSpin(center.x, center.y, center.z, rr, angle, localSpeed, height);
            p.setBreathe(breatheAmplitude, BREATHE_SPEED);
            applySpinAxis(p);
            p.setPulse(pulseAmplitude, pulseSpeed, pulsePhaseFor(angle));
            Minecraft.getInstance().particleEngine.add(p);
        }
        return n;
    }

    /**
     * 心形：经典心形曲线（x=16sin³t, y=13cos t−5cos2t−2cos3t−cos4t）铺在屏幕平面上。
     *
     * <p>铺法不是只画轮廓 —— 纯轮廓在粒子数量少时像虚线。这里按 sqrt 分布在面内取样，
     * 越靠外越密：中心留一点空，边缘成为一条实的亮带，才读得出"心"。
     * 位置存成 (半径, 相位) 交给 setSpin，所以这个形状也能整体旋转，和环带共用一套运动。
     */
    public static int spawnHeart(ClientLevel level, Vec3 center, double radius, int count, int mode,
                                 double sizeScale, int lightMode, double speed) {
        // 记下这一批的生成中心：默认引力以它为心（吸向形状中心，不是世界原点）。
        spawnCenterX = center.x;
        spawnCenterY = center.y;
        spawnCenterZ = center.z;
        int n = Math.max(1, count);
        double[] b = facingBasis();
        // 第一遍：点集的局部重心。心形的原点在顶部凹口，绕原点转时整颗会被"甩着走"
        // （实测 12 秒里包围盒中心漂了 2.7 格）—— 自转中心必须落在重心上。
        double meanX = 0.0;
        double meanY = 0.0;
        for (int i = 0; i < n; i++) {
            double[] lp = heartLocal(i, radius);
            meanX += lp[0];
            meanY += lp[1];
        }
        meanX /= n;
        meanY /= n;
        double spinX = center.x + b[0] * meanX + b[3] * meanY;
        double spinY = center.y + b[1] * meanX + b[4] * meanY;
        double spinZ = center.z + b[2] * meanX + b[5] * meanY;
        for (int i = 0; i < n; i++) {
            double[] lp = heartLocal(i, radius);
            double lx = lp[0] - meanX;
            double ly = lp[1] - meanY;
            double s = (i % 100 < 75)
                    ? 0.97 + 0.03 * noise(i, 72)
                    : 0.45 + 0.50 * Math.sqrt(noise(i, 72));
            double rr = Math.hypot(lx, ly) * (1.0 + (noise(i, 73) - 0.5) * 0.03);
            double angle = Math.atan2(ly, lx);
            EngineParticle p = create(level, center.x, center.y, center.z, mode, sizeScale, lightMode, i);
            p.setColor(dim(rampColor((float) s * 0.9f + (noise(i, 74) - 0.5f) * 0.08f, 0.95f, 0.10f),
                    0.80f + 0.40f * noise(i, 75)));
            p.setSpinBasis(b[0], b[1], b[2], b[3], b[4], b[5]);
            p.setSpin(spinX, spinY, spinZ, rr, angle, speed, 0.0);
            p.setBreathe(breatheAmplitude, BREATHE_SPEED);
            p.setPulse(pulseAmplitude, pulseSpeed, pulsePhaseFor(angle));
            Minecraft.getInstance().particleEngine.add(p);
        }
        return n;
    }


    /**
     * 星形：{@code points} 角星铺在屏幕平面上，外顶点到内顶点之间按直线插值。
     *
     * <p>内顶点取外顶点的 0.42 倍 —— 这是五角星的标准比例；改大就变成"齿轮"，改小变成"炸开的刺"。
     * 和心形一样，位置存成 (半径, 相位)，所以能整体旋转。
     */
    /**
     * 心形第 {@code i} 颗的局部坐标（未加抖动）。抽成函数是因为要跑两遍：
     * 第一遍算点集重心当自转中心，第二遍才铺点 —— 两遍必须算出同一个点。
     */
    // 包私有（不是 private）：面板缩略图 ShapeSketch 与真正生成共用同一份取点代码，
    // 两份各自实现迟早会漂 —— 缩略图画的心形和铺出来的心形不一样是最难发现的那种错。
    static double[] heartLocal(int i, double radius) {
        double t = noise(i, 71) * Math.PI * 2.0;
        double st = Math.sin(t);
        double hx = 16.0 * st * st * st;
        double hy = 13.0 * Math.cos(t) - 5.0 * Math.cos(2.0 * t)
                - 2.0 * Math.cos(3.0 * t) - Math.cos(4.0 * t);
        // 曲线 x∈[-16,16]、y∈[-17,12]；归一化后再把重心挪到 0（不然心尖沉在下面）
        double nx = hx / 16.0;
        double ny = (hy + 2.4) / 16.0;
        // 七成五压轮廓、两成五铺面内，且面内那部分往边缘挤（sqrt 偏大）
        double s = (i % 100 < 75)
                ? 0.97 + 0.03 * noise(i, 72)
                : 0.45 + 0.50 * Math.sqrt(noise(i, 72));
        // 以**重心**为中心做径向填充，不是以原点（原点落在心形顶部凹口上）
        double cxN = 0.0;
        double cyN = -0.22;
        return new double[]{
                (cxN + (nx - cxN) * s) * radius,
                (cyN + (ny - cyN) * s) * radius};
    }

    /** 星形第 {@code i} 颗的局部坐标与轮廓半径比。与心形同理：要先算一遍重心。 */
    // 同上：包私有，供面板缩略图复用。
    static double[] starLocal(int i, int n, int k, double radius) {
        double s2 = Math.PI * 2.0 / k;
        double h = s2 / 2.0;
        double inner = 0.30;
        double pick = noise(i, 81) * 2.0 * k;
        int edgeIdx = (int) pick;
        if (edgeIdx >= 2 * k) {
            edgeIdx = 2 * k - 1;
        }
        double u = pick - edgeIdx;
        boolean outwardFirst = edgeIdx % 2 == 0;
        double a1 = (edgeIdx / 2) * s2 + (outwardFirst ? 0.0 : h);
        double a2 = a1 + h;
        double r1 = outwardFirst ? 1.0 : inner;
        double r2 = outwardFirst ? inner : 1.0;
        double bx = r1 * Math.cos(a1) + u * (r2 * Math.cos(a2) - r1 * Math.cos(a1));
        double by = r1 * Math.sin(a1) + u * (r2 * Math.sin(a2) - r1 * Math.sin(a1));
        double fill = (i % 10 < 7)
                ? 0.92 + 0.08 * noise(i, 85)
                : 0.55 + 0.45 * Math.sqrt(noise(i, 82));
        return new double[]{radius * bx * fill, radius * by * fill, Math.hypot(bx, by)};
    }

    public static int spawnStar(ClientLevel level, Vec3 center, double radius, int count, int points, int mode,
                                double sizeScale, int lightMode, double speed) {
        // 记下这一批的生成中心：默认引力以它为心（吸向形状中心，不是世界原点）。
        spawnCenterX = center.x;
        spawnCenterY = center.y;
        spawnCenterZ = center.z;
        int n = Math.max(1, count);
        int k = Math.max(3, points);
        double[] b = facingBasis();
        // 与心形同一套：先算重心，自转绕重心，避免五角星绕原点甩动。
        double meanX = 0.0;
        double meanY = 0.0;
        for (int i = 0; i < n; i++) {
            double[] lp = starLocal(i, n, k, radius);
            meanX += lp[0];
            meanY += lp[1];
        }
        meanX /= n;
        meanY /= n;
        double spinX = center.x + b[0] * meanX + b[3] * meanY;
        double spinY = center.y + b[1] * meanX + b[4] * meanY;
        double spinZ = center.z + b[2] * meanX + b[5] * meanY;
        for (int i = 0; i < n; i++) {
            double[] lp = starLocal(i, n, k, radius);
            double lx = lp[0] - meanX;
            double ly = lp[1] - meanY;
            double a = Math.atan2(ly, lx);
            double rr = Math.hypot(lx, ly);
            EngineParticle p = create(level, center.x, center.y, center.z, mode, sizeScale, lightMode, i);
            p.setColor(dim(rampColor((float) (1.0 - lp[2]), 0.95f, 0.10f),
                    0.82f + 0.36f * noise(i, 83)));
            p.setSpinBasis(b[0], b[1], b[2], b[3], b[4], b[5]);
            p.setSpin(spinX, spinY, spinZ, rr * (1.0 + (noise(i, 84) - 0.5) * 0.03), a, speed, 0.0);
            p.setBreathe(breatheAmplitude, BREATHE_SPEED);
            p.setPulse(pulseAmplitude, pulseSpeed, pulsePhaseFor(a));
            Minecraft.getInstance().particleEngine.add(p);
        }
        return n;
    }

    /** 一只蝴蝶的粒子数。低于 60 颗时翅膀只剩一圈点，高于 200 颗时加法混合糊成一个光团。 */
    public static final int PER_BUTTERFLY = 120;

    /**
     * 蝴蝶第 {@code i} 颗的局部坐标。
     *
     * <p><b>不画一半再镜像</b>：扇形直接铺整只，左右由 {@code side} 取符号。镜像看着省事，
     * 但中轴那一列会被两半各写一次、密度翻倍，翼根还会留一条接缝；而扇形本来就左右对称，
     * 根本不需要第二个坐标系。
     *
     * <p>坐标以<b>半展长</b>为单位：{@code out[0]} 是展向 [-1,1]（1 = 翼尖），
     * {@code out[1]} 是前后（负 = 头）。所以整只的外接盒是 2×1.52，喂给拍翅变换时
     * 只要乘上实际半展长就够。
     *
     * <p>包私有：面板缩略图 {@link ShapeSketch} 与真正生成共用这一份取点 —— 缩略图和铺出来
     * 不一样是最难发现的那类错（心形/星形当初就是为这个抽出来的）。
     *
     * @param out 至少 4 个元素：{@code [0]} 展向、{@code [1]} 前后、{@code [2]} 类别
     *            （0 翅膀 / 1 身体 / 2 触角）、{@code [3]} 翅膀的外缘距离 [0,1]
     */
    static void butterflyPoint(int i, int n, double[] out) {
        double pick = noise(i, 61);
        if (pick < 0.78) {
            // 翅膀：六成前翅、四成后翅，左右各一半。
            boolean fore = noise(i, 62) < 0.60;
            int side = noise(i, 63) < 0.5 ? -1 : 1;
            double t = noise(i, 64);
            // s 取 sqrt：往外缘挤，轮廓才清楚。均匀分布会在翅根堆成一团、外缘却是虚线。
            double s = Math.sqrt(noise(i, 65));
            double ex;
            double ey;
            if (fore) {
                if (t < 0.5) {
                    double u = t * 2.0;
                    ex = quad(0.42, 0.86, 1.00, u);
                    ey = quad(-0.72, -0.76, -0.42, u);
                } else {
                    double u = (t - 0.5) * 2.0;
                    ex = quad(1.00, 0.92, 0.52, u);
                    ey = quad(-0.42, 0.06, 0.20, u);
                }
            } else if (t < 0.55) {
                double u = t / 0.55;
                ex = quad(0.10, 0.66, 0.74, u);
                ey = quad(0.10, 0.34, 0.44, u);
            } else {
                double u = (t - 0.55) / 0.45;
                ex = quad(0.74, 0.66, 0.34, u);
                ey = quad(0.44, 0.76, 0.62, u);
            }
            double rx = fore ? 0.12 : 0.10;
            double ry = fore ? -0.05 : 0.12;
            double w = rx + (ex - rx) * s + (noise(i, 66) - 0.5) * 0.035;
            double v = ry + (ey - ry) * s + (noise(i, 67) - 0.5) * 0.035;
            out[0] = side * w;
            out[1] = v;
            out[2] = 0.0;
            out[3] = s;
        } else if (pick < 0.90) {
            // 身体：沿中轴一条纺锤形，中间粗、两头细。
            double u = noise(i, 68);
            double thick = 0.016 + 0.040 * Math.sin(Math.PI * u);
            out[0] = (noise(i, 69) - 0.5) * 2.0 * thick;
            out[1] = -0.52 + u * 1.04;
            out[2] = 1.0;
            out[3] = 0.0;
        } else {
            // 触角：从头部往前外分叉。
            int side = noise(i, 70) < 0.5 ? -1 : 1;
            double u = noise(i, 71);
            out[0] = side * (0.02 + 0.20 * u);
            out[1] = -0.56 - 0.34 * u;
            out[2] = 2.0;
            out[3] = 0.0;
        }
    }

    /** 二次贝塞尔的一维展开。轮廓只用到它，另起一个名字是为了不和 {@link #lerp} 混。 */
    private static double quad(double a, double b, double c, double t) {
        double u = 1.0 - t;
        return u * u * a + 2.0 * u * t * b + t * t * c;
    }

    /**
     * 一只蝴蝶：在 {@code span} 格的盒子里飞，半展长 {@code wingSpan} 格。
     */
    public static int spawnButterfly(ClientLevel level, Vec3 center, double span, double wingSpan,
                                     int mode, double sizeScale, int lightMode) {
        return spawnButterflies(level, center, span, 1, wingSpan, mode, sizeScale, lightMode);
    }

    /**
     * 一群蝴蝶：{@code flocks} 只，各自在 {@code span} 格的盒子里独立飞。
     *
     * <p>每只的飞行都是三条<b>不可公约频率</b>的 Lissajous 叠加 —— 永不重复，但处处平滑，
     * 而且天然被限制在盒子里。换成逐帧随机游走会急停急转、还会撞出去，看起来像被风吹的纸片。
     *
     * <p>每只的相位/频率/拍翅速度都由 {@link #noise} 按只号确定，所以同一批每次生成长得一样
     * （调参时可比），但彼此完全不同步 —— 群飞的「乱」正是靠这个来的，不是靠随机种子。
     *
     * @param span    飞行区域半尺寸（格），竖直方向只用它的 55%
     * @param wingSpan 每只的半展长（格）
     */
    public static int spawnButterflies(ClientLevel level, Vec3 center, double span, int flocks,
                                       double wingSpan, int mode, double sizeScale, int lightMode) {
        // 记下这一批的生成中心：默认引力以它为心（吸向整群的飞区中心，不是某一颗）。
        spawnCenterX = center.x;
        spawnCenterY = center.y;
        spawnCenterZ = center.z;
        int n = Math.max(1, flocks);
        double areaSpan = Math.max(0.5, span);
        double half = Math.max(0.02, wingSpan);
        double[] pt = new double[4];
        int spawned = 0;
        for (int b = 0; b < n; b++) {
            double phX = noise(b, 101) * Math.PI * 2.0;
            double phY = noise(b, 102) * Math.PI * 2.0;
            double phZ = noise(b, 103) * Math.PI * 2.0;
            // 频率各自落在 0.3~1.2 的实数区间里，彼此不可公约 —— 三条整数频率会周期闭合，
            // 一群蝴蝶飞着飞着会整体回到出发点，那一下看得出是程序。
            double fX = 0.52 + 0.46 * noise(b, 104);
            double fY = 0.31 + 0.55 * noise(b, 105);
            double fZ = 0.47 + 0.71 * noise(b, 106);
            // 线速度 1.2~2.0 格/秒。装饰用途只要求看得出在飘，太快就成了横冲的飞蛾。
            double speed = 1.2 + 0.8 * noise(b, 107);
            // 拍翅 2.6~3.8 Hz。真实的 8~10 Hz 在 20 tick/秒下会变成抖动噪点，
            // 每几帧才动一次 —— 这里要的是「看得出在扇」，不是「接近真实」。
            double flapSpeed = Math.PI * 2.0 * (1.8 + 0.7 * noise(b, 108));
            double flapPhase = noise(b, 109) * Math.PI * 2.0;
            for (int i = 0; i < PER_BUTTERFLY; i++) {
                // 加 b*977 让每只的取点错开：同一个 i 序列铺 100 只就是 100 个一模一样的复制品。
                butterflyPoint(i + b * 977, PER_BUTTERFLY, pt);
                EngineParticle p = create(level, center.x, center.y, center.z, mode, sizeScale, lightMode, spawned);
                int argb;
                if (pt[2] < 0.5) {
                    // 翅膀：越靠翼尖越暖越亮，翅根留一点暗色当阴影，轮廓才立得住。
                    argb = warmRamp(0.24f + 0.52f * (float) pt[3], 0.94f);
                } else if (pt[2] < 1.5) {
                    argb = warmRamp(0.12f + 0.18f * noise(spawned, 72), 0.96f);
                } else {
                    argb = warmRamp(0.30f, 0.85f);
                }
                p.setColor(dim(argb, 0.78f + 0.44f * noise(spawned, 73)));
                // 亮度增益逐颗抬：warmRamp 末尾按 targetLuminance 归一化，颜色本身已经封顶，
                // 想在暗处也读成"在发光的虫"只能靠 colorGain 把通道顶到 1 以上。
                // 范围压在 1.3~1.6：再高就整只泛白，翅脉的暖色会被洗掉。
                p.setColorGain(1.30f + 0.30f * noise(spawned, 74));
                // 蝴蝶单独开三层光晕：核心小而实撑住 bloom，外两层大而淡把边界化开。
                // 全局 glowLayers 是给整场粒子用的，装饰蝴蝶不该为了自己把它调高，
                // 所以这层覆盖跟着粒子走（其余造型维持全局值）。
                p.setGlowBoost(3);
                p.setButterfly(center.x, center.y, center.z, areaSpan, speed,
                        phX, phY, phZ, fX, fY, fZ,
                        pt[0], pt[1], half, flapPhase, flapSpeed);
                Minecraft.getInstance().particleEngine.add(p);
                spawned++;
            }
        }
        return spawned;
    }


    /**
     * 展示墙的一项：按名字生成一种效果，参数都调过（半径一致、亮度一致），
     * 摆成一排时观感可比，不会出现"这颗比那颗亮"的错觉。
     *
     * <p>只做分发，位置的摆放交给调用方 —— 展示墙怎么排是布局问题，不是粒子问题。
     */
    public static int spawnGalleryItem(ClientLevel level, Vec3 center, double radius, String kind) {
        return switch (kind) {
            // 球壳的点要小：半径 4.5 上摆几百颗，2.2 倍尺寸时相邻点互相咬合，
            // 读出来是"松果的鳞片"而不是"一颗颗光点"。
            case "shell" -> spawnShell(level, center, radius, 420,
                    MODE_BILLBOARD, 1.15, EngineParticle.LIGHT_FULL);
            case "ring" -> spawnRing(level, center, radius, 700,
                    MODE_BILLBOARD, 2.2, EngineParticle.LIGHT_FULL, spinSpeed);
            case "spiral" -> spawnSpiral(level, center, radius, 800, 2, 3,
                    MODE_BILLBOARD, 2.2, EngineParticle.LIGHT_FULL, spinSpeed);
            // 星云要"细颗粒 + 多"：颗粒大了是撒豆子，颗粒小了、数量上去了才是雾。
            // 半径乘 1.5：spawnNebula 内部用 |gauss|*0.66R 铺点，实际半径只有别人的三分之二，
            // 摆在同一排里会明显小一圈（第一版就是这样，看着像一粒灰）。
            // 星云再大也是"雾"：颗粒数和尺寸一上来，中心就成了一个死白的洞，
            // 该让边缘稀、中心也只是"更密"而不是"更亮"。
            case "nebula" -> spawnNebula(level, center, radius * 1.7, 2600,
                    MODE_BILLBOARD, 2.2 * 0.40, EngineParticle.LIGHT_FULL, spinSpeed);
            // 心形/星形是"线"，点比球壳还小一号，轮廓才不会被点本身糊成一条粗带
            case "heart" -> spawnHeart(level, center, radius, 900,
                    MODE_BILLBOARD, 1.35, EngineParticle.LIGHT_FULL, spinSpeed);
            case "star" -> spawnStar(level, center, radius, 900, 5,
                    MODE_BILLBOARD, 1.35, EngineParticle.LIGHT_FULL, spinSpeed);
            default -> 0;
        };
    }

    /**
     * 图元形状：由「图元 + 份额」拼出来的十种新形状。
     *
     * <p>与 {@code preview/forces.js} 的 {@code SHAPE_DEFS} 一一对应，但**不逐点相同**：
     * 预览器用 {@code mulberry32} 顺序随机流，这里用 {@link #noise(int, int)} 哈希 ——
     * 形状按 {@code i} 铺点、彼此无关，顺序流必须按调用次序才可复现，哈希才能与顺序无关。
     * 两边的统计分布一致。
     *
     * <p>两种组合都在这一层表达：<b>参数化组合</b>（一个图元的参数由另一个给出，如波面 =
     * 网格 × 正弦、圆环 = 大圆 × 小圆）与<b>份额组合</b>（N 颗按比例分给几个图元，
     * 如水晶 = 立方体 60% + 三棱锥 40%）。
     *
     * <p>所有图元统一走 {@link EngineParticle#setSpin}：立体图元给非零 speed 自转，
     * 平面图元给 speed = 0（{@code applySpin} 每 tick 重算但角度不变，等于静止）。
     * 平面图元用 {@link #facingBasis()} 摆成正对镜头的平面；法线方向的厚度丢弃
     * —— 心形/星形也是这么做的，保留厚度会在侧视时露出一条纸片边。
     */
    public static int spawnPrim(ClientLevel level, Vec3 center, double radius, int count, String kind,
                                int mode, double sizeScale, int lightMode) {
        // 记下这一批的生成中心：默认引力以它为心（吸向形状中心，不是世界原点）。
        spawnCenterX = center.x;
        spawnCenterY = center.y;
        spawnCenterZ = center.z;
        PrimDef def = PRIM_SHAPES.get(kind);
        if (def == null) {
            return 0;
        }
        int n = Math.max(1, count);
        int baseSalt = PRIM_SALTS.getOrDefault(kind, 300);
        boolean screen = AXIS_SCREEN.equals(def.axis());
        double[] basis = screen ? facingBasis() : null;
        float ratio = PRIM_SIZE_RATIO.getOrDefault(kind, 1.0f);
        double[] pt = new double[3];
        int start = 0;
        for (int s = 0; s < def.prims().length; s++) {
            String id = def.prims()[s];
            int end = (s == def.prims().length - 1)
                    ? n
                    : Math.min(n, start + (int) Math.round(def.shares()[s] * n));
            int m = end - start;
            for (int j = 0; j < m; j++) {
                int i = start + j;
                double polar = EnginePrims.prim(id, j, m, radius, baseSalt + s * 7, pt);
                double rr;
                double angle;
                double height;
                if (screen) {
                    // 平面图元：坐标落到屏幕平面的 (u, v) 上，法线方向的厚度丢弃
                    rr = Math.hypot(pt[0], pt[1]);
                    angle = Math.atan2(pt[1], pt[0]);
                    height = 0.0;
                } else {
                    // 立体图元：绕世界 Y 轴的圆柱坐标，(r, θ, y) 能完整表达任意点
                    rr = Math.hypot(pt[0], pt[2]);
                    angle = Math.atan2(pt[2], pt[0]);
                    height = pt[1];
                }
                EngineParticle p = create(level, center.x, center.y, center.z, mode, sizeScale, lightMode, i);
                p.setSize(0.062f * (float) sizeScale * ratio);
                p.setColor(dim(rampColor((float) Math.max(0.0, Math.min(1.0, polar)), 0.95f, 0.10f),
                        0.82f + 0.36f * noise(i, baseSalt + 90)));
                if (basis != null) {
                    p.setSpinBasis(basis[0], basis[1], basis[2], basis[3], basis[4], basis[5]);
                }
                EnginePrims.Poly4d poly = EnginePrims.poly4d(id);
                if (poly != null) {
                    // 四维形状：位置由每 tick 的投影决定，**不能**再走 setSpin ——
                    // applySpin() 会每 tick 覆写 base，把 apply4d() 的结果冲掉，
                    // 表现是「形状一动不动」。
                    p.set4d(poly, (double) j / m, EnginePrims.jitter4d(j, baseSalt + s * 7),
                            center.x, center.y, center.z, radius);
                } else {
                    // 每颗粒子拿同一个 spinSpeed，**不能再加逐颗抖动**：
                    // 立方体/多面体的棱上粒子各有各的角速度，转几十圈之后每颗都错开几十度，
                    // 棱就被拉成一片均匀的环带 —— 实测先开自转再生成，包围盒从 13.87 卡在
                    // 19.4 再也不回落（刚体转动时它应该在 13.87~19.6 之间来回）。这正是
                    // 「加入了自转再生成，粒子均匀撒在自转面上」的成因；先生成再调自转
                    // 走的是 applySpinSpeed（整组统一），所以那条路是正常的。
                    p.setSpin(center.x, center.y, center.z, rr, angle, spinSpeed, height);
                    if (basis == null) {
                        applySpinAxis(p);   // 平面图元（basis != null）自带朝向基，不参与世界轴
                    }
                }
                p.setBreathe(breatheAmplitude, BREATHE_SPEED);
                p.setPulse(pulseAmplitude, pulseSpeed, pulsePhaseFor(angle));
                Minecraft.getInstance().particleEngine.add(p);
            }
            start = end;
        }
        return n;
    }

    /**
     * 把一张位图铺成引擎粒子（{@code engine image} / {@code engine text}）。
     *
     * <p>与老通道的 {@code ParticleRunner.spawnImage} 是同一套展开规则（逐像素、跳过全透明、
     * 按 dpb 换算间距），区别在落点：那边表达式就是位置，这边把每个像素直接算成世界坐标 ——
     * 引擎粒子没有「表达式即位置」这一层，位置必须一次算准。
     *
     * <p><b>为什么用 facingBasis 而不是固定 Z 平面</b>：图是给人看的，得立在镜头前面；
     * 固定 Z 平面一转视角就成一条线（同一个坑在 {@code spawnRing} 上踩过）。
     * 图像素坐标投到镜头的右/上基上，再折回「绕世界 Y 的圆柱坐标 + 高度」，
     * 因为 {@link EngineParticle} 的形状层就是这么存的。
     */
    public static int spawnImage(ClientLevel level, Vec3 center, java.awt.image.BufferedImage image,
                                 double spacing, int maxCount, int mode, double sizeScale, int lightMode) {
        return spawnImage(level, center, image, spacing, maxCount, mode, sizeScale, lightMode, 0.0, 0);
    }

    /**
     * 铺一张图。{@code rotateDeg} 是在图所在平面里转（不是换平面，换平面用 orient）；
     * {@code flip} 0 不翻 / 1 左右翻 / 2 上下翻 —— 与老通道 image 的 flip 同义。
     */
    public static int spawnImage(ClientLevel level, Vec3 center, java.awt.image.BufferedImage image,
                                 double spacing, int maxCount, int mode, double sizeScale, int lightMode,
                                 double rotateDeg, int flip) {
        return spawnImageCollect(level, center, image, spacing, maxCount, mode, sizeScale, lightMode,
                rotateDeg, flip, null);
    }

    /**
     * 与 {@link #spawnImage} 同一套展开规则，只是顺手把铺出来的粒子按行优先顺序收进 {@code sink}。
     *
     * <p>视频逐帧改色要用句柄：{@code setColor} 改的是已有粒子，重铺一遍等于每帧新建一批 ——
     * 24fps 下粒子数会以万为单位往上叠。所以这里多开一个出口，铺点逻辑本身不复制第二份。
     */
    /**
     * 把一个点云铺成引擎粒子（{@code engine cloud}）。
     *
     * <p>与 {@link #spawnImage} 同源：都走 {@link #create}，所以分组、显示距离、亮度、
     * 表达式、力场默认值全部继承。区别是坐标由文件给，不用先铺到平面上再立起来。
     *
     * <p>自转速度给 0：点云摆的是静止结构，转起来就不是那栋楼了。要动靠 {@code expr}
     * 或力场，和图片那条路一致。
     */
    public static int spawnCloud(ClientLevel level, Vec3 center, CloudUtil.Cloud cloud,
                                 double scale, int maxCount, int mode, double sizeScale, int lightMode) {
        if (cloud == null || cloud.count <= 0) {
            return 0;
        }
        spawnCenterX = center.x;
        spawnCenterY = center.y;
        spawnCenterZ = center.z;
        double offsetX = cloud.centerX();
        double offsetZ = cloud.centerZ();
        // 竖直方向按「中心」而不是「底面」对齐：调用方给的 center 是模型中心，
        // 底面贴地由调用方自己算（不然 20 格高的巨构会整块飘到头顶上）。
        double offsetY = cloud.minY() + cloud.height() * 0.5;
        int n = 0;
        int limit = Math.min(maxCount, cloud.count);
        for (int i = 0; i < limit; i++) {
            double wx = center.x + (cloud.x[i] - offsetX) * scale;
            double wy = center.y + (cloud.y[i] - offsetY) * scale;
            double wz = center.z + (cloud.z[i] - offsetZ) * scale;
            EngineParticle p = create(level, wx, wy, wz, mode, sizeScale, lightMode, n);
            p.setSize(0.062f * (float) sizeScale * cloud.size[i]);
            p.setColor(cloud.argb[i]);
            double rr = Math.hypot(wx - center.x, wz - center.z);
            double angle = Math.atan2(wz - center.z, wx - center.x);
            p.setSpin(center.x, center.y, center.z, rr, angle, 0.0, wy - center.y);
            Minecraft.getInstance().particleEngine.add(p);
            n++;
        }
        return n;
    }

    public static int spawnImageCollect(ClientLevel level, Vec3 center, java.awt.image.BufferedImage image,
                                        double spacing, int maxCount, int mode, double sizeScale, int lightMode,
                                        double rotateDeg, int flip, java.util.List<EngineParticle> sink) {
        if (image == null) {
            return 0;
        }
        spawnCenterX = center.x;
        spawnCenterY = center.y;
        spawnCenterZ = center.z;
        int rows = image.getHeight();
        int cols = image.getWidth();
        double[] basis = facingBasis();
        double halfW = (cols - 1) * 0.5;
        double halfH = (rows - 1) * 0.5;
        int n = 0;
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                int pixel = image.getRGB(col, row);
                if ((pixel >>> 24) == 0) {
                    continue;
                }
                if (n >= maxCount) {
                    return n;
                }
                double u = (col - halfW) * spacing;
                // 图像 row 向下增长、世界 Y 向上，不减这一下整张图是倒的
                double v = -(row - halfH) * spacing;
                if (flip == 1) {
                    u = -u;
                } else if (flip == 2) {
                    v = -v;
                }
                if (rotateDeg != 0.0) {
                    double r = Math.toRadians(rotateDeg);
                    double cs = Math.cos(r);
                    double sn = Math.sin(r);
                    double ru = u * cs - v * sn;
                    double rv = u * sn + v * cs;
                    u = ru;
                    v = rv;
                }
                double wx = center.x + basis[0] * u + basis[3] * v;
                double wy = center.y + basis[1] * u + basis[4] * v;
                double wz = center.z + basis[2] * u + basis[5] * v;
                EngineParticle p = create(level, wx, wy, wz, mode, sizeScale, lightMode, n);
                p.setSize(0.062f * (float) sizeScale);
                // setColor(int) 会顺便把 alpha 与基准色一起写进去，色相/饱和度调整仍然生效
                p.setColor(pixel);
                double rr = Math.hypot(wx - center.x, wz - center.z);
                double angle = Math.atan2(wz - center.z, wx - center.x);
                // 位置固定在像素点上，转给的角速度是 0：整张图不该自己揉动，要动靠表达式或力场
                p.setSpin(center.x, center.y, center.z, rr, angle, 0.0, wy - center.y);
                p.setBreathe(breatheAmplitude, BREATHE_SPEED);
                p.setPulse(pulseAmplitude, pulseSpeed, pulsePhaseFor(angle));
                Minecraft.getInstance().particleEngine.add(p);
                if (sink != null) {
                    sink.add(p);
                }
                n++;
            }
        }
        return n;
    }

    /**
     * 一个图元形状：图元名按份额分给 count 颗，spin 是公转角速度（0 = 不自转）。
     *
     * <p>{@code axis} 决定坐标怎么读回来，与 {@code spin} 是两件事 —— 波面是"世界 XZ 平面但不自转"，
     * 曾经按 {@code spin > 0} 判平面，于是波面的高度被当成"平面上的 v"丢掉，只剩一条正弦线。
     *
     * <ul>
     *   <li>{@link #AXIS_SCREEN}：图元给 (u, v)，靠 {@link #facingBasis()} 摆到正对镜头；</li>
     *   <li>{@link #AXIS_WORLD}：图元给 (x, y, z)，按世界 Y 轴圆柱坐标读回 (半径, 相位, 高度)。</li>
     * </ul>
     */
    private record PrimDef(String[] prims, double[] shares, double spin, String axis) {
    }

    /** 平面图元：图元给 (u, v)，靠 facingBasis 摆到正对镜头。 */
    private static final String AXIS_SCREEN = "screen";

    /** 立体图元：图元给 (x, y, z)，按世界 Y 轴圆柱坐标读回。 */
    private static final String AXIS_WORLD = "world";

    private static final Map<String, PrimDef> PRIM_SHAPES = Map.ofEntries(
            Map.entry("circle", new PrimDef(new String[]{"circle"}, new double[]{1.0}, 0.0, AXIS_SCREEN)),
            Map.entry("triangle", new PrimDef(new String[]{"triangle"}, new double[]{1.0}, 0.0, AXIS_SCREEN)),
            Map.entry("pentagon", new PrimDef(new String[]{"pentagon"}, new double[]{1.0}, 0.0, AXIS_SCREEN)),
            Map.entry("sine", new PrimDef(new String[]{"sine"}, new double[]{1.0}, 0.0, AXIS_SCREEN)),
            Map.entry("cube", new PrimDef(new String[]{"cube"}, new double[]{1.0}, 0.012, AXIS_WORLD)),
            Map.entry("tetra", new PrimDef(new String[]{"tetra"}, new double[]{1.0}, 0.012, AXIS_WORLD)),
            Map.entry("torus", new PrimDef(new String[]{"torus"}, new double[]{1.0}, 0.010, AXIS_WORLD)),
            Map.entry("ball", new PrimDef(new String[]{"ball"}, new double[]{1.0}, 0.008, AXIS_WORLD)),
            Map.entry("wave", new PrimDef(new String[]{"wave"}, new double[]{1.0}, 0.0, AXIS_WORLD)),
            Map.entry("crystal", new PrimDef(new String[]{"cube", "tetra"},
                    new double[]{0.6, 0.4}, 0.012, AXIS_WORLD)),
            Map.entry("heart3d", new PrimDef(new String[]{"heart3d"}, new double[]{1.0}, 0.006, AXIS_WORLD)),
            Map.entry("star3d", new PrimDef(new String[]{"star3d"}, new double[]{1.0}, 0.008, AXIS_WORLD)),
            // 四维形状：自转由 EngineParticles.advance4d() 的全局转角负责，
            // 所以 spin 字段填 0（虽然它本来也没人读，见 PrimDef 的注释）。
            Map.entry("tesseract", new PrimDef(new String[]{"tesseract"}, new double[]{1.0}, 0.0, AXIS_WORLD)),
            Map.entry("cell16", new PrimDef(new String[]{"cell16"}, new double[]{1.0}, 0.0, AXIS_WORLD)),
            Map.entry("cell24", new PrimDef(new String[]{"cell24"}, new double[]{1.0}, 0.0, AXIS_WORLD)));

    /**
     * 每种形状一个基准 salt：共用一条哈希序列的话，十种形状的抖动与厚度会一模一样
     * （几何不同不明显，但份额组合的水晶会看出两半同源）。
     */
    private static final Map<String, Integer> PRIM_SALTS = Map.ofEntries(
            Map.entry("circle", 300), Map.entry("triangle", 310), Map.entry("pentagon", 320),
            Map.entry("sine", 330), Map.entry("cube", 340), Map.entry("tetra", 350),
            Map.entry("torus", 360), Map.entry("ball", 370), Map.entry("wave", 380),
            Map.entry("crystal", 390), Map.entry("heart3d", 400), Map.entry("star3d", 410),
            Map.entry("tesseract", 420), Map.entry("cell16", 430), Map.entry("cell24", 440));

    /**
     * 尺寸相对 0.062 的倍率，与 {@code preview/forces.js} 的 {@code SIZE_BY_KIND}
     * 按同一个基准（0.070）折算。线状图形的点必须更小，否则轮廓被点本身糊成一条粗带。
     */
    private static final Map<String, Float> PRIM_SIZE_RATIO = Map.ofEntries(
            Map.entry("circle", 0.786f), Map.entry("triangle", 0.786f), Map.entry("pentagon", 0.786f),
            Map.entry("sine", 0.714f), Map.entry("cube", 0.714f), Map.entry("tetra", 0.714f),
            Map.entry("torus", 0.643f), Map.entry("ball", 0.857f), Map.entry("wave", 0.786f),
            Map.entry("crystal", 0.714f),
            Map.entry("heart3d", 0.714f), Map.entry("star3d", 0.714f),
            // 四维线框密度更高（24-cell 96 条棱），点再小一点才不糊成实心。
            Map.entry("tesseract", 0.686f), Map.entry("cell16", 0.686f), Map.entry("cell24", 0.600f));

    // ------------------------------------------------------------------ 命名分组

    /** 当前分组：新粒子加入它，力场 / 生命周期 / 清空 / 探针都只作用于它。 */
    private static String currentGroup = "default";

    public static void setCurrentGroup(String name) {
        currentGroup = name == null || name.isBlank() ? "default" : name;
    }

    public static String currentGroup() {
        return currentGroup;
    }

    /** 分组名 → 颗数（按加入顺序）。 */
    public static java.util.Map<String, Integer> groupCounts() {
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null) {
            return java.util.Collections.emptyMap();
        }
        return group.groupCounts();
    }

    /** 分组自愈的原始读数。 */
    public static String groupDiagnostics() {
        return EngineParticleGroup.diagnose();
    }

    /** 清掉一个分组；null = 全部。 */
    public static int clearGroup(String name) {
        EngineParticleGroup group = EngineParticleGroup.current();
        return group == null ? 0 : group.clearGroup(name);
    }

    /**
     * 对「当前分组」的粒子做一件事。
     *
     * <p>所有 apply* / probe / clear 都走这一个入口，分组语义就只需要在一处定义：
     * 指令只影响它自己那一组，别的组不动。以前这里是 <code>group.forEach(...)</code>，
     * 等价于"全场"，展示墙上六个形状共用一个力场时就会互相拖拽。
     */
    private static int forEachCurrent(java.util.function.Consumer<EngineParticle> action) {
        EngineParticleGroup group = EngineParticleGroup.current();
        return group == null ? 0 : group.forEachIn(currentGroup, action);
    }

    /**
     * 调试用：某个分组前 limit 颗的位置与透明度，给 {@code GET /engine} 端点读。
     *
     * <p>老通道有 {@code /dump}，自研引擎这边一直只能看颗数 —— 于是「环带是不是还在一个平面上」
     * 这类问题只能靠截图猜。这里把坐标交出来，判据就能算出来（协方差第三特征值 / 半径离散度）。
     */
    public static java.util.List<String> describeGroup(String name, int limit) {
        java.util.List<String> out = new java.util.ArrayList<>();
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null) {
            out.add("引擎还没初始化。");
            return out;
        }
        int[] alive = {0};
        group.forEachIn(name, p -> {
            alive[0]++;
            if (alive[0] > limit) {
                return;
            }
            // 坐标走 IParticle：Particle 的 x/y/z 是 protected，只有实现类内部能直接读
            // 双重转型：IParticle 是 mixin 补到 Particle 上的，编译期 EngineParticle 没声明实现它
            com.isgk.pc.client.IParticle ip = (com.isgk.pc.client.IParticle) (Object) p;
            // size 是世界半边长，life 是生命周期曲线给它乘的倍率。渲染出来的屏幕上大小
            // 还要再乘 lookSizeMul 与透视 —— 把这三层拆开报，才能分清「重铺后变了」是哪一层变的。
            out.add(String.format(java.util.Locale.ROOT,
                    "pos=(%.3f, %.3f, %.3f) size=%.4f life=%.3f alpha=%.3f",
                    ip.getPosX(), ip.getPosY(), ip.getPosZ(),
                    p.size(), p.lifeScale(), p.lifeAlpha()));
        });
        if (alive[0] == 0) {
            out.add("组 '" + name + "' 里没有活着的引擎粒子。");
        } else {
            out.add("组 '" + name + "' 共有 " + alive[0] + " 颗引擎粒子，显示前 "
                    + Math.min(alive[0], limit) + " 个。");
        }
        return out;
    }

    /** 某个分组现有多少颗（null = 全部）。 */
    public static int countIn(String name) {
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null) {
            return 0;
        }
        return name == null ? group.size() : group.sizeIn(name);
    }

    public static int countManaged() {
        EngineParticleGroup group = EngineParticleGroup.current();
        return group == null ? 0 : group.size();
    }

    /** 当前使用的图集 key，用于实测时确认 UV 到底解析到了哪一张。 */
    public static String spriteKey() {
        sprite();
        return spriteKey;
    }

    /**
     * 解析粒子图集里的 sprite。
     *
     * <p>26.3 的 {@code Minecraft} 已经没有 {@code getTextureAtlas(Identifier)}，只能从
     * {@code getTextureManager()} 取到 {@code AbstractTexture} 再 cast 成 {@link TextureAtlas}。
     * 纹理还没加载完时拿到的不是 atlas，此时返回 missing 的 UV（会画成紫黑格子，
     * 一眼能看出「不是 UV 用错了，是还没准备好」）。
     *
     * <p>粒子图集里纹理的 key 是去掉 {@code textures/particle/} 前缀与 {@code .png} 后缀的名字，
     * 但不同版本有过带/不带 {@code particle/} 前缀的差异，所以两个都试，
     * 用 {@code contents() == missingSprite().contents()} 判断是否真的命中。
     */
    public static TextureAtlasSprite sprite() {
        if (sprite != null) {
            return sprite;
        }
        AbstractTexture texture = Minecraft.getInstance().getTextureManager()
                .getTexture(TextureAtlas.LOCATION_PARTICLES);
        if (!(texture instanceof TextureAtlas atlas)) {
            // 图集还没加载（只可能发生在进世界之前）：返回 null，由 spawnShell 给单位 UV 占位
            spriteKey = "(图集未就绪)";
            return null;
        }
        // 见 EngineSprite.endRodSprite()：1.21.4 没有 missingSprite() getter，用公开的缺失贴图 id 代替。
        TextureAtlasSprite missing = atlas.getSprite(
                net.minecraft.client.renderer.texture.MissingTextureAtlasSprite.getLocation());
        // flash 是粒子图集里唯一一张柔和的圆形光晕（32x32），最适合当通用粒子 ——
        // 其余候选都有各自的形状特征：glow 是十字、spark_0/critical_hit 是 X、generic_0 是 2x2 小方块。
        // 排在后面的只是图集换版本时的兜底。
        for (String key : SPRITE_CANDIDATES) {
            TextureAtlasSprite candidate = atlas.getSprite(ResourceLocation.withDefaultNamespace(key));
            if (candidate.contents() != missing.contents()) {
                sprite = candidate;
                spriteKey = "minecraft:" + key;
                return candidate;
            }
        }
        spriteKey = "missing";
        sprite = missing;
        return missing;
    }

    /**
     * HSV → ARGB，色相 0..1，饱和度与明度都固定 1。
     *
     * <p>为什么用彩虹而不是单一颜色：白色粒子在超平坦的浅灰天空上几乎看不见
     * （第一次验证时截图里只有放大四倍才看得到的白点）。彩虹即能肉眼分辨，
     * 又顺带证明了顶点色是原样输出的。
     */
    /**
     * 三段渐变配色：{@code t=0} 青蓝 → {@code t=0.5} 金橙 → {@code t=1} 品红。
     *
     * <p>用 RGB 插值而不是 HSV 绕圈 —— HSV 的色相环首尾都是红，贴在球面上就是一道接缝，
     * 而那道接缝在球壳正对相机时正好落在画面中央。
     */
    /** 每颗粒子拉到的感知亮度。整颗球要"整齐"，第一件事就是亮度一致。 */
    private static float targetLuminance = 0.80f;

    public static void setTargetLuminance(float value) {
        targetLuminance = Math.max(0.05f, Math.min(4.0f, value));
        // 已经铺出去的粒子颜色是 spawn 时按当时的亮度打包死的，
        // 只改静态字段对它们完全无效（实测 lum 从 80 拉到 100、
        // core>200 反而从 3389 掉到 805 —— 那就是在测噪声）。
        // 这里按当前亮度重设每颗的增益并重打包一次。
        applyLuminance();
    }

    /**
     * 把 {@link #targetLuminance} 应用到场上每一颗粒子（相对各自的基准色）。
     *
     * <p>新生成的粒子在 {@code create()} 里也会拿一次当前增益，所以
     * 「先调 lum 再 spawn」与「先 spawn 再调 lum」结果一致。
     */
    public static int applyLuminance() {
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null) {
            return 0;
        }
        float gain = gain();
        return forEachCurrent(p -> p.setColorGain(gain));
    }

    /**
     * 诊断用：把第一颗粒子实际打包出来的顶点色读回来。
     *
     * <p>顶点色是 8 位归一化的，硬件层面封顶 1.0 —— 亮度增益再大也只能
     * 把三个通道各自推到 255。要知道"调到多少就彻底没反应了"，
     * 只能看真实打包值，不能看命令回显里的百分比。
     */
    /**
     * 生命周期探针：回报这批粒子的 {@code lifeScale()} / {@code lifeAlpha()} 分布。
     *
     * <p>为什么需要它：这两个值只作用在渲染乘子上，包围盒（位置）看不见、截图又被云层
     * 与贴图边缘干扰，所以「曲线到底有没有生效」在游戏里没有可读的证据。这里把渲染
     * 真正取用的那两个数直接报出来，等于给乘子装了一个读数。
     */
    public static String probeLife() {
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null || group.size() == 0) {
            return "空";
        }
        double[] s = {Double.MAX_VALUE, 0.0, -Double.MAX_VALUE};
        double[] a = {Double.MAX_VALUE, 0.0, -Double.MAX_VALUE};
        int n = forEachCurrent(p -> {
            float ls = p.lifeScale();
            float la = p.lifeAlpha();
            s[0] = Math.min(s[0], ls);
            s[1] += ls;
            s[2] = Math.max(s[2], ls);
            a[0] = Math.min(a[0], la);
            a[1] += la;
            a[2] = Math.max(a[2], la);
        });
        if (n == 0) {
            return "空";
        }
        return String.format(
                "生命周期探针 %d 颗：尺寸 min %.4f 均 %.4f max %.4f；alpha min %.4f 均 %.4f max %.4f",
                n, s[0], s[1] / n, s[2], a[0], a[1] / n, a[2]);
    }

    /**
     * 朝向探针：表达式写的逐颗朝向只进渲染四元数，位置、包围盒、颜色都看不出来 ——
     * 「到底转没转」在游戏里没有可读的证据。这里把四元数直接报出来。
     */
    public static String probeOrient() {
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null || group.size() == 0) {
            return "空";
        }
        int[] box = new int[2];   // [0]=n [1]=带表达式朝向的颗数
        float[] first = new float[4];
        boolean[] got = new boolean[1];
        forEachCurrent(p -> {
            box[0]++;
            if (p.hasExprOrient()) {
                box[1]++;
                if (!got[0]) {
                    got[0] = true;
                    first[0] = p.exprOrientX();
                    first[1] = p.exprOrientY();
                    first[2] = p.exprOrientZ();
                    first[3] = p.exprOrientW();
                }
            }
        });
        if (box[1] == 0) {
            return "朝向探针 " + box[0] + " 颗：没有表达式朝向（全按模式给的基）";
        }
        return String.format("朝向探针 %d 颗：%d 颗带表达式朝向；首颗 q=(%.3f, %.3f, %.3f, %.3f)",
                box[0], box[1], first[0], first[1], first[2], first[3]);
    }

    public static String probeColor() {
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group == null || group.size() == 0) {
            return "空";
        }
        int[] box = new int[6];   // [0]=n [1]=全白颗数 [2]=r和 [3]=g和 [4]=b和 [5]=增益×100
        forEachCurrent(p -> {
            int c = p.argb();
            int r = (c >>> 16) & 0xFF;
            int g = (c >>> 8) & 0xFF;
            int b = c & 0xFF;
            box[0]++;
            if (r == 255 && g == 255 && b == 255) {
                box[1]++;
            }
            box[2] += r;
            box[3] += g;
            box[4] += b;
            if (box[5] == 0) {
                box[5] = Math.round(p.colorGain() * 100.0f);
            }
        });
        int n = Math.max(1, box[0]);
        return String.format("n=%d 增益=%.2f 全白 %d (%.0f%%) 均值 r=%d g=%d b=%d",
                box[0], box[5] / 100.0f, box[1], 100.0 * box[1] / n,
                box[2] / n, box[3] / n, box[4] / n);
    }

    /** 当前亮度相对于基准的倍率，spawn 与批量重设共用。 */
    public static float gain() {
        return targetLuminance / BASE_LUMINANCE;
    }

    /**
     * 基准亮度：配色函数在 {@code targetLuminance = 0.80} 时算出来的颜色就是原色。
     *
     * <p>增益相对于它，所以 {@code engine lum 80} 恰好等于 1.0 倍，
     * 不会再叠一次归一化（之前的实现是在 spawn 时把颜色按亮度拉平并夹到 1.0，
     * 结果越调越白、亮的反而变少）。
     */
    private static final float BASE_LUMINANCE = 0.80f;

    public static float targetLuminance() { return targetLuminance; }

    /**
     * 按顺序找第一张存在的粒子图集贴图。
     *
     * <p>{@code glitter_7} 是原版 end_rod 用的那一帧：5×5 的实心方块（alpha 全 255），
     * 亮核占满整张图，泛光能抓到足够的亮源；{@code flash} 则是径向渐变，只有中心
     * 四分之一是全亮的，放大后亮核太小，容易被 bloom 摊平。
     */
    private static String[] SPRITE_CANDIDATES = { "flash", "glitter_7", "glow", "spark_0" };

    /**
     * 暖色系渐变：暖白 → 金 → 橙红，只在球壳上用。
     *
     * <p>球壳是几百颗前后叠在一起的体积，用整条色相环（青→金→品红）时，前后两层一混，
     * 读起来是"一把彩纸"；同一套亮度归一之后再收成暖色，才像"一团光"。
     * 形状类（环带/螺旋/心形/星形）轮廓分明，仍走 {@link #rampColor} 的全色相。
     */
    private static int warmRamp(float t, float alpha) {
        float u = Math.max(0.0f, Math.min(1.0f, t));
        float r;
        float g;
        float b;
        if (u < 0.5f) {
            float w = u * 2.0f;
            r = 1.00f;
            g = lerp(0.96f, 0.80f, w);
            b = lerp(0.88f, 0.26f, w);
        } else {
            float w = (u - 0.5f) * 2.0f;
            r = 1.00f;
            g = lerp(0.80f, 0.48f, w);
            b = lerp(0.26f, 0.16f, w);
        }
        float lum = 0.299f * r + 0.587f * g + 0.114f * b;
        if (lum > 0.01f) {
            float k = targetLuminance / lum;
            r = Math.min(1.0f, r * k);
            g = Math.min(1.0f, g * k);
            b = Math.min(1.0f, b * k);
        }
        int a = Math.round(Math.max(0.0f, Math.min(1.0f, alpha)) * 255.0f);
        return (a << 24)
                | (Math.round(r * 255.0f) << 16)
                | (Math.round(g * 255.0f) << 8)
                | Math.round(b * 255.0f);
    }

    private static int rampColor(float polar, float alpha, float whiten) {
        float t = Math.max(0.0f, Math.min(1.0f, polar));
        float r;
        float g;
        float b;
        if (t < 0.5f) {
            // 青蓝 → 金橙
            float u = t * 2.0f;
            r = lerp(0.16f, 1.00f, u);
            g = lerp(0.78f, 0.66f, u);
            b = lerp(1.00f, 0.10f, u);
        } else {
            // 金橙 → 品红
            float u = (t - 0.5f) * 2.0f;
            r = lerp(1.00f, 1.00f, u);
            g = lerp(0.66f, 0.18f, u);
            b = lerp(0.10f, 0.58f, u);
        }
        // 向白混：颜色越接近白，光影的泛光越容易把它当成发光体。
        // 原版 end_rod 的自发光感不是靠"亮"，是靠 near-white + 全亮光照图 + 小尺寸光点。
        float w = Math.max(0.0f, Math.min(1.0f, whiten));
        r = lerp(r, 1.0f, w);
        g = lerp(g, 1.0f, w);
        b = lerp(b, 1.0f, w);
        // 亮度归一：渐变三色的亮度差很多（品红 0.47、金橙 0.73），
        // 直接按色相铺到球面上，看着就是"有的地方亮有的地方暗、密度不均"。
        // 所以按感知亮度把每颗拉回同一档，整颗球才是均匀的，只留色相差。
        float lum = 0.299f * r + 0.587f * g + 0.114f * b;
        if (lum > 0.01f) {
            float k = targetLuminance / lum;
            r = Math.min(1.0f, r * k);
            g = Math.min(1.0f, g * k);
            b = Math.min(1.0f, b * k);
        }
        int a = Math.round(Math.max(0.0f, Math.min(1.0f, alpha)) * 255.0f);
        return (a << 24)
                | (Math.round(r * 255.0f) << 16)
                | (Math.round(g * 255.0f) << 8)
                | Math.round(b * 255.0f);
    }

    private static float lerp(float from, float to, float t) {
        return from + (to - from) * t;
    }

    /**
     * 由序号算出的确定性伪随机 [0, 1)。同一个 i 每次 spawn 长得一样，方便对比调参。
     *
     * <p>包内可见：{@link EnginePrims} 的图元要靠它取抖动。用哈希而不是顺序随机流，
     * 是因为形状按 {@code i} 铺点、彼此无关，顺序流必须按调用次序才可复现。
     */
    static float noise(int i, int salt) {
        int h = i * 0x9E3779B1 + salt * 0x85EBCA6B;
        h ^= h >>> 15;
        h *= 0x2545F491;
        h ^= h >>> 13;
        return (h & 0xFFFFFF) / (float) 0x1000000;
    }

    private static int hsv(float hue) {
        float h = (hue - (float) Math.floor(hue)) * 6.0f;
        int sector = (int) h;
        float f = h - sector;
        float q = 1.0f - f;
        float t = f;
        float r;
        float g;
        float b;
        switch (sector) {
            case 0 -> { r = 1.0f; g = t; b = 0.0f; }
            case 1 -> { r = q; g = 1.0f; b = 0.0f; }
            case 2 -> { r = 0.0f; g = 1.0f; b = t; }
            case 3 -> { r = 0.0f; g = q; b = 1.0f; }
            case 4 -> { r = t; g = 0.0f; b = 1.0f; }
            default -> { r = 1.0f; g = 0.0f; b = q; }
        }
        return 0xFF000000
                | ((int) (r * 255.0f) << 16)
                | ((int) (g * 255.0f) << 8)
                | (int) (b * 255.0f);
    }
}