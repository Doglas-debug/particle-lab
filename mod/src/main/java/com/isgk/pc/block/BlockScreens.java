package com.isgk.pc.block;

import net.minecraft.core.BlockPos;

/**
 * 方块与客户端界面之间的唯一一道门。
 *
 * <p>方块类在专用服务器上也要加载（否则存档里放不下去、区块一存就报类型未注册），
 * 所以它不能直接引用任何 {@code net.minecraft.client} 下的类。这里只留一个函数指针：
 * 客户端入口初始化时装上它，方块右击时调用 {@link #openAt}。
 *
 * <p>没装（专用服务器、或客户端还没初始化完）时 {@link #openAt} 什么都不做 ——
 * 这正是要的行为：粒子本来就在客户端画，服务端开不出界面。
 */
public final class BlockScreens {
    /** 客户端装进来的「打开面板」动作。 */
    public interface Opener {
        void open(BlockPos pos);
    }

    private static Opener opener;

    public static void install(Opener action) {
        opener = action;
    }

    public static void openAt(BlockPos pos) {
        if (opener != null) {
            opener.open(pos);
        }
    }

    private BlockScreens() {
    }
}