package com.isgk.pc.client.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleGroup;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.ParticleGroupRenderState;

/**
 * 自研引擎的粒子组。
 *
 * <p>它做的第一件、也是唯一一件与原版不同的事，是 {@link #add(Particle)} 永远返回 true。
 * 原版 `ParticleGroup.add` 里有三条写死的立即数（MAX_PARTICLES=16384 / RESERVOIR_START=12288 /
 * RESERVOIR_SIZE=4096），超过 12288 之后按 f² 概率拒绝，到 16384 完全拒绝，而且拒绝之后
 * `ParticleEngine.createParticle` 照样返回非 null，调用方看不出被丢了。
 * 覆盖掉 add 就把这条闸门整个绕过去了 —— 而且是纯 public API，不需要任何 mixin。
 *
 * <p>第二件事是 {@link #extractRenderState} 返回自己的状态对象。原版返回的是
 * `QuadParticleRenderState`，它把每颗 quad 的四个角在 CPU 上算好再交给
 * `QuadParticleFeatureRenderer`；我们返回 {@link EngineParticleRenderState}，把粒子快照下来，
 * 在 `submit` 里用 `submitCustomGeometry` 自己写顶点。
 */
public class EngineParticleGroup extends ParticleGroup<EngineParticle> {

    /** 当前实例。原版一个 render type 对应一个组，所以单例足够；只用于查询计数与清空。 */
    private static EngineParticleGroup current;

    /**
     * 建这个组时所在的存档实例。
     *
     * <p>为什么要记：切存档 / 跨维度时 {@code ParticleEngine.setLevel()} 会调
     * {@code clearParticles()}，而那是把 {@code particles} 这张 <b>Map</b> 整个 clear 掉 ——
     * 组对象被丢弃，可它自己的 {@code particles} 队列、以及我们这里的静态 {@code current}
     * 都还活着。于是切完维度后 {@code countManaged()} 一直返回上一个世界那批的颗数，
     * 而 {@code /stats} 里原版的 {@code EG} 已经是 0。实测：主世界铺 100 颗 → 切下界 →
     * 切回主世界，三次读到的都是 100；随手再铺 5 颗（新建了组实例）才变成 5。
     */
    private static ClientLevel boundLevel;

    /** 构造过几次。用来区分「构造器根本没跑（注册没生效）」和「跑过但 current 丢了」。 */
    private static int constructed;

    private final EngineParticleRenderState renderState = new EngineParticleRenderState();

    public EngineParticleGroup(ParticleEngine engine) {
        super(engine);
        current = this;
        boundLevel = Minecraft.getInstance().level;
        constructed++;
    }

    /** 调试用：本组粒子的世界坐标包围盒（排版问题只能靠实测坐标定位，别靠截图猜）。 */
    public String describeBounds() {
        return this.describeBounds(null);
    }

    /** 只量一个分组的包围盒；null 表示全部。 */
    public String describeBounds(String group) {
        int count = 0;
        double mnX = Double.MAX_VALUE, mxX = -Double.MAX_VALUE;
        double mnY = Double.MAX_VALUE, mxY = -Double.MAX_VALUE;
        double mnZ = Double.MAX_VALUE, mxZ = -Double.MAX_VALUE;
        for (EngineParticle p : this.particles) {
            if (!p.isAlive()) {
                continue;
            }
            if (group != null && !p.groupName().equals(group)) {
                continue;
            }
            count++;
            double px = p.xPos(), py = p.yPos(), pz = p.zPos();
            if (px < mnX) mnX = px;
            if (px > mxX) mxX = px;
            if (py < mnY) mnY = py;
            if (py > mxY) mxY = py;
            if (pz < mnZ) mnZ = pz;
            if (pz > mxZ) mxZ = pz;
        }
        if (count == 0) {
            return group == null ? "空" : ("组 " + group + " 空");
        }
        return String.format("n=%d x[%.2f,%.2f] w=%.2f y[%.2f,%.2f] h=%.2f z[%.2f,%.2f] d=%.2f 中心(%.2f,%.2f,%.2f)",
                count, mnX, mxX, mxX - mnX, mnY, mxY, mxY - mnY,
                mnZ, mxZ, mxZ - mnZ, (mnX + mxX) / 2.0, (mnY + mxY) / 2.0, (mnZ + mxZ) / 2.0);
    }

