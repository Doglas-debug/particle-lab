package com.isgk.pc.block;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/**
 * 粒子生成器方块的存档：一条参数串 + 一个租约名。
 *
 * <p>参数串就是面板 {@code exportParams()} 打出来的那行 {@code 键=值;键=值;...}，
 * 原样存、原样取 —— 不在存档里拆成几十个字段。理由是它<b>已经是</b>这个模组对外的
 * 交换格式（预设、导入导出、命令方块指令都用它），多定义一份结构化存档只会让两处
 * 迟早不一致。
 *
 * <p>26.3 的方块实体走 {@link ValueInput} / {@link ValueOutput}，不是老的
 * {@code CompoundTag}；这两个类只暴露 {@code getStringOr} / {@code putString} 这类
 * 按类型的存取，没有通用的 {@code get/put}。
 */
public class ParticleBlockEntity extends BlockEntity {
    private String params = "";
    private String leaseId = "";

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
        return "blk" + this.worldPosition.asLong();
    }

    public void setLeaseId(String value) {
        this.leaseId = value == null ? "" : value;
        this.setChanged();
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        this.params = input.getStringOr("params", "");
        this.leaseId = input.getStringOr("lease", "");
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        output.putString("params", this.params);
        output.putString("lease", this.leaseId);
    }
}