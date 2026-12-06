package com.isgk.pc.client.command;

import com.isgk.pc.client.ClientMessages;
import com.isgk.pc.client.ParticleLabClientNet;
import com.isgk.pc.client.IColorAccess;
import com.isgk.pc.client.LeaseRegistry;
import com.isgk.pc.client.IParticle;
import com.isgk.pc.client.engine.EngineParticles;
import com.isgk.pc.particle.ParticleSpec;
import com.isgk.pc.expr.ClassExpression;
import com.isgk.pc.expr.ExpressionUtil;
import com.isgk.pc.expr.IExecutable;
import com.isgk.pc.expr.ParticleStruct;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.world.phys.Vec3;

/**
 * 把 {@link ParticleSpec} 变成真实粒子。
 *
 * <p>逐行对照原版 ExParticle 的 {@code ClientNetworkHandler} 六个 handler 与
 * {@code ParticleUtil.spawnParticle}。原版走的是"服务端算好参数 → 编码成包 → 客户端解包再生成"，
 * 本模组直接跑在客户端，所以这里承担的是那个"客户端 handler"的角色。
 *
 * <p><b>为什么需要 tick 队列而不能在一个 for 循环里铺完：</b>tick 系子命令的语义是
 * "每游戏刻生成 cpt 个，直到 t 越过 end"。一次性铺完会让 6000 个粒子在 1 帧内出现，
 * 既不是原版行为，也会让单帧卡死。
 */
public final class ParticleRunner {
    /** 每刻待跑的任务。分成"刻开始"与"刻结束"两条，对应原版的 TICKSTARTTASKS / TICKENDTASKS。 */
    private static final ArrayDeque<Runnable> TICK_START = new ArrayDeque<>();
    private static final ArrayDeque<Runnable> TICK_END = new ArrayDeque<>();

    /** 原版这里是一个 static Random，用于 normal 的高斯散布。 */
    private static final Random RANDOM = new Random();

    /** 分组名 → 粒子。与原版 GroupUtil 同构。 */
    private static final Map<String, List<Particle>> GROUPS = new HashMap<>();

    /**
     * 当前正在为哪个租约铺点 —— 由 {@link com.isgk.pc.client.LeaseRegistry} 在执行租约指令前设。
     *
     * <p>只在「命令没自己写组名」时兜底：有 {@code group} 参数的照旧用玩家的。
     * 这样生成器方块写进来的老通道命令不用改一个字符就能被自己的租约组管住，
     * 拆方块 / 红石重触发时清得掉，也不会波及别的方块。
     */
    private static String activeGroup;

    private ParticleRunner() {
    }

    /** 由 ClientTickEvents 调用：跑掉上一刻排进来的任务。 */
    public static void onStartTick() {
        // 四维形体的转角是全局的，必须在这里推进一步：放进逐颗 tick 会乘上粒子数。
        EngineParticles.advance4d();
        // 显示距离（engine range）每 tick 只算一次相机位置，逐颗 tick 里只管比距离。
        EngineParticles.updateViewPoint();
        // 常驻生成器：命令方块每 tick 喊一次 keep，这里负责把久没喊的那几组清掉。
        LeaseRegistry.tick();
        // 生成原点记了它属于哪个世界：换存档/换维度后要当场失效，不能等下一次生成才发现。
        ParticleLabCommand.checkOriginWorld();
        runQueue(TICK_START);
    }

    public static void onEndTick() {
        runQueue(TICK_END);
    }

    private static void runQueue(ArrayDeque<Runnable> queue) {
        while (!queue.isEmpty()) {
            Runnable task = queue.poll();
            try {
                task.run();
            } catch (RuntimeException e) {
                ClientMessages.error(e);
            }
        }
    }

    private static void addTask(Runnable task, boolean start) {
        if (start) {
            TICK_START.add(task);
        } else {
            TICK_END.add(task);
        }
    }

    // ------------------------------------------------------------------ 入口

    /**
     * 分派一条已解析的指令：本地生成一份，再发给服务端转发给别人。
     *
     * <p>发不出去是常态而不是故障 —— 单人游戏没装服务端、服务器没装模组、
     * 或者连接刚断，都会让 {@code publish} 返回 false。这时本地那份已经生成了，
     * 行为退回"只有自己看得见"，与加网络层之前完全一样。
     */
    public static void run(ParticleSpec spec, String mode) {
        runLocal(spec, mode);
        ParticleLabClientNet.publish(spec, mode);
    }

    /**
     * 只生成，不发布。
     *
     * <p>收到的网络包走这条。两条路径必须分开，否则收到别人的就会再转发出去，
     * 形成无限回环。
     */
    public static void runLocal(ParticleSpec spec, String mode) {
        switch (mode) {
            case "normal" -> normal(spec);
            case "conditional" -> conditional(spec);
            case "custom-normal" -> customNormal(spec);
            case "custom-conditional" -> customConditional(spec);
            case "custom-parameter" -> customParameter(spec);
            case "image" -> spawnImage(spec);
            case "custom-image" -> spawnCustomImage(spec);
            case "text" -> spawnText(spec);
            case "video" -> spawnVideo(spec);
            case "custom-video" -> spawnCustomVideo(spec);
            default -> parameter(spec);
        }
    }

    /**
     * normal：在中心点附近用高斯散布生成 count 个粒子。
     *
     * <p>散布半径是命令行的 range 三项，用 {@code nextGaussian()} 而不是均匀分布 ——
     * 这是原版行为，效果是中心密边缘疏。
     */
    public static void normal(ParticleSpec spec) {
        for (int i = 0; i < spec.count; i++) {
            double rx = RANDOM.nextGaussian() * spec.rx;
            double ry = RANDOM.nextGaussian() * spec.ry;
            double rz = RANDOM.nextGaussian() * spec.rz;
            spawn(spec, spec.pos.x + rx, spec.pos.y + ry, spec.pos.z + rz,
                    spec.r, spec.g, spec.b, spec.a);
        }
    }

