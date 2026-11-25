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
     * 打开粒子面板的键。默认 K —— 原版在 K 上什么都没绑，且它离手近。
     *
     * <p>用 {@code KeyMapping} 而不是自己读键码：走原版的按键系统才能被玩家在「选项 → 控制」
     * 里改键，也才会自动避开输入框获得焦点时的误触。分类用自定义的那一个，这样它不会混进
     * 「移动」「游戏」那些老分类里满世界找。
     */
    private static KeyMapping openPanelKey;

    @Override
    public void onInitializeClient() {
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
                InputConstants.KEY_K,
                KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "panel"))));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            // 界面上开着别的 Screen 时不要再叠一个：原版的选择界面、聊天栏都可能在前台。
            while (openPanelKey.consumeClick()) {
                if (client.gui.screen() == null) {
                    client.setScreenAndShow(new EditorScreen());
                }
            }
        });
    }
}
