package com.isgk.pc.client.engine;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;

/**
 * 自研引擎的粒子组：一个纯 Java 的容器 + 一份渲染快照。
 *
 * <h2>为什么 1.21.4 版不再继承任何东西</h2>
 * 26.x 有 {@code ParticleGroup<P extends Particle>}，由 {@code ParticleEngine} 按 render type
 * 建出来，`add` 里带着 16384/12288 两条容量闸门，`extractRenderState` 负责把粒子翻译成
 * 渲染状态。1.21.4 完全没有这套 —— 它的 {@code ParticleEngine} 只有一张
 * {@code Map<ParticleRenderType, Queue<Particle>>}，容量闸门在
 * {@code hasSpaceInParticleLimit(ParticleGroup)} 里、且只对 {@code getParticleGroup()} 非空的
 * 粒子生效（默认空，所以自研粒子本来就不受 16384 限制，不需要覆盖任何东西）。
 *
 * <p>所以这个类在 1.21.4 上退化成两个职责：
 * <ul>
 *   <li><b>自己的粒子清单</b> —— 30+ 处 {@code /particlex engine} 子命令要按分组查颗数、
 *       改颜色、清空，而原版那张 Map 是按 render type 分的，查不到「组」这一层；</li>
 *   <li><b>渲染快照</b> —— {@link EngineParticleRenderState} 在这里按相机距离排序、
 *       算好每颗的朝向与颜色，{@code renderCustom} 每帧直接写顶点。</li>
 * </ul>
 *
 * <p>清单的写入点在 {@link #add(Particle)}，由 {@code EngineParticles.create()} 调用；
 * 原版那条 {@code particleEngine.add(p)} 照旧走，两条路互不干扰 ——
 * 原版负责 tick 与生命周期，这里负责「组」这一层的查询与渲染。
 */
public final class EngineParticleGroup {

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

    /**
     * 本组的粒子清单。
     *
     * <p>用 {@link ArrayList} 而不是队列：这里只做查询与遍历，真正的 tick 与摘除由原版
     * {@code ParticleEngine} 的 {@code Map<RenderType, Queue<Particle>>} 负责。
     * 死粒子留在清单里靠 {@code isAlive()} 过滤 —— 与 26.x 版一致，
     * 因为「从清单里摘掉」需要一个能感知原版 tick 的时机，而那个时机不存在。
     */
    private final List<EngineParticle> particles = new ArrayList<>();

    private EngineParticleGroup() {
        current = this;
        boundLevel = Minecraft.getInstance().level;
        constructed++;
    }

    /**
     * 取（必要时创建）当前组的单例。
     *
     * <p>1.21.4 没有 {@code ParticleGroupRegistry} 那个「render type → 组工厂」的映射，
     * 组对象由我们自己持有。代价是它不再随 {@code ParticleEngine.clearParticles()} 一起消失，
     * 所以切存档的自愈逻辑放在 {@link #current()} 里（见那里的注释）。
     */
    public static EngineParticleGroup instance() {
        if (current == null) {
            new EngineParticleGroup();
        }
        return current;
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
                + " level=" + (level == null ? "null" : level.dimension().location().toString());
    }