    /**
     * conditional：在三层循环扫出的每个格点上求值，非零才生成粒子。
     *
     * <p>注意 {@code data.t} 在这个模式里<b>从不赋值</b>，永远是 0 —— 照抄原版。
     * 用同一个 {@link ParticleStruct} 复用于所有格点，所以表达式里的变量会跨格点残留
     * （例如 {@code a=t} 只算一次）。这点容易被当成 bug，但它是模组的真实语义。
     */
    public static void conditional(ParticleSpec spec) {
        IExecutable exe = ExpressionUtil.parse(spec.expression);
        if (exe == null) {
            return;
        }
        ParticleStruct data = exe.getData();
        long emitted = 0;
        for (double cx = -spec.rx; cx <= spec.rx; cx += spec.step) {
            for (double cy = -spec.ry; cy <= spec.ry; cy += spec.step) {
                for (double cz = -spec.rz; cz <= spec.rz; cz += spec.step) {
                    data.x = cx;
                    data.y = cy;
                    data.z = cz;
                    data.s1 = Math.atan2(cz, cx);
                    data.s2 = Math.atan2(cy, Math.hypot(cx, cz));
                    data.dis = Math.sqrt(cx * cx + cy * cy + cz * cz);
                    if (exe.invoke() == 0) {
                        continue;
                    }
                    spawn(spec, spec.pos.x + cx, spec.pos.y + cy, spec.pos.z + cz,
                            spec.r, spec.g, spec.b, spec.a);
                    emitted++;
                    if (emitted > 200_000) {
                        ClientMessages.warn("条件模式格点超过 20 万，已截断。把 step 调大或缩小 range。");
                        return;
                    }
                }
            }
        }
    }

    /**
     * parameter 家族：沿 t 从 begin 扫到 end，每个 t 生成一个粒子。
     *
     * <p>两种形态：
     * <ul>
     *   <li>非 tick：一次调用内 {@code for (t = begin; t <= end; t += step)} 铺完；</li>
     *   <li>tick：每刻只跑 {@code cpt} 步，剩下的排到下一刻（{@link TickBatch}）。</li>
     * </ul>
     */
    public static void parameter(ParticleSpec spec) {
        IExecutable exe = ExpressionUtil.parse(spec.expression);
        if (exe == null) {
            // 表达式写的是 "null"：没有形状，退化成在中心点生成一个粒子
            spawn(spec, spec.pos.x, spec.pos.y, spec.pos.z, spec.r, spec.g, spec.b, spec.a);
            return;
        }
        if (!(spec.step > 0.0)) {
            // 原版这里会死循环（step=0 时 t 永远不动）。直接拒绝并说明原因。
            ClientMessages.warn("step 必须大于 0（当前 " + spec.step + "），否则会无限循环。");
            return;
        }
        if (spec.tick) {
            new TickBatch(spec, exe).run();
        } else {
            ParticleStruct data = exe.getData();
            for (double t = spec.begin; t <= spec.end; t += spec.step) {
                data.t = t;
                exe.invoke();
                emit(exe, spec, data, t);
            }
        }
    }

    /**
     * 一个 t 步长对应的粒子。极坐标要把 {@code (dis, s1, s2)} 转回直角，直角坐标直接用
     * {@code x/y/z}；颜色在 rgba 模式下取表达式写的 {@code cr/cg/cb/alpha}。
     */
    private static void emit(IExecutable exe, ParticleSpec spec, ParticleStruct data, double t) {
        double dx;
        double dy;
        double dz;
        if (spec.polar) {
            dx = data.dis * Math.cos(data.s2) * Math.cos(data.s1);
            dy = data.dis * Math.sin(data.s2);
            dz = data.dis * Math.cos(data.s2) * Math.sin(data.s1);
        } else {
            dx = data.x;
            dy = data.y;
            dz = data.z;
        }
        float r = spec.r;
        float g = spec.g;
        float b = spec.b;
        float a = spec.a;
        if (spec.rgbaFromExpression) {
            r = (float) data.cr;
            g = (float) data.cg;
            b = (float) data.cb;
            a = (float) data.alpha;
        }
        spawn(spec, spec.pos.x + dx, spec.pos.y + dy, spec.pos.z + dz, r, g, b, a);
    }

    /** 跨 tick 分批生成。对应原版的 {@code TickParticleTask} + {@code TickEndTask} 两段。 */
    private static final class TickBatch implements Runnable {
        private final ParticleSpec spec;
        private final IExecutable exe;
        private double t;

        TickBatch(ParticleSpec spec, IExecutable exe) {
            this.spec = spec;
            this.exe = exe;
            this.t = spec.begin;
        }

        @Override
        public void run() {
            ParticleStruct data = this.exe.getData();
            int i = 0;
            while (i < this.spec.cpt && this.t <= this.spec.end) {
                data.t = this.t;
                this.exe.invoke();
                emit(this.exe, this.spec, data, this.t);
                i++;
                this.t += this.spec.step;
            }
            if (this.t <= this.spec.end) {
                addTask(new Deferred(this), false);
            }
        }
    }

    /** 把一个任务从"刻结束"挪到下一刻的"刻开始"。 */
    private record Deferred(Runnable next) implements Runnable {
        @Override
        public void run() {
            addTask(this.next, true);
        }
    }

    // ------------------------------------------------------------------ 单个粒子

