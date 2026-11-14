package com.isgk.pc.client;

import com.isgk.pc.client.command.ParticleRunner;
import com.isgk.pc.network.ParticleSpecPayload;
import com.isgk.pc.particle.ParticleSpec;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/**
 * 客户端的发送与接收。
 *
 * <h2>发送</h2>
 * {@link #publish} 在 {@link ParticleRunner} 每次真正生成粒子后调用一次。
 * 发不出去（单人没装服务端 / 服务器没装模组 / 还没连上）就返回 false，
 * 调用方不需要关心 —— 本地那份已经生成了，别人看不到是"降级"不是"失败"。
 *
 * <h2>接收</h2>
 * 收到别人的 spec 时走同一条 {@link ParticleRunner#runLocal}，但<b>绝不再往外发</b>，
 * 否则会形成无限回环。两条路径的分界就在这个类：{@code runLocal} 只生成，
 * {@link ParticleRunner#run} 生成后再发布。
 */
public final class ParticleLabClientNet {
    /** 防止自己收到自己发的包（服务端已经排除了，这里再挡一次，代价是一次引用比较）。 */
    private static boolean publishing;

    /**
     * 三个计数器，只为让 {@code /stats} 能回答"网络链路到底通没通"。
     *
     * <p>单人游戏里没有第二个玩家，光看画面无法区分"发出去了"和"压根没发"；
     * 这三个数字能把三种情况分开：发出去了几包、本地有没有收到回流、收不到是什么原因。
     */
    private static int sent;
    private static int unsendable;
    private static int received;

    private ParticleLabClientNet() {
    }

    /** 发不出去的原因分布，写成一段短文本给 /stats 用。 */
    public static String describe() {
        return "\"sent\":" + sent + ",\"unsendable\":" + unsendable + ",\"received\":" + received;
    }

    /** 注册接收器。由 {@code ParticleLabClient} 在初始化时调用一次。 */
    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(ParticleSpecPayload.TYPE, (payload, context) ->
                // 生成会碰 ParticleEngine，必须在主线程；context.client() 拿的是同一个实例。
                context.client().execute(() -> {
                    if (publishing) {
                        return;
                    }
                    received++;
                    ParticleRunner.runLocal(payload.spec, payload.mode);
                }));
    }

    /**
     * 把一条 spec 发给服务端转发出去。
     *
     * @return true 表示已经交给网络层；false 表示当前环境发不了（没有连接、服务端没装模组）
     */
    public static boolean publish(ParticleSpec spec, String mode) {
        if (CommandBridgeClient.isExecuting()) {
            // 桥在执行：目标选择器已经决定了谁能看到，再广播会让每人看到 N 份重叠的粒子
            return false;
        }
        if (!ClientPlayNetworking.canSend(ParticleSpecPayload.TYPE)) {
            // 最常见的一种：单人游戏里 MinecraftServer 没装模组，或者服务器端没有我们的 channel
            unsendable++;
            return false;
        }
        try {
            publishing = true;
            ClientPlayNetworking.send(new ParticleSpecPayload(mode, spec));
            sent++;
            return true;
        } catch (RuntimeException e) {
            // 连接刚断、服务端中途换掉之类：不该因为发不出去而打断本地生成
            return false;
        } finally {
            publishing = false;
        }
    }
}