    /** 旧的全量包围盒（保留给同一文件里其它调用点）。 */
    private String describeBoundsAll() {
        if (this.particles.isEmpty()) {
            return "空";
        }
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE;
        double minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        double minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        for (EngineParticle p : this.particles) {
            double px = p.xPos(), py = p.yPos(), pz = p.zPos();
            if (px < minX) minX = px;
            if (px > maxX) maxX = px;
            if (py < minY) minY = py;
            if (py > maxY) maxY = py;
            if (pz < minZ) minZ = pz;
            if (pz > maxZ) maxZ = pz;
        }
        return String.format("n=%d x[%.2f,%.2f] w=%.2f y[%.2f,%.2f] h=%.2f z[%.2f,%.2f] d=%.2f 中心(%.2f,%.2f,%.2f)",
                this.particles.size(), minX, maxX, maxX - minX, minY, maxY, maxY - minY,
                minZ, maxZ, maxZ - minZ, (minX + maxX) / 2.0, (minY + maxY) / 2.0, (minZ + maxZ) / 2.0);
    }

    /**
     * 自愈状态的原始读数（给 {@code /particlex engine group diag} 用）。
     *
     * <p>为什么要这个：{@link #current()} 里的自愈一旦判断错，症状是「粒子明明在画，
     * 但 group list / countManaged 全报 0」，光看结果是分不出「current 被清空」和
     * 「boundLevel 和当前世界不是同一个对象」的。这两个读数必须能分开看。
     */
    public static String diagnose() {
        ClientLevel level = Minecraft.getInstance().level;
        String bound = current == null
                ? "null"
                : (level == boundLevel ? "同" : "异");
        return "constructor=" + constructed + " 次"
                + " current=" + (current == null ? "null" : (current.size() + " 颗在场"))
                + " bound=" + bound
                + " level=" + (level == null ? "null" : level.dimension().identifier().toString());
    }

    public static EngineParticleGroup current() {
        if (current == null) {
            return null;
        }
        ClientLevel level = Minecraft.getInstance().level;
        if (level != boundLevel) {
            // 世界换了（切存档 / 跨维度 / 组是在 level 还是 null 的时候建的）。
            // 放掉残留队列，然后把 boundLevel **重新绑定**到当前世界。
            //
            // 为什么不能把 current 置成 null：这个组对象已经被
            // ParticleEngine 的 render-type → group 映射收着了，`add()` 走的是那张映射，
            // 只要映射里还有它，就永远不会再 new 一个组出来 —— 于是 current 一直是 null，
            // group list / countManaged / apply* 全部静默返回 0，而画面上粒子照常在转。
            // 实测（2026-11-26）：EG 100 颗粒子在画，group diag 报 current=null。
            current.particles.clear();
            boundLevel = level;
        }
        return current;
    }

    /**
     * 对在场每颗粒子做一件事，返回处理了几颗。
     *
     * <p>力场与生命周期是<b>事后可改</b>的：粒子已经铺好了，还能再给它加重力、改寿命曲线。
     * 这样调参不必反复重铺粒子 —— 重铺会换一批随机相位，两次截图之间连"同一颗"都对不上。
     */
    public int forEach(java.util.function.Consumer<EngineParticle> action) {
        int n = 0;
        for (EngineParticle particle : this.particles) {
            action.accept(particle);
            n++;
        }
        return n;
    }

    /** 按分组对粒子做一件事，返回处理了几颗。力场 / 生命周期 / 清空都走这里。 */
    public int forEachIn(String group, java.util.function.Consumer<EngineParticle> action) {
        int n = 0;
        for (EngineParticle particle : this.particles) {
            if (!particle.isAlive() || !particle.groupName().equals(group)) {
                continue;
            }
            action.accept(particle);
            n++;
        }
        return n;
    }

    /** 某个分组现有多少颗。 */
    /**
     * 在场颗数：只数还活着的。
     *
     * <p>基类返回的是队列长度，而队列里的死粒子要等下一次 {@code tickParticles()}
     * 才会被摘掉。我们有自己的一条 tick 路径（{@code ParticleRunner}），两者不同步时
     * {@code /stats} 的 engineParticles 与 {@code group list} 会各报一个数 —— 实测
     * 同一次请求里 size 700、按分组只数得到 100。凡是给人看的颗数都走这里。
     */
    @Override
    public int size() {
        int n = 0;
        for (EngineParticle particle : this.particles) {
            if (particle.isAlive()) {
                n++;
            }
        }
        return n;
    }

    public int sizeIn(String group) {
        int n = 0;
        for (EngineParticle particle : this.particles) {
            if (particle.isAlive() && particle.groupName().equals(group)) {
                n++;
            }
        }
        return n;
    }

    /** 清掉一个分组，返回颗数。null 表示清全部。 */
    public int clearGroup(String group) {
        int n = 0;
        for (EngineParticle particle : this.particles) {
            if (!particle.isAlive()) {
                continue;
            }
            if (group != null && !particle.groupName().equals(group)) {
                continue;
            }
            particle.remove();
            n++;
        }
        return n;
    }

    /** 分组名 → 颗数。用 LinkedHashMap 保持「按加入顺序」便于读回显。 */
    public java.util.Map<String, Integer> groupCounts() {
        java.util.Map<String, Integer> out = new java.util.LinkedHashMap<>();
        for (EngineParticle particle : this.particles) {
            if (!particle.isAlive()) {
                continue;
            }
            out.merge(particle.groupName(), 1, Integer::sum);
        }
        return out;
    }

    /**
     * 覆盖原版的容量闸门。
     *
     * <p>父类的 `particles` 是 `protected final Queue<P>`，可以照用。注意它只在这一处被写入，
     * 而且 `ParticleEngine.tick()` 里是单线程逐颗 poll 进来，没有并发问题。
     */
    /**
     * 清空本组粒子，返回被清的颗数。
     *
     * <p>调 {@code remove()} 而不是直接 {@code particles.clear()}：`remove()` 只是把
     * {@code removed} 置 true，下一轮 `tickParticles` 会用迭代器安全地摘掉它；
     * 而在这里直接 clear 队列，等于在别人迭代到一半时抽走元素。
     */
    public int clearAll() {
        int n = 0;
        for (EngineParticle particle : this.particles) {
            if (!particle.isAlive()) {
                continue;
            }
            particle.remove();
            n++;
        }
        return n;
    }

    @SuppressWarnings("unchecked")
    @Override
    public boolean add(Particle particle) {
        if (particle instanceof EngineParticle) {
            return ((Queue<EngineParticle>) this.particles).add((EngineParticle) particle);
        }
        return false;
    }

    @Override
    public ParticleGroupRenderState extractRenderState(Frustum frustum, Camera camera, float partialTickTime) {
        // 原版 QuadParticleGroup 在这里逐颗 frustum.pointInFrustum 之后调 particle.extract()。
        // 我们保留视锥剔除（省的是顶点写入的开销），但剔除完只是把快照放进自己的缓冲区，
        // 顶点展开推迟到 submit 里做。
        this.renderState.clear();
        if (this.particles.isEmpty()) {
            return this.renderState;
        }
        List<EngineParticle> visible = new ArrayList<>(this.particles.size());
        for (EngineParticle particle : this.particles) {
            if (!frustum.pointInFrustum(particle.xPos(), particle.yPos(), particle.zPos())) {
                continue;
            }
            // 显示距离挂起的不进列表：它们这一 tick 没有推进，位置停在原地，
            // 照常提交只会白白展开顶点、再被深度测试揉成一团看不出来的东西。
            if (particle.isSuspended()) {
                continue;
            }
            visible.add(particle);
        }
        this.renderState.capture(visible, camera, partialTickTime);
        return this.renderState;
    }
}