    /**
     * 生成一个粒子并接上表达式。对照原版 {@code ParticleUtil.spawnParticle}。
     *
     * <p>几个必须照抄的顺序：
     * <ol>
     *   <li>先 {@code createParticle}，返回 null（粒子类型不存在/被限制）就放弃；</li>
     *   <li>速度全零时 {@code setStop(true)}，粒子原地不动；非零时接管速度；</li>
     *   <li>{@code setGravity(0)} —— 表达式接管运动的粒子不该再受原版重力影响；</li>
     *   <li>age &gt; 0 覆盖寿命，age == -1 视为无限；</li>
     *   <li>最后才设置表达式与 customMove。</li>
     * </ol>
     */
    public static Particle spawn(ParticleSpec spec, double x, double y, double z,
                                 float r, float g, float b, float a) {
        ParticleOptions effect = spec.particle;
        Minecraft mc = Minecraft.getInstance();
        Particle particle;
        try {
            particle = mc.particleEngine.createParticle(effect, x, y, z, spec.vx, spec.vy, spec.vz);
        } catch (RuntimeException e) {
            ClientMessages.error(e);
            return null;
        }
        if (particle == null) {
            return null;
        }
        IParticle ip = (IParticle) particle;
        ip.setManaged(true);
        ip.setColorAndAlpha(r, g, b, a);

        if (spec.vx == 0.0 && spec.vy == 0.0 && spec.vz == 0.0) {
            ip.setStop(true);
        } else {
            ip.setStop(false);
            ip.setVelocity(spec.vx, spec.vy, spec.vz);
        }
        ip.setGravity(0.0f);
        ip.setCenterX(spec.pos.x);
        ip.setCenterY(spec.pos.y);
        ip.setCenterZ(spec.pos.z);

        if (spec.age > 0) {
            particle.setLifetime(spec.age);
        } else if (spec.age == -1) {
            particle.setLifetime(Integer.MAX_VALUE);
        }

        if (spec.speedExpression != null && !spec.speedExpression.equals("null")) {
            ip.setExe(ExpressionUtil.parse(spec.speedExpression));
            ip.setStep(spec.speedStep);
            ip.setCustomMove(true);
        }
        addToGroup(spec.group, particle);
        return particle;
    }

    // ------------------------------------------------------------------ custom-* 系列

    /**
     * {@code custom-*} 系列的生成入口：颜色、速度、寿命全部来自表达式跑完的
     * {@link ParticleStruct}，生成后再补写 size / light / gravity / friction。
     *
     * <p>与 {@code spawn} 的差别只是"这四个量来自 data 而不是命令行常量"，
     * 所以这里在生成之后追加四行写回，而不是复制整段生成逻辑。
     * 上游 {@code CustomParticleBuilder.buildParticle} 也是这么叠的。
     */
    public static Particle spawnCustom(ParticleSpec spec, ParticleStruct data,
                                       double x, double y, double z) {
        Minecraft mc = Minecraft.getInstance();
        Particle particle;
        try {
            particle = mc.particleEngine.createParticle(spec.particle, x, y, z,
                    data.vx, data.vy, data.vz);
        } catch (RuntimeException e) {
            ClientMessages.error(e);
            return null;
        }
        if (particle == null) {
            return null;
        }
        IParticle ip = (IParticle) particle;
        ip.setManaged(true);
        ip.setColorAndAlpha((float) data.cr, (float) data.cg, (float) data.cb, (float) data.alpha);
        if (data.vx == 0.0 && data.vy == 0.0 && data.vz == 0.0) {
            ip.setStop(true);
        } else {
            ip.setStop(false);
            ip.setVelocity(data.vx, data.vy, data.vz);
        }
        ip.setCenterX(spec.pos.x);
        ip.setCenterY(spec.pos.y);
        ip.setCenterZ(spec.pos.z);
        int age = (int) data.age;
        if (age > 0) {
            particle.setLifetime(age);
        } else if (age == -1) {
            particle.setLifetime(Integer.MAX_VALUE);
        }
        if (spec.speedExpression != null && !spec.speedExpression.equals("null")) {
            ip.setExe(ExpressionUtil.parse(spec.speedExpression));
            ip.setStep(spec.speedStep);
            ip.setCustomMove(true);
        }
        ip.setCustomSize(data.size);
        ip.setCustomLight(data.light);
        ip.setGravity((float) data.gravity);
        ip.setFriction((float) data.friction);
        addToGroup(spec.group, particle);
        return particle;
    }

    /**
     * {@code custom-parameter}：与 {@code parameter} 同一套循环，但每个点都用表达式写出的
     * size / light / gravity / friction / 颜色 / 速度 / 寿命，而不是命令行常量。
     */
    public static void customParameter(ParticleSpec spec) {
        IExecutable exe = ExpressionUtil.parse(spec.expression);
        if (exe == null) {
            spawnCustom(spec, new ParticleStruct(), spec.pos.x, spec.pos.y, spec.pos.z);
            return;
        }
        if (!(spec.step > 0.0)) {
            ClientMessages.warn("step 必须大于 0（当前 " + spec.step + "），否则会无限循环。");
            return;
        }
        if (spec.tick) {
            new CustomTickBatch(spec, exe).run();
            return;
        }
        ParticleStruct data = exe.getData();
        for (double t = spec.begin; t <= spec.end; t += spec.step) {
            data.t = t;
            exe.invoke();
            emitCustom(spec, data);
        }
    }

    /**
     * {@code custom-normal}：高斯散布，位置由 range 决定，其余全部来自 attr 表达式。
     *
     * <p>与上游 {@code CustomNormalPayload.handle} 一致：attr 表达式在<b>循环外</b>
     * 跑一次、"每个粒子各跑一次"其实是指每个粒子重新 invoke 同一份 data ——
     * 上游也是每轮 invoke 一次，所以粒子之间的属性值可以不同（表达式里能写随机函数）。
     */
    public static void customNormal(ParticleSpec spec) {
        IExecutable attrExe = ExpressionUtil.parse(spec.attrExpression);
        ParticleStruct data = attrExe != null ? attrExe.getData() : new ParticleStruct();
        for (int i = 0; i < spec.count; i++) {
            if (attrExe != null) {
                try {
                    attrExe.invoke();
                } catch (RuntimeException e) {
                    ClientMessages.error(e);
                    return;
                }
            }
            double rx = RANDOM.nextGaussian() * spec.rx;
            double ry = RANDOM.nextGaussian() * spec.ry;
            double rz = RANDOM.nextGaussian() * spec.rz;
            spawnCustom(spec, data, spec.pos.x + rx, spec.pos.y + ry, spec.pos.z + rz);
        }
    }

    /** {@code custom-conditional}：形状由 {@code expression} 判定，属性由 {@code attrExpression} 给出。 */
    public static void customConditional(ParticleSpec spec) {
        IExecutable exe = ExpressionUtil.parse(spec.expression);
        if (exe == null) {
            ClientMessages.warn("custom-conditional 必须给条件表达式。");
            return;
        }
        if (!(spec.step > 0.0)) {
            ClientMessages.warn("step 必须大于 0（当前 " + spec.step + "），否则会无限循环。");
            return;
        }
        IExecutable attrExe = ExpressionUtil.parse(spec.attrExpression);
        ParticleStruct attrData = attrExe != null ? attrExe.getData() : new ParticleStruct();
        ParticleStruct data = exe.getData();
        int emitted = 0;
        for (double cx = -spec.rx; cx <= spec.rx; cx += spec.step) {
            for (double cy = -spec.ry; cy <= spec.ry; cy += spec.step) {
                for (double cz = -spec.rz; cz <= spec.rz; cz += spec.step) {
                    data.x = cx;
                    data.y = cy;
                    data.z = cz;
                    data.s1 = Math.atan2(cz, cx);
                    data.s2 = Math.atan2(cy, Math.hypot(cx, cz));
                    data.dis = Math.sqrt(cx * cx + cy * cy + cz * cz);
                    try {
                        if (exe.invoke() == 0) {
                            continue;
                        }
                        if (attrExe != null) {
                            attrExe.invoke();
                        }
                    } catch (RuntimeException e) {
                        ClientMessages.error(e);
                        return;
                    }
                    spawnCustom(spec, attrData, spec.pos.x + cx, spec.pos.y + cy, spec.pos.z + cz);
                    if (++emitted > 200_000) {
                        ClientMessages.warn("条件模式格点超过 20 万，已截断。把 step 调大或缩小 range。");
                        return;
                    }
                }
            }
        }
    }

    private static void emitCustom(ParticleSpec spec, ParticleStruct data) {
        double dx;
        double dy;
        double dz;
        if (spec.polar) {
            dx = data.dis * Math.cos(data.s2) * Math.cos(data.s1);
            dy = data.dis * Math.sin(data.s2);
            dz = data.dis * Math.cos(data.s2) * Math.sin(data.s1);
        } else {
            dx = data.x;
            dy = data.y;
            dz = data.z;
        }
        spawnCustom(spec, data, spec.pos.x + dx, spec.pos.y + dy, spec.pos.z + dz);
    }

    /** {@code custom-parameter} 的 tick 变体。与 {@link TickBatch} 同构，只换生成函数。 */
    private static final class CustomTickBatch implements Runnable {
        private final ParticleSpec spec;
        private final IExecutable exe;
        private double t;
        private int left;

        CustomTickBatch(ParticleSpec spec, IExecutable exe) {
            this.spec = spec;
            this.exe = exe;
            this.t = spec.begin;
            this.left = spec.cpt;
        }

        @Override
        public void run() {
            ParticleStruct data = this.exe.getData();
            int i = 0;
            while (i < this.left && this.t <= this.spec.end) {
                data.t = this.t;
                this.exe.invoke();
                emitCustom(this.spec, data);
                i++;
                this.t += this.spec.step;
            }
            this.left = this.spec.cpt;
            if (this.t <= this.spec.end) {
                addTask(new Deferred(this), false);
            }
        }
    }

    // ------------------------------------------------------------------ 分组与清理

    /** 当前租约组（没有租约在执行时是 {@code null}）。 */
    public static String activeGroup() {
        return activeGroup;
    }

    /** 只给 {@link com.isgk.pc.client.LeaseRegistry} 用：设当前租约组。 */
    public static void setActiveGroup(String group) {
        activeGroup = group;
    }

    /**
     * 定组名：命令写了就用命令的，没写就退回当前租约组。
     *
     * <p>异步铺点（图像/文字/视频首帧是在后续 tick 才 spawn 的）必须在<b>解析指令那一刻</b>
     * 就把组名记进 {@code ParticleSpec}，否则等到真铺点时「当前租约」早还原了，
     * 这一批就永远不在任何组里 —— 表现是拆掉方块粒子还在。
     */
    public static String pickGroup(String group) {
        if (group == null || group.equals("null") || group.isBlank()) {
            return activeGroup;
        }
        return group;
    }

    /** 按 {@code |} 拆分成多个组名。原版用 {@code group.split("|")}（正则，会把空串也切开）。 */
    private static void addToGroup(String group, Particle particle) {
        group = pickGroup(group);
        if (group == null || group.equals("null")) {
            return;
        }
        for (String name : group.split("\\|")) {
            GROUPS.computeIfAbsent(name, k -> new ArrayList<>()).add(particle);
        }
    }

    public static List<Particle> getGroup(String group) {
        if (group == null || group.equals("null")) {
            return Collections.emptyList();
        }
        List<Particle> out = new ArrayList<>();
        for (String name : group.split("\\|")) {
            List<Particle> list = GROUPS.get(name);
            if (list != null) {
                out.addAll(list);
            }
        }
        return out;
    }

    /**
     * 移除组内粒子。带表达式时逐个求值，非零才删。
     *
     * <p>注意原版这里把 {@code data.age} 设成粒子的 age，但<b>不设 {@code data.t}</b> ——
     * 所以 {@code age>100} 这类条件能生效，{@code t>...} 不能。
     */
    /**
     * {@code group change <type> <group> <expression> [conditionalExpression] [pos]}。
     *
     * <p>两种类型的语义完全不同（照抄上游 {@code GroupChangePayload.handle}）：
     * <ul>
     *   <li>{@code parameter}（type=0）：跑一次表达式，把结果当成<b>新的位置/速度/中心/颜色</b>
     *       写回粒子。表达式里的 {@code x/y/z} 是相对 {@code pos} 的坐标，{@code vx/vy/vz}
     *       是当前速度，{@code cx/cy/cz} 是当前中心，{@code cr/cg/cb/alpha} 是当前颜色。</li>
     *   <li>{@code speedexpression}（type=1）：只把速度表达式换成新的，<b>不设 step</b>。</li>
     * </ul>
     * 两者都先跑一次 {@code conditionalExpression} 过滤，表达式返回 0 的粒子跳过。
     *
     * <p>为什么不合并成一条：{@code parameter} 会真正改动粒子状态（位置、速度、颜色），
     * 而 {@code speedexpression} 只换驱动方式。混在一起会让"改速度表达式"顺带重置位置。
     */
    public static void changeGroup(String type, String group, String expression,
                                   String conditionalExpression, Vec3 center) {
        List<Particle> particles = getGroup(group);
        if (particles.isEmpty()) {
            ClientMessages.warn("组 '" + group + "' 里没有粒子。");
            return;
        }
        IExecutable exe = ExpressionUtil.parse(expression);
        IExecutable ce = ExpressionUtil.parse(conditionalExpression);
        double ox = center != null ? center.x : 0.0;
        double oy = center != null ? center.y : 0.0;
        double oz = center != null ? center.z : 0.0;

        for (Particle particle : particles) {
            if (!particle.isAlive()) {
                continue;
            }
            IParticle ip = (IParticle) particle;
            double px = ip.getPosX();
            double py = ip.getPosY();
            double pz = ip.getPosZ();

            if (ce != null) {
                ParticleStruct cdata = ce.getData();
                double dx = px - ox;
                double dy = py - oy;
                double dz = pz - oz;
                cdata.x = dx;
                cdata.y = dy;
                cdata.z = dz;
                cdata.s1 = Math.atan2(dz, dx);
                cdata.s2 = Math.atan2(dy, Math.hypot(dx, dz));
                cdata.dis = Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (ce.invoke() == 0) {
                    continue;
                }
            }

            if ("parameter".equals(type)) {
                if (exe == null) {
                    continue;
                }
                ParticleStruct data = exe.getData();
                data.x = px - ox;
                data.y = py - oy;
                data.z = pz - oz;
                double pvx = data.vx = ip.getVelocityX();
                double pvy = data.vy = ip.getVelocityY();
                double pvz = data.vz = ip.getVelocityZ();
                data.cx = ip.getCenterX();
                data.cy = ip.getCenterY();
                data.cz = ip.getCenterZ();
                IColorAccess color = particle instanceof IColorAccess access ? access : null;
                if (color != null) {
                    data.cr = color.red();
                    data.cg = color.green();
                    data.cb = color.blue();
                    data.alpha = color.alphaValue();
                }
                try {
                    exe.invoke();
                } catch (RuntimeException e) {
                    ClientMessages.error(e);
                    continue;
                }
                ip.moveBy(data.x - ip.getPosX() + ox, data.y - ip.getPosY() + oy, data.z - ip.getPosZ() + oz);
                ip.setCenterX(data.cx);
                ip.setCenterY(data.cy);
                ip.setCenterZ(data.cz);
                ip.setColorAndAlpha((float) data.cr, (float) data.cg, (float) data.cb, (float) data.alpha);
                if (data.vx != pvx || data.vy != pvy || data.vz != pvz) {
                    ip.setStop(data.vx == 0.0 && data.vy == 0.0 && data.vz == 0.0);
                }
                ip.setVelocity(data.vx, data.vy, data.vz);
            } else {
                ip.setCustomMove(exe != null);
                ip.setExe(exe);
            }
        }
        ClientMessages.info("已更新组 '" + group + "' 的 " + type + "。");
    }

    public static void removeGroup(String group, String expression, Vec3 center) {
        if (group == null || group.equals("null")) {
            return;
        }
        for (String name : group.split("\\|")) {
            List<Particle> list = GROUPS.get(name);
            if (list == null) {
                continue;
            }
            if (expression != null && !expression.equals("null")) {
                IExecutable exe = ExpressionUtil.parse(expression);
                if (exe != null) {
                    ParticleStruct data = exe.getData();
                    for (Particle particle : list) {
                        if (!particle.isAlive()) {
                            continue;
                        }
                        IParticle ip = (IParticle) particle;
                        double dx = ip.getPosX() - center.x;
                        double dy = ip.getPosY() - center.y;
                        double dz = ip.getPosZ() - center.z;
                        data.x = dx;
                        data.y = dy;
                        data.z = dz;
                        data.s1 = Math.atan2(dz, dx);
                        data.s2 = Math.atan2(dy, Math.hypot(dx, dz));
                        data.dis = Math.sqrt(dx * dx + dy * dy + dz * dz);
                        data.age = ip.getAgeValue();
                        if (exe.invoke() == 0) {
                            continue;
                        }
                        particle.remove();
                    }
                    list.removeIf(p -> !p.isAlive());
                    continue;
                }
            }
            for (Particle particle : list) {
                particle.remove();
            }
            list.clear();
        }
    }

    /** 清掉所有由本模组生成过的粒子（对应 {@code clearparticle}）。 */
    /** 本模组托管的粒子总数（含默认组之外的，即所有经 {@code spawn} 建出来的）。 */
    public static int countManaged() {
        int n = 0;
        for (List<Particle> list : GROUPS.values()) {
            for (Particle particle : list) {
                if (particle.isAlive()) {
                    n++;
                }
            }
        }
        return n;
    }

    public static int groupCount() {
        return GROUPS.size();
    }

    /** 组名 → 活着的颗数，只含非空的组。给调试通道的 {@code /groups} 用。 */
    public static Map<String, Integer> groupCounts() {
        Map<String, Integer> out = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, List<Particle>> entry : GROUPS.entrySet()) {
            int alive = 0;
            for (Particle particle : entry.getValue()) {
                if (particle.isAlive()) {
                    alive++;
                }
            }
            if (alive > 0) {
                out.put(entry.getKey(), alive);
            }
        }
        return out;
    }

    /**
     * 有活粒子的组名与颗数，按名字排序。
     *
     * <p>加这条是因为调试通道原来只有计数没有名字：{@code /stats} 报「400 颗、1 个组」时，
     * {@code /dump?group=} 得先知道组名才能用，漏出来的组就成了查不到的幽灵。
     */
    public static List<String> groupSummaries() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, List<Particle>> entry : GROUPS.entrySet()) {
            int alive = 0;
            for (Particle particle : entry.getValue()) {
                if (particle.isAlive()) {
                    alive++;
                }
            }
            if (alive > 0) {
                out.add(entry.getKey() + "\t" + alive);
            }
        }
        java.util.Collections.sort(out);
        return out;
    }

    /**
     * 把组里前 {@code limit} 个活着的粒子写成文本行。
     *
     * <p>用于实机验证：位置、速度、颜色、age 一行可读，比截图判断准得多。
     * 特别是 {@code group change parameter} 这种"改完看不出变没变"的操作用它最合适。
     */
    public static List<String> describeGroup(String group, int limit) {
        List<String> out = new ArrayList<>();
        List<Particle> particles = getGroup(group);
        int alive = 0;
        for (Particle particle : particles) {
            if (!particle.isAlive()) {
                continue;
            }
            alive++;
            if (alive > limit) {
                continue;
            }
            IParticle ip = (IParticle) particle;
            IColorAccess color = particle instanceof IColorAccess access ? access : null;
            out.add(String.format(java.util.Locale.ROOT,
                    "%s[%d] pos=(%.3f, %.3f, %.3f) v=(%.4f, %.4f, %.4f) age=%d rgba=%s",
                    particle.getClass().getSimpleName(), alive,
                    ip.getPosX(), ip.getPosY(), ip.getPosZ(),
                    ip.getVelocityX(), ip.getVelocityY(), ip.getVelocityZ(),
                    ip.getAgeValue(),
                    color == null ? "n/a" : String.format(java.util.Locale.ROOT, "%.2f/%.2f/%.2f/%.2f",
                            color.red(), color.green(), color.blue(), color.alphaValue())));
        }
        if (alive == 0) {
            out.add("组 '" + group + "' 里没有活着的粒子。");
        } else {
            out.add("组 '" + group + "' 共有 " + alive + " 个活着的粒子，显示前 " + Math.min(alive, limit) + " 个。");
        }
        return out;
    }

    public static void clearAll() {
        for (List<Particle> list : GROUPS.values()) {
            for (Particle particle : list) {
                particle.remove();
            }
            list.clear();
        }
        GROUPS.clear();
        TICK_START.clear();
        TICK_END.clear();
        // 只清组是不够的：group 默认为 "null" 的粒子压根没进组，按组删一个都删不掉。
        // 原版走的是 ClientNetworkHandler.clearParticle → particleEngine.setWorld(level)，
        // 即整个粒子引擎重建；26.3 有等价的公开方法 clearParticles()。
        // 1.21.4 的 clearParticles() 是 private。公开的等价动作是 setLevel(当前 level) ——
        // 原版换维度时走的就是它（内部清空 particles / particlesToAdd / trackingEmitters），
        // 效果与"整个引擎重建"一致。
        Minecraft mc = Minecraft.getInstance();
        if (mc.particleEngine != null && mc.level != null) {
            mc.particleEngine.setLevel(mc.level);
        }
    }

    // ------------------------------------------------------------------ 图像模式

    /**
     * 把一张图铺成粒子阵列（{@code image} / {@code image-matrix}）。
     *
     * <p>逐像素读取，跳过全透明的像素 —— 这是「图片边缘看起来是锯齿」也正确的原因：
     * 上游同样只在 {@code alpha != 0} 时生成。每个粒子相对图像原点的偏移由
     * {@code 旋转翻转矩阵 * (col, row, 0, 1)} 除以 {@code dpb} 得到，再叠加可选的二次矩阵。
     *
     * <p><b>为什么要 try/catch IOException 而不是让它抛</b>：图片是用户手放的文件，
     * 路径写错、格式不支持都是常态，这属于输入问题而不是程序错误，应当在聊天栏里报出来
     * 并让其余命令继续可用。
     */
    public static void spawnImage(ParticleSpec spec) {
        java.awt.image.BufferedImage image;
        try {
            image = ImageUtil.readImage(spec.imagePath, spec.scaling, true);
        } catch (java.io.IOException e) {
            ClientMessages.error(e);
            return;
        }
        int rows = image.getHeight();
        int cols = image.getWidth();
        int[][] rotateFlipMat = rotateFlipMat(spec.xRotate, spec.yRotate, spec.zRotate, spec.flipMode, rows, cols);
        double[][] matrix = spec.imageMatrix == null ? null : com.isgk.pc.expr.MatrixUtil.toMat(spec.imageMatrix);
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                int pixel = image.getRGB(col, row);
                float alpha = ((pixel & 0xFF000000) >>> 24) / 255.0f;
                if (alpha == 0.0f) {
                    continue;
                }
                float red = ((pixel & 0xFF0000) >>> 16) / 255.0f;
                float green = ((pixel & 0xFF00) >>> 8) / 255.0f;
                float blue = (pixel & 0xFF) / 255.0f;
                double[][] pos = com.isgk.pc.expr.MatrixUtil.matDiv(
                        com.isgk.pc.expr.MatrixUtil.matMul(rotateFlipMat, new int[][]{{col}, {row}, {0}, {1}}),
                        spec.dpb);
                if (matrix != null) {
                    pos = com.isgk.pc.expr.MatrixUtil.matMul(matrix, pos);
                }
                spawn(spec, spec.pos.x + pos[0][0], spec.pos.y + pos[1][0], spec.pos.z + pos[2][0],
                        red, green, blue, alpha);
            }
        }
    }

    /**
     * 图像 + 属性表达式（{@code custom-image} / {@code custom-image-matrix}）。
     *
     * <p>与 {@link #spawnImage} 的区别只在属性来源：那张图的像素颜色仍会写进 data
     * （{@code data.cr/cg/cb/alpha}），但 size/light/gravity/friction/速度/寿命来自 {@code attr}。
     * 上游的 {@code CustomImagePayload} 就是每像素先跑一次 attrExe，再用它的 data 生成。
     */
    public static void spawnCustomImage(ParticleSpec spec) {
        IExecutable attrExe = ExpressionUtil.parse(spec.attrExpression);
        ParticleStruct data = attrExe != null ? attrExe.getData() : new ParticleStruct();
        java.awt.image.BufferedImage image;
        try {
            image = ImageUtil.readImage(spec.imagePath, spec.scaling, true);
        } catch (java.io.IOException e) {
            ClientMessages.error(e);
            return;
        }
        int rows = image.getHeight();
        int cols = image.getWidth();
        int[][] rotateFlipMat = rotateFlipMat(spec.xRotate, spec.yRotate, spec.zRotate, spec.flipMode, rows, cols);
        double[][] matrix = spec.imageMatrix == null ? null : com.isgk.pc.expr.MatrixUtil.toMat(spec.imageMatrix);
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                int pixel = image.getRGB(col, row);
                float alpha = ((pixel & 0xFF000000) >>> 24) / 255.0f;
                if (alpha == 0.0f) {
                    continue;
                }
                if (attrExe != null) {
                    try {
                        attrExe.invoke();
                    } catch (RuntimeException e) {
                        ClientMessages.error(e);
                        return;
                    }
                }
                data.cr = ((pixel & 0xFF0000) >>> 16) / 255.0f;
                data.cg = ((pixel & 0xFF00) >>> 8) / 255.0f;
                data.cb = (pixel & 0xFF) / 255.0f;
                data.alpha = alpha;
                double[][] pos = com.isgk.pc.expr.MatrixUtil.matDiv(
                        com.isgk.pc.expr.MatrixUtil.matMul(rotateFlipMat, new int[][]{{col}, {row}, {0}, {1}}),
                        spec.dpb);
                if (matrix != null) {
                    pos = com.isgk.pc.expr.MatrixUtil.matMul(matrix, pos);
                }
                spawnCustom(spec, data, spec.pos.x + pos[0][0], spec.pos.y + pos[1][0], spec.pos.z + pos[2][0]);
            }
        }
    }

    /**
     * {@code text}：把文字画成位图，再逐像素铺粒子。
     *
     * <p>像素来源是 {@link TextRenderer}（纯 JDK 的 {@code java.awt}），不是游戏字体 ——
     * 26.3 已经没有 {@code Font.drawInBatch}，照着上游写等于重写整条字体渲染管线，
     * 详见 {@link TextRenderer} 的类注释。展开逻辑与 {@link #spawnImage} 完全一致，
     * 唯一的差别是不做旋转/翻转（文字不需要那套 {@code rotateFlipMat}）。
     *
     * <p>{@code expression} 在这里不是矩阵串而是一个表达式：上游
     * {@code spawnTextParticle} 先给 data 填好像素坐标与颜色，再 {@code exe.invoke()}，
     * 最后按 {@code data.x/y/z} 生成 —— 所以用户可以用
     * {@code "(x,y,z)=(x,y,z,1)*rotate(PI/4,0,0)"} 把整块字转个角度。
     */
    public static void spawnText(ParticleSpec spec) {
        IExecutable exe = ExpressionUtil.parse(spec.expression);
        ParticleStruct data = exe != null ? exe.getData() : new ParticleStruct();
        java.awt.image.BufferedImage image = TextRenderer.toImage(spec.textContent, spec.scaling);
        int rows = image.getHeight();
        int cols = image.getWidth();
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                int pixel = image.getRGB(col, row);
                float alpha = ((pixel & 0xFF000000) >>> 24) / 255.0f;
                // 先把这一像素的位置与颜色写进 data，表达式才有东西可读 ——
                // 顺序照抄上游：写 data → invoke → 判 alpha → 生成。
                //
                // y 要翻转：getRGB 的 row 0 是图像顶部，而世界 +y 朝上；上游用
                // glReadPixels 直接拷帧缓冲，它的 row 0 本来就是视觉底部。照抄代码
                // 不照抄坐标系，字就会上下颠倒。
                int wy = rows - 1 - row;
                data.x = spec.dpb == 0.0 ? col : col / spec.dpb;
                data.y = spec.dpb == 0.0 ? wy : wy / spec.dpb;
                data.z = 0.0;
                data.cr = ((pixel & 0xFF0000) >>> 16) / 255.0f;
                data.cg = ((pixel & 0xFF00) >>> 8) / 255.0f;
                data.cb = (pixel & 0xFF) / 255.0f;
                data.alpha = alpha;
                data.vx = spec.vx;
                data.vy = spec.vy;
                data.vz = spec.vz;
                data.age = spec.age;
                if (exe != null) {
                    try {
                        exe.invoke();
                    } catch (RuntimeException e) {
                        ClientMessages.error(e);
                        return;
                    }
                }
                if (alpha == 0.0f) {
                    continue;
                }
                spawnCustom(spec, data,
                        spec.pos.x + data.x,
                        spec.pos.y + data.y,
                        spec.pos.z + data.z);
            }
        }
    }

    /**
     * {@code video}：第一帧铺满粒子，之后每帧只改颜色。
     *
     * <p>播放本身是异步的（{@link VideoUtil} 用调度线程按帧率推），这里只负责建消费者、
     * 起播、然后立刻返回 —— 命令执行不能阻塞到视频播完。
     *
     * <p><b>唯一的必读提示</b>：视频要能"动"，粒子必须活得比视频长。命令行不写 {@code age}
     * 时粒子用的是原版寿命（4~44 tick），第一帧之后就全灭了。所以视频模式应当总是显式给
     * 一个足够大的 {@code age}（例如 {@code -1} 表示无限）。
     */
    public static void spawnVideo(ParticleSpec spec) {
        VideoParticleConsumer consumer = new VideoParticleConsumer(spec, false);
        VideoUtil.decoder(spec.imagePath, consumer);
    }

    /** {@code custom-video} / {@code custom-video-matrix}：颜色仍来自视频，其余属性来自 {@code attr}。 */
    public static void spawnCustomVideo(ParticleSpec spec) {
        VideoParticleConsumer consumer = new VideoParticleConsumer(spec, true);
        VideoUtil.decoder(spec.imagePath, consumer);
    }

    /**
     * 图像模式的「旋转 + 翻转」合成矩阵。
     *
     * <p>旋转量以四分之一圈为单位，所以 {@code dCos/dSin} 只需按 {@code n % 4} 查表；
     * {@code xMove/yMove} 是旋转后用来把图像重新挪回第一象限的平移量（否则转 90 度会跑到负数区）。
     *
     * <p>翻转先做（{@code flipMat} 在最内层），所以 {@code vertical} 的「翻转 + 再转 180 度」
     * 就等价于上下颠倒 —— 这正是上游 {@code execute} 里 {@code if (flip == 2) zRotate += 2} 的效果。
     */
    static int[][] rotateFlipMat(int xRotate, int yRotate, int zRotate, int flipMode, int rows, int cols) {
        boolean flip = flipMode != 0;
        int[][] flipMat = {
                {flip ? -1 : 1, 0, 0, flip ? cols - 1 : 0},
                {0, -1, 0, rows - 1},
                {0, 0, 1, 0},
                {0, 0, 0, 1}};
        int[][] zMat = {
                {dCos(zRotate), -dSin(zRotate), 0, xMove(zRotate, rows, cols)},
                {dSin(zRotate), dCos(zRotate), 0, yMove(zRotate, rows, cols)},
                {0, 0, 1, 0},
                {0, 0, 0, 1}};
        int[][] yMat = {
                {dCos(yRotate), 0, dSin(yRotate), 0},
                {0, 1, 0, 0},
                {-dSin(yRotate), 0, dCos(yRotate), 0},
                {0, 0, 0, 1}};
        int[][] xMat = {
                {1, 0, 0, 0},
                {0, dCos(xRotate), dSin(xRotate), 0},
                {0, -dSin(xRotate), dCos(xRotate), 0},
                {0, 0, 0, 1}};
        return com.isgk.pc.expr.MatrixUtil.matMul(xMat,
                com.isgk.pc.expr.MatrixUtil.matMul(yMat,
                        com.isgk.pc.expr.MatrixUtil.matMul(zMat, flipMat)));
    }

    private static int dSin(int n) {
        return switch (n % 4) {
            case 0, 2 -> 0;
            case 1 -> 1;
            case 3 -> -1;
            default -> n;
        };
    }

    private static int dCos(int n) {
        return switch (n % 4) {
            case 0 -> 1;
            case 1, 3 -> 0;
            case 2 -> -1;
            default -> n;
        };
    }

    private static int xMove(int rotate, int rows, int cols) {
        return switch (rotate % 4) {
            case 0, 3 -> 0;
            case 1 -> rows - 1;
            case 2 -> cols - 1;
            default -> rotate;
        };
    }

    private static int yMove(int rotate, int rows, int cols) {
        return switch (rotate % 4) {
            case 0, 1 -> 0;
            case 2 -> rows - 1;
            case 3 -> cols - 1;
            default -> rotate;
        };
    }

    /** 清表达式编译缓存（对应 {@code clearcache}）。 */
    public static void clearCache() {
        ClassExpression.invalidateAll();
    }
}
