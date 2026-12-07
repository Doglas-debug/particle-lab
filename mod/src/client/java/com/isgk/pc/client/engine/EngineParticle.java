package com.isgk.pc.client.engine;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleRenderType;

/**
 * 自研引擎的粒子对象。薄而全：位置 + 朝向模式 + 自转 + 尺寸 + 颜色 + UV + 光照策略，
 * 不接表达式、不做物理 —— P2″ 要验证的是「数据能不能原样喂进原版粒子管线」。
 *
 * <p>{@code getRenderType()} 返回原版的 {@code ParticleRenderType.CUSTOM}，这是整条链的开关：
 * {@code ParticleEngine.add} 把它丢进 {@code particlesToAdd}，下一个 tick 归到 CUSTOM 那个队列，
 * 渲染时走 {@code renderCustomParticles} → 本类的 {@code renderCustom}。
 *
 * <p><b>为什么这些字段不直接加在 {@code SingleQuadParticle} 上</b>：那个类的 {@code quadSize}
 * 是单个 float、{@code FacingCameraMode} 只有两个常量、颜色与光照都有各自的写入口径。
 * 在本类里全部平铺成独立字段，{@link EngineParticleRenderState} 每帧一次性翻译成
 * {@code QuadParticleRenderState.add} 的参数，中间不做任何推断。
 */
public class EngineParticle extends Particle {

    /** 拖影最多保留几段历史位置。比这更长的尾巴在 20 tick 的尺度上已经没有信息量。 */
    public static final int TRAIL_MAX = 4;

    private final double[] trailX = new double[TRAIL_MAX];
    private final double[] trailY = new double[TRAIL_MAX];
    private final double[] trailZ = new double[TRAIL_MAX];
    private int trailCount = 0;

    /**
     * 显示距离（{@code engine range}）：远于 {@link #rangeFar} 的粒子挂起 —— 不推进、不画，
     * 对象留在组里，靠近就接着跑。
     *
     * <p>判定用相机位置到粒子这条直线距离，不套组的包围球：一条 200 格长的粒子带，
     * 用包围球会把整条一起唤醒，而真正该省的是那条带的远端。代价是逐颗一次开方，
     * 与它每 tick 已经在做的运动计算同量级。
     *
     * <p>{@code rangeFar <= 0} 表示不设限 —— 默认值，也就是这个功能不打开时零影响。
     */
    private double rangeNear = 0.0;
    private double rangeFar = 0.0;
    private boolean suspended;
    private float rangeFade = 1.0f;

    /**
     * 是否已经完整走过一 tick。
     *
     * <p>新粒子的位置不是生成时写好的：环带、螺旋、星云这些形状在 {@code applySpin()} 里按
     * 转角和半径现算。出生就被显示距离挂起的话，那一 tick 永远轮不到，整批粒子会叠在生成中心
     * 那一点上（实测 {@code engine bbox} 报 w=h=d=0.00）。所以第一 tick 一律放行。
     */
    private boolean everTicked;

    private final int mode;
    private float roll;
    private float rollSpeed;
    private float size;

    /**
     * 自带颜色，不用父类的 —— {@code Particle} 本身没有颜色字段（rCol/gCol/bCol/alpha 在
     * {@code SingleQuadParticle} 上，是 protected 的），而我们的渲染路径直接用 ARGB 打包值。
     */
    private float red = 1.0f;
    private float green = 1.0f;
    private float blue = 1.0f;
    private float alpha = 1.0f;

    /**
     * 已经打包好的 ARGB，{@link #setColor(int)} 时算一次。
     *
     * <p>{@code QuadParticleRenderState.add} 收的就是一个 int，每帧每颗再打包一次
     * 是几十万次浮点乘加，而颜色在两帧之间通常完全不变 —— 存一份比每帧重算便宜。
     */
    private int packed = 0xFFFFFFFF;
    /**
     * 亮度倍率，随 {@code /particlex engine lum} 变化。
     *
     * <p>存成每颗一份而不是从 {@link EngineParticles} 读静态字段：
     * {@code argb()} 在渲染循环里被调用十万次，读自己的字段比读另一个类的
     * 静态字段少一次类初始化检查。改亮度时统一 {@link #repackColor()} 一次即可。
     */
    private float colorGain = 1.0f;

    /**
     * 基准色：{@link #setColor(int)} 原样存下来的一份，色相/饱和度调整都从它算起。
     *
     * <p>为什么不能就地改 {@code red/green/blue}：{@code engine color 120} 再
     * {@code engine color 0} 应该回到原色，而不是「在上一次调过的颜色上再调」。
     * 存基准色之后每次重算都是幂等的，连按十次同一个色相结果不变。
     */
    private float baseRed = 1.0f;
    private float baseGreen = 1.0f;
    private float baseBlue = 1.0f;
    /** 色相旋转（度，-180..180）与饱和度倍率（0..2），由 {@code /particlex engine color} 设置。 */
    private float tintHue = 0.0f;
    private float tintSat = 1.0f;
    /**
     * 表达式按哪种方式用（0 速度增量 / 1 位置偏移 / 2 绝对位置）。每颗粒子自己存一份。
     *
     * <p>以前每帧去读引擎的全局开关，两头都不对：面板给一份效果切到「位置偏移」，场上别的效果的
     * 表达式也跟着变；而 {@code EngineDefaults.scope} 出来时把全局值还原，这份效果自己又失效了。
     * 全局值现在只管「之后新生成的继承什么」。
     */
    private int exprMode = 0;

    /** 图集上的 UV 矩形。原版每颗 quad 都是同一个 sprite，我们保留逐颗独立。 */
    private float u0 = 0.0f;
    private float u1 = 1.0f;
    private float v0 = 0.0f;
    private float v1 = 1.0f;

    /** 跟随世界光照：交给父类按位置查光照图。 */
    public static final int LIGHT_WORLD = 0;
    /** 自发光：永远写满亮度 {@code 0xF000F0}，不受时间/位置/阴影影响。 */
    public static final int LIGHT_FULL = 1;
    private static final int FULL_BRIGHT = 0xF000F0;

    private int lightMode = LIGHT_WORLD;

    /**
     * 用 public 的六参构造器：{@code Particle} 还有一个 protected 的三参构造器，
     * 但 protected 的只能在同包或子类构造器里调，public 这个能直接传速度。
     * 速度给 0，位置由我们每 tick 自己推进（这一版干脆让它静止）。
     */
    public EngineParticle(ClientLevel level, double x, double y, double z, int mode) {
        super(level, x, y, z, 0.0, 0.0, 0.0);
        // 分组在构造器里就定下来，而不是靠每个生成方法自己记得调 setGroup ——
        // spawnShell 之类是直接 new 的（绕过 EngineParticles.create），漏一处的后果是
        // 「这一组"消失"、颗数跑到 default 里」，实测踩过一次。
        this.group = EngineParticles.currentGroup();
        // 色调同理：构造器里继承全局设置，后面 setColor 会按它重算一次。
        this.tintHue = EngineParticles.tintHue();
        this.tintSat = EngineParticles.tintSaturation();
        this.exprMode = EngineParticles.expressionMode();
        this.mode = mode;
        this.size = 0.06f;
        // 无限寿命：验证要给粒子稳定停在视野里，`Particle.tick` 里 age>=lifetime 会 remove()
        this.lifetime = Integer.MAX_VALUE;
        // 关掉原版的一切运动来源，避免它们干扰我们要观察的外观
        this.gravity = 0.0f;
        this.friction = 1.0f;
        this.hasPhysics = false;
        this.xd = 0.0;
        this.yd = 0.0;
        this.zd = 0.0;
        // 基准位置就是出生点；之后轨道运动改写它，力场偏移另算
        this.baseX = x;
        this.baseY = y;
        this.baseZ = z;
        this.rotBaseX = x;
        this.rotBaseY = y;
        this.rotBaseZ = z;
    }

    /** 呼吸：绕中心点的归一化方向，长度 1。{x,y,z} 与 {@link #shellRadius} 一起决定位置。 */
    private double dirX;
    private double dirY;
    private double dirZ;
    private double shellRadius;
    private float phase;
    private float breatheAmplitude;
    private float breatheSpeed;

    /**
     * 让粒子绕 {@code center} 呼吸：位置 = center + dir * radius * (1 + amp*sin(age*speed + phase))。
     *
     * <p>每颗粒子有各自的 phase，所以整颗球不是整体缩放，而是各处此起彼伏地涌动 ——
     * 这是「一堆静止珠子」和「一团活的光」之间的差别。原版粒子做不到这一点：它只有一个
     * 全局的 quadSize，改不了每颗各自的尺寸/位置。
     */
    public void setOrbit(double centerX, double centerY, double centerZ,
                         double dirX, double dirY, double dirZ,
                         double radius, float phase, float amplitude, float speed) {
        this.orbitCenterX = centerX;
        this.orbitCenterY = centerY;
        this.orbitCenterZ = centerZ;
        this.dirX = dirX;
        this.dirY = dirY;
        this.dirZ = dirZ;
        this.shellRadius = radius;
        this.phase = phase;
        this.breatheAmplitude = amplitude;
        this.breatheSpeed = speed;
        this.hasOrbit = true;
    }

    private double orbitCenterX;
    private double orbitCenterY;
    private double orbitCenterZ;

    /** 绕 Y 轴公转：位置 = center + (cos(angle)*radius, height, sin(angle)*radius)。 */
    private boolean spinning;
    private double spinCenterX;
    private double spinCenterY;
    private double spinCenterZ;
    private double spinRadius;
    private double spinAngle;
    private double spinSpeed;
    private double spinHeight;
    // 公转所在平面的两个基向量。默认 u=(1,0,0)、v=(0,0,1) 是水平圆环；
    // 环带要"正对镜头"就必须能换基，否则站在地面平视时它是侧着的一条线，等于看不见。
    private double spinUX = 1.0;
    private double spinUY = 0.0;
    private double spinUZ = 0.0;
    private double spinVX = 0.0;
    private double spinVY = 0.0;
    private double spinVZ = 1.0;
    /**
     * 公转轴（单位向量）。默认世界 Y —— 与旧实现完全一致。
     *
     * <p>高度沿轴走、不再沿世界 Y，所以 applySpin 必须用这三个分量；
     * 轴为 Y 时 {@code spinAY * spinHeight} 恰好等于旧的 {@code + spinHeight}。
     */
    private double spinAX = 0.0;
    private double spinAY = 1.0;
    private double spinAZ = 0.0;

    /**
     * 命名分组。同一条指令只作用在同一组上 —— 展示墙上六个形状共用一个力场会互相干扰，
     * 各自一组才能「只让球壳下落、别的照旧」。默认 "default"。
     */
    private String group = "default";
    private float pulseAmp;
    private float pulseSpeed;
    /** setOrbit 是否设过；没设过就不该每 tick 去算半径。 */
    private boolean hasOrbit;
    private float pulsePhase;

    /**
     * 四维形体的顶点/棱表。非 null 时每 tick 自己算投影位置，与 {@link #spinning}、
     * {@link #hasOrbit} 互斥（见 {@link #tick()}）。
     *
     * <p>存的是「取点参数」而不是四维坐标：一颗多 4 个 double，十万颗就是 3.2 MB，
     * 而形状是静态的，每 tick 现算比存着更省。
     */
    private EnginePrims.Poly4d shape4d;
    /** 在整条棱上的归一化位置 [0,1)，{@code wire4d} 用它取点。 */
    private double shape4dPick;
    /** 生成时算好的抖动偏移，必须原样保留 —— 每 tick 重投影时已经没有索引可以重算了。 */
    private double shape4dJitter;
    /** 环心。投影结果是相对中心的偏移，加上它才是世界坐标。 */
    private double center4dX;
    private double center4dY;
    private double center4dZ;
    /** 四维半径（与生成时的 radius 一致）。 */
    private double radius4d;

    // ------------------------------------------------------------------ P5 力场

    /**
     * 力场作用在<b>速度</b>上，速度再积分成位移，位移叠在轨道位置之上。
     *
     * <p>为什么不直接改位置：环带/螺旋/球壳的位置是每 tick 由角度算出来的绝对量，
     * 力场如果再 {@code setPos} 一次就会把它整个覆盖掉 —— 两套运动只能二选一。
     * 拆成「基准位置（轨道给的）+ 偏移（力场积分的）」，两者才能同时开，
     * 而且偏移是独立累加的，所以多种力叠在一起时，位移正好等于各自位移之和。
     */
    private double velX;
    private double velY;
    private double velZ;
    private double offX;
    private double offY;
    private double offZ;