    public static EngineParticleGroup current() {
        if (current == null) {
            return null;
        }
        ClientLevel level = Minecraft.getInstance().level;
        if (level != boundLevel) {
            // 世界换了（切存档 / 跨维度 / 组是在 level 还是 null 的时候建的）。
            // 放掉残留清单，然后把 boundLevel **重新绑定**到当前世界。
            //
            // 为什么不能把 current 置成 null 了等下次重建：1.21.4 上没有
            // ParticleGroupRegistry 那张映射替我们兜底，`current` 是唯一入口 ——
            // 置空之后所有 `group list` / `countManaged` / `apply*` 会一路 NPE 或静默返回 0，
            // 而画面上粒子照常在转（它们由原版 ParticleEngine 管着）。
            // 26.x 版踩过同一个坑的另一种形态：组被映射收着、永不重建，于是 current 永远 null。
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
     * <p>死粒子要等原版下一次 {@code tickParticleList} 才会从它的队列里摘掉，而我们这份
     * 清单从不主动摘（没有能感知原版 tick 的时机），所以一律按 {@code isAlive()} 数。
     * 历史上这里吃过一次亏：{@code /stats} 的 engineParticles 与 {@code group list}
     * 各报一个数（实测同一次请求里 size 700、按分组只数得到 100），凡是给人看的颗数都走这里。
     */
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

    /** 把一个引擎粒子收进清单。非引擎粒子返回 false（原版粒子不归这里管）。 */
    public boolean add(Particle particle) {
        if (particle instanceof EngineParticle engine) {
            return this.particles.add(engine);
        }
        return false;
    }

    /** 本帧是否已经画过。原版 CUSTOM 通道每颗调一次 renderCustom，而整组只该画一次。 */
    private boolean renderedThisFrame;

    /** 诊断：每 60 帧打一次「本帧提交了多少粒子/四边形」，用来区分「没提交」和「提交了没上屏」。 */
    private static int dbgFrames;

    /**
     * 一帧只画一次。
     *
     * <p>原版 {@code renderCustomParticles} 是逐颗调 {@code renderCustom} 的，而我们的顶点
     * 写入本来就是整批一次（排序 + 扁平化 + 写缓冲），逐颗重复做会把顶点数量乘上粒子总数。
     *
     * <p>帧边界由 {@code ParticleEngineMixin} 注入 {@code renderCustomParticles} 的 HEAD
     * 调 {@link #beginFrame()} 复位 —— 那个方法每帧只被调一次，且只在 CUSTOM 队列非空时调，
     * 语义正好。不靠时间戳：同一帧里 {@code nanoTime} 会变，而
     * {@code Minecraft.getFrameTimeNs()} 是上一帧的耗时。
     */
    public void renderOnce(
            net.minecraft.client.renderer.MultiBufferSource.BufferSource bufferSource,
            Camera camera, float partialTickTime) {
        if (this.renderedThisFrame) {
            return;
        }
        this.renderedThisFrame = true;
        EngineParticleRenderState state = this.extractRenderState(camera, partialTickTime);
        net.minecraft.client.renderer.RenderType type = EngineSprite.renderType();
        if (type == null) {
            return;
        }
        com.mojang.blaze3d.vertex.VertexConsumer buffer = bufferSource.getBuffer(type);
        state.render(buffer);
        if (++dbgFrames % 600 == 0) {
            org.slf4j.LoggerFactory.getLogger("particle-lab/group")
                    .info("renderOnce particles={} quads={} type={}",
                            this.particles.size(), state.rawCount(), type);
        }
        // 自建 RenderType 不在 BufferSource 的 fixedBuffers 里，endBatch() 不会替你收尾，
        // 必须显式 endBatch(type)，否则顶点留在 startedBuilders 里永远不上屏。
        bufferSource.endBatch(type);
    }

    /**
     * 复位"本帧已画"标志。
     *
     * <p>由 {@code ParticleEngineMixin} 注入 {@code ParticleEngine.renderCustomParticles} 的
     * HEAD 调用。那个方法是 private static、每帧一次、且只在 CUSTOM 队列非空时进 ——
     * 正是我们要的帧边界。
     */
    public void beginFrame() {
        this.renderedThisFrame = false;
    }

    /**
     * 每帧把可见粒子翻译成渲染快照，返回给调用方写顶点。
     *
     * <p>1.21.4 没有 {@code Frustum} 可以白拿 —— {@code LevelRenderer.cullingFrustum} 是
     * private 且没有 getter。这里改用「相机距离 + 显示距离」做粗剔除：
     * 超出 {@code rangeFar} 的粒子本来就被 {@link EngineParticle#isSuspended()} 挡掉了，
     * 剩下的交给 {@link EngineParticleRenderState} 的深度排序与屏幕覆盖率淡出。
     * 代价是视锥外的粒子仍会进快照（多算几百次三角函数），收益是不用 mixin 私有字段。
     */
    public EngineParticleRenderState extractRenderState(Camera camera, float partialTickTime) {
        this.renderState.clear();
        if (this.particles.isEmpty()) {
            return this.renderState;
        }
        List<EngineParticle> visible = new ArrayList<>(this.particles.size());
        for (EngineParticle particle : this.particles) {
            if (!particle.isAlive()) {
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
