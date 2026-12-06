package com.isgk.pc.block;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import com.mojang.serialization.MapCodec;
import net.minecraft.world.phys.BlockHitResult;

/**
 * 粒子生成器方块：放下之后右击就能开参数面板，不用再跑去敲命令方块。
 *
 * <p>为什么是「右击开面板」而不是「右击直接生成」：参数要能在现场改，改完立刻看到效果。
 * 面板里的「应用」会把当前参数写回这个方块（客户端 → 服务端的 C2S 包），
 * 之后由服务端每秒经租约下发给附近客户端重铺。
 *
 * <p>继承 {@link BaseEntityBlock} 而不是普通 {@code Block}：方块实体要存参数，
 * 没有实体的方块存不了任何东西。
 */
public class ParticleBlock extends BaseEntityBlock {
    public static final MapCodec<ParticleBlock> CODEC = simpleCodec(ParticleBlock::new);

    public ParticleBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ParticleBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                 BlockEntityType<T> type) {
        // 只服务端要 tick：客户端不存参数、也不发包。
        // 这里的强转是原版这套泛型签名的老问题：ticker 的类型参数 T 与具体实体的
        // 关系只能靠「方块实体类型对得上」来保证，而签名里没法表达这一点。
        if (level.isClientSide()) {
            return null;
        }
        @SuppressWarnings("unchecked")
        BlockEntityTicker<T> tick = (BlockEntityTicker<T>) (BlockEntityTicker<?>) ParticleLabBlocks.ticker();
        return tick;
    }

    /**
     * 空手右击开面板。
     *
     * <p>用 {@code useWithoutItem} 而不是 {@code useItemOn}：玩家多半是空手点一下，
     * 手里拿着方块想往旁边放的时候不该被拦下来。
     */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (!level.isClientSide()) {
            // 服务端只回「这个世界里确实发生了什么」，界面由客户端自己开。
            return InteractionResult.SUCCESS_SERVER;
        }
        BlockScreens.openAt(pos);
        return InteractionResult.SUCCESS;
    }
}