    /**
     * 位置函数给出的额外位移（{@code engine expr mode offset}）。
     *
     * <p>与 {@code offX/Y/Z} 分开存是这里的关键：{@code off} 是力场与碰撞积分出来的，
     * 位置函数要能在它之上再叠一层轨迹，两者相加而不是互相覆盖；形状层（自转 / 轨道 / 四维）
     * 写的是 base，所以位置函数与那三样也能同时用。
     */
    /**
     * 表达式写的逐颗重力（{@code gravity=} 赋值）。{@link Double#NaN} = 没写，用力场那份。
     *
     * <p>为什么单独存一份而不是直接改 {@code gravityAccel}：力场是「整组设置」，
     * 表达式是「这颗粒子的物理」。合成一个字段之后，表达式改过一次的重力会被下一批
     * {@code applyGravity} 覆盖掉，而 {@code applyGravity} 是按组广播的 —— 症状是
     * 「先写表达式再调力场，表达式失效」，很难看出是两者共用了同一格存储。
     */
    private double exprGravity = Double.NaN;
    /** 表达式写的逐颗阻力（{@code friction=}），NaN = 没写。 */
    private double exprFriction = Double.NaN;
    private double exprOffX;
    private double exprOffY;
    private double exprOffZ;

    /** 基准位置：没有轨道运动时就是出生点。{@link #setPos} 最终写的是它加偏移。 */
    private double baseX;
    private double baseY;
    private double baseZ;

    private double gravityAccel;
    private double dragFactor = 1.0;
    private double windX;
    private double windY;
    private double windZ;
    private double waveAccel;
    private double waveSpeed;
    private double wavePhase;
    private double attractorX;
    private double attractorY;
    private double attractorZ;
    private double attractorStrength;
    /** 捕获半径：0 = 只吸不捕。见 EngineParticles#setAttractorCapture。 */
    private double attractorCapture;
    /** 已捕获：位置钉在捕获球里的目标点，不再受力、不再积分。 */
    private boolean captured;
    /**
     * 捕获点的世界坐标（世界坐标、不是相对 base）。
     *
     * <p>为什么不直接存 off：形状的呼吸/自转/脉动每 tick 都在改 {@code rotBase}，
     * 只在捕获那一刻算一次 off 的话，整团会跟着 base 一起漂 —— 预览器实测偏到
     * 1.49 倍捕获半径。存世界坐标、每 tick 重算 off 才真的「钉在这个点上」。
     */
    private double capX;
    private double capY;
    private double capZ;
    private boolean hasAttractor;
    private double vortexX;
    private double vortexY;
    private double vortexZ;
    private double vortexStrength;
    private double vortexRadius;
    private double vortexPivotX;
    private double vortexPivotY;
    private double vortexPivotZ;
    private boolean hasVortex;

    // 力场作用域：整组力场（重力/风/引力/涡流）只在这个球里生效。radius <= 0 = 不限。
    private boolean zoneOn;
    private double zoneX;
    private double zoneY;
    private double zoneZ;
    private double zoneRadius;
    private double zoneSoft;

    /**
     * 加速度复用缓冲区。
     *
     * <p>{@link EngineForces#accumulate} 每 tick 每颗都要写三个 double，返回数组就是
     * 每颗每 tick 一个 {@code new double[3]}。两万颗 × 20 tick/s 是每秒四十万次分配，
     * 这个量级已经不是「可忽略」了，所以由调用方持有缓冲。
     */
    private final double[] acc = new double[3];

    /** 涡流旋转的输出缓冲（3 个格），理由同 {@link #acc}：每颗每 tick 都不能 new。 */
    private final double[] rot = new double[3];

    /**
     * 涡流累积的旋转角（弧度）。
     *
     * <p>位置永远等于 {@code R(角)·基准 + off}，而不是「上一帧的位置转一下」——
     * 后者在自转面前会漏：基准每 tick 被自转重排，而 off 留在绝对坐标系里，
     * 上一帧那段旋转残差挂在新位置上就不再是旋转，残差单向累积。浏览器实测
     * 螺旋 212 秒后 maxOff 到 17.92（≈2 倍半径），整团从球壳炸成球。
     */
    private double vortexAngle;

    // ------------------------------------------------------------------ 碰撞

    /** 是否开启与方块的碰撞（{@code /particlex engine collide 1}）。默认关，理由见 {@link #stepCollide}。 */
    private boolean collideOn;
    /** 法向反弹系数：0 完全不弹、1 完全弹性。 */
    private double bounce = 0.4;
    /** 切向散开幅度（相对入射法向速度的倍数）。 */
    private double scatter = 0.6;
    /** 贴地时切向速度每 tick 保留多少（0 = 冰面，1 = 撞上就停）。见 stepCollide 的静止接触分支。 */
    private double contactFriction = 0.55;
    /** 撞面响应写回的缓冲，理由同 {@link #acc}：每颗每 tick 都不能 new。 */
    private final double[] rebound = new double[3];
    /** 累计撞了多少次；{@code /particlex engine collide} 的判据读它。 */
    private int hits;

    /** 涡流旋转后的基准位置；没有涡流时等于 {@code base*}。 */
    private double rotBaseX;
    private double rotBaseY;
    private double rotBaseZ;

    // ------------------------------------------------------------------ P4 生命周期曲线

    /** 缓动曲线代号：淡入、淡出、尺寸插值共用同一条形状。 */
    public static final int CURVE_LINEAR = 0;
    public static final int CURVE_SMOOTH = 1;
    public static final int CURVE_IN = 2;
    public static final int CURVE_OUT = 3;

    /** 有限寿命（tick），&lt;0 表示永生。 */
    private int lifeTicks = -1;
    private float fadeInTicks;
    private float fadeOutTicks;
    /** 出生/临终时的尺寸倍率，整数 1 表示不缩放。 */
    private float sizeStart = 1.0f;
    private float sizeEnd = 1.0f;
    /** 曲线代号，见 {@link #CURVE_LINEAR}。 */
    private int lifeCurve = CURVE_LINEAR;

    // ------------------------------------------------------------------ 表达式

    /**
     * 逐颗表达式（与模组其它粒子共用同一套语义）。
     *
     * <p>接进引擎粒子这件事的意义不在于"多一种控制方式"，而在于<b>它和造型/力场不打架</b>：
     * 表达式读写的是一个独立 struct，位置先由轨道+力场算完，再把结果交给表达式，
     * 表达式给回的速度作为<b>增量</b>叠上去。原版粒子里表达式是"唯一的位置来源"，
     * 于是任何造型都被它冲掉；这里两者可以同时用。
     */
    private com.isgk.pc.expr.IExecutable expression;
    private double expressionStep = 1.0;
    private double expressionT;
    /**
     * 表达式写过的逐颗朝向（归一化四元数）。{@code false} = 没写，照旧用模式给的基。
     *
     * <p>只存四元数、不存那九个 double：每颗粒子都带一份九宫格在几万颗时是白占内存，
     * 而渲染端要的就是四元数 —— 在写入时解一次，比每帧每颗再解一次便宜。
     */
    private boolean exprOrient;
    private float exprOrientX;
    private float exprOrientY;
    private float exprOrientZ;
    private float exprOrientW = 1.0f;
    private boolean expressionCenterSet;
    /**
     * 这颗粒子的表达式原点：<b>形状中心</b>，不是它自己的位置。
     *
     * <p>两个坑叠在一起，缺一条都会让 {@code x/y/z/dx/dis/s1/s2} 读成 0：
     * <ol>
     *   <li>{@link com.isgk.pc.expr.ClassExpression} 按源码缓存，整组粒子共享同一个
     *       {@code ParticleStruct} —— 原点必须逐颗存、每 tick 写回，不能只写一次；</li>
     *   <li>原点不能取「粒子第一 tick 的位置」：环带/螺旋在 {@code create()} 之后立刻
     *       {@code setSpin()} 把粒子挪到圆环上，那时取到的已经是它自己的位置，相减恒为 0。
     *       形状中心由 {@code EngineParticles.create()} 从 {@code spawnCenter*} 注入。</li>
     * </ol>
     */
    private double exprCenterX;
    private double exprCenterY;
    private double exprCenterZ;

    /** 由 {@code EngineParticles.create()} 注入形状中心；之后表达式里的 x/y/z 都是相对它的偏移。 */
    public void setExprCenter(double x, double y, double z) {
        this.exprCenterX = x;
        this.exprCenterY = y;
        this.exprCenterZ = z;
    }

    /** 表达式每 tick 调一次，结果写回速度/尺寸/颜色。 */
    private void applyExpression() {
        if (this.expression == null) {
            return;
        }
        com.isgk.pc.expr.ParticleStruct data = this.expression.getData();
        if (!this.expressionCenterSet) {
            this.expressionCenterSet = true;
        }
        // 中心必须每 tick 写回，不能只在第一 tick 写一次：编译好的表达式是**按源码缓存共享**的
        // （ClassExpression 一个实例一个 struct），只写一次的话，后 tick 的粒子会读到前一颗的中心，
        // 于是 x/y/z/dx/dis/s1/s2 全都算错 —— 而最后一颗恰好读到自己的，看起来又像「这些字段恒为 0」。
        data.cx = this.exprCenterX;
        data.cy = this.exprCenterY;
        data.cz = this.exprCenterZ;
        data.vx = this.velX;
        data.vy = this.velY;
        data.vz = this.velZ;
        // 逐颗物理的种子：表达式没写这两个字段时，回读值应当与种子相同，
        // 于是「有没有写」可以靠比较判断（与 x/y/z 的种子判定同一套思路）。
        data.gravity = this.gravityNow();
        data.friction = this.dragNow();
        data.x = this.baseX + this.offX - data.cx;
        data.y = this.baseY + this.offY - data.cy;
        data.z = this.baseZ + this.offZ - data.cz;
        data.dx = data.x;
        data.dy = data.y;
        data.dz = data.z;
        data.dis = Math.sqrt(data.x * data.x + data.y * data.y + data.z * data.z);
        data.s1 = Math.atan2(data.z, data.x);
        data.s2 = Math.atan2(data.y, Math.hypot(data.x, data.z));
        data.size = this.size;
        data.cr = this.red;
        data.cg = this.green;
        data.cb = this.blue;
        data.alpha = this.alpha;
        data.light = this.lightMode == LIGHT_FULL ? 1.0 : 0.0;
        // 朝向矩阵的种子：先摆单位阵，写没写靠回读比较 —— 与 gravity/friction 同一套判据。
        data.m00 = 1.0;
        data.m01 = 0.0;
        data.m02 = 0.0;
        data.m10 = 0.0;
        data.m11 = 1.0;
        data.m12 = 0.0;
        data.m20 = 0.0;
        data.m21 = 0.0;
        data.m22 = 1.0;
        data.age = this.age;
        data.t = this.expressionT;
        this.expressionT += this.expressionStep;
        // 位置函数模式要拿「表达式动没动 x/y/z」当判据，动之前先留一份种子。
        // 种子就是形状此刻会把粒子放在哪（已减掉中心），偏移取差即「相对形状的位移」。
        double seedX = data.x;
        double seedY = data.y;
        double seedZ = data.z;
        int code = this.expression.invoke();
        this.readExprOrient(data);
        if (data.gravity != this.gravityNow()) {
            this.exprGravity = data.gravity;
        }
        if (data.friction != this.dragNow()) {
            this.exprFriction = Math.max(0.0, Math.min(1.0, data.friction));
        }
        int exprMode = this.exprMode;
        if (exprMode != 0) {
            // 必须先比种子：只写 vx 的表达式不会碰 x/y/z，那时它们还是种子值，
            // 当成位置用就等于把 off 再加一遍（粒子每 tick 越跑越远）。
            //
            // offset：值本身就是位移，叠在形状给的位置上 —— 自转/呼吸/四维照常跑。
            // world ：值减掉种子才是位移，效果等于「按绝对坐标摆放」，形状层被抹平。
            boolean world = exprMode == 2;
            if (data.x != seedX) {
                this.exprOffX = world ? data.x - seedX : data.x;
            }
            if (data.y != seedY) {
                this.exprOffY = world ? data.y - seedY : data.y;
            }
            if (data.z != seedZ) {
                this.exprOffZ = world ? data.z - seedZ : data.z;
            }
        }
        double dx = data.destroy != 0.0 ? Double.NaN : data.vx - this.velX;
        double dy = data.vy - this.velY;
        double dz = data.vz - this.velZ;
        if (Double.isNaN(dx)) {
            this.remove();
            return;
        }
        // 表达式给的是"这一 tick 的速度增量"，而不是绝对速度：绝对值会覆盖掉力场，
        // 增量才能与力场共存（这正是本类相对于原版粒子接入方式的差别）。
        if (!Double.isNaN(dx)) {
            this.velX += dx;
        }
        if (!Double.isNaN(dy)) {
            this.velY += dy;
        }
        if (!Double.isNaN(dz)) {
            this.velZ += dz;
        }
        if (!Double.isNaN(data.size) && data.size > 0.0) {
            this.size = (float) data.size;
        }
        this.red = (float) clamp01(data.cr);
        this.green = (float) clamp01(data.cg);
        this.blue = (float) clamp01(data.cb);
        this.alpha = (float) clamp01(data.alpha);
        this.packed = packArgb(this.red, this.green, this.blue, this.alpha);
        if (data.destroy != 0.0) {
            this.remove();
        }
    }

    private static double clamp01(double value) {
        return value < 0.0 ? 0.0 : (value > 1.0 ? 1.0 : value);
    }

