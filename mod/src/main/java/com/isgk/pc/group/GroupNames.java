package com.isgk.pc.group;

import net.minecraft.core.BlockPos;

/**
 * 组名的唯一出处：怎么拼、怎么读回来、这个组是谁铺的。
 *
 * <h2>为什么要有这个类</h2>
 * 「谁铺的谁清」在本模组里靠的是组名：面板预览用固定名字，方块用 {@code lease-blk<x>x<y>x<z>}，
 * 租约到点清的就是租约名对应的那个组。两端一旦写岔（少个前缀、坐标拼错），症状是
 * 「方块拆了粒子还在」，而且编译期看不出来 —— 两边都只是字符串。
 *
 * <p>所以拼名和解析放在一处，两边都从这里拿。{@link #ownerOf(String)} 再把名字翻回人话，
 * 给 {@code /groups} 与人工排查用：一眼看出某个组是面板的、方块的，还是玩家手敲的。
 */
public final class GroupNames {
    /** 引擎默认组；玩家没有指定组名时，粒子都进这里。 */
    public static final String DEFAULT = "default";

    /** 面板预览组（自研引擎）。 */
    public static final String PREVIEW = "panel";

    /** 面板预览组（老通道）。与自研的那个分开，两套引擎互不打扰。 */
    public static final String PREVIEW_OLD = "panel-cb";

    /** 租约组的前缀：{@code lease-<租约名>}。带前缀是为了不和玩家手写的组名撞车。 */
    public static final String LEASE_PREFIX = "lease-";

    /** 方块租约名的前缀：{@code blk<x>x<y>x<z>}。 */
    private static final String BLOCK_ID_PREFIX = "blk";

    private GroupNames() {
    }

    /** 方块对应的租约名。必须与 {@link #forBlock(BlockPos)} 的组名对得上。 */
    public static String leaseId(BlockPos pos) {
        return BLOCK_ID_PREFIX + pos.getX() + "x" + pos.getY() + "x" + pos.getZ();
    }

    /** 方块对应的组名，{@code lease-blk<x>x<y>x<z>}。 */
    public static String forBlock(BlockPos pos) {
        return LEASE_PREFIX + leaseId(pos);
    }

    /** 空名字当默认组。指令与面板都可能传空串，别让它变成第五种组。 */
    public static String normalize(String name) {
        return name == null || name.isBlank() ? DEFAULT : name;
    }

    /**
     * 组名反解回方块坐标；不是方块组时返回 {@code null}。
     *
     * <p>负坐标天然带 {@code -}，所以切分不能用「按 x 拆」——{@code lease-blk-23x170x-64}
     * 里第一个 x 只是分隔符。这里按前缀切掉、再按固定三段解析。
     */
    public static BlockPos blockOf(String group) {
        if (group == null || !group.startsWith(LEASE_PREFIX + BLOCK_ID_PREFIX)) {
            return null;
        }
        String tail = group.substring((LEASE_PREFIX + BLOCK_ID_PREFIX).length());
        String[] parts = tail.split("x");
        if (parts.length != 3) {
            return null;
        }
        try {
            return new BlockPos(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2]));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 这个组是谁铺的，给人看的一句话。认不出来的算「手动」。 */
    public static String ownerOf(String group) {
        if (group == null || group.isBlank() || DEFAULT.equals(group)) {
            return "默认";
        }
        if (PREVIEW.equals(group)) {
            return "面板预览";
        }
        if (PREVIEW_OLD.equals(group)) {
            return "面板预览（老通道）";
        }
        BlockPos pos = blockOf(group);
        if (pos != null) {
            return "方块 (" + pos.getX() + "," + pos.getY() + "," + pos.getZ() + ")";
        }
        if (group.startsWith(LEASE_PREFIX)) {
            return "租约";
        }
        return "手动";
    }
}