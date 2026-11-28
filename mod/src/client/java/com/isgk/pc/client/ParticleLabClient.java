package com.isgk.pc.client;

import com.isgk.pc.client.bench.BenchRunner;
import com.isgk.pc.client.engine.EngineParticles;
import com.isgk.pc.client.command.ParticleLabCommand;
import com.isgk.pc.client.command.ParticleRunner;
import com.isgk.pc.client.http.DebugServer;
import com.isgk.pc.client.ui.EditorScreen;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * 客户端入口。
 *
 * <p>这个模组整体是客户端侧的：粒子只存在于客户端，表达式也在客户端求值，
 * 指令直接用 Fabric 的客户端指令 API 注册。因此：
 * <ul>
 *   <li>服务端不需要装本模组；</li>
 *   <li>不需要任何自定义网络包（原版那 23 个 {@code *Payload} 在这里全部省掉）；</li>
 *   <li>代价是别人看不到你生成的粒子 —— 对单机与"给自己用"来说这正是想要的。</li>
 * </ul>
 *
 * <p>两个 tick 回调必须都注册：tick 系子命令的语义是"这一刻铺完一批，下一批排到下一刻"，
 * 而排队分"刻开始"与"刻结束"两段（原因是原版就这么分的，踩过才知道为什么：
 * 刻结束排的任务如果立刻跑，会在同一刻生成两批）。
 */
public final class ParticleLabClient implements ClientModInitializer {
    public static final String MOD_ID = "particle-lab";

    /**
     * 打开粒子面板的键。默认 M。
     *
     * <p>为什么不是更顺手的 K：K 被 Iris 占着切光影包（{@code options.txt} 里
     * {@code key_iris.keybind.toggleShaders:key.keyboard.k}），实测按下毫无反应 ——
     * 而两个模组撞键时原版不报错，现场就是「按了没反应」。M 在原版 + Iris + Sodium +
     * IMBlocker 这套组合下是空的。
     *
     * <p>用 {@code KeyMapping} 而不是自己读键码：走原版的按键系统才能被玩家在「选项 → 控制」
     * 里改键，也才会自动避开输入框获得焦点时的误触。分类用自定义的那一个，这样它不会混进
     * 「移动」「游戏」那些老分类里满世界找。
     */
    private static KeyMapping openPanelKey;

    /**
     * 面板键的候选表，按顺序试。这五颗是实测在原版 + Iris + Sodium + IMBlocker 下空着的字母。
     *
     * <p>「现在空着」不等于「以后也空着」：多装一个模组就可能撞上，而撞键没有任何提示。
     * 所以 {@link #avoidKeyConflict} 会在进世界后查一次，被占就顺着这张表换一个。
     */
    private static final int[] PANEL_KEY_CANDIDATES = {
            InputConstants.KEY_M, InputConstants.KEY_J, InputConstants.KEY_U,
            InputConstants.KEY_Y, InputConstants.KEY_Z,
    };

    /** 键位自检只做一次。options 要等玩家选完资源包才建好，所以不能放在 init 里。 */
    private static boolean keyConflictChecked;

    @Override
    public void onInitializeClient() {
        // 方块右击 → 开面板。方块在服务端也要加载，不能直接引用客户端类，
        // 所以这里把「开面板」这个动作装进 BlockScreens 那道门。
        com.isgk.pc.block.BlockScreens.install(EditorScreen::openAt);
        ClientTickEvents.START_CLIENT_TICK.register(client -> ParticleRunner.onStartTick());
        ClientTickEvents.END_CLIENT_TICK.register(client -> ParticleRunner.onEndTick());
        ClientTickEvents.END_CLIENT_TICK.register(client -> DebugPipe.onClientTick());
        // 本地 HTTP 调试通道：只绑回环地址，不进游戏也能查粒子数、读聊天回显、抓画面。
        // 放在指令注册之前启动，这样第一条指令执行完立刻就能查到结果。
        DebugServer.start();
        // 网络：收到别人的 spec 就本地跑一遍（不再往外发，否则回环）。
        ParticleLabClientNet.register();
        // 桥的客户端那半：服务端（含命令方块）转发来的指令，用它自己的指令表执行。
        CommandBridgeClient.register();
        // 生成器方块的面板参数：服务端回包 → 面板还原滑杆（见 EditorScreen.acceptBlockParams）。
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.registerGlobalReceiver(
                com.isgk.pc.network.BlockParamsPayload.TYPE, (payload, context) ->
                        context.client().execute(() -> EditorScreen.acceptBlockParams(
                                payload.pos, payload.panel, payload.command, payload.engine)));
        ParticleLabCommand.register();
        // 自研引擎 P2'：把自定义 ParticleRenderType 注册进 ParticleEngine.RENDER_ORDER。
        // 必须在指令注册之前也没关系，ParticleGroupRegistry 内部拿的是活引用。
        EngineParticles.register();
        BenchRunner.register();

        // 粒子面板（探针）：K 打开。tick 回调里查 consumeClick 而不是监听按键事件 ——
        // consumeClick 自带「按一次只算一次」的语义，自己攒状态容易在长按/窗口失焦时漏。
        openPanelKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key." + MOD_ID + ".open_panel",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_M,
                KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "panel"))));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            avoidKeyConflict(client);
            // 界面上开着别的 Screen 时不要再叠一个：原版的选择界面、聊天栏都可能在前台。
            while (openPanelKey.consumeClick()) {
                if (client.gui.screen() == null) {
                    client.setScreenAndShow(new EditorScreen());
                }
            }
        });
    }

    /**
     * 进世界后查一次键位冲突，撞了就顺延到下一个空键。
     *
     * <p>为什么必须自己查：{@code KeyMapping} 之间不会互相察觉 —— 两个模组都用同一颗键时，
     * 要么两个界面同时被顶开，要么其中一个永远轮不到。原版「选项 → 控制」里会把冲突的键标红，
     * 但没人会没事去翻那一页；而现场表现是「按了没反应」，最容易被当成模组坏了。
     *
     * <p>只改仍是默认值的键（{@code isDefault()}）。玩家在选项里亲手绑过的不动 ——
     * 他可能是故意的。
     *
     * <p>改完必须 {@code KeyMapping.resetMapping()}：{@code setKey} 只写 {@code this.key}，
     * 不动内部分发用的那张 MAP，不重建的话按新键照样没反应 —— 这正是「改了键还是打不开」。
     */
    private static void avoidKeyConflict(Minecraft client) {
        if (keyConflictChecked || client.options == null || openPanelKey == null) { return; }
        keyConflictChecked = true;
        if (openPanelKey.isUnbound()) { return; }
        String taken = occupying(client, KeyMappingHelper.getBoundKeyOf(openPanelKey));
        if (taken == null) { return; }
        if (!openPanelKey.isDefault()) {
            ClientMessages.warn("粒子面板的键和「" + taken + "」撞了，请到 选项 → 控制 → 粒子面板 里换一个。");
            return;
        }
        for (int code : PANEL_KEY_CANDIDATES) {
            InputConstants.Key candidate = InputConstants.Type.KEYBOARD.getOrCreate(code);
            if (candidate.getName().equals(getBoundKeyName())) { continue; }
            if (occupying(client, candidate) == null) {
                openPanelKey.setKey(candidate);
                KeyMapping.resetMapping();
                ClientMessages.warn("粒子面板的默认键被「" + taken + "」占了，已改用 "
                        + candidate.getDisplayName().getString()
                        + "。想固定下来就到 选项 → 控制 → 粒子面板 重新点一次。");
                return;
            }
        }
        ClientMessages.warn("粒子面板的键和「" + taken + "」撞了，候选键也被占完了，"
                + "请到 选项 → 控制 → 粒子面板 手动指定一个。");
    }

    /** 当前绑定的键名，形如 {@code key.keyboard.m}。 */
    private static String getBoundKeyName() {
        return KeyMappingHelper.getBoundKeyOf(openPanelKey).getName();
    }

    /**
     * 这颗键现在被谁占着，{@code null} = 空着。
     *
     * <p>遍历 {@code mc.options.keyMappings} 而不是 {@code KeyMapping} 内部的 MAP：那张 MAP 是
     * private，而且 Fabric 的模组键要等 Options 构造完才并进这个数组，正好和本方法的调用时机对上。
     */
    private static String occupying(Minecraft client, InputConstants.Key key) {
        for (KeyMapping other : client.options.keyMappings) {
            if (other == openPanelKey || other.isUnbound()) { continue; }
            if (other.matches(key)) {
                return Component.translatable(other.getName()).getString();
            }
        }
        return null;
    }
}