    private static float clamp01(float value) {
        return value < 0.0f ? 0.0f : (value > 1.0f ? 1.0f : value);
    }

    /**
     * 打包 ARGB。三个颜色通道各自夹到 0..1 —— 不加夹会让
     * {@code Math.round(1.4 * 255) = 357} 溢出到下一个通道里，颜色变得莫名其妙。
     */
    private static int packArgb(float r, float g, float b, float a) {
        return (Math.round(clamp01(a) * 255.0f) << 24) | (Math.round(clamp01(r) * 255.0f) << 16)
                | (Math.round(clamp01(g) * 255.0f) << 8) | Math.round(clamp01(b) * 255.0f);
    }

    /** 把一个表达式挂到这颗粒子上（{@code step} 是表达式里 t 每次递增多少）。 */
    public void setExpression(com.isgk.pc.expr.IExecutable expression, double step) {
        this.expression = expression;
        this.expressionStep = step;
        this.expressionCenterSet = false;
        if (expression == null) {
            this.clearExprOffset();
            this.clearExprPhysics();
        }
    }

    /** 换表达式的用法。由 {@code EngineParticles.setExpressionMode} 逐颗调，只动当前组的粒子。 */
    public void setExprMode(int mode) {
        this.exprMode = mode;
    }

    public int exprMode() {
        return this.exprMode;
    }

    /** 清掉位置函数留下的位移（换模式、摘表达式时用，否则粒子会停在上一条轨迹的终点）。 */
    /** 表达式被清除时一并抹掉它写过的逐颗物理，回到力场那套。 */
    public void clearExprPhysics() {
        this.exprGravity = Double.NaN;
        this.exprFriction = Double.NaN;
        this.exprOrient = false;
    }

    /**
     * 把表达式写过的 {@code m00..m22} 解成四元数；等于单位阵就当作没写。
     *
     * <p>退化矩阵（全 0、行列式为 0）没有旋转可解：这时让这颗不转，而不是把它藏起来 ——
     * 一个写错的分量不该让粒子从画面上消失，那样很难判断是「表达式没生效」还是「矩阵坏了」。
     */
    private void readExprOrient(com.isgk.pc.expr.ParticleStruct d) {
        double m00 = d.m00;
        double m01 = d.m01;
        double m02 = d.m02;
        double m10 = d.m10;
        double m11 = d.m11;
        double m12 = d.m12;
        double m20 = d.m20;
        double m21 = d.m21;
        double m22 = d.m22;
        if (m00 == 1.0 && m01 == 0.0 && m02 == 0.0
                && m10 == 0.0 && m11 == 1.0 && m12 == 0.0
                && m20 == 0.0 && m21 == 0.0 && m22 == 1.0) {
            this.exprOrient = false;
            return;
        }
        double trace = m00 + m11 + m22;
        double x;
        double y;
        double z;
        double w;
        if (trace > 0.0) {
            double s = Math.sqrt(trace + 1.0) * 2.0;
            w = 0.25 * s;
            x = (m21 - m12) / s;
            y = (m02 - m20) / s;
            z = (m10 - m01) / s;
        } else if (m00 > m11 && m00 > m22) {
            double s = Math.sqrt(1.0 + m00 - m11 - m22) * 2.0;
            w = (m21 - m12) / s;
            x = 0.25 * s;
            y = (m01 + m10) / s;
            z = (m02 + m20) / s;
        } else if (m11 > m22) {
            double s = Math.sqrt(1.0 + m11 - m00 - m22) * 2.0;
            w = (m02 - m20) / s;
            x = (m01 + m10) / s;
            y = 0.25 * s;
            z = (m12 + m21) / s;
        } else {
            double s = Math.sqrt(1.0 + m22 - m00 - m11) * 2.0;
            w = (m10 - m01) / s;
            x = (m02 + m20) / s;
            y = (m12 + m21) / s;
            z = 0.25 * s;
        }
        double len = Math.sqrt(x * x + y * y + z * z + w * w);
        if (!(len > 1.0E-6) || Double.isNaN(len)) {
            this.exprOrient = false;
            return;
        }
        this.exprOrient = true;
        this.exprOrientX = (float) (x / len);
        this.exprOrientY = (float) (y / len);
        this.exprOrientZ = (float) (z / len);
        this.exprOrientW = (float) (w / len);
    }

    public boolean hasExprOrient() {
        return this.exprOrient;
    }

    public float exprOrientX() {
        return this.exprOrientX;
    }

    public float exprOrientY() {
        return this.exprOrientY;
    }

    public float exprOrientZ() {
        return this.exprOrientZ;
    }

    public float exprOrientW() {
        return this.exprOrientW;
    }

    public void clearExprOffset() {
        this.exprOffX = 0.0;
        this.exprOffY = 0.0;
        this.exprOffZ = 0.0;
    }

    public boolean hasExpression() {
        return this.expression != null;
    }

    // ------------------------------------------------------------------ 力场 / 生命周期 的公开入口

    /** 恒定向下加速度（格/tick²）。0 = 无重力。 */
    public void setGravityAccel(double accel) {
        this.gravityAccel = accel;
    }

    /**
     * 阻力：每 tick 速度保留多少比例，1 = 无阻力。
     *
     * <p>与其它力不同，阻力不是可加的：两个阻力叠在一起是两次相乘（0.9×0.9=0.81），
     * 不是相加。所以可加性判据只覆盖线性力（重力/风/波/引力/涡流），阻力单独报。
     */
    public void setDrag(double keep) {
        this.dragFactor = Math.max(0.0, Math.min(1.0, keep));
    }

    /** 恒定风场（格/tick²），三个分量。 */
    public void setWind(double x, double y, double z) {
        this.windX = x;
        this.windY = y;
        this.windZ = z;
    }

    /** 正弦加速度：沿世界上方来回推，{@code speed} 是角速度。 */
    public void setWave(double accel, double speed, double phase) {
        this.waveAccel = accel;
        this.waveSpeed = speed;
        this.wavePhase = phase;
    }

    /**
     * 力场作用域：整组力场只在以 (x,y,z) 为心、{@code radius} 为半径的球内生效。
     *
     * <p>{@code on} 为假或 {@code radius <= 0} 时不限范围（原来的全场行为）。
     * 球内最外圈 {@code soft} 比例的厚度里按 smoothstep 衰减到 0，避免力在边界上突变。
     */
    public void setZone(boolean on, double x, double y, double z, double radius, double soft) {
        this.zoneOn = on;
        this.zoneX = x;
        this.zoneY = y;
        this.zoneZ = z;
        this.zoneRadius = radius;
        this.zoneSoft = Math.max(0.0, Math.min(1.0, soft));
    }

    /** 点吸引/排斥：{@code strength} 为正时被吸过去，为负时被推开。 */
    public void setAttractor(double x, double y, double z, double strength, double capture) {
        this.attractorX = x;
        this.attractorY = y;
        this.attractorZ = z;
        this.attractorStrength = strength;
        this.attractorCapture = Math.max(0.0, capture);
        // 关掉引力点（或把强度给 0）就解除捕获，否则粒子会永远停在原地。
        if (!this.hasAttractor) {
            this.captured = false;
        }
        this.hasAttractor = strength != 0.0;
    }

    /** 绕轴涡流：切向加速度，同时把粒子往 {@code radius} 那个壳层上拉（轴过粒子自己现在的位置）。 */
    public void setVortex(double axisX, double axisY, double axisZ, double strength, double radius) {
        this.setVortex(axisX, axisY, axisZ, strength, radius,
                this.xPos(), this.yPos(), this.zPos());
    }

    /**
     * 绕轴涡流，轴过 {@code pivot}。
     *
     * <p>轴必须过涡流中心而不是世界原点：按过原点算的时候，一个摆在 (x=-9, z=62) 的
     * 星云会被拉到世界 Y 轴上去 —— 实测整团从 z≈62 飞到 z≈6.8、x 从 -9 拉到 -79。
     * 那不是"被甩飞"，只是因为它离世界原点有 60 多格，切向半径就等于 60 多格。
     */
    public void setVortex(double axisX, double axisY, double axisZ, double strength, double radius,
                          double pivotX, double pivotY, double pivotZ) {
        double len = Math.sqrt(axisX * axisX + axisY * axisY + axisZ * axisZ);
        if (len < 1.0E-9 || strength == 0.0) {
            this.clearVortex();
            return;
        }
        this.vortexX = axisX / len;
        this.vortexY = axisY / len;
        this.vortexZ = axisZ / len;
        this.vortexStrength = strength;
        this.vortexRadius = Math.max(0.05, radius);
        this.vortexPivotX = pivotX;
        this.vortexPivotY = pivotY;
        this.vortexPivotZ = pivotZ;
        if (!this.hasVortex) {
            // 刚开启：从当前基准起算，旋转角归零
            this.vortexAngle = 0.0;
            this.rotBaseX = this.baseX;
            this.rotBaseY = this.baseY;
            this.rotBaseZ = this.baseZ;
        }
        this.hasVortex = true;
    }

    /**
     * 关掉涡流，并保持位置连续。
     *
     * <p>直接 {@code hasVortex = false} 会让基准回到未旋转的位置，粒子瞬移回圆形 ——
     * 所以先把「旋转后的基准 − 基准」折进 {@code off}，再清角。
     */
    private void clearVortex() {
        if (this.hasVortex) {
            this.offX += this.rotBaseX - this.baseX;
            this.offY += this.rotBaseY - this.baseY;
            this.offZ += this.rotBaseZ - this.baseZ;
        }
        this.vortexAngle = 0.0;
        this.rotBaseX = this.baseX;
        this.rotBaseY = this.baseY;
        this.rotBaseZ = this.baseZ;
        this.hasVortex = false;
    }

    /**
     * 开关碰撞，并设定反弹与散开的强度。
     *
     * @param on      是否与方块碰撞
     * @param bounce  法向反弹系数（0~1）
     * @param scatter 切向散开幅度（0~4）
     */
    public void setCollide(boolean on, double bounce, double scatter, double contactFriction) {
        this.contactFriction = Math.max(0.0, Math.min(1.0, contactFriction));
        this.collideOn = on;
        this.bounce = Math.max(0.0, Math.min(1.0, bounce));
        this.scatter = Math.max(0.0, Math.min(4.0, scatter));
    }

    public boolean collideOn() {
        return this.collideOn;
    }

    /** 累计撞击次数；没有碰撞时恒为 0。 */
    public int hits() {
        return this.hits;
    }

    /** 生命周期曲线：寿命、淡入/淡出时长、首尾尺寸倍率。{@code ticks &lt; 0} 表示永生。 */
    public void setLife(int ticks, float fadeIn, float fadeOut, float startScale, float endScale) {
        this.setLife(ticks, fadeIn, fadeOut, startScale, endScale, CURVE_LINEAR);
    }

    /**
     * 带缓动曲线的生命周期设置。
     *
     * <p>四条曲线都是「端点不动」的（0→0、1→1），只改中间形状 —— 否则切曲线会连带
     * 改掉「从多大开始、到多大结束」，就分不清是哪一项在起作用。
     *
     * @param curve 0 线性、1 S 形（smoothstep）、2 缓起（t²）、3 缓停（1-(1-t)²）
     */
    public void setLife(int ticks, float fadeIn, float fadeOut, float startScale, float endScale, int curve) {
        this.lifeTicks = ticks;
        this.fadeInTicks = Math.max(0.0f, fadeIn);
        this.fadeOutTicks = Math.max(0.0f, fadeOut);
        this.sizeStart = Math.max(0.01f, startScale);
        this.sizeEnd = Math.max(0.01f, endScale);
        this.lifeCurve = curve < CURVE_LINEAR || curve > CURVE_OUT ? CURVE_LINEAR : curve;
        if (ticks >= 0) {
            this.lifetime = ticks;
            // 年龄必须归零：粒子是在「粒子上限设 -1」的情况下铺出来的，跑了一会儿才设寿命，
            // 此时 age 早已超过新寿命，isAlive() 立刻为假 —— 表现是「设完寿命粒子瞬间消失」。
            // 归零等于「从现在开始算这一段生命」，也是操作者看到命令生效的直觉预期。
            this.age = 0;
        } else {
            this.lifetime = Integer.MAX_VALUE;
        }
    }

    /**
     * 生命周期带来的不透明度倍率：淡入段线性升、淡出段线性降，中间是 1。
     *
     * <p>以前"散开变淡"是写在表达式里的，于是它和呼吸/脉动抢同一个 alpha 字段，
     * 谁最后写谁赢。现在它是独立的乘子，和任何 alpha 来源都不冲突。
     */
    public float lifeAlpha() {
        if (this.lifeTicks < 0) {
            return 1.0f;
        }
        float age = this.age;
        float in = 1.0f;
        if (this.fadeInTicks > 0.0f && age < this.fadeInTicks) {
            in = ease(this.lifeCurve, age / this.fadeInTicks);
        }
        float out = 1.0f;
        float remain = this.lifeTicks - age;
        if (this.fadeOutTicks > 0.0f && remain < this.fadeOutTicks) {
            out = ease(this.lifeCurve, remain / this.fadeOutTicks);
        }
        return Math.max(0.0f, Math.min(1.0f, Math.min(in, out)));
    }

    /** 生命周期带来的尺寸倍率（首尾线性插值）。 */
    public float lifeScale() {
        if (this.lifeTicks < 0) {
            return 1.0f;
        }
        float t = Math.max(0.0f, Math.min(1.0f, this.age / (float) this.lifeTicks));
        return this.sizeStart + (this.sizeEnd - this.sizeStart) * ease(this.lifeCurve, t);
    }

    /**
     * 缓动函数：把线性进度 {@code t} 映射成曲线上的进度。
     *
     * <p>四条曲线都保证 {@code ease(0)=0}、{@code ease(1)=1}，只改中间的形状。
     */
    public static float ease(int curve, float t) {
        float x = Math.max(0.0f, Math.min(1.0f, t));
        switch (curve) {
            case CURVE_SMOOTH:
                return x * x * (3.0f - 2.0f * x);
            case CURVE_IN:
                return x * x;
            case CURVE_OUT:
                return 1.0f - (1.0f - x) * (1.0f - x);
            default:
                return x;
        }
    }

    /** 曲线名 → 代号（命令参数是字符串，内部用 int）。未知名字按 linear。 */
    public static int curveCode(String name) {
        if (name == null) {
            return CURVE_LINEAR;
        }
        switch (name) {
            case "smooth":
                return CURVE_SMOOTH;
            case "in":
                return CURVE_IN;
            case "out":
                return CURVE_OUT;
            default:
                return CURVE_LINEAR;
        }
    }

    /** 代号 → 曲线名（回显用）。 */
    public static String curveName(int curve) {
        switch (curve) {
            case CURVE_SMOOTH:
                return "smooth";
            case CURVE_IN:
                return "in";
            case CURVE_OUT:
                return "out";
            default:
                return "linear";
        }
    }

    public boolean hasLife() {
        return this.lifeTicks >= 0;
    }

    /**
     * 把这一 tick 所有力累加成加速度，再积分成速度与偏移。
     *
     * <p>加速度是<b>求和</b>的，所以"两种力同时开 == 各自位移之和"是构造出来的性质，
     * 不是碰巧成立 —— 这也是 P5 相对"每种运动各写一段 setPos"的价值所在。
     */
    /**
     * 把累积的涡流角度推进一小步，并算出这一帧旋转后的基准。
     *
     * <p>转速用<b>当前位置</b>（旋转后的基准 + 偏移）来算，不是用未旋转的基准 ——
     * 否则一旦有外力把粒子推离轴，涡流看不到它已经跑远。
     */
    private void updateVortex() {
        double ex = this.rotBaseX + this.offX;
        double ey = this.rotBaseY + this.offY;
        double ez = this.rotBaseZ + this.offZ;
        // 涡流同样受作用域限制：球外角度冻结（不重置 —— 回到球内接着转）。
        this.vortexAngle += EngineForces.zoneWeight(ex, ey, ez,
                this.zoneOn, this.zoneX, this.zoneY, this.zoneZ, this.zoneRadius, this.zoneSoft)
                * EngineForces.vortexAngleStep(ex, ey, ez,
                this.vortexX, this.vortexY, this.vortexZ,
                this.vortexStrength, this.vortexRadius,
                this.vortexPivotX, this.vortexPivotY, this.vortexPivotZ);
        if (this.vortexAngle == 0.0) {
            this.rotBaseX = this.baseX;
            this.rotBaseY = this.baseY;
            this.rotBaseZ = this.baseZ;
            return;
        }
        EngineForces.vortexRotatePoint(this.rot, this.baseX, this.baseY, this.baseZ,
                this.vortexX, this.vortexY, this.vortexZ,
                this.vortexAngle,
                this.vortexPivotX, this.vortexPivotY, this.vortexPivotZ);
        this.rotBaseX = this.rot[0];
        this.rotBaseY = this.rot[1];
        this.rotBaseZ = this.rot[2];
    }

    private void stepForces() {
        // 涡流不是加速度，而是「把基准位置绕轴转一个累积角度」。
        // 顺序有讲究：先转基准，再叠加世界系里的重力/风/吸引 —— 反过来会把外部力也一起旋转，
        // 等于每 tick 把重力方向拖着转，观感上像整团在翻滚而不是下落。
        if (this.hasVortex) {
            this.updateVortex();
        } else {
            this.rotBaseX = this.baseX;
            this.rotBaseY = this.baseY;
            this.rotBaseZ = this.baseZ;
        }
        double px = this.rotBaseX + this.offX;
        double py = this.rotBaseY + this.offY;
        double pz = this.rotBaseZ + this.offZ;
        // 已捕获的粒子不再算受力、不再积分：位置已经是捕获球里的目标点，
        // 再让重力/风把 off 推走就白捕了。上千颗时这条也省掉每 tick 的 accumulate。
        if (this.captured) {
            if (this.hasAttractor && this.attractorCapture > 0.0) {
                this.offX = this.capX - this.rotBaseX;
                this.offY = this.capY - this.rotBaseY;
                this.offZ = this.capZ - this.rotBaseZ;
                return;
            }
            this.captured = false;
        }
        double zoneW = EngineForces.zoneWeight(px, py, pz,
                this.zoneOn, this.zoneX, this.zoneY, this.zoneZ, this.zoneRadius, this.zoneSoft);
        EngineForces.accumulate(this.acc, px, py, pz,
                this.gravityNow(), this.windX, this.windY, this.windZ,
                this.hasAttractor, this.attractorX, this.attractorY, this.attractorZ, this.attractorStrength);
        double ax = this.acc[0] * zoneW;
        double ay = this.acc[1] * zoneW;
        double az = this.acc[2] * zoneW;
        double drag = this.dragNow();
        this.velX = (this.velX + ax * drag) * drag;
        this.velY = (this.velY + ay * drag) * drag;
        this.velZ = (this.velZ + az * drag) * drag;
        // 捕获：这一 tick 的位移段如果穿过捕获球，就把粒子钉到中心并停住。
        //
        // 必须做「扫掠」而不是只判「当前是否在球内」：粒子靠近核心时速度能到
        // 9 格/tick，而捕获球半径才 1 格 —— 一步就跨过去了，逐帧判距离永远判不到。
        boolean captured = false;
        if (this.hasAttractor && this.attractorCapture > 0.0 && zoneW > 0.0) {
            double cdx = this.attractorX - px;
            double cdy = this.attractorY - py;
            double cdz = this.attractorZ - pz;
            double vv = this.velX * this.velX + this.velY * this.velY + this.velZ * this.velZ;
            if (vv > 1.0E-12) {
                double t = -(cdx * this.velX + cdy * this.velY + cdz * this.velZ) / vv;
                if (t < 0.0) {
                    t = 0.0;
                } else if (t > 1.0) {
                    t = 1.0;
                }
                double qx = cdx + this.velX * t;
                double qy = cdy + this.velY * t;
                double qz = cdz + this.velZ * t;
                if (qx * qx + qy * qy + qz * qz < this.attractorCapture * this.attractorCapture) {
                    // 捕获终态是「球内体积」，不是「球心一点」：全钉在一点时 400 颗会
                    // 叠成一个过曝的圆点，形状信息全丢。半径按 cbrt(u) 撒才体积均匀；
                    // 线性取半径会把粒子全挤到球心附近，外圈只剩零星几颗。
                    double u1 = this.random.nextFloat();
                    double u2 = this.random.nextFloat();
                    double u3 = this.random.nextFloat();
                    double cr = this.attractorCapture * Math.cbrt(u1);
                    double cc = 1.0 - 2.0 * u2;
                    double ss = Math.sqrt(Math.max(0.0, 1.0 - cc * cc));
                    double ph = Math.PI * 2.0 * u3;
                    this.capX = this.attractorX + cr * ss * Math.cos(ph);
                    this.capY = this.attractorY + cr * cc;
                    this.capZ = this.attractorZ + cr * ss * Math.sin(ph);
                    this.offX = this.capX - this.rotBaseX;
                    this.offY = this.capY - this.rotBaseY;
                    this.offZ = this.capZ - this.rotBaseZ;
                    this.velX = 0.0;
                    this.velY = 0.0;
                    this.velZ = 0.0;
                    this.captured = true;
                    captured = true;
                }
            }
        }
        if (captured) {
            // 已钉在中心，本 tick 不再积分
        } else if (this.collideOn) {
            this.stepCollide();
        } else {
            this.offX += this.velX;
            this.offY += this.velY;
            this.offZ += this.velZ;
        }
    }

    /**
     * 带方块碰撞的位移积分。
     *
     * <p><b>为什么不直接调 {@code Particle.move()}</b>：那个方法里有一个
     * {@code stoppedByCollision} 标志，垂直速度一旦被地面吃掉就置 true 且<b>永不自动清除</b>
     * （原版粒子的设计前提是「撞到就该死了」）。我们的粒子要在地上一直弹，用它会被永久冻住。
     * 所以只借它的裁剪函数 {@code Entity.collideBoundingBox}，状态自己管。
     *
     * <p><b>为什么碰撞盒要现算而不是用 {@code getBoundingBox()}</b>：渲染用的 {@code bb}
     * 是上一次 {@code setPos} 留下的，而这一 tick 的涡流/自转已经把基准挪过了。用旧盒子裁剪，
     * 高速自转时会出现「明明没碰到却停住」。现算一个以当前 {@code px,py,pz} 为底的小盒子最稳。
     *
     * <p><b>代价</b>：每次调用要分配 1 个 {@code AABB} + 2 个 {@code Vec3} + 1 个上下文对象。
     * 两万颗 × 20 tick/s 就是每秒一百六十万次分配，所以这条默认关着，
     * 只在「少量粒子 + 要看落地」的场景打开（{@code /particlex engine collide 1}）。
     */
    /** 子步的最大长度（格）。取 0.05 是「一格方块的二十分之一」，细到不会跳过窄面。 */
    private static final double COLLIDE_STEP = 0.05;

    /** 一 tick 最多切几段。再快就直接当穿过去，不无限细分。 */
    private static final int COLLIDE_SUBSTEPS = 8;

    /**
     * 碰撞盒的半边长（格）。跟粒子画出来的大小走，不用父类的 {@code bbWidth}/{@code bbHeight}。
     *
     * <p><b>为什么不用父类那两个字段</b>：{@code Particle.bbWidth} 默认 0.6、{@code bbHeight}
     * 默认 1.8，是<b>玩家的尺寸</b>；本类从来没调过父类的两参 {@code setSize}，所以一直是原值。
     * 结果是一颗直径 0.27 格的光点拿着一个 0.6 宽、1.8 高的碰撞盒 —— 盒子比粒子大得多，
     * 落在地上时中心停在方块顶面、下半身整个埋进地里；{@code spawn size 3} 以上这种
     * 「视觉与碰撞对不上」最刺眼。（{@code engine/16-碰撞.md} 早先写「实际是 0.2 x 0.2」，
     * 那条是错的，2026-11-23 反编译确认过默认值。）
     *
     * <p><b>尺寸怎么算</b>：渲染侧 {@code base = p.size() * lookSizeMul} 是<b>半边长</b>
     * （{@code quad.add} 的 scale 参数才是全边长，传的是 {@code base * 2}）。所以世界半边长
     * 就是 {@code size * lookSizeMul}。默认 {@code size} 0.062、{@code lookSizeMul} 2.2，
     * 得到 0.136 格。
     *
     * <p><b>为什么不乘生命周期缩放</b>：{@code lifeScale()} 让粒子在生命末端缩到 0.35 倍。
     * 如果碰撞盒跟着缩，落地后粒子一边缩小一边往下沉 —— 位置会被动跟着"变小"往下挪。
     * 碰撞该回答的是「这颗粒子有多大」，不是「这一帧画多大」。
     *
     * <p><b>每次现算，不缓存</b>：表达式可以改 {@code size}（{@code data.size} 写回
     * {@code this.size}），{@code engine look} 也能改 {@code lookSizeMul}，两者都可能在一 tick
     * 之内变化。缓存要维护失效点，算一次只是一次乘法。
     *
     * <p><b>下限 0.02</b>：扫掠碰撞本身不靠盒子大小防穿透（那靠 {@link #COLLIDE_STEP} 细分），
     * 但盒子太扁时「贴面静止」与「悬空」的差别会被浮点噪声吃掉，落地后开始抖。
     */
    private double collideHalfExtent() {
        double half = this.size * EngineParticleRenderState.lookSizeMul();
        return Math.max(0.02, half);
    }

    /**
     * 抬升搜索的上限（格）：找出「陷进方块里」之后要往上顶多高。
     *
     * <p>原来写死 3.0，那是按 1.8 高的固定盒子留的余量。盒子跟尺寸走之后，
     * {@code prim size 64} 这类大颗粒的盒子能有十几格高，3 格找不到出口。
     * 取「一整个盒子高度 + 3 格」，至少保证能跨过自己。
     */
    private double escapeLiftLimit() {
        return this.collideHalfExtent() * 2.0 + 3.0;
    }

    /**
     * 带碰撞的积分。
     *
     * <p>两件事必须分开做，混在一起会漏底（游戏内实测：重力 0.02 / 阻力 0.998 时
     * 8 秒还正常，24 秒后 bbox 高度从 1.0 涨到 275，整团沉到 y=-4400）：
     *
     * <ol>
     *   <li><b>子步进</b>：一 tick 的位移按 {@link #COLLIDE_STEP} 切段。
     *       {@code collideBoundingBox} 只处理「从当前盒扫到目标盒」这一段，
     *       速度到 0.4 格/tick 以上时端点可能已经跨过一整个方块，扫掠盒却不相交，
     *       于是直接穿过去。</li>
     *   <li><b>穿进去之后要能出来</b>：它只挡「移动」，不负责把已经在实体里的粒子推出去。
     *       所以每 tick 先做一次向上探测，已经陷在方块里就顶到方块顶面。</li>
     * </ol>
     */
    private void stepCollide() {
        double speed = Math.sqrt(this.velX * this.velX
                + this.velY * this.velY + this.velZ * this.velZ);
        int steps = (int) Math.ceil(speed / COLLIDE_STEP);
        if (steps < 1) {
            steps = 1;
        } else if (steps > COLLIDE_SUBSTEPS) {
            steps = COLLIDE_SUBSTEPS;
        }
        double stepX = this.velX / steps;
        double stepY = this.velY / steps;
        double stepZ = this.velZ / steps;

        boolean touched = false;
        double nx = 0.0;
        double ny = 0.0;
        double nz = 0.0;
        double impactX = this.velX;
        double impactY = this.velY;
        double impactZ = this.velZ;

        // 每 tick 只做一次：这是「已经陷进去」的补救，不是每个子步都要做的常规检测。
        // 放进循环里最多会跑 8 次 × 600 颗 = 4800 次方块查询/tick。
        this.escapeIfEmbedded();
        for (int s = 0; s < steps; s++) {
            double px = this.rotBaseX + this.offX;
            double py = this.rotBaseY + this.offY;
            double pz = this.rotBaseZ + this.offZ;
            double hw = this.collideHalfExtent();
            // 盒子以粒子中心为中心，不用父类「底面在 y、往上 bbHeight」那套：
            // 渲染时 quad 的中心就是这个点，盒子偏心会让贴地时半个粒子埋进方块。
            net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                    px - hw, py - hw, pz - hw, px + hw, py + hw, pz + hw);
            // 1.21.4 的第一参是 Entity（不是 CollisionContext），且允许 null ——
            // 字节码里 collectColliders 对 entity 有 ifnull 分支，null 时只查世界边界与方块碰撞，
            // 正是粒子需要的语义（粒子不是实体，没有"自己撞自己"要排除）。
            net.minecraft.world.phys.Vec3 clipped = net.minecraft.world.entity.Entity.collideBoundingBox(
                    null,
                    new net.minecraft.world.phys.Vec3(stepX, stepY, stepZ),
                    box, this.level, java.util.List.of());
            this.offX += clipped.x;
            this.offY += clipped.y;
            this.offZ += clipped.z;

            if (Math.abs(clipped.y - stepY) > 1.0E-9) {
                ny = stepY < 0.0 ? 1.0 : -1.0;
                touched = true;
            }
            if (Math.abs(clipped.x - stepX) > 1.0E-9) {
                nx = stepX < 0.0 ? 1.0 : -1.0;
                touched = true;
            }
            if (Math.abs(clipped.z - stepZ) > 1.0E-9) {
                nz = stepZ < 0.0 ? 1.0 : -1.0;
                touched = true;
            }
            if (touched) {
                impactX = this.velX;
                impactY = this.velY;
                impactZ = this.velZ;
                break;
            }
        }

        double nlen = Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (nlen < 0.5) {
            // 一个轴都没裁掉 = 这一 tick 没撞到，速度原样留着继续飞。
            return;
        }
        // 静止门限：贴地的粒子每 tick 会被重力加上一个 gravityAccel 的法向速度，
        // 取它的 2.5 倍，就能把「停在地上抖动」与「真的砸下来」分开。重力为 0 时用常量兜底。
        double minSlam = Math.max(0.02, Math.abs(this.gravityAccel) * 2.5);
        double slam = EngineForces.bounceVelocity(this.rebound, impactX, impactY, impactZ,
                nx / nlen, ny / nlen, nz / nlen,
                this.bounce, this.scatter, this.contactFriction, minSlam,
                this.random.nextFloat(), this.random.nextFloat());
        this.velX = this.rebound[0];
        this.velY = this.rebound[1];
        this.velZ = this.rebound[2];
        if (slam > 0.0) {
            this.hits++;
        }
    }

    /**
     * 已经陷进方块里的话，把自己顶到方块顶面。
     *
     * <p>扫掠碰撞只保证「不会走进去」，不保证「不会在里面」。一旦因为浮点误差或
     * 极端速度陷进去，后续每个 tick 的扫掠都从方块内部开始，粒子就永久卡在下面。
     * 这里向上找 3 格，找到第一个不相交的高度就把 {@code offY} 抬上去。
     */
    private void escapeIfEmbedded() {
        double px = this.rotBaseX + this.offX;
        double py = this.rotBaseY + this.offY;
        double pz = this.rotBaseZ + this.offZ;
        if (!this.intersectsBlock(px, py, pz)) {
            return;
        }
        double limit = this.escapeLiftLimit();
        for (double lift = 0.05; lift <= limit; lift += 0.05) {
            if (!this.intersectsBlock(px, py + lift, pz)) {
                this.offY += lift;
                if (this.velY < 0.0) {
                    this.velY = 0.0;
                }
                return;
            }
        }
    }

    /** 以 {@code (px, py, pz)} 为中心、边长 {@code 2 * collideHalfExtent()} 的盒子是否与任何方块相交。 */
    private boolean intersectsBlock(double px, double py, double pz) {
        double hw = this.collideHalfExtent();
        // 底面抬 1e-4：盒子正好贴着方块顶面时，相交判定在浮点上不分上下，
        // 会把「已经站在地上」误判成「陷在里面」，于是每 tick 都被顶一下，落地后跳个不停。
        net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                px - hw, py - hw + 1.0E-4, pz - hw, px + hw, py + hw, pz + hw);
        // 1.21.4 没有 getBlockCollisionsFromContext(CollisionContext, AABB)，
        // 对应的 public API 是 getBlockCollisions(Entity, AABB)，同样接受 null。
        for (net.minecraft.world.phys.shapes.VoxelShape shape : this.level.getBlockCollisions(null, box)) {
            if (!shape.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** 当前沿世界上方的正弦位移（格）。见 {@link EngineForces#waveOffset} 里为什么不是加速度。 */
    private double waveOffset() {
        return EngineForces.waveOffset(this.waveAccel, this.waveSpeed, this.wavePhase, (float) this.age);
    }

    /**
     * 有没有「需要积分」的力。
     *
     * <p>正弦波不在这里：它是位移而不是加速度（见 {@link EngineForces#waveOffset}），
     * 直接加在最终位置上，不参与速度积分，所以它自己不需要让积分跑起来。
     */
    private boolean forceActive() {
        return this.gravityNow() != 0.0 || this.dragNow() != 1.0
                || this.windX != 0.0 || this.windY != 0.0 || this.windZ != 0.0
                || this.hasAttractor || this.hasVortex || this.collideOn;
    }

    /** 力场当前的速度（诊断用：可加性验证直接读它）。 */
    public double velocityX() {
        return this.velX;
    }

    public double velocityY() {
        return this.velY;
    }

    public double velocityZ() {
        return this.velZ;
    }

    public double offsetX() {
        return this.offX;
    }

    public double offsetY() {
        return this.offY;
    }

    public double offsetZ() {
        return this.offZ;
    }

    /**
     * 让粒子绕 {@code center} 以恒定角速度公转，竖直偏移固定。
     *
     * <p>这是原版给不了的第二件事：原版粒子只有一条直线速度，做圆周运动得每 tick 在表达式里
     * 自己算 sine/cosine。这里把「半径 + 相位 + 角速度 + 高度」存成四个数，每 tick 只做一次
     * 旋转，环带、星云、螺旋臂全都由它搭出来。
     */
    /** 设定公转平面的两个基向量（会被归一化，正交性由调用方保证）。 */
    public void setSpinBasis(double ux, double uy, double uz, double vx, double vy, double vz) {
        double lu = Math.sqrt(ux * ux + uy * uy + uz * uz);
        if (lu > 1.0E-9) {
            this.spinUX = ux / lu;
            this.spinUY = uy / lu;
            this.spinUZ = uz / lu;
        }
        double lv = Math.sqrt(vx * vx + vy * vy + vz * vz);
        if (lv > 1.0E-9) {
            this.spinVX = vx / lv;
            this.spinVY = vy / lv;
            this.spinVZ = vz / lv;
        }
    }

    /**
     * 把公转轴换到任意方向，并就地重投影（半径 / 方位角 / 沿轴高度全部重算）。
     *
     * <p>为什么要重算而不是只换基：{@code setSpin} 收到的 (radius, angle, height) 是按
     * 世界 Y 轴算的。换了轴还沿用旧三元组，形状会整体扭一下再开始转 —— 换轴本该是
     * 视角上的连续变化。
     *
     * <p>基的取法：{@code U = normalize(ref × A)}、{@code V = U × A}。这样「方位角增加」
     * 在 (U,V) 平面里的旋转方向与预览器的 Rodrigues（{@code p·cos − (A×p)·sin}）一致；
     * 轴为 +Y 时直接退回默认基 {@code U=(1,0,0)、V=(0,0,1)}，保证与旧实现逐位相同。
     */
    public void setGroup(String name) {
        this.group = name == null || name.isBlank() ? "default" : name;
    }

    public String groupName() {
        return this.group;
    }

    public void setSpinAxis(double ax, double ay, double az) {
        double len = Math.sqrt(ax * ax + ay * ay + az * az);
        if (len < 1.0E-9) {
            ax = 0.0;
            ay = 1.0;
            az = 0.0;
        } else {
            ax /= len;
            ay /= len;
            az /= len;
        }
        double ux;
        double uy;
        double uz;
        if (Math.abs(ax) < 1.0E-12 && ay > 0.999999 && Math.abs(az) < 1.0E-12) {
            // 轴就是 +Y：直接用默认基。注意仍然要走下面的重投影 ——
            // 「复位」时粒子还带着上一个轴的半径/方位角/高度，跳过重投影会让形状整体跳一下。
            ux = 1.0;
            uy = 0.0;
            uz = 0.0;
        } else {
            double rx = 0.0, ry = 1.0, rz = 0.0;
            if (Math.abs(ax * rx + ay * ry + az * rz) > 0.99) {
                rx = 1.0;
                ry = 0.0;
                rz = 0.0;
            }
            ux = ry * az - rz * ay;
            uy = rz * ax - rx * az;
            uz = rx * ay - ry * ax;
            double lu = Math.sqrt(ux * ux + uy * uy + uz * uz);
            if (lu < 1.0E-9) {
                ux = 1.0;
                uy = 0.0;
                uz = 0.0;
            } else {
                ux /= lu;
                uy /= lu;
                uz /= lu;
            }
        }
        double vx = uy * az - uz * ay;
        double vy = uz * ax - ux * az;
        double vz = ux * ay - uy * ax;
        this.spinAX = ax;
        this.spinAY = ay;
        this.spinAZ = az;
        this.setSpinBasis(ux, uy, uz, vx, vy, vz);
        if (!this.spinning) {
            return;
        }
        double dx = this.baseX - this.spinCenterX;
        double dy = this.baseY - this.spinCenterY;
        double dz = this.baseZ - this.spinCenterZ;
        double along = dx * ax + dy * ay + dz * az;
        double px = dx - ax * along;
        double py = dy - ay * along;
        double pz = dz - az * along;
        double radius = Math.sqrt(px * px + py * py + pz * pz);
        // 从 base 反解基准值时要连着把呼吸和脉动都除回去：base 里半径乘的是
        // breathe * pulse，高度乘的是 breathe。少除一个，换一次轴就把当前的
        // 缩放烤进基准值，再每 tick 乘一遍 —— 表现为「拖一下自转轴，形状越变越大」。
        double breathe = 1.0;
        if (this.breatheAmplitude > 0.0f) {
            breathe += (double) this.breatheAmplitude
                    * Math.sin(this.age * (double) this.breatheSpeed);
        }
        double pulse = 1.0;
        if (this.pulseAmp > 0.0f) {
            pulse += (double) this.pulseAmp * Math.sin(this.age * (double) this.pulseSpeed + this.pulsePhaseNow());
        }
        double scale = breathe * pulse;
        this.spinHeight = Math.abs(breathe) > 1.0E-6 ? along / breathe : along;
        this.spinRadius = Math.abs(scale) > 1.0E-6 ? radius / scale : radius;
        this.spinAngle = Math.atan2(px * vx + py * vy + pz * vz, px * ux + py * uy + pz * uz);
        this.applySpin();
    }

    /** 改自转速度（弧度/tick）。0 = 停住，负值 = 反向。 */
    public void setSpinSpeed(double speed) {
        this.spinSpeed = speed;
    }

    public void setSpin(double centerX, double centerY, double centerZ,
                        double radius, double angle, double speed, double height) {
        this.spinning = true;
        this.spinCenterX = centerX;
        this.spinCenterY = centerY;
        this.spinCenterZ = centerZ;
        this.spinRadius = radius;
        this.spinAngle = angle;
        this.spinSpeed = speed;
        this.spinHeight = height;
        this.applySpin();
    }

    /** 这一颗当前生效的重力：表达式写过就用它的，否则用力场那份。 */
    private double gravityNow() {
        return Double.isNaN(this.exprGravity) ? this.gravityAccel : this.exprGravity;
    }

    /** 这一颗当前生效的阻力（0..1 的保留系数）。 */
    private double dragNow() {
        return Double.isNaN(this.exprFriction) ? this.dragFactor : this.exprFriction;
    }

    private void applySpin() {
        // 呼吸：整团同相、**等比**缩放 —— 半径和沿轴高度乘同一个因子。
        // 之前只乘半径，于是立方体呼吸时横着长、竖着不长（看着变长方体），
        // 球同理变椭球。等比之后形状不变，只是整体大小在进出。
        double breathe = 1.0;
        if (this.breatheAmplitude > 0.0f) {
            breathe += (double) this.breatheAmplitude
                    * Math.sin(this.age * (double) this.breatheSpeed);
        }
        // 脉动：**只推半径、不动高度** —— 这就是它和呼吸的区别（呼吸等比、脉动只沿
        // 半径方向鼓，形状会被压扁一点）。相位可被 pulsewave 按角度错开成一圈波纹。
        double radius = this.spinRadius * breathe;
        if (this.pulseAmp > 0.0f) {
            double wave = Math.sin(this.age * (double) this.pulseSpeed + this.pulsePhaseNow());
            radius *= 1.0 + (double) this.pulseAmp * wave;
        }
        double height = this.spinHeight * breathe;
        double c = Math.cos(this.spinAngle) * radius;
        double s = Math.sin(this.spinAngle) * radius;
        // 只写基准位置；力场偏移在 tick() 里统一叠上去（见 stepForces）
        // 高度沿自转轴走：轴是 Y 时退化成「y + spinHeight」，与旧实现逐位一致。
        this.baseX = this.spinCenterX + this.spinAX * height + this.spinUX * c + this.spinVX * s;
        this.baseY = this.spinCenterY + this.spinAY * height + this.spinUY * c + this.spinVY * s;
        this.baseZ = this.spinCenterZ + this.spinAZ * height + this.spinUZ * c + this.spinVZ * s;
    }

    /**
     * 设成四维形体。**不要**再调 {@link #setSpin} —— {@code applySpin()} 会每 tick
     * 覆写 base，把 {@link #apply4d()} 写下的投影结果冲掉，表现为「形状根本不转」。
     *
     * @param pick   在整条棱上的归一化位置 [0,1)，由调用方按 i/n 算好
     * @param jitter 生成时算好的抖动，见 {@link EnginePrims#jitter4d(int, int)}
     */
    public void set4d(EnginePrims.Poly4d shape, double pick, double jitter,
                      double centerX, double centerY, double centerZ, double radius) {
        this.shape4d = shape;
        this.shape4dPick = pick;
        this.shape4dJitter = jitter;
        this.center4dX = centerX;
        this.center4dY = centerY;
        this.center4dZ = centerZ;
        this.radius4d = radius;
        this.spinning = false;
        this.hasOrbit = false;
        this.butterfly = false;
        this.apply4d();
    }

    // ------------------------------------------------------------------ 蝴蝶

    /**
     * 蝴蝶：位置 = 「这只蝴蝶的飞行轨迹点」 + 「这颗在翅膀上的局部坐标经拍翅变换后的偏移」。
     *
     * <p>为什么不能套 {@link #spinning}/{@link #hasOrbit}：那两个都是刚性变换（整团绕轴转、
     * 整团等比呼吸），而拍翅是<b>逐颗的</b>——同一只蝴蝶的每颗粒子有自己的展向坐标，
     * 展向分量乘 cos、竖直分量乘 |w|·sin，两者相加才是翅膀。用一个刚体变换做不出来。
     *
     * <p>与 {@link #apply4d()} 同一个思路：存参数、每 tick 现算，不读当前位置。
     * 这样轨迹是确定的（同样的种子每次飞一样），也不会因为表达式/力场的偏移而漂走。
     */
    private boolean butterfly;
    /** 飞行区域中心。 */
    private double bfCenterX;
    private double bfCenterY;
    private double bfCenterZ;
    /** 飞行区域半尺寸（格）。竖直方向只用它的 55%，否则全幅会撞地/撞顶。 */
    private double bfSpan;
    /** 飞行速度倍率（时间轴缩放）。 */
    private double bfSpeed;
    /** 这只蝴蝶的三条 Lissajous 的相位与角频率。三者不可公约，轨迹才不闭合。 */
    private double bfPhX;
    private double bfPhY;
    private double bfPhZ;
    private double bfFreqX;
    private double bfFreqY;
    private double bfFreqZ;
    /** 展向坐标 [-1,1]，带符号区分左右翅；0 是身体中线。 */
    private double bfW;
    /** 前后坐标（单位为「半展长」），负=头、正=尾。 */
    private double bfV;
    /** 这只蝴蝶的半展长（格）。 */
    private double bfWingSpan;
    /** 拍翅相位与角速度（弧度/tick）。 */
    private double bfFlapPhase;
    private double bfFlapSpeed;

    /**
     * 设成蝴蝶的一颗粒子。
     *
     * @param w      展向 [-1,1]，带符号区分左右翅
     * @param v      前后（单位为半展长，负=头）
     * @param wingSpan 半展长（格）
     */
    public void setButterfly(double centerX, double centerY, double centerZ,
                             double areaSpan, double speed,
                             double phX, double phY, double phZ,
                             double freqX, double freqY, double freqZ,
                             double w, double v,
                             double wingSpan, double flapPhase, double flapSpeed) {
        this.butterfly = true;
        // 与另外三种位置来源互斥：留着 spinning 会让 applySpin 每 tick 覆写 base。
        this.spinning = false;
        this.hasOrbit = false;
        this.shape4d = null;
        this.bfCenterX = centerX;
        this.bfCenterY = centerY;
        this.bfCenterZ = centerZ;
        this.bfSpan = areaSpan;
        this.bfSpeed = speed;
        this.bfPhX = phX;
        this.bfPhY = phY;
        this.bfPhZ = phZ;
        this.bfFreqX = freqX;
        this.bfFreqY = freqY;
        this.bfFreqZ = freqZ;
        this.bfW = w;
        this.bfV = v;
        this.bfWingSpan = wingSpan;
        this.bfFlapPhase = flapPhase;
        this.bfFlapSpeed = flapSpeed;
        this.applyButterfly();
    }

    /** 是否蝴蝶。 */
    public boolean isButterfly() {
        return this.butterfly;
    }

    /** 蝴蝶的展向坐标（诊断用：`engine dump` 靠它区分左右翅）。 */
    public double butterflyW() {
        return this.bfW;
    }

    /**
     * 按当前 age 把「飞行轨迹 + 拍翅」算成绝对位置写进 base。
     *
     * <p>三个必须遵守的点：
     * <ol>
     *   <li><b>轨迹用 Lissajous，不用逐帧随机</b>：随机游走会急停急转、还会撞出区域；
     *       三条不可公约频率的正弦叠出来是「永不重复但处处平滑」，才像有目的地飞。</li>
     *   <li><b>拍翅要同时做两件事</b>：展向乘 cos（翅膀收拢/展开）、外侧按 |w|·sin 抬高
     *       （翼尖上抬）。只做前者是「一张纸在伸缩」，只做后者是「一条波浪线」，
     *       两个一起才是翅膀。</li>
     *   <li><b>翼尖滞后</b>：|w| 越大相位越晚。真实翅膀有弧度，翼尖总是比翅根慢半拍；
     *       不滞后时翅膀是块平板，侧看就是一条直线。</li>
     * </ol>
     */
    private void applyButterfly() {
        // age 是 tick（20/秒）。少了这道换算，整条轨迹会被放大 20 倍：实测单颗 28 格/秒。
        double sec = (double) this.age * 0.05;
        // bfSpeed 是线速度（格/秒），除以振幅得角速度 —— 飞区拉大时线速度才不会跟着一起放大。
        double omega = this.bfSpeed / Math.max(0.5, this.bfSpan);
        double ax = sec * omega * this.bfFreqX + this.bfPhX;
        double ay = sec * omega * this.bfFreqY + this.bfPhY;
        double az = sec * omega * this.bfFreqZ + this.bfPhZ;
        double px = this.bfCenterX + this.bfSpan * Math.sin(ax);
        double py = this.bfCenterY + this.bfSpan * 0.55 * Math.sin(ay);
        double pz = this.bfCenterZ + this.bfSpan * Math.sin(az);
        // 解析导数当速度：差分在首帧会给 0，朝向会突然翻；而且差分要存上一 tick 的位置。
        double vx = this.bfFreqX * Math.cos(ax);
        double vy = this.bfFreqY * 0.55 * Math.cos(ay);
        double vz = this.bfFreqZ * Math.cos(az);
        double vlen = Math.sqrt(vx * vx + vy * vy + vz * vz);
        if (vlen < 1.0E-9) {
            vx = 0.0;
            vy = 0.0;
            vz = -1.0;
            vlen = 1.0;
        }
        double fx = vx / vlen;
        double fy = vy / vlen;
        double fz = vz / vlen;
        // 侧向 = 前进 × 世界上方。叉积顺序写反只影响左右翅对调（蝴蝶左右对称看不出来），
        // 但翼尖滞后的方向会跟着反 —— 这里按 forward×up 定，退化成竖直时换参考轴。
        double sx = -fz;
        double sy = 0.0;
        double sz = fx;
        double sl = Math.sqrt(sx * sx + sz * sz);
        if (sl < 1.0E-6) {
            sx = 1.0;
            sy = 0.0;
            sz = 0.0;
        } else {
            sx /= sl;
            sz /= sl;
        }
        // 再正交化一次得到「机背向上」：翅膀绕前进轴转，转平面就是 (侧向, 上) 张成的。
        double ux = sy * fz - sz * fy;
        double uy = sz * fx - sx * fz;
        double uz = sx * fy - sy * fx;
        double ul = Math.sqrt(ux * ux + uy * uy + uz * uz);
        if (ul < 1.0E-6) {
            ux = 0.0;
            uy = 1.0;
            uz = 0.0;
        } else {
            ux /= ul;
            uy /= ul;
            uz /= ul;
        }
        // 爬升相位：ay 的余弦就是这一只在飞区里的升降方向（+1 正在爬、-1 正在落）。
        // 拍翅的节奏与幅度都跟着它走 —— 上爬时扇得更快更大，下落时收力滑翔。
        // 少了这一层，每只蝴蝶一辈子只有一个节拍，看着像上发条的玩具。
        double climb = Math.cos(ay);
        // 拍翅角：0.60 ± (0.44+0.16·climb) 弧度 —— 从贴平（0°）抬到约 58°~72°，
        // 不是上下对称的 ±71°。真实昆虫的翅膀不会翻到身体下方，对称摆会让它看着像螺旋桨。
        double lag = Math.abs(this.bfW) * 0.50;
        // 拍翅用同一个秒制时钟（bfFlapSpeed 是弧度/秒），别再用 age —— 两者量纲混用正是上面那个坑。
        // 再叠一个二次谐波把波形压得不对称：下拍快、上抬慢，节拍才不像节拍器。
        //
        // 光有谐波还不够："匀速摆"和"扇几下再滑一段"是两种完全不同的读感，前者像上了发条。
        // 这里用一个慢包络（周期的 5.5 倍）把振幅压成 0.35~1.0 起伏 —— 包络低谷时翅膀几乎
        // 收平、整只顺着速度滑过去，高点时连着扇。每只的包络相位取自 bfPhX，所以一群里
        // 有的在扇、有的在滑，不会整群同时停。
        double glide = 0.675 + 0.325 * Math.sin(sec * this.bfFlapSpeed * 0.18 + this.bfPhX);
        // 频率调制必须进「有界项」。上一版写成 sec*(1.0+0.42*climb)，而 climb 自己随时间变，
        // d(beat)/dt 就不再是常数：实测瞬时频率会在 0.2 Hz 与 43 Hz 之间漂，中途还会倒着扇，
        // 看起来就是翅膀在抽。∫cos(ay)dt = sin(ay)/(omega*fy) 是有界的，用它做相位补偿，
        // 节拍就稳在 bfFlapSpeed 附近（同样的取点实测 3.1~3.3 Hz 不变）。
        double climbPhase = Math.sin(ay) / Math.max(1.0E-6, omega * this.bfFreqY);
        double beat = this.bfFlapPhase + this.bfFlapSpeed * (sec + 0.42 * climbPhase) - lag;
        // 二次谐波只留一点点：它让下拍快、上抬慢，但给多了波形会出现尖顶，19 帧一个周期时
        // 尖顶就是肉眼看到的「一抽一抽」。
        double wave = Math.sin(beat) + 0.10 * Math.sin(2.0 * beat);
        double flap = 0.62 + (0.40 + 0.14 * climb) * glide * wave;
        double cs = Math.cos(flap);
        double sn = Math.sin(flap);
        double span = this.bfW * this.bfWingSpan * cs;
        double lift = Math.abs(this.bfW) * this.bfWingSpan * sn * 0.85;
        // 前后：翅形轮廓给的纵向偏移。翅膀绕前进轴转，纵向不受拍翅影响。
        // bfV 的负值代表头，而 f 是前进方向 —— 少了这个负号，整只会尾朝前飞。
        double fore = -this.bfV * this.bfWingSpan;
        // 身体俯仰：爬升时抬头、下滑时低头。永远水平的蝴蝶像一张漂着的纸片，
        // 有了俯仰才读得出「它在往那边去」。
        double pitch = 0.30 * climb;
        double cp = Math.cos(pitch);
        double sp = Math.sin(pitch);
        double foreF = fore * cp;
        double foreU = fore * sp;
        this.baseX = px + sx * span + ux * (lift + foreU) + fx * foreF;
        this.baseY = py + sy * span + uy * (lift + foreU) + fy * foreF;
        this.baseZ = pz + sz * span + uz * (lift + foreU) + fz * foreF;
    }

    /** 是否四维形体。 */
    public boolean is4d() {
        return this.shape4d != null;
    }

    private static final double[] SHAPE4D_TMP = new double[4];
    private static final double[] SHAPE4D_OUT = new double[3];

    /**
     * 按当前全局转角把四维点投到三维，写 base。
     *
     * <p>转角来自 {@link EngineParticles#rot4d()} 的全局缓存 —— 绝不能在这里自己累加，
     * 那样转速会乘上粒子数（一万颗时一秒钟转几十圈）。
     */
    private void apply4d() {
        if (this.shape4d == null) {
            return;
        }
        double radius = this.radius4d;
        if (this.pulseAmp > 0.0f) {
            // 与 applySpin 同一套脉动语义：相位沿角度错开 = 一圈波纹在形状上跑
            double wave = Math.sin(this.age * (double) this.pulseSpeed + this.pulsePhaseNow());
            radius *= 1.0 + (double) this.pulseAmp * wave;
        }
        if (this.breatheAmplitude > 0.0f) {
            // 与 applySpin 同一套呼吸语义：整团同相胀缩
            radius *= 1.0 + (double) this.breatheAmplitude
                    * Math.sin(this.age * (double) this.breatheSpeed);
        }
        EnginePrims.wire4d(this.shape4d, this.shape4dPick, this.shape4dJitter, SHAPE4D_TMP);
        EnginePrims.project4d(SHAPE4D_TMP[0], SHAPE4D_TMP[1], SHAPE4D_TMP[2], SHAPE4D_TMP[3],
                EngineParticles.rot4d(), EnginePrims.PERSP4D, radius, SHAPE4D_OUT);
        this.baseX = this.center4dX + SHAPE4D_OUT[0];
        this.baseY = this.center4dY + SHAPE4D_OUT[1];
        this.baseZ = this.center4dZ + SHAPE4D_OUT[2];
    }

    /**
     * 给自转形状加呼吸：整团半径一起进出。
     *
     * <p>与 {@link #setOrbit} 的区别是不带轨道信息 —— 呼吸只是半径的一个乘子，挂在
     * {@code applySpin()} 里就够了。2026-11-25 之前呼吸只对球壳有效（{@code setOrbit}
     * 只在 {@code spawnShell} 调过），面板铺环带时拖呼吸滑杆什么都没发生。
     */
    public void setBreathe(float amplitude, float speed) {
        this.breatheAmplitude = amplitude;
        this.breatheSpeed = speed;
    }

    /** 给公转加脉动：半径按正弦起伏，相位由形状自己给，做出「波纹一圈圈跑」的感觉。 */
    public void setPulse(float amplitude, float speed, float phase) {
        this.pulseAmp = amplitude;
        this.pulseSpeed = speed;
        this.pulsePhase = phase;
    }

    /**
     * 只改脉动的幅度与速度，**保留相位**。
     *
     * <p>面板与命令都走这条：调用方手里没有「这颗粒子在形状上的角度」，
     * 用四参版本重设会把相位抹成同一个值 —— 波纹模式会当场退化成一齐胀缩。
     */
    public void setPulseAmp(float amplitude, float speed) {
        this.pulseAmp = amplitude;
        this.pulseSpeed = speed;
    }

    /** 当前该用的脉动相位：整体呼吸模式恒为 0，波纹模式才是这颗粒子的角度。 */
    private float pulsePhaseNow() {
        return EngineParticles.pulseWave() ? this.pulsePhase : 0.0f;
    }

    /** 公转是否启用，渲染端据此判断形状中心。 */
    public boolean isSpinning() {
        return this.spinning;
    }

    /**
     * 原版在这个类上是走不通的：{@code ParticleGroupMixin} 把
     * {@code ParticleGroup.tickParticle} 里那次 {@code Particle.tick()} 换成了
     * {@code IParticle.customTick()}，而所有粒子都被 {@code ParticleMixin} 补上了这个接口。
     * 于是 {@link #tick()} 对自研粒子<b>根本不会被调用</b> —— 运动逻辑写在那里等于没写。
     * 这里转一手，保证每 tick 走的还是本类的那套位置更新。
     */
    public void customTick() {
        if (!this.updateRange()) {
            return;
        }
        this.pushTrail();
        this.tick();
    }

    /**
     * 按 {@code engine range} 决定这一 tick 是不是挂起，并算出淡出系数。
     *
     * <p>必须每 tick 重算而不是"挂起后就不再管"：挂起的粒子照样会被组 tick 到，
     * 只是在这里提前返回，玩家走近的那一刻它自己就醒了，不需要谁去遍历唤醒。
     *
     * @return 是否继续推进（false = 挂起）
     */
    private boolean updateRange() {
        if (!this.everTicked) {
            // 见 everTicked 的注释：第一 tick 必须完整走完，形状才有位置。
            this.everTicked = true;
            return true;
        }
        if (this.rangeFar <= 0.0) {
            this.suspended = false;
            this.rangeFade = 1.0f;
            return true;
        }
        double d2 = EngineParticles.viewDistanceSq(this.xPos(), this.yPos(), this.zPos());
        if (d2 > this.rangeFar * this.rangeFar) {
            this.suspended = true;
            return false;
        }
        this.suspended = false;
        double d = Math.sqrt(d2);
        if (d <= this.rangeNear || this.rangeFar <= this.rangeNear) {
            this.rangeFade = 1.0f;
        } else {
            this.rangeFade = (float) ((this.rangeFar - d) / (this.rangeFar - this.rangeNear));
        }
        return true;
    }

    /** 这一 tick 是否被显示距离挂起（挂起的粒子不推进、不进渲染列表）。 */
    public boolean isSuspended() {
        return this.suspended;
    }

    /** 显示距离的淡出系数：{@code rangeNear} 内是 1，到 {@code rangeFar} 线性降到 0。 */
    public float rangeFade() {
        return this.rangeFade;
    }

    /**
     * 设定显示距离。{@code near <= 0 && far <= 0} 等于关闭。
     *
     * <p>顺手把挂起标记清掉：关掉这个功能时，之前挂起的粒子必须当场恢复，
     * 否则它们要等下一次 {@link #customTick()} 才醒 —— 而那正是它们不参与的东西。
     */
    public void setRange(double near, double far) {
        this.rangeNear = Math.max(0.0, near);
        this.rangeFar = Math.max(0.0, far);
        if (this.rangeFar <= 0.0) {
            this.suspended = false;
            this.rangeFade = 1.0f;
        }
    }

    /**
     * 把当前世界坐标压进拖影历史。
     *
     * <p>在 {@link #tick()} 之前记录，所以 {@code trail(0)} 就是这一帧开始时粒子所在处，
     * 和渲染用的插值位置只差一个 tick，用来做 1~4 tick 的短尾足够了。
     */
    private void pushTrail() {
        for (int i = TRAIL_MAX - 1; i > 0; i--) {
            this.trailX[i] = this.trailX[i - 1];
            this.trailY[i] = this.trailY[i - 1];
            this.trailZ[i] = this.trailZ[i - 1];
        }
        this.trailX[0] = this.xPos();
        this.trailY[0] = this.yPos();
        this.trailZ[0] = this.zPos();
        if (this.trailCount < TRAIL_MAX) {
            this.trailCount++;
        }
    }

    /** 目前攒了几段历史位置（刚生成时是 0，之后每 tick 加一，封顶 {@link #TRAIL_MAX}）。 */
    public int trailCount() {
        return this.trailCount;
    }

    public double trailX(int index) {
        return this.trailX[clampTrail(index)];
    }

    public double trailY(int index) {
        return this.trailY[clampTrail(index)];
    }

    public double trailZ(int index) {
        return this.trailZ[clampTrail(index)];
    }

    private static int clampTrail(int index) {
        return Math.max(0, Math.min(TRAIL_MAX - 1, index));
    }

    @Override
    public void tick() {
        // 先让原版 tick 跑（它会 xo=x、age++、按 gravity/friction 动位置、判寿命），
        // 但我们把速度全置 0 且 lifetime 顶到 MAX_VALUE，所以它实际上什么都不做。
        super.tick();
        this.roll += this.rollSpeed;
        if (this.shape4d != null) {
            // 四维形体走自己的分支：位置完全由投影决定。
            // set4d 已经把 spinning/hasOrbit 置 false，这里显式写出来是为了让
            // 「四维」在代码里看得见，而不是靠两个 false 隐式表达。
            this.apply4d();
        } else if (this.butterfly) {
            // 蝴蝶走自己的分支：位置 = 飞行轨迹 + 逐颗拍翅变换，见 applyButterfly。
            this.applyButterfly();
        } else if (this.spinning) {
            this.spinAngle += this.spinSpeed;
            this.applySpin();
        } else if (this.hasOrbit) {
            // 呼吸与脉动共用一条半径：呼吸是"整壳一起进出"，脉动是"每颗按自己的相位胀缩"。
            // 两者都没有时不做任何位置写入（否则每 tick 白算一次，还会跟服务端位置打架）。
            double scale = 1.0;
            if (this.breatheAmplitude > 0.0f) {
                scale += (double) this.breatheAmplitude
                        * Math.sin(this.age * (double) this.breatheSpeed + (double) this.phase);
            }
            if (this.pulseAmp > 0.0f) {
                scale += (double) this.pulseAmp
                        * Math.sin(this.age * (double) this.pulseSpeed + (double) this.pulsePhaseNow());
            }
            if (scale != 1.0) {
                double r = this.shellRadius * scale;
                this.baseX = this.orbitCenterX + this.dirX * r;
                this.baseY = this.orbitCenterY + this.dirY * r;
                this.baseZ = this.orbitCenterZ + this.dirZ * r;
            }
        }
        // 表达式在力场之前跑：它读的是「轨道位置 + 当前偏移」，给回的增量再交给力场积分。
        // 顺序反过来会让表达式看到上一帧的旧速度，自激。
        this.applyExpression();
        // 表达式写的是速度，速度必须被积分成位移，否则表达式等于没接 ——
        // stepForces 在没有任何力场时加速度为 0，正好只做「速度 → 位移」这一步，
        // 所以这两条路走同一个积分函数，不必为表达式单独写一份。
        if (this.forceActive() || this.expression != null) {
            this.stepForces();
        }
        if (this.forceActive() || this.expression != null || this.spinning || this.hasOrbit
                || this.butterfly
                || this.shape4d != null || this.waveAccel != 0.0 || this.collideOn
                || this.exprOffX != 0.0 || this.exprOffY != 0.0 || this.exprOffZ != 0.0) {
            // 有涡流时用旋转后的基准（涡流转的是基准，不是偏移，理由见 updateVortex）。
            // 没有涡流时必须读 base：自转/轨道每 tick 重写 base，而 rotBase 只在
            // stepForces 里同步 —— 只开自转、不开涡流时 stepForces 根本不跑，
            // 用 rotBase 会让粒子冻在第一帧的位置。
            if (this.hasVortex) {
                this.setPos(this.rotBaseX + this.offX + this.exprOffX,
                        this.rotBaseY + this.offY + this.exprOffY + this.waveOffset(),
                        this.rotBaseZ + this.offZ + this.exprOffZ);
            } else {
                this.setPos(this.baseX + this.offX + this.exprOffX,
                        this.baseY + this.offY + this.exprOffY + this.waveOffset(),
                        this.baseZ + this.offZ + this.exprOffZ);
            }
        }
    }

    /**
     * 1.21.4 的渲染入口：返回原版的 {@code CUSTOM} 常量。
     *
     * <p>为什么是 CUSTOM 而不是自建一个 {@code ParticleRenderType}：
     * 1.21.4 的 {@code ParticleEngine.render} 只遍历一张写死的 {@code RENDER_ORDER}
     * （{@code List.of(TERRAIN_SHEET, PARTICLE_SHEET_OPAQUE, PARTICLE_SHEET_TRANSLUCENT)}，
     * 不可变、没有 Fabric 的替换 mixin），自建类型进不去那张表就永远不会被画。
     * 而 {@code CUSTOM} 在循环<b>之后</b>被单独取出来走 {@code renderCustomParticles}，
     * 那条路是原版给"自己写顶点"留的官方口子 —— 也正是我们要的。
     */
    @Override
    public ParticleRenderType getRenderType() {
        return ParticleRenderType.CUSTOM;
    }

    /**
     * {@code Particle} 的另一个抽象方法，只在非 CUSTOM 通道被调。
     *
     * <p>我们的 {@link #getRenderType()} 恒返回 {@code CUSTOM}，所以原版永远不会走这条路；
     * 但抽象方法必须实现。空实现是如实表达"这条路径我们不参与"，
     * 而不是留一个看起来能画、实际画不出来的假实现。
     */
    @Override
    public void render(com.mojang.blaze3d.vertex.VertexConsumer buffer,
                       net.minecraft.client.Camera camera, float partialTickTime) {
        // 顶点由 renderCustom -> EngineParticleGroup.renderOnce 统一写。
    }

    /**
     * 自绘顶点。原版 {@code renderCustomParticles} 每颗调一次，
     * 传入的是单位 {@code PoseStack} 和一个共享的 {@code MultiBufferSource}。
     *
     * <p>真正的顶点由 {@link EngineParticleGroup} 的渲染状态统一写 ——
     * 那里一次处理全组（按相机距离排序、扁平化、写缓冲），比逐颗各写一次少几十万次
     * 虚调用。所以这里只负责"第一颗触发一次整组绘制"，其余直接返回。
     */
    @Override
    public void renderCustom(com.mojang.blaze3d.vertex.PoseStack poseStack,
                             net.minecraft.client.renderer.MultiBufferSource bufferSource,
                             net.minecraft.client.Camera camera, float partialTickTime) {
        // 原版 renderCustomParticles 的形参是 MultiBufferSource，但实际传进来的
        // 一定是 BufferSource（render 里那个）—— endBatch(RenderType) 只在子类型上有。
        if (!(bufferSource instanceof net.minecraft.client.renderer.MultiBufferSource.BufferSource bs)) {
            return;
        }
        EngineParticleGroup group = EngineParticleGroup.current();
        if (group != null) {
            // 帧标识用 "相机对象 + 当前 tick 计数" 太脆（同一帧里相机实例不变但会被重建）。
            // 用调用栈之外的东西：ParticleEngine 每帧只把 CUSTOM 队列的同一个 Queue 实例
            // 传给 renderCustomParticles，而这个方法对每颗粒子调一次 ——
            // 所以拿"这一颗粒子自己"当标识没有意义，改成用队列：见 group.renderOnce 的实现，
            // 它内部用 group 自己维护的 frameKey（由 extractRenderState 里的计数器推进）。
            group.renderOnce(bs, camera, partialTickTime);
        }
    }

    /**
     * 光照图坐标。
     *
     * <p>覆盖父类只有一个目的：让粒子能选「自发光」。原版所有 quad 粒子都必须跟着环境光照走
     * （{@code getLightColor} 按世界位置查光照图），所以自发光效果只能靠实体/方块模型做；
     * 而我们在 {@code 0xF000F0} 这条路上顺手拿到了它。
     *
     * <p>注意：这是**参数级**的自发光，不影响阴影投射 —— 粒子在 Iris 的 shadow pass 里
     * 仍然按 {@code SHADOW_PARTICLES} 程序投影。要真正不投影得改 ShadowRenderer。
     */
    @Override
    public int getLightColor(float partialTickTime) {
        return this.lightMode == LIGHT_FULL ? FULL_BRIGHT : super.getLightColor(partialTickTime);
    }

    public int mode() {
        return this.mode;
    }

    /**
     * 是否设过绕心轨道（{@link #setOrbit}）。渲染端用它判断能不能拿到"形状中心"，
     * 拿不到就不做深度补偿。
     */
    public boolean hasOrbit() {
        return this.shellRadius > 0.0;
    }

    public double orbitCenterX() {
        return this.orbitCenterX;
    }

    public double orbitCenterY() {
        return this.orbitCenterY;
    }

    public double orbitCenterZ() {
        return this.orbitCenterZ;
    }

    public float roll() {
        return this.roll;
    }

    public void setRollSpeed(float rollSpeed) {
        this.rollSpeed = rollSpeed;
    }

    public float size() {
        return this.size;
    }

    public void setSize(float size) {
        this.size = size;
    }

    public void setColor(int argb) {
        this.packed = argb;
        this.baseRed = ((argb >> 16) & 0xFF) / 255.0f;
        this.baseGreen = ((argb >> 8) & 0xFF) / 255.0f;
        this.baseBlue = (argb & 0xFF) / 255.0f;
        this.alpha = ((argb >> 24) & 0xFF) / 255.0f;
        // 走一遍色调重算：基准色换成新的之后，之前调的色相/饱和度仍然要生效。
        this.retint();
    }

    /** 设置色相旋转（度）与饱和度倍率，并立刻按基准色重算。 */
    public void setTint(float hueDegrees, float saturation) {
        this.tintHue = hueDegrees;
        this.tintSat = Math.max(0.0f, Math.min(4.0f, saturation));
        this.retint();
    }

    public float tintHue() {
        return this.tintHue;
    }

    public float tintSaturation() {
        return this.tintSat;
    }

    /**
     * 按基准色 + 当前色相/饱和度重算 {@code red/green/blue} 并重打包。
     *
     * <p>走 HSV：RGB→HSV 拿色相与饱和度，色相加偏移、饱和度乘倍率，再转回来。
     * 不用 YIQ 矩阵是因为它在灰度附近会把极暗/极亮的颜色推向品红，
     * 而粒子大部分是暗背景上的亮色，HSV 的行为更可预期。
     */
    public void retint() {
        float r = this.baseRed;
        float g = this.baseGreen;
        float b = this.baseBlue;
        if (this.tintHue != 0.0f || this.tintSat != 1.0f) {
            float max = Math.max(r, Math.max(g, b));
            float min = Math.min(r, Math.min(g, b));
            float delta = max - min;
            float h = 0.0f;
            if (delta > 1.0E-6f) {
                if (max == r) {
                    h = ((g - b) / delta + 6.0f) % 6.0f;
                } else if (max == g) {
                    h = (b - r) / delta + 2.0f;
                } else {
                    h = (r - g) / delta + 4.0f;
                }
            }
            float s = max <= 1.0E-6f ? 0.0f : delta / max;
            float v = max;
            h = (h + this.tintHue / 60.0f) % 6.0f;
            if (h < 0.0f) {
                h += 6.0f;
            }
            s = Math.max(0.0f, Math.min(1.0f, s * this.tintSat));
            int sector = (int) Math.floor(h);
            float f = h - sector;
            float p = v * (1.0f - s);
            float q = v * (1.0f - s * f);
            float t = v * (1.0f - s * (1.0f - f));
            switch (sector) {
                case 0 -> { r = v; g = t; b = p; }
                case 1 -> { r = q; g = v; b = p; }
                case 2 -> { r = p; g = v; b = t; }
                case 3 -> { r = p; g = q; b = v; }
                case 4 -> { r = t; g = p; b = v; }
                default -> { r = v; g = p; b = q; }
            }
        }
        this.red = r;
        this.green = g;
        this.blue = b;
        this.repackColor();
    }

    /**
     * 重新按当前 {@code colorGain} 打包颜色。
     *
     * <p>为什么不在 {@code argb()} 里现算：一帧要取十万次，
     * 每次三个乘法和一次向下取整在渲染线程上是实打实的开销。
     * 而 {@code colorGain} 只在 {@code /particlex engine lum} 时变一次，
     * 那时把全场粒子扫一遍重打包，比每帧每颗都算便宜得多。
     */
    public void repackColor() {
        this.packed = packArgb(this.red * this.colorGain, this.green * this.colorGain,
                this.blue * this.colorGain, this.alpha);
    }

    /** 设置亮度倍率并立刻重打包，供 {@code /particlex engine lum} 批量调用。 */
    public void setColorGain(float gain) {
        this.colorGain = Math.max(0.05f, Math.min(4.0f, gain));
        this.repackColor();
    }

    public float colorGain() {
        return this.colorGain;
    }

    /**
     * 这颗自己的光晕层数覆盖：0 = 跟随全局 {@code engine glow}，1..3 = 按自己来。
     *
     * <p>为什么需要逐颗的：全局 {@code glow} 是整场粒子共用的一个开关，调它就是改整场。
     * 蝴蝶是塞在别的效果中间的小装饰，为了让它发光而把整场都提成三层，
     * 会把旁边那些本来就该是"实心点"的造型一起糊掉。默认 0 表示不覆盖，
     * 所以除蝴蝶以外没有任何行为变化。
     */
    private int glowBoost;

    public void setGlowBoost(int layers) {
        this.glowBoost = Math.max(0, Math.min(3, layers));
    }

    public int glowBoost() {
        return this.glowBoost;
    }

    public int argb() {
        return this.packed;
    }

    public float red() {
        return this.red;
    }

    /*
     * 下面三个是**渲染专用**的通道值：已经乘上亮度增益并夹到 0..1。
     *
     * 为什么不能直接用 red()/green()/blue()：那三个是配色算出来的原始值，
     * 而 quad 通道（光影下唯一还能画的那条）走的是这一组。亮度增益原先只写进了
     * packed（只有自建通道读），于是 engine lum 在 quad 通道上完全不生效 ——
     * 实测 lum 80 到 300 四档截图几乎一模一样，就是这个原因。
     */
    public float renderRed() {
        return clamp01(this.red * this.colorGain);
    }

    public float renderGreen() {
        return clamp01(this.green * this.colorGain);
    }

    public float renderBlue() {
        return clamp01(this.blue * this.colorGain);
    }

    public float green() {
        return this.green;
    }

    public float blue() {
        return this.blue;
    }

    public float alphaValue() {
        return this.alpha;
    }

    public void setUv(float u0, float u1, float v0, float v1) {
        this.u0 = u0;
        this.u1 = u1;
        this.v0 = v0;
        this.v1 = v1;
    }

    public float u0() {
        return this.u0;
    }

    public float u1() {
        return this.u1;
    }

    public float v0() {
        return this.v0;
    }

    public float v1() {
        return this.v1;
    }

    public void setLightMode(int lightMode) {
        this.lightMode = lightMode;
    }

    public int lightMode() {
        return this.lightMode;
    }

    /**
     * 当前坐标的只读访问器。
     *
     * <p>父类把 x/y/z 声明成 protected，而 {@link EngineParticleGroup} 不是 Particle 的子类，
     * 跨包也访问不到。这里显式暴露三个 getter，比在组里调 {@code lerpX(1.0f)} 少一次插值算术。
     */
    public double xPos() {
        return this.x;
    }

    public double yPos() {
        return this.y;
    }

    public double zPos() {
        return this.z;
    }

    /** 供渲染状态读取插值后的位置：26.3 的渲染是「模拟 20Hz + 渲染插值」。 */
    public double lerpX(float partialTickTime) {
        return this.xo + (this.x - this.xo) * partialTickTime;
    }

    public double lerpY(float partialTickTime) {
        return this.yo + (this.y - this.yo) * partialTickTime;
    }

    public double lerpZ(float partialTickTime) {
        return this.zo + (this.z - this.zo) * partialTickTime;
    }

    /** 到某点的距离平方。深度排序只比大小，省一次开方。 */
    public double squaredDistanceTo(net.minecraft.world.phys.Vec3 point) {
        double dx = this.x - point.x;
        double dy = this.y - point.y;
        double dz = this.z - point.z;
        return dx * dx + dy * dy + dz * dz;
    }
    /** 临时排障：把这颗粒子的关键渲染参数打成一行，用 `engine lastp` 读出来。 */
    public String debugSummary() {
        return "size=" + size() + " alpha=" + alphaValue() + " lifeA=" + lifeAlpha()
                + " lifeS=" + lifeScale() + " rgb=" + renderRed() + "," + renderGreen() + "," + renderBlue()
                + " mode=" + mode + " light=" + lightMode() + " age=" + age + " life=" + lifetime
                + " alive=" + isAlive() + " spin=" + spinning + " orbit=" + hasOrbit()
                + " pos=" + x + "," + y + "," + z + " grp=" + getRenderType();
    }

}