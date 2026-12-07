package com.isgk.pc.client.command;

import com.isgk.pc.client.ClientMessages;
import com.isgk.pc.client.engine.EngineParticle;
import com.isgk.pc.client.engine.EngineParticles;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

/**
 * 蝴蝶造型的生成入口（从 {@link ParticleLabCommand} 里拿出来，只是为了那个文件别再长）。
 *
 * <p>为什么单独一套取景而不用 {@code spawnCenter}：那套是给「一坨发光的几何体」设计的
 * —— 把中心推到 2.5R 外、抬高 0.5R，让整颗球壳刚好占满画面。蝴蝶不是几何体，
 * 它是一群在<b>指定大小的空盒子里</b>各自乱飞的小东西：盒子多大是参数（{@code span}），
 * 中心应该就在眼前，抬高反而让它们飘到视线上方、要抬头看。
 */
public final class ButterflySpawn {

    /**
     * 面板切到「蝴蝶」时给「半径」滑杆的初值。
     *
     * <p>那根滑杆的默认值是 12 格 —— 给球壳那种十几米宽的几何体定的。蝴蝶一只只有半格展长，
     * 12 格的飞区等于「三只蝴蝶撒在 24 格见方的操场上」，和指令里 {@code engine butterfly}
     * 敲出来的东西完全不是一回事。3.0 格对应面板默认 400 颗折出的 3 只，和
     * {@code engine butterflies 3} 的自动飞区（约 2.55 格）是同一个量级。
     */
    public static final double DEFAULT_PANEL_RADIUS = 3.0;

    /**
     * 面板「粒子大小」滑杆到蝴蝶颗粒大小的换算。
     *
     * <p>共用的滑杆量程是给球壳那种几十格的大形状定的（默认 1.5）。蝴蝶只有一格多点，
     * 同一根滑杆原样传进来，单颗会有翅长的三分之一宽，120 颗糊成一根光棒。乘 0.08
     * 让面板默认值 1.5 落在指令默认的 0.12 上 —— 从面板铺和从指令敲，出的是同一个东西。
     */
    public static double panelSize(double sizeScale) {
        return sizeScale * 0.08;
    }

    /** 一只蝴蝶的半展长（格），随飞区大小一起长，否则大飞区里的蝴蝶会小成一个点。 */
    public static double wingSpan(double span) {
        double v = span * 0.085 + 0.07;
        return Math.max(0.20, Math.min(1.60, v));
    }

    /**
     * 面板的「颗数」换算成蝴蝶只数。
     *
     * <p>面板那根滑杆对所有造型都叫「颗数」，单位是粒子数；蝴蝶的颗数是这个造型的内部
     * 常数（一只 {@value EngineParticles#PER_BUTTERFLY} 颗），所以这里按只数折算，
     * 上下夹住 —— 400 颗的默认值折出来是 3 只，正好是一小团装饰。
     */
    public static int flocksFor(int particleCount) {
        int n = Math.round(particleCount / (float) EngineParticles.PER_BUTTERFLY);
        return Math.max(1, Math.min(64, n));
    }

    private ButterflySpawn() {
    }

    /**
     * @param flocks 蝴蝶只数（1 = 单只）
     * @param span   飞区半尺寸，{@code <= 0} 表示按只数自动推一个
     * @param size   每颗粒子大小
     */
    public static int spawn(int flocks, double span, double size) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            ClientMessages.warn("不在世界里，没法生成。");
            return 0;
        }
        int count = Math.max(1, flocks);
        // 显式给过 engine radius 时以它为准：这样面板/租约的「半径」对所有造型含义一致，
        // 不会出现「同一根滑杆在蝴蝶上不起作用」。
        double explicit = EngineParticles.shapeRadius();
        double area = explicit > 0 ? explicit : (span > 0 ? span : autoSpan(count));
        // 半展长跟随飞区，不另开参数：多一个「翅膀多大」的旋钮，方块与面板之间就多一处
        // 可能对不上的地方（预览铺的和方块跑的不一样，是这项目踩过的老坑）。
        double half = wingSpan(area);
        Vec3 center = flyCenter(mc, area);
        int spawned = EngineParticles.spawnButterflies(mc.level, center, area, count, half,
                EngineParticles.MODE_BILLBOARD, size, EngineParticle.LIGHT_FULL);
        ClientMessages.info("自研引擎：" + (count == 1 ? "蝴蝶" : "蝴蝶群（" + count + " 只）")
                + " " + centerNote(mc, center)
                + "，飞区 ±" + String.format("%.1f", area) + " 格，半展长 "
                + String.format("%.2f", half) + " 格，共 " + spawned
                + " 颗，大小 x" + size + "，图集 " + EngineParticles.spriteKey());
        return spawned;
    }

    /** 没给 span 时的飞区半尺寸：一只飞得收敛，一群铺得开一点。 */
    public static double autoSpan(int flocks) {
        return 1.6 + 0.55 * Math.sqrt(Math.max(1, flocks));
    }

    /**
     * 飞区中心。
     *
     * <p>有原点用原点（面板/租约统一走这条路）。没有时放在前方
     * {@code 2.0 + area*1.4} 格、与视线齐平再抬 0.25 格 —— 蝴蝶要飞在眼前，
     * 不能像球壳那样抬高半个半径，否则平视时它们全在画面上半部。
     */
    public static Vec3 flyCenter(Minecraft mc, double area) {
        Vec3 origin = ParticleLabCommand.originNow();
        if (origin != null) {
            return origin;
        }
        mc.player.setXRot(0.0f);
        mc.player.setOldPosAndRot();
        double distance = 2.0 + area * 1.4;
        return mc.player.getEyePosition()
                .add(mc.player.getLookAngle().scale(distance))
                .add(0.0, 0.25, 0.0);
    }

    private static String centerNote(Minecraft mc, Vec3 center) {
        if (ParticleLabCommand.originNow() != null) {
            return String.format("中心 %.1f,%.1f,%.1f", center.x, center.y, center.z);
        }
        return "前方 " + String.format("%.1f", center.distanceTo(mc.player.getEyePosition())) + " 格";
    }
}
