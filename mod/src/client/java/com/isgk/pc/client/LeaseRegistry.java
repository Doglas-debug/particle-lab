package com.isgk.pc.client;

import com.isgk.pc.client.command.ParticleRunner;
import com.isgk.pc.client.engine.EngineDefaults;
import com.isgk.pc.client.engine.EngineParticles;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 常驻生成器的客户端那半：一张「租约表」。
 *
 * <h2>要解决的是哪种失效</h2>
 * 循环命令方块每 tick 跑一次 {@code particlexs run ...}，指令里几乎必然有 {@code clear}
 * （或者靠 {@code ring}/{@code shell} 自己先清组）。于是每 tick 都是：清空 → 重新出生 →
 * 下一 tick 再清空。颗数看起来稳定，但那批粒子永远停在出生那一帧 —— 呼吸、自转、下落
 * 全是零，因为没有任何一颗活过 2 个 tick。实测：循环方块跑 5 秒，{@code engineParticles}
 * 恒定 100，肉眼看到的是「一圈不动的点」。
 *
 * <h2>租约怎么工作</h2>
 * <ol>
 *   <li>{@code particlexs keep <目标> <租约名> <指令>} 每 tick 发一次同一个租约名；</li>
 *   <li>客户端第一次收到：把「当前组」设成 {@code lease-<租约名>}，清掉这一组，执行一次，
 *       记下内容与到期时刻；</li>
 *   <li>之后收到<b>内容相同</b>的租约：只续期，<b>不执行</b> —— 粒子因此能一直活到自然死亡；</li>
 *   <li>内容变了（玩家改了命令方块）：整组重铺一次；</li>
 *   <li>超过 {@link #TTL_TICKS} 没再收到：清掉这一组并丢掉租约 —— 这就是「走远消失」，
 *       也是「方块被拆掉」时唯一的收手方式（拆方块不会再发任何包，只能靠超时）。</li>
 * </ol>
 *
 * <h2>为什么租约名同时是组名</h2>
 * 组是引擎里唯一能把「这一坨」整批清掉、又不碰别人的东西。租约用自己的组
 * （{@code lease-<名字>}）才能做到「我这个方块的粒子只由我这个方块负责」。
 * 组名带前缀是为了不和玩家手写 / 面板使用的组撞车（面板默认用 {@code panel}）。
 *
 * <h2>超时为什么是 60 tick</h2>
 * 循环方块默认延迟 0（每 tick 一次），红石中继器做慢速时钟也通常 1 秒内。
 * 3 秒既能容忍卡顿与丢包，又能在玩家走出选择器范围后及时收手。
 * 真要用更慢的时钟，把方块延迟压到 40 tick 以内就行（超过就闪）。
 */
public final class LeaseRegistry {
    /** 超过这么多 tick 没再收到同一个租约，就当它没了。 */
    public static final int TTL_TICKS = 60;

    /** 租约对应的组名前缀（与 {@link com.isgk.pc.group.GroupNames} 同一处定义）。 */
    public static final String GROUP_PREFIX = com.isgk.pc.group.GroupNames.LEASE_PREFIX;

    /** 插入顺序 = 建租约的顺序，{@code lease list} 打出来才稳定。 */
    private static final Map<String, Lease> LEASES = new LinkedHashMap<>();

    /** 租约绑在哪个世界上。换存档 / 换维度后旧租约全部作废。 */
    private static ClientLevel boundLevel;

    /** 超时被清掉了几次，只给 {@code /stats} 看，用来确认「定时收手」真的跑过。 */
    private static int expiredCount;

    private LeaseRegistry() {
    }

    /** 组里连续这么多 tick 一颗不剩，就认为这一轮已经跑完（粒子被生命周期收干了）。 */
    private static final int RESPAWN_AFTER_EMPTY_TICKS = 10;

    private static final class Lease {
        /** 原文，不是哈希：内容比较用 equals，碰撞不在考虑范围内。 */
        final String command;
        /** 触发计数：内容没变、但想重放一次时它变（红石脉冲 / 方块重新放下）。 */
        final int version;
        /** 指令里有 {@code life}：这一组会自己死光，死光之后要重来一轮。 */
        final boolean respawn;
        int expiresAt;
        /**
         * 组里连续为空的 tick 数。<b>必须连续计数而不是判一下就算了</b>：
         * 粒子组是惰性构造的（{@code ParticleEngine.tick()} 排空待加队列时才建），
         * 刚铺完的前一两 tick {@code countIn} 会返回 0，判一下就会立刻重铺、无限循环。
         */
        int emptyTicks;

        Lease(String command, int version, boolean respawn, int expiresAt) {
            this.command = command;
            this.version = version;
            this.respawn = respawn;
            this.expiresAt = expiresAt;
        }
    }

    public static String groupOf(String leaseId) {
        return com.isgk.pc.group.GroupNames.LEASE_PREFIX + leaseId;
    }

    /**
     * 收到一次 {@code keep}。
     *
     * <p>内容没变就只续期 —— 这一句是整套机制的关键：命令方块每 tick 都在喊，
     * 但只有第一次真的执行。
     */
    public static void keep(String leaseId, String command, int version) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            // 还没进世界，此时执行任何引擎指令都没意义；下一条 keep 会重来
            return;
        }
        bindLevel(level);

        String id = leaseId == null || leaseId.isBlank() ? "default" : leaseId;
        String group = groupOf(id);
        int now = now(level);
        Lease lease = LEASES.get(id);
        if (lease != null && lease.command.equals(command) && lease.version == version) {
            lease.expiresAt = now + TTL_TICKS;
            return;
        }

        // 新租约 / 内容变了 / 红石又触发了一次：整组重铺。
        // 老通道那批不是引擎粒子，清组对它是空操作，得单独按组删一次。
        EngineParticles.clearGroup(group);
        ParticleRunner.removeGroup(group, null, null);
        runIn(group, command);
        LEASES.put(id, new Lease(command, version, hasLife(command), now + TTL_TICKS));
    }

    /** 每 tick 走一次，把超时的租约清掉。由 {@link com.isgk.pc.client.command.ParticleRunner} 调用。 */
    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            // 退出世界时静默丢表：粒子本来就被引擎清空了，没必要再逐组 clear
            LEASES.clear();
            boundLevel = null;
            return;
        }
        bindLevel(level);
        if (LEASES.isEmpty()) {
            return;
        }
        int now = now(level);
        List<String> expired = new ArrayList<>();
        for (Map.Entry<String, Lease> entry : LEASES.entrySet()) {
            if (now > entry.getValue().expiresAt) {
                expired.add(entry.getKey());
            }
        }
        for (String id : expired) {
            LEASES.remove(id);
            EngineParticles.clearGroup(groupOf(id));
            ParticleRunner.removeGroup(groupOf(id), null, null);
            expiredCount++;
        }
        // 带生命周期的效果会自己死光：死了要能再长一轮，否则「一次性」的配置摆在那里
        // 只会产出一阵粒子然后永远空着。判据是「连续 N tick 一颗不剩」而不是「曾经为 0」。
        for (Map.Entry<String, Lease> entry : LEASES.entrySet()) {
            Lease lease = entry.getValue();
            if (!lease.respawn) {
                continue;
            }
            String group = groupOf(entry.getKey());
            if (EngineParticles.countIn(group) > 0) {
                lease.emptyTicks = 0;
                continue;
            }
            if (++lease.emptyTicks < RESPAWN_AFTER_EMPTY_TICKS) {
                continue;
            }
            lease.emptyTicks = 0;
            runIn(group, lease.command);
        }
    }

    /**
     * 这条指令会不会把这一组自己清干？
     *
     * <p>只认 {@code life <数字>}：命中了就在「组空掉」时重来一轮。宁可多认几个
     * （最坏是某条指令压根没铺点，每 10 tick 白跑一次空指令），也不要漏 ——
     * 漏掉的表现是「粒子放出来自己消失，再也不回来」，而那看起来像 bug。
     */
    private static boolean hasLife(String command) {
        return command != null && command.matches("(?s).*\\blife\\s+[0-9].*");
    }

    /** 租约数量（{@code /stats} 与 {@code lease} 指令用）。 */
    public static int count() {
        return LEASES.size();
    }

    public static int expiredTotal() {
        return expiredCount;
    }

    /** 一句话描述全部租约，给 {@code /particlex lease} 用。 */
    public static String describe() {
        if (LEASES.isEmpty()) {
            return "还没有常驻租约。命令方块里用 particlexs keep <目标> <租约名> <指令> 建一个。";
        }
        Minecraft mc = Minecraft.getInstance();
        int now = mc.level == null ? 0 : now(mc.level);
        StringBuilder sb = new StringBuilder("常驻租约（" + LEASES.size() + "）：");
        boolean first = true;
        for (Map.Entry<String, Lease> entry : LEASES.entrySet()) {
            if (!first) {
                sb.append("；");
            }
            first = false;
            int remain = entry.getValue().expiresAt - now;
            sb.append(entry.getKey()).append(" → 组 ").append(groupOf(entry.getKey()))
                    .append("，剩 ").append(Math.max(0, remain)).append(" tick");
            if (entry.getValue().respawn) {
                sb.append("（带生命周期，空了会自动重来）");
            }
        }
        return sb.toString();
    }

    /** 全部清掉：清组 + 丢表。指令与面板退出时用得上。 */
    public static int clearAll() {
        int groups = 0;
        for (String id : new ArrayList<>(LEASES.keySet())) {
            EngineParticles.clearGroup(groupOf(id));
            ParticleRunner.removeGroup(groupOf(id), null, null);
            groups++;
        }
        LEASES.clear();
        return groups;
    }

    /** 换世界时旧租约已经对不上了（组实例也随引擎一起没了），直接丢表。 */
    private static void bindLevel(ClientLevel level) {
        if (boundLevel == level) {
            return;
        }
        boundLevel = level;
        LEASES.clear();
    }

    private static int now(ClientLevel level) {
        return (int) level.getGameTime();
    }

    /**
     * 在一个「默认值作用域」里执行租约的指令：当前组设成租约组，引擎默认值、生成原点跑完还原。
     *
     * <p>方块的指令里有 {@code origin x y z} 和一堆力场 / 自转，不还原的话它们会留在世界的默认值里 ——
     * 未绑定的面板再铺、别的生成器重铺，都被最后重铺的那块方块带着走。
     *
     * <p>老通道的当前组也要还原：它是客户端的全局静态量，玩家在聊天栏敲 {@code particlex ...} 时
     * 若被留在了 {@code lease-xxx}，那批粒子会被下一次租约超时一起清掉，且玩家看不出任何原因。
     */
    private static void runIn(String group, String command) {
        String previousOld = ParticleRunner.activeGroup();
        EngineDefaults.scope(() -> {
            EngineParticles.setCurrentGroup(group);
            ParticleRunner.setActiveGroup(group);
            try {
                CommandBridgeClient.execute(command);
            } finally {
                ParticleRunner.setActiveGroup(previousOld);
            }
        });
    }
}