package com.isgk.pc.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;

/**
 * 文件投递的调试通道：把要执行的指令写进 {@code config/particle-lab/cmd.txt}，
 * 客户端每 tick 检查一次，有新内容就原样交给 {@code ClientPacketListener.sendCommand}。
 *
 * <h2>为什么需要它</h2>
 * 本机往游戏里打字必须走窗口自动化（SendInput + 抢焦点），而 Esc 是暂停菜单的开关：
 * 多按一次就把游戏切到暂停菜单，后面的按键全部落空，且没有任何报错。实测发第二条
 * 指令时整条丢失，日志里连聊天记录都没有。这条通道让"发指令"变成纯文件操作，
 * 与窗口焦点彻底解耦，也就没有了重试与状态机的坑。
 *
 * <p>投递后立刻把文件重命名成 {@code cmd.txt.done}，避免同一行被执行两次。
 * 重启游戏时 {@code .done} 会被覆盖，所以不必手动清理。
 */
public final class DebugPipe {
    private static final String DIR = "config/particle-lab";
    private static final String PENDING = "cmd.txt";
    private static final String DONE = "cmd.done.txt";
    private static boolean announced;

    private DebugPipe() {
    }

    public static void onClientTick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return;
        }
        Path dir = FabricLoader.getInstance().getGameDir().resolve(DIR);
        Path pending = dir.resolve(PENDING);
        if (!Files.isRegularFile(pending)) {
            return;
        }
        try {
            List<String> lines = Files.readAllLines(pending, StandardCharsets.UTF_8);
            Files.move(pending, dir.resolve(DONE), StandardCopyOption.REPLACE_EXISTING);
            if (!announced) {
                announced = true;
                ClientMessages.info("调试通道已启用：" + DIR + "/" + PENDING);
            }
            ClientPacketListener conn = mc.getConnection();
            for (String raw : lines) {
                String line = raw.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                // sendCommand 要的是不带前导斜杠的主体
                String body = line.startsWith("/") ? line.substring(1) : line;
                if (conn != null) {
                    conn.sendCommand(body);
                }
            }
        } catch (IOException e) {
            ClientMessages.error(e);
        }
    }
}
