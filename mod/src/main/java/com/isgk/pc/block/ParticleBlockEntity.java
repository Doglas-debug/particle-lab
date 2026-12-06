package com.isgk.pc.block;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;

/**
 * 粒子生成器方块的存档：面板参数行 + 要执行的指令 + 租约名。
 *
 * <p>为什么要三样都存，而不是只存一样：
 * <ul>
 *   <li>{@code panel} 是 {@code 键=值;键=值;...}，<b>只有面板读</b> —— 重新右键打开时
 *       靠它把几十条滑杆拨回原位。只留指令的话，从 {@code engine batch "radius 3.2" "spin 60"}
 *       里反推面板状态等于再写一个解析器；</li>
 *   <li>{@code params} 是 {@code particlex engine batch "..." "..."}，<b>只有 ticker 读</b> ——
 *       每 20 tick 当租约发给附近客户端。只留 {@code 键=值} 的话，服务端每次下发前
 *       都得把面板那一整套拼装逻辑再实现一遍，而它现在只存在于客户端界面里。</li>
 * </ul>
 * 两串都是这个模组对外的交换格式，原样存、原样取，不在存档里拆成几十个字段：
 * 拆开就得维护第二套真相，键名一改老存档就静默失效。
 *
 * <p>26.3 的方块实体走 {@link ValueInput} / {@link ValueOutput}，不是老的
 * {@code CompoundTag}；这两个类只暴露 {@code getStringOr} / {@code putString} 这类
 * 按类型的存取，没有通用的 {@code get/put}。
 */
public class ParticleBlockEntity extends BlockEntity {
    private String params = "";
    private String panel = "";
    private String leaseId = "";

    /**
     * 这个方块发哪一套引擎的命令：0 = 自研引擎（{@code engine batch}），1 = 老通道（{@code parameter} / {@code image} …）。
     *
     * <p>为什么要存下来而不是每次从指令里猜：两套命令都以 {@code particlex } 开头，
     * 猜错就是「老通道的内容被当成 engine batch 执行」或者反过来。存一个整数比在 ticker 里
     * 解析字符串便宜，也给以后再加一套引擎留了位置。
     */
    private int engine;

    /**
     * 红石脉冲计数：每来一个上升沿 +1，跟着租约发下去。
     *
     * <p>它是「指令没变但请再来一次」的唯一凭证 —— 见 {@code LeasePayload#version}。
     * 存盘是因为红石时钟可能跨存档继续走，重登之后这个数不该退回 0 把整组意外重铺。
     */
    private int pulses;

    /**
     * 上一 tick 的红石状态，<b>不存盘</b>：它只用来判「这一 tick 是不是上升沿」。
     * 重启后第一次 tick 读到的是真值，初值 false 意味着「上电时已经通着电」会被当成
     * 一次触发 —— 那正是想要的：闸一直拉着，放下去就该亮。
     */
    private boolean powered;

    public ParticleBlockEntity(BlockPos pos, BlockState state) {
        super(ParticleLabBlocks.PARTICLE_BLOCK_ENTITY, pos, state);
    }

    /** 当前参数串，没设过时是空串。 */
    public String params() {
        return this.params;
    }

    public void setParams(String value) {
        this.params = value == null ? "" : value;
        this.setChanged();
    }

    /** 面板参数行（{@code 键=值;...}），重新打开面板时用来还原滑杆。 */
    public String panel() {
        return this.panel;
    }

    public void setPanel(String value) {
        this.panel = value == null ? "" : value;
        this.setChanged();
    }

    /**
     * 这个方块在租约表里的名字。
     *
     * <p>默认按坐标生成：同一个人放两个方块就是两个效果，拆掉重建换了坐标也无所谓 ——
     * 老的租约 3 秒后自己过期，不会残留。
     */
    public String leaseId() {
        if (!this.leaseId.isEmpty()) {
            return this.leaseId;
        }
        return leaseIdFor(this.worldPosition);
    }

    /**
     * 按坐标算这个方块的租约名。
     *
     * <p>带坐标而不是自增序号：组名要能「看一眼就知道是哪块方块」，拆掉重放换了坐标
     * 就是另一个组，老的 3 秒后自己过期，两块互不干扰。用 {@code x} 当分隔符是因为
     * 租约名在指令里走 {@code StringArgumentType.word()}，只认 {@code [a-zA-Z0-9_.+-]}，
     * 逗号与空格会被命令解析吃掉。
     */
    public static String leaseIdFor(BlockPos pos) {
        return com.isgk.pc.group.GroupNames.leaseId(pos);
    }

    /**
     * 这个方块的粒子组名，{@code lease-<租约名>}。
     *
     * <p>必须<b>等于</b>租约的组名，否则租约超时那一刻 {@code LeaseRegistry} 清的是
     * {@code lease-xxx}，而方块那批粒子在别的组里 —— 方块拆了、人走远了，粒子会永远
     * 留在世界里。整套「走远消失」靠的就是这两个名字对得上。
     */
    public static String groupFor(BlockPos pos) {
        return com.isgk.pc.group.GroupNames.forBlock(pos);
    }

    /** 这个方块被红石触发过几次。 */
    public int pulses() {
        return this.pulses;
    }

    /** 只由 {@link #updatePower(boolean)} 的调用方在上升沿时自增。 */
    public void bumpPulses() {
        this.pulses++;
        this.setChanged();
    }

    /**
     * 喂进这一 tick 的红石状态，返回<b>是否上升沿</b>（没电 → 有电）。
     *
     * <p>为什么要上升沿而不是「通着电就一直触发」：后者等于把方块变成每 tick 一次的
     * 循环方块，粒子照样会被清空重铺到看不见运动。红石按钮、压力板、拉杆各来一下才合理。
     */
    public boolean updatePower(boolean signal) {
        boolean rising = signal && !this.powered;
        this.powered = signal;
        return rising;
    }

    public void setLeaseId(String value) {
        this.leaseId = value == null ? "" : value;
        this.setChanged();
    }

    /** 这个方块属于哪套引擎：0 = 自研引擎，1 = 老通道。 */
    public int engine() {
        return this.engine;
    }

    public void setEngine(int value) {
        this.engine = value == 1 ? 1 : 0;
        this.setChanged();
    }

    @Override
    protected void loadAdditional(CompoundTag input, HolderLookup.Provider registries) {
        // 1.21.4 的 CompoundTag 没有 getXxxOr：getString/getInt 在键缺失时就返回 "" / 0，
        // 与 26.x 里显式传默认值的语义一致。
        this.params = input.getString("params");
        this.panel = input.getString("panel");
        this.leaseId = input.getString("lease");
        this.engine = input.getInt("engine");
        this.pulses = input.getInt("pulse");
    }

    @Override
    protected void saveAdditional(CompoundTag output, HolderLookup.Provider registries) {
        output.putString("params", this.params);
        output.putString("panel", this.panel);
        output.putString("lease", this.leaseId);
        output.putInt("engine", this.engine);
        output.putInt("pulse", this.pulses);
    }
}