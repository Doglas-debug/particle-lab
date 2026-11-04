package com.isgk.pc.client.command;

import com.isgk.pc.client.ClientMessages;
import com.isgk.pc.client.IParticle;
import com.isgk.pc.client.command.ParticleSpec;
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

    private ParticleRunner() {
    }

    /** 由 ClientTickEvents 调用：跑掉上一刻排进来的任务。 */
    public static void onStartTick() {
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

    /** 分派一条已解析的指令。 */
    public static void run(ParticleSpec spec, String mode) {
        switch (mode) {
            case "normal" -> normal(spec);
            case "conditional" -> conditional(spec);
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

    // ------------------------------------------------------------------ 分组与清理

    /** 按 {@code |} 拆分成多个组名。原版用 {@code group.split("|")}（正则，会把空串也切开）。 */
    private static void addToGroup(String group, Particle particle) {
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
        Minecraft mc = Minecraft.getInstance();
        if (mc.particleEngine != null) {
            mc.particleEngine.clearParticles();
        }
    }

    /** 清表达式编译缓存（对应 {@code clearcache}）。 */
    public static void clearCache() {
        ClassExpression.invalidateAll();
    }
}
