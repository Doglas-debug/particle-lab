package com.isgk.pc.block;

import com.isgk.pc.network.LeasePayload;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.Level;

import java.util.Set;

/**
 * 粒子生成器方块的注册，以及它每 tick 做的事。
 *
 * <h2>为什么每 tick 要发包</h2>
 * 粒子是<b>客户端画的</b>，服务端没有任何粒子引擎。方块实体上存的参数如果只留在服务端，
 * 客户端永远不会知道。所以服务端每秒把这个方块的参数当成一份<b>租约</b>发出去
 * （{@link LeasePayload}），客户端收到后：内容没变就只续期、改了才重铺。
 *
 * <p>租约还顺带解决了「走远消失」：客户端 3 秒收不到就自己清组。玩家走远、
 * 方块被拆、区块卸载，三种情况都自然表现为「不再发包」。
 *
 * <h2>为什么租约名按坐标生成</h2>
 * 同一个人放两个方块就是两个独立效果。拆掉重放换了坐标也无所谓 —— 老租约 3 秒后
 * 自己过期，不会残留成看不见的常驻效果。
 */
public final class ParticleLabBlocks {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("particle-lab", "particle_block");

    public static final ResourceKey<Block> BLOCK_KEY = ResourceKey.create(Registries.BLOCK, ID);
    public static final ResourceKey<Item> ITEM_KEY = ResourceKey.create(Registries.ITEM, ID);

    /**
     * 方块本体。不遮光（{@code noOcclusion}）：它是个小装置，压在别的方块边上不该切掉邻居的面。
     *
     * <p>自发光 14 级（末地烛是 14，荧石是 15）：这一版把它当<b>光源方块</b>用 ——
     * 贴图再亮也只是被环境光乘一遍，只有亮度等级才真的往外发光，暗处才看得见它，
     * 也才能当灯用。低等级（试过 3）在无光的屋子里几乎看不出区别。
     */
    public static final ParticleBlock PARTICLE_BLOCK = new ParticleBlock(
            BlockBehaviour.Properties.of().setId(BLOCK_KEY).strength(1.5f).noOcclusion()
                    .lightLevel(state -> 14));

    public static final BlockEntityType<ParticleBlockEntity> PARTICLE_BLOCK_ENTITY =
            FabricBlockEntityTypeBuilder.create(ParticleBlockEntity::new, PARTICLE_BLOCK).build();

    public static final Item PARTICLE_BLOCK_ITEM = new BlockItem(PARTICLE_BLOCK, new Item.Properties().setId(ITEM_KEY));

    /** 发包间隔（tick）。20 tick = 1 秒，客户端租约 60 tick 过期，留了两次丢包的余量。 */
    private static final int PUSH_INTERVAL = 20;

    /** 发给多远内的玩家。和 {@code keep} 指令里默认的 {@code @a[distance=..64]} 保持一致。 */
    private static final double PUSH_RANGE = 64.0;

    public static void register() {
        Registry.register(BuiltInRegistries.BLOCK, BLOCK_KEY, PARTICLE_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, ID, PARTICLE_BLOCK_ENTITY);
        Registry.register(BuiltInRegistries.ITEM, ITEM_KEY, PARTICLE_BLOCK_ITEM);
        // 放进创造模式「功能方块」页，否则生存与创造都找不到它 —— 只能靠 /give，
        // 而「放一个生成器」这个动作的门槛就在这里。
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS)
                .register(output -> output.accept(PARTICLE_BLOCK_ITEM));
    }

    /**
     * 方块实体的 ticker：只在服务端跑，每 {@link #PUSH_INTERVAL} tick 把参数当租约发一次。
     *
     * <p>用方块自己的 ticker 而不是全局的 server tick 回调：ticker 只在区块加载时才会被调用，
     * 等于免费拿到了「区块卸载就停止发包」这个语义，不用自己维护位置表和加载/卸载监听。
     */
    public static BlockEntityTicker<ParticleBlockEntity> ticker() {
        return (Level level, net.minecraft.core.BlockPos pos, BlockState state, ParticleBlockEntity entity) -> {
            if (level.isClientSide()) {
                return;
            }
            // 红石：上升沿立刻发一次，并把「第几次触发」带给客户端 —— 指令内容没变，
            // 但 version 变了，客户端那边就会把这一组整个重铺。这是「和命令方块一样能被
            // 红石触发」的实现：按钮 / 压力板 / 拉杆各来一下，重放一次。
            if (entity.updatePower(level.hasNeighborSignal(pos))) {
                entity.bumpPulses();
                push(level, entity);
            }
            if (level.getGameTime() % PUSH_INTERVAL != 0) {
                return;
            }
            push(level, entity);
        };
    }

    /**
     * 把这份参数发给范围内的玩家。
     *
     * <p>{@code canSend} 必须先问：没装本模组的服务器（或没装的玩家）收到未知 payload 会被踢，
     * 而这里发不出去只是「看不到」，正该静默跳过。
     */
    private static void push(Level level, ParticleBlockEntity entity) {
        String command = entity.params();
        if (command.isEmpty()) {
            return;
        }
        LeasePayload payload = new LeasePayload(entity.leaseId(), command, entity.pulses());
        for (Player player : level.players()) {
            if (!(player instanceof ServerPlayer serverPlayer)) {
                continue;
            }
            if (serverPlayer.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(entity.getBlockPos())) > PUSH_RANGE * PUSH_RANGE) {
                continue;
            }
            if (ServerPlayNetworking.canSend(serverPlayer, LeasePayload.TYPE)) {
                ServerPlayNetworking.send(serverPlayer, payload);
            }
        }
    }

    private ParticleLabBlocks() {
    }
}