package com.isgk.pc.client.engine;

import net.fabricmc.fabric.api.client.particle.v1.ParticleGroupRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/**
 * 自研粒子引擎的入口：注册一条独立的 {@link ParticleRenderType}，
 * 让 {@code ParticleEngine} 把我们的粒子交给 {@link EngineParticleGroup} 管理。
 *
 * <p>整条链上要用的四个挂点全是公开 API ——
 * {@code ParticleGroupRegistry.register} 负责把自定义组塞进 {@code RENDER_ORDER}（Fabric 的
 * {@code ParticleEngineMixin} 已经把那个不可变 List 换成 ArrayList），
 * {@code ParticleGroup.add} 是 public 可覆盖，{@code ParticleGroupRenderState.submit}
 * 只有一个方法，{@code SubmitNodeCollector.submitQuadParticleGroup} 是原版给自己粒子
 * 留的提交口。现有的四个 mixin（Particle / ParticleGroup / SingleQuadParticle / ChatComponent）
 * 一个都不用动。
 *
 * <p><b>P2″ 相对 P2′ 的关键变化</b>：渲染不再自己写顶点（走 {@code submitCustomGeometry}），
 * 而是填 {@code QuadParticleRenderState} 交回原版管线。原因是自建管线在 Iris 光影下
 * 整条不画 —— 见 {@link EngineParticleRenderState} 的类注释。
 */
public final class EngineParticles {

    /**
     * 独立的渲染类型。名字与缩写会出现在 {@code /particlex stats count} 的
     * {@code ParticleEngine.countParticles()} 输出里（格式 "缩写+空格+数量"），
     * 用 "EG" 是为了和原版的 SQ / T 区分开。
     */
    public static final ParticleRenderType RENDER_TYPE = new ParticleRenderType("isgk_engine", "EG");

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

    public static void register() {
        ParticleGroupRegistry.register(RENDER_TYPE, EngineParticleGroup::new);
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

    public static int spawnShell(ClientLevel level, Vec3 center, double radius, int count, int mode,
                                 double sizeScale, int lightMode) {
        if (count <= 0) {
            return 0;
        }
        // 图集未就绪时 sprite() 返回 null（只有进世界前才会发生），给一个单位矩形占位，
        // 绝不在这里空指针 —— 那种崩溃点离真正的原因太远。
        TextureAtlasSprite tex = sprite();
        float u0 = tex == null ? 0.0f : tex.getU0();
        float u1 = tex == null ? 1.0f : tex.getU1();
        float v0 = tex == null ? 0.0f : tex.getV0();
        float v1 = tex == null ? 1.0f : tex.getV1();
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
            EngineParticle p = new EngineParticle(level, x, y, z, mode);
            // 每颗粒子绕自己的轴慢慢转，配合平躺/竖立的朝向，这是原版完全做不到的外观
            p.setRollSpeed((float) ((i % 17) * 0.004 + 0.002));
            // 赤道附近大而实、两极小而虚：只看一颗球壳也要有前后层次，
            // 否则两万颗等大等亮的粒子会叠成一块均匀的色斑。
            // 全壳同尺寸同亮度。之前让赤道大而实、两极小而虚，想做出层次，
            // 实际看着就是"密度不均、有地方凸出来" —— 层次交给颜色和光晕，尺寸一律对齐。
            p.setSize(0.062f * (float) sizeScale);
            p.setLightMode(lightMode);
            p.setUv(u0, u1, v0, v1);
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
    private static EngineParticle create(ClientLevel level, double x, double y, double z, int mode,
                                         double sizeScale, int lightMode, int index) {
        EngineParticle p = new EngineParticle(level, x, y, z, mode);
        p.setRollSpeed((float) ((index % 17) * 0.004 + 0.002));
        p.setSize(0.062f * (float) sizeScale);
        p.setLightMode(lightMode);
        TextureAtlasSprite tex = sprite();
        if (tex != null) {
            p.setUv(tex.getU0(), tex.getU1(), tex.getV0(), tex.getV1());
        } else {
            p.setUv(0.0f, 1.0f, 0.0f, 1.0f);
        }
        return p;
    }

    /** 屏幕平面的一组正交基：u 向右、v 向上，都垂直于视线。 */
    private static double[] facingBasis() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) {
            return new double[]{1.0, 0.0, 0.0, 0.0, 1.0, 0.0};
        }
        net.minecraft.world.phys.Vec3 look = mc.player.getLookAngle();
        net.minecraft.world.phys.Vec3 right = new net.minecraft.world.phys.Vec3(0.0, 1.0, 0.0).cross(look);
        if (right.lengthSqr() < 1.0E-6) {
            right = new net.minecraft.world.phys.Vec3(1.0, 0.0, 0.0);
        }
        right = right.normalize();
        net.minecraft.world.phys.Vec3 up = right.cross(look).normalize();
        return new double[]{right.x, right.y, right.z, up.x, up.y, up.z};
    }

    /** 四段均匀分布之和减二，近似标准正态。省一个 Random，也保证同一个 i 每次生成一致。 */
    private static double gauss(int i, int salt) {
        return (noise(i, salt) + noise(i, salt + 1) + noise(i, salt + 2) + noise(i, salt + 3)) - 2.0;
    }

    /**
     * 环带：一圈粒子绕同一根轴公转，半径与高度各自加一点厚度。
     *
     * <p>角速度取 0.85~1.15 倍随机 —— 完全同速的话转起来仍是一个刚体圆环，
     * 差异很小但能让环面自己"活"起来。
     */
    public static int spawnRing(ClientLevel level, Vec3 center, double radius, int count, int mode,
                                double sizeScale, int lightMode, double speed) {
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
            p.setSpin(center.x, center.y, center.z, r, angle, speed * (0.85 + 0.30 * noise(i, 15)), height);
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
        int n = Math.max(1, count);
        double[] b = facingBasis();
        for (int i = 0; i < n; i++) {
            double t = noise(i, 71) * Math.PI * 2.0;
            double st = Math.sin(t);
            double hx = 16.0 * st * st * st;
            double hy = 13.0 * Math.cos(t) - 5.0 * Math.cos(2.0 * t)
                    - 2.0 * Math.cos(3.0 * t) - Math.cos(4.0 * t);
            // 曲线 x∈[-16,16]、y∈[-17,12]；归一化后再把重心挪到 0（不然心尖沉在下面）
            double nx = hx / 16.0;
            double ny = (hy + 2.4) / 16.0;
            // 六成压在轮廓上、四成铺在里面：心形靠"边缘"读出来，
            // 纯面积均匀填充时内部那团亮得把心尖的细窄处盖掉，看着是一块云。
            // 七成五压轮廓、两成五铺面内，且面内那部分往边缘挤（sqrt 偏大）。
            // 原来六成/四成时，内部那团把心尖的细窄处填平，整颗读成"一块饼"而不是心。
            double s = (i % 100 < 75)
                    ? 0.97 + 0.03 * noise(i, 72)
                    : 0.45 + 0.50 * Math.sqrt(noise(i, 72));
            // 以**重心**为中心做径向填充，不是以原点（原点落在心形顶部凹口上，
            // 从那儿放射出去会把右下那片区域留空 —— 之前渲染出来是个带洞的偏块）。
            double cxN = 0.0, cyN = -0.22;
            double lx = (cxN + (nx - cxN) * s) * radius;
            double ly = (cyN + (ny - cyN) * s) * radius;
            double rr = Math.hypot(lx, ly) * (1.0 + (noise(i, 73) - 0.5) * 0.03);
            double angle = Math.atan2(ly, lx);
            EngineParticle p = create(level, center.x, center.y, center.z, mode, sizeScale, lightMode, i);
            p.setColor(dim(rampColor((float) s * 0.9f + (noise(i, 74) - 0.5f) * 0.08f, 0.95f, 0.10f),
                    0.80f + 0.40f * noise(i, 75)));
            p.setSpinBasis(b[0], b[1], b[2], b[3], b[4], b[5]);
            p.setSpin(center.x, center.y, center.z, rr, angle, speed, 0.0);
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
    public static int spawnStar(ClientLevel level, Vec3 center, double radius, int count, int points, int mode,
                                double sizeScale, int lightMode, double speed) {
        int n = Math.max(1, count);
        int k = Math.max(3, points);
        double[] b = facingBasis();
        // 一个完整扇区 = 相邻两个外顶点之间 = 2π/k，中间那个坑是内顶点。
        // 之前写成 π/k（半个扇区）→ 一圈出现 2k 个尖，五角星长成了十瓣蒲公英。
        // 星形的边界是 2k 条**直边**：外顶点 → 内顶点 → 下一个外顶点。
        // 用「半径随角度线性变化」画出来是花瓣不是星 —— 半径线性变化得到的是向外凸的弧，
        // 而直边在极坐标里是 r = (R·r_i·sin(h)) / (r_i·sin(h-θ) + R·sin θ) 那种曲线。
        // 所以这里直接在直角坐标里取边上的点，再换算成 (半径, 相位) 交给 setSpin。
        double s2 = Math.PI * 2.0 / k;          // 一个扇区 = 相邻两个外顶点
        double h = s2 / 2.0;                    // 外顶点到内顶点的夹角
        double inner = 0.30;                    // 内顶点半径比（0.42 是五角星标准比例，这里收更尖）
        for (int i = 0; i < n; i++) {
            double pick = noise(i, 81) * 2.0 * k;   // 2k 条边里挑一条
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
            // 面积填充：三成粒子压在边界上勾轮廓，七成按 sqrt 铺在面内（星形关于中心是星形区域，
            // 沿半径缩放就是从中心往外填，不会越界）
            // 七成压在边上勾轮廓、三成铺在 0.55~1.0 之间 —— 中心必须留空。
            // 之前按 sqrt 均匀铺满时，中间那团把五个角的细尖淹掉了，整颗读出来是一朵五瓣花。
            double fill = (i % 10 < 7)
                    ? 0.92 + 0.08 * noise(i, 85)
                    : 0.55 + 0.45 * Math.sqrt(noise(i, 82));
            double rr = radius * Math.hypot(bx, by) * fill;
            double a = Math.atan2(by, bx);
            EngineParticle p = create(level, center.x, center.y, center.z, mode, sizeScale, lightMode, i);
            p.setColor(dim(rampColor((float) (1.0 - Math.hypot(bx, by)), 0.95f, 0.10f),
                    0.82f + 0.36f * noise(i, 83)));
            p.setSpinBasis(b[0], b[1], b[2], b[3], b[4], b[5]);
            p.setSpin(center.x, center.y, center.z, rr * (1.0 + (noise(i, 84) - 0.5) * 0.03), a, speed, 0.0);
            p.setPulse(pulseAmplitude, pulseSpeed, pulsePhaseFor(a));
            Minecraft.getInstance().particleEngine.add(p);
        }
        return n;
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
                    MODE_BILLBOARD, 2.2, EngineParticle.LIGHT_FULL, 0.030);
            case "spiral" -> spawnSpiral(level, center, radius, 800, 2, 3,
                    MODE_BILLBOARD, 2.2, EngineParticle.LIGHT_FULL, 0.022);
            // 星云要"细颗粒 + 多"：颗粒大了是撒豆子，颗粒小了、数量上去了才是雾。
            // 半径乘 1.5：spawnNebula 内部用 |gauss|*0.66R 铺点，实际半径只有别人的三分之二，
            // 摆在同一排里会明显小一圈（第一版就是这样，看着像一粒灰）。
            // 星云再大也是"雾"：颗粒数和尺寸一上来，中心就成了一个死白的洞，
            // 该让边缘稀、中心也只是"更密"而不是"更亮"。
            case "nebula" -> spawnNebula(level, center, radius * 1.7, 2600,
                    MODE_BILLBOARD, 2.2 * 0.40, EngineParticle.LIGHT_FULL, 0.012);
            // 心形/星形是"线"，点比球壳还小一号，轮廓才不会被点本身糊成一条粗带
            case "heart" -> spawnHeart(level, center, radius, 900,
                    MODE_BILLBOARD, 1.35, EngineParticle.LIGHT_FULL, 0.002);
            case "star" -> spawnStar(level, center, radius, 900, 5,
                    MODE_BILLBOARD, 1.35, EngineParticle.LIGHT_FULL, 0.006);
            default -> 0;
        };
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
        TextureAtlasSprite missing = atlas.missingSprite();
        // flash 是粒子图集里唯一一张柔和的圆形光晕（32x32），最适合当通用粒子 ——
        // 其余候选都有各自的形状特征：glow 是十字、spark_0/critical_hit 是 X、generic_0 是 2x2 小方块。
        // 排在后面的只是图集换版本时的兜底。
        for (String key : SPRITE_CANDIDATES) {
            TextureAtlasSprite candidate = atlas.getSprite(Identifier.withDefaultNamespace(key));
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

    public static void setTargetLuminance(float value) { targetLuminance = Math.max(0.10f, Math.min(1.20f, value)); }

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

    /** 由序号算出的确定性伪随机 [0, 1)。同一个 i 每次 spawn 长得一样，方便对比调参。 */
    private static float noise(int i, int salt) {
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