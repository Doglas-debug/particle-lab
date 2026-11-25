package com.isgk.pc.client.ui;

import com.isgk.pc.client.command.ParticleLabCommand;
import com.isgk.pc.client.engine.EngineParticle;
import com.isgk.pc.client.engine.EngineParticleRenderState;
import com.isgk.pc.client.engine.EngineParticles;
import com.isgk.pc.client.engine.EngineSprite;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.impl.command.client.ClientCommandInternals;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleConsumer;
import java.util.function.Supplier;

/**
 * 粒子面板：在世界里直接调引擎参数，不用记命令。
 *
 * <p>它不是预览器的复刻 —— 预览器在模拟一个还没有游戏的世界，进模组后那部分完全不需要。
 * 这里只做三件事：<b>改参数、马上看到、把这一套存下来</b>。
 *
 * <p>三个重写决定了它能不能用：
 * <ul>
 *   <li>{@link #isPauseScreen()} 返回 {@code false} —— 默认 {@code true} 会让世界暂停，
 *       粒子停在原地，滑杆怎么拖都是静止画面。</li>
 *   <li>{@link #isInGameUi()} 返回 {@code true} —— 基类 {@code extractBackground} 里
 *       {@code isInGameUi()} 为真才走「半透明渐变」，为假走高斯模糊 + 菜单背景。</li>
 *   <li>{@link #extractBackground} 重写成空 —— 那一层「半透明渐变」实测是
 *       {@code fillGradient(0, 0, width, height, -1072689136, -804253680)}，约 75%~82% 黑，
 *       世界被压得只剩轮廓。面板自己那块底色就够了。</li>
 * </ul>
 *
 * <p><b>参数的两种语义，界面上必须区分</b>（否则会被当成滑杆坏了）：
 * <ul>
 *   <li><b>即时</b>：亮度、色调、自转速度、呼吸幅度、力场（重力/阻力/风/波/涡流）。
 *       这些走 {@code applyXxx}，会遍历场上已有粒子重设。</li>
 *   <li><b>下次生成生效</b>：颗数、大小、模式、贴图类型。这些是生成参数，
 *       改了要按「铺」才看得到。引擎原本就是这样，不是面板偷懒。</li>
 * </ul>
 */
public final class EditorScreen extends Screen {

    // ---------------------------------------------------------------- 布局

    /**
     * 面板逻辑宽。
     *
     * <p>高度不能写死：{@code guiScale} 自动档在 1280x760 上会选 3，逻辑画面只有
     * 426x253 —— 306 高的面板会有一半掉到屏幕外（实测第一版就是这样，最后一行
     * 「自转」和底部按钮全在可视区外）。所以高度取 {@code min(306, height - 16)}，
     * 内容区按剩余高度排，放不下的页签改用两列。
     */
    private static final int PANEL_W = 348;
    private static final int PANEL_H_MAX = 306;
    private static final int ROW_H = 20;
    private static final int PAD = 10;

    private static final int TAB_SHAPE = 0;
    private static final int TAB_FORCE = 1;
    private static final int TAB_LOOK = 2;
    private static final int TAB_EXPR = 3;
    private static final int TAB_OLD = 4;
    private static final int TAB_STORE = 5;

    private static final String[] TAB_NAMES = {"造型", "力场", "外观", "表达式", "老通道", "存取"};

    private int tab = TAB_SHAPE;

    // ---------------------------------------------------------------- 造型

    /** 面板能铺的形状。{@code prim} 那一族用 {@link #primKind} 再选一次。 */
    private static final String[] SHAPES = {"shell", "ring", "spiral", "nebula", "heart", "star", "prim"};
    private static final String[] SHAPE_LABELS = {"球壳", "环带", "螺旋", "星云", "心形", "星形", "图元"};

    /** 图元名，顺序与 {@code EnumArgumentType.shapeKind()} 一致。 */
    private static final String[] PRIMS = {
            "circle", "triangle", "pentagon", "sine", "cube", "tetra", "torus", "ball",
            "wave", "crystal", "heart3d", "star3d", "tesseract", "cell16", "cell24",
    };

    private int shapeIndex = 1;      // 默认环带：正对镜头、看得出在转
    private int primIndex = 0;
    private int count = 400;
    private double sizeScale = 3.0;
    private int modeIndex = EngineParticles.MODE_BILLBOARD;
    private int lightIndex = EngineParticle.LIGHT_FULL;

    // ---------------------------------------------------------------- 控件引用

    private final List<ParamSlider> sliders = new ArrayList<>();

    /**
     * 下拉类控件也登记一份，好让 {@code /particlex panel <名字> <值>} 能切。
     *
     * <p>为什么要覆盖下拉：无头验收（{@code DebugServer} 发指令 + 截图）送不进鼠标事件，
     * 形状和贴图都是 {@code CycleButton} 不是滑杆 —— 只认滑杆的话，「七种形状各铺一遍」
     * 这种检查就做不了。
     */
    private final java.util.Map<String, CycleButton<Integer>> cycles = new java.util.HashMap<>();
    private CycleButton<Integer> shapeButton;
    private CycleButton<Integer> primButton;
    private CycleButton<Integer> modeButton;
    private CycleButton<Integer> lightButton;
    private CycleButton<Integer> spriteButton;
    private EditBox exprBox;
    private EditBox oldBox;
    private EditBox storeBox;

    public EditorScreen() {
        super(Component.literal("粒子面板"));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean isInGameUi() {
        return true;
    }

    /** 什么都不画。基类这层是 75%~82% 黑，会把世界压到只剩轮廓。 */
    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
    }

    // ================================================================ init

    @Override
    protected void init() {
        this.sliders.clear();
        this.cycles.clear();
        this.notes.clear();
        this.shapeButton = null;
        this.primButton = null;
        this.modeButton = null;
        this.lightButton = null;
        this.spriteButton = null;
        this.exprBox = null;
        this.oldBox = null;
        this.storeBox = null;

        int left = panelLeft();
        int top = panelTop();

        buildTabs(left, top);

        int x = left + PAD + 46;
        int w = PANEL_W - PAD * 2 - 52;
        int y = top + 44;

        switch (this.tab) {
            case TAB_SHAPE -> buildShapeTab(left, top, x, y, w);
            case TAB_FORCE -> buildForceTab(x, y, w);
            case TAB_LOOK -> buildLookTab(x, y, w);
            case TAB_EXPR -> buildExprTab(left, top, x, y, w);
            case TAB_OLD -> buildOldTab(left, top, x, y, w);
            case TAB_STORE -> buildStoreTab(left, top, x, y, w);
            default -> { }
        }

        buildFooter(left, top);
    }

    private void buildTabs(int left, int top) {
        int tabW = (PANEL_W - PAD * 2) / TAB_NAMES.length;
        for (int i = 0; i < TAB_NAMES.length; i++) {
            final int index = i;
            String label = (i == this.tab ? "▶" : "") + TAB_NAMES[i];
            this.addRenderableWidget(Button.builder(Component.literal(label), b -> switchTab(index))
                    .bounds(left + PAD + i * tabW, top + 20, tabW - 2, 16).build());
        }
    }

    private void buildFooter(int left, int top) {
        int bw = (PANEL_W - PAD * 2 - 6) / 3;
        int by = top + panelH() - 24;
        this.addRenderableWidget(Button.builder(Component.literal("铺 / 重铺"), b -> respawn())
                .bounds(left + PAD, by, bw, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("清空"), b -> EngineParticles.clearGroup(null))
                .bounds(left + PAD + bw + 3, by, bw, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("关面板"), b -> onClose())
                .bounds(left + PAD + (bw + 3) * 2, by, bw, 20).build());
    }

    private void switchTab(int index) {
        if (this.tab == index) {
            return;
        }
        this.tab = index;
        this.rebuildWidgets();
    }

    // ---------------------------------------------------------------- 造型页

    private void buildShapeTab(int left, int top, int x, int y, int w) {
        this.shapeButton = CycleButton.<Integer>builder(
                        v -> Component.literal(SHAPE_LABELS[v]), this.shapeIndex)
                .withValues(indexes(SHAPES.length))
                .create(left + PAD, y, PANEL_W - PAD * 2, 18, Component.literal("形状"),
                        (btn, v) -> {
                            this.shapeIndex = v;
                            if ("prim".equals(SHAPES[v])) {
                                this.rebuildWidgets();
                            }
                        });
        this.cycles.put("shape", this.shapeButton);
        this.addRenderableWidget(this.shapeButton);
        y += ROW_H;

        if ("prim".equals(SHAPES[this.shapeIndex])) {
            this.primButton = CycleButton.<Integer>builder(
                            v -> Component.literal(PRIMS[v]), this.primIndex)
                    .withValues(indexes(PRIMS.length))
                    .create(x, y, w, 18, Component.literal("图元"),
                            (btn, v) -> this.primIndex = v);
            this.cycles.put("prim", this.primButton);
            this.addRenderableWidget(this.primButton);
            y += ROW_H;
        }

        y = slider(x, y, w, "count", "颗数", 20, 20000, this.count,
                v -> String.valueOf((int) Math.round(v)),
                v -> this.count = (int) Math.round(v));
        y = slider(x, y, w, "size", "大小", 0.05, 40.0, this.sizeScale,
                v -> String.format("%.2f", v),
                v -> this.sizeScale = v);

        this.modeButton = CycleButton.<Integer>builder(
                        v -> Component.literal(switch (v) {
                            case EngineParticles.MODE_UPRIGHT -> "直立";
                            case EngineParticles.MODE_FLAT -> "平躺";
                            default -> "面向镜头";
                        }), this.modeIndex)
                .withValues(indexes(3))
                .create(x, y, w, 18, Component.literal("模式"), (btn, v) -> this.modeIndex = v);
        this.cycles.put("mode", this.modeButton);
        this.addRenderableWidget(this.modeButton);
        y += ROW_H;

        this.lightButton = CycleButton.<Integer>builder(
                        v -> Component.literal(v == EngineParticle.LIGHT_FULL ? "全亮" : "跟随世界"),
                        this.lightIndex)
                .withValues(List.of(EngineParticle.LIGHT_FULL, EngineParticle.LIGHT_WORLD))
                .create(x, y, w, 18, Component.literal("光照"), (btn, v) -> this.lightIndex = v);
        this.cycles.put("light", this.lightButton);
        this.addRenderableWidget(this.lightButton);
        y += ROW_H + 2;

        // 呼吸 / 脉动：两者都是即时生效（2026-11-25 起呼吸也接了所有形状）
        y = slider(x, y, w, "breathe", "呼吸", 0.0, 0.5, EngineParticles.breatheAmplitude(),
                v -> String.format("%.3f", v),
                v -> EngineParticles.applyBreatheAmplitude((float) v));
        y = slider(x, y, w, "pulse", "脉动", 0.0, 0.60, EngineParticles.pulseAmplitude(),
                v -> String.format("%.3f", v),
                v -> EngineParticles.setPulse((float) v, EngineParticles.pulseSpeed()));
        slider(x, y, w, "spin", "自转", -3000, 3000, Math.toDegrees(EngineParticles.spinSpeed()) * 20,
                v -> String.format("%.0f°/s", v),
                v -> EngineParticles.applySpinSpeed(Math.toRadians(v) / 20.0));
    }

    // ---------------------------------------------------------------- 力场页

    private void buildForceTab(int x, int y, int w) {
        y = slider(x, y, w, "gravity", "重力", -2.0, 2.0, 0.0,
                v -> String.format("%.3f", v), EngineParticles::applyGravity);
        y = slider(x, y, w, "drag", "阻力", 0.0, 1.0, 1.0,
                v -> String.format("%.3f", v), EngineParticles::applyDrag);
        y = slider(x, y, w, "wave", "波动", -2.0, 2.0, 0.0,
                v -> String.format("%.3f", v), v -> EngineParticles.applyWave(v, 0.15));
        y = slider(x, y, w, "vortex", "涡流", -3.0, 3.0, 0.0,
                v -> String.format("%.3f", v),
                v -> EngineParticles.applyVortex(new Vec3(0, 1, 0), v, 0.6));
        y = slider(x, y, w, "attract", "引力", -3.0, 3.0, 0.0,
                v -> String.format("%.3f", v),
                v -> EngineParticles.applyAttractor(
                        Minecraft.getInstance().player == null ? Vec3.ZERO
                                : Minecraft.getInstance().player.position().add(0, 1.5, 0), v));
        slider(x, y, w, "capture", "捕获半径", 0.0, 32.0, EngineParticles.attractorCapture(),
                v -> String.format("%.1f", v), EngineParticles::setAttractorCapture);
    }

    // ---------------------------------------------------------------- 外观页

    private void buildLookTab(int x, int y, int w) {
        // 这一页有 9 个滑杆 + 1 个下拉。逻辑画面矮的时候（guiScale 自动档在 720p 上会选 3，
        // 逻辑高度只有 ~253）单列放不下，改两列。
        boolean twoCol = contentH() < 210;
        int colW = twoCol ? (w - 66) / 2 : w;
        int x2 = x + colW + 66;
        int y2 = y;

        y = slider(x, y, colW, "lum", "亮度", 0.05, 4.0, EngineParticles.targetLuminance(),
                v -> String.format("%.2f", v), v -> EngineParticles.setTargetLuminance((float) v));
        y = slider(x, y, colW, "hue", "色调", 0.0, 360.0, EngineParticles.tintHue(),
                v -> String.format("%.0f\u00b0", v),
                v -> EngineParticles.applyTint((float) v, EngineParticles.tintSaturation()));
        y = slider(x, y, colW, "sat", "饱和", 0.0, 4.0, EngineParticles.tintSaturation(),
                v -> String.format("%.2f", v),
                v -> EngineParticles.applyTint(EngineParticles.tintHue(), (float) v));
        y = slider(x, y, colW, "sizeMul", twoCol ? "尺寸" : "尺寸倍率", 0.1, 4.0,
                EngineParticleRenderState.lookSizeMul(),
                v -> String.format("%.2f", v),
                v -> EngineParticleRenderState.setLook((float) v,
                        EngineParticleRenderState.lookAlpha(), EngineParticleRenderState.lookWhiten()));

        // 两列时列宽只有 ~110，标签长一点就会和数值叠在一起，所以短标签只在这时候用。
        String lSize = twoCol ? "尺寸" : "尺寸倍率";
        String lAlpha = twoCol ? "透明" : "不透明度";
        String lWhite = twoCol ? "白度" : "向白靠";
        String lPx = twoCol ? "像素" : "单颗上限";
        String lAtten = twoCol ? "衰减" : "距离衰减";
        String lTrail = twoCol ? "拖影" : "拖影";
        int cx = twoCol ? x2 : x;
        int cy = twoCol ? y2 : y;
        cy = slider(cx, cy, colW, "alpha", lAlpha, 0.0, 4.0,
                EngineParticleRenderState.lookAlpha(),
                v -> String.format("%.2f", v),
                v -> EngineParticleRenderState.setLook(EngineParticleRenderState.lookSizeMul(),
                        (float) v, EngineParticleRenderState.lookWhiten()));
        cy = slider(cx, cy, colW, "whiten", lWhite, 0.0, 1.0, EngineParticleRenderState.lookWhiten(),
                v -> String.format("%.2f", v),
                v -> EngineParticleRenderState.setLook(EngineParticleRenderState.lookSizeMul(),
                        EngineParticleRenderState.lookAlpha(), (float) v));
        cy = slider(cx, cy, colW, "maxpx", lPx, 0.0, 200.0,
                EngineParticleRenderState.maxPixelSize(),
                v -> v <= 0 ? "不限" : String.format("%.0f px", v),
                v -> EngineParticleRenderState.setMaxPixelSize((float) v));
        cy = slider(cx, cy, colW, "atten", lAtten, 0.0, 200.0, EngineParticleRenderState.depthAttenRef(),
                v -> v <= 0 ? "关" : String.format("%.0f 格", v),
                v -> EngineParticleRenderState.setDepthAtten((float) v));
        cy = slider(cx, cy, colW, "trail", lTrail, 0.0, 4.0, EngineParticleRenderState.trailCount(),
                v -> String.format("%.0f 段", v),
                v -> EngineParticleRenderState.setTrailCount((int) Math.round(v)));

        this.spriteButton = CycleButton.<Integer>builder(
                        v -> Component.literal(EngineSprite.profileName(v)), EngineSprite.profile())
                .withValues(indexes(EngineSprite.profileCount()))
                .displayOnlyValue()
                .create(cx, cy, colW, 18, Component.literal("贴图"),
                        (btn, v) -> EngineSprite.setProfile(v));
        this.cycles.put("sprite", this.spriteButton);
        this.addRenderableWidget(this.spriteButton);
    }

    // ---------------------------------------------------------------- 表达式页

    private void buildExprTab(int left, int top, int x, int y, int w) {
        this.exprBox = new EditBox(this.font, left + PAD, y, PANEL_W - PAD * 2, 18,
                Component.literal("表达式"));
        this.exprBox.setMaxLength(4096);
        this.exprBox.setValue(EngineParticles.expressionSource() == null
                ? "" : EngineParticles.expressionSource());
        this.exprBox.setHint(Component.literal("vx=0.35  或  y=sin(t*0.1)*3"));
        this.addRenderableWidget(this.exprBox);
        y += ROW_H + 4;

        int bw = (w - 6) / 2;
        this.addRenderableWidget(Button.builder(Component.literal("应用表达式"), b -> {
            String src = this.exprBox == null ? "" : this.exprBox.getValue().trim();
            if (src.isEmpty()) {
                EngineParticles.clearExpression();
                return;
            }
            EngineParticles.applyExpression(src, EngineParticles.expressionStep());
        }).bounds(left + PAD, y, bw, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("清除表达式"), b -> {
            EngineParticles.clearExpression();
            if (this.exprBox != null) {
                this.exprBox.setValue("");
            }
        }).bounds(left + PAD + bw + 6, y, bw, 20).build());
        y += 26;

        slider(x, y, w, "step", "步长", 0.001, 1.0, EngineParticles.expressionStep(),
                v -> String.format("%.4f", v),
                v -> {
                    // setExpression 的频率由 step 决定，改它要带着表达式重设一次
                    String src = EngineParticles.expressionSource();
                    if (src != null && !src.isEmpty()) {
                        EngineParticles.applyExpression(src, v);
                    }
                });
    }

    // ---------------------------------------------------------------- 老通道页

    private void buildOldTab(int left, int top, int x, int y, int w) {
        this.oldBox = new EditBox(this.font, left + PAD, y, PANEL_W - PAD * 2, 18,
                Component.literal("老通道命令"));
        this.oldBox.setMaxLength(2048);
        this.oldBox.setValue("/particlex parameter minecraft:end_rod ~ ~2 ~ 1 1 1 1 0 0 0 -20 20 "
                + "\"a=t*0.1;x=cos(a)*3;y=0;z=sin(a)*3\" 0.1");
        this.addRenderableWidget(this.oldBox);
        y += ROW_H + 4;

        int bw = (w - 6) / 2;
        this.addRenderableWidget(Button.builder(Component.literal("发送"), b -> {
            String cmd = this.oldBox == null ? "" : this.oldBox.getValue().trim();
            runCommand(cmd);
        }).bounds(left + PAD, y, bw, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("复制"), b -> {
            if (this.oldBox != null) {
                Minecraft.getInstance().keyboardHandler.setClipboard(this.oldBox.getValue());
            }
        }).bounds(left + PAD + bw + 6, y, bw, 20).build());
        y += 26;

        // 老通道参数顺序（实测）：名字 → 坐标 → 颜色(4) → 速度(3) → 起 → 止 → 表达式 → 步长
        line(left + PAD, y, "顺序：名字 坐标 颜色4 速度3 起 止 表达式 步长");
        line(left + PAD, y + 11, "老通道粒子不计入 engineParticles，看 /stats 的 SQ");
    }

    // ---------------------------------------------------------------- 存取页

    private void buildStoreTab(int left, int top, int x, int y, int w) {
        this.storeBox = new EditBox(this.font, left + PAD, y, PANEL_W - PAD * 2, 18,
                Component.literal("参数"));
        this.storeBox.setMaxLength(8192);
        this.storeBox.setHint(Component.literal("键=值 一行，可直接粘给别人"));
        this.addRenderableWidget(this.storeBox);
        y += ROW_H + 4;

        int bw = (w - 6) / 2;
        this.addRenderableWidget(Button.builder(Component.literal("导出到框里"), b -> {
            if (this.storeBox != null) {
                this.storeBox.setValue(exportParams());
            }
        }).bounds(left + PAD, y, bw, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("从框里导入"), b -> {
            if (this.storeBox != null) {
                importParams(this.storeBox.getValue());
                this.rebuildWidgets();
            }
        }).bounds(left + PAD + bw + 6, y, bw, 20).build());
        y += 26;

        this.addRenderableWidget(Button.builder(Component.literal("复制到剪贴板"), b -> {
            if (this.storeBox != null) {
                Minecraft.getInstance().keyboardHandler.setClipboard(this.storeBox.getValue());
            }
        }).bounds(left + PAD, y, bw, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("从剪贴板粘贴"), b -> {
            if (this.storeBox != null) {
                this.storeBox.setValue(Minecraft.getInstance().keyboardHandler.getClipboard());
            }
        }).bounds(left + PAD + bw + 6, y, bw, 20).build());
        y += 26;

        // 这一条是「面板 → 命令方块」的出口：不用新方块，原版命令方块就够。
        this.addRenderableWidget(Button.builder(Component.literal("复制成命令方块指令"), b -> {
            String cmd = batchCommand();
            Minecraft.getInstance().keyboardHandler.setClipboard(cmd);
            if (this.storeBox != null) {
                this.storeBox.setValue(cmd);
            }
        }).bounds(left + PAD, y, PANEL_W - PAD * 2, 20).build());
        y += 30;

        line(left + PAD, y, "上一行粘进命令方块即可；原点写成方块处绝对坐标，");
        line(left + PAD, y + 11, "所以每个客户端看到的位置一致（默认取景是每人一个）。");
    }

    /**
     * 把当前面板参数编成一条能粘进命令方块的指令。
     *
     * <p>为什么走 {@code engine batch} 而不是逐条：{@code /particlex} 是纯客户端指令，
     * 命令方块的指令表里根本没有它，必须经 {@code particlexs} 桥转发；而桥一次只转一条，
     * 一整套参数放不下。{@code batch} 就是为这件事加的（19 §3.3）。
     *
     * <p>为什么原点写死成当前坐标：不写的话每个客户端按自己的「眼睛 + 视线」算球心，
     * 同一串指令两个人执行得到两个地方 —— 命令方块要的是「就在这」。
     *
     * <p>最多 8 条（{@code BATCH_MAX}），所以挑最能决定观感的几条：原点、呼吸、脉动、
     * 自转、亮度、色调、形状。贴图/拖影/像素上限这些进了游戏还能用指令补。
     */
    private String batchCommand() {
        List<String> parts = new ArrayList<>();
        Minecraft mc = this.minecraft;
        if (mc != null && mc.player != null) {
            BlockPos p = mc.player.blockPosition();
            parts.add("origin " + p.getX() + " " + p.getY() + " " + p.getZ());
        }
        float breathe = EngineParticles.breatheAmplitude();
        if (breathe > 0.0f) {
            parts.add("breathe " + Math.round(breathe * 100.0f));
        }
        float pulse = EngineParticles.pulseAmplitude();
        if (pulse > 0.0f) {
            parts.add("pulse " + Math.round(pulse * 100.0f) + " "
                    + Math.round(EngineParticles.pulseSpeed() * 100.0f));
        }
        double spin = Math.toDegrees(EngineParticles.spinSpeed()) * 20.0;
        if (Math.abs(spin) > 1e-6) {
            parts.add("spin " + Math.round(spin));
        }
        parts.add("lum " + Math.round(EngineParticles.targetLuminance() * 100.0f));
        if (Math.abs(EngineParticles.tintHue()) > 1e-6
                || Math.abs(EngineParticles.tintSaturation() - 1.0f) > 1e-6) {
            parts.add("color " + trim(EngineParticles.tintHue()) + " "
                    + trim(EngineParticles.tintSaturation() * 100.0));
        }

        String shape = SHAPES[this.shapeIndex];
        String head = "prim".equals(shape) ? "prim " + PRIMS[this.primIndex] : shape;
        parts.add(head + " " + this.count + " " + trim(this.sizeScale));

        StringBuilder sb = new StringBuilder("particlexs run @p particlex engine batch");
        for (String part : parts) {
            sb.append(" \"").append(part).append('\"');
        }
        return sb.toString();
    }

    // ================================================================ 参数序列化（紧凑 键=值）

    /** 导出成一整行 {@code 键=值}。只放「决定长什么样」的量，不放颜色这种每帧在变的。 */
    private String exportParams() {
        return String.join(";",
                "shape=" + SHAPES[this.shapeIndex],
                "prim=" + PRIMS[this.primIndex],
                "count=" + this.count,
                "size=" + trim(this.sizeScale),
                "mode=" + this.modeIndex,
                "light=" + this.lightIndex,
                "breathe=" + trim(EngineParticles.breatheAmplitude()),
                "pulse=" + trim(EngineParticles.pulseAmplitude()),
                "spin=" + trim(Math.toDegrees(EngineParticles.spinSpeed()) * 20),
                "lum=" + trim(EngineParticles.targetLuminance()),
                "hue=" + trim(EngineParticles.tintHue()),
                "sat=" + trim(EngineParticles.tintSaturation()),
                "sizeMul=" + trim(EngineParticleRenderState.lookSizeMul()),
                "alpha=" + trim(EngineParticleRenderState.lookAlpha()),
                "whiten=" + trim(EngineParticleRenderState.lookWhiten()),
                "maxpx=" + trim(EngineParticleRenderState.maxPixelSize()),
                "atten=" + trim(EngineParticleRenderState.depthAttenRef()),
                "trail=" + EngineParticleRenderState.trailCount(),
                "sprite=" + EngineSprite.profile());
    }

    /**
     * 从 {@code 键=值} 恢复。
     *
     * <p>认不出的键直接忽略、坏数字跳过 —— 这行字是要在人之间传的，两个人装的版本不一样时
     * 多一个键是很正常的事，不该整行作废。
     */
    private void importParams(String line) {
        if (line == null) {
            return;
        }
        for (String piece : line.split("[;,\\n]")) {
            int eq = piece.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = piece.substring(0, eq).trim();
            String value = piece.substring(eq + 1).trim();
            try {
                switch (key) {
                    case "shape" -> {
                        for (int i = 0; i < SHAPES.length; i++) {
                            if (SHAPES[i].equals(value)) {
                                this.shapeIndex = i;
                            }
                        }
                    }
                    case "prim" -> {
                        for (int i = 0; i < PRIMS.length; i++) {
                            if (PRIMS[i].equals(value)) {
                                this.primIndex = i;
                            }
                        }
                    }
                    case "count" -> this.count = (int) Math.round(Double.parseDouble(value));
                    case "size" -> this.sizeScale = Double.parseDouble(value);
                    case "mode" -> this.modeIndex = (int) Math.round(Double.parseDouble(value));
                    case "light" -> this.lightIndex = (int) Math.round(Double.parseDouble(value));
                    case "breathe" -> EngineParticles.applyBreatheAmplitude((float) Double.parseDouble(value));
                    case "pulse" -> EngineParticles.setPulse((float) Double.parseDouble(value),
                            EngineParticles.pulseSpeed());
                    case "spin" -> EngineParticles.applySpinSpeed(
                            Math.toRadians(Double.parseDouble(value)) / 20.0);
                    case "lum" -> EngineParticles.setTargetLuminance((float) Double.parseDouble(value));
                    case "hue" -> EngineParticles.applyTint((float) Double.parseDouble(value),
                            EngineParticles.tintSaturation());
                    case "sat" -> EngineParticles.applyTint(EngineParticles.tintHue(),
                            (float) Double.parseDouble(value));
                    case "sizeMul" -> EngineParticleRenderState.setLook(
                            (float) Double.parseDouble(value),
                            EngineParticleRenderState.lookAlpha(),
                            EngineParticleRenderState.lookWhiten());
                    case "alpha" -> EngineParticleRenderState.setLook(
                            EngineParticleRenderState.lookSizeMul(),
                            (float) Double.parseDouble(value),
                            EngineParticleRenderState.lookWhiten());
                    case "whiten" -> EngineParticleRenderState.setLook(
                            EngineParticleRenderState.lookSizeMul(),
                            EngineParticleRenderState.lookAlpha(),
                            (float) Double.parseDouble(value));
                    case "maxpx" -> EngineParticleRenderState.setMaxPixelSize(
                            (float) Double.parseDouble(value));
                    case "atten" -> EngineParticleRenderState.setDepthAtten(
                            (float) Double.parseDouble(value));
                    case "trail" -> EngineParticleRenderState.setTrailCount(
                            (int) Math.round(Double.parseDouble(value)));
                    case "sprite" -> EngineSprite.setProfile((int) Math.round(Double.parseDouble(value)));
                    default -> { }
                }
            } catch (NumberFormatException ignored) {
                // 坏数字跳过：整行是人手改的，一个笔误不该让其余 20 个键一起失效
            }
        }
    }

    private static String trim(double v) {
        String s = String.format("%.4f", v);
        while (s.contains(".") && (s.endsWith("0") || s.endsWith("."))) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    // ================================================================ 生成

    /** 按当前参数铺一批。半径套与 {@code engine ring/shell/...} 完全相同的式子。 */
    private void respawn() {
        Minecraft mc = this.minecraft;
        if (mc == null || mc.level == null) {
            return;
        }
        double radius = EngineParticles.shellRadius(this.count) * Math.sqrt(this.sizeScale) * 1.6;
        Vec3 center = ParticleLabCommand.panelCenter(radius);
        if (center == null) {
            return;
        }
        EngineParticles.clearGroup(null);
        String shape = SHAPES[this.shapeIndex];
        int n = this.count;
        switch (shape) {
            case "shell" -> EngineParticles.spawnShell(mc.level, center, radius, n,
                    this.modeIndex, this.sizeScale, this.lightIndex);
            case "ring" -> EngineParticles.spawnRing(mc.level, center, radius, n,
                    this.modeIndex, this.sizeScale, this.lightIndex, EngineParticles.spinSpeed());
            case "spiral" -> EngineParticles.spawnSpiral(mc.level, center, radius, n, 3, 5,
                    this.modeIndex, this.sizeScale, this.lightIndex, EngineParticles.spinSpeed());
            case "nebula" -> EngineParticles.spawnNebula(mc.level, center, radius, n,
                    this.modeIndex, this.sizeScale, this.lightIndex, EngineParticles.spinSpeed());
            case "heart" -> EngineParticles.spawnHeart(mc.level, center, radius, n,
                    this.modeIndex, this.sizeScale, this.lightIndex, EngineParticles.spinSpeed());
            case "star" -> EngineParticles.spawnStar(mc.level, center, radius, n, 5,
                    this.modeIndex, this.sizeScale, this.lightIndex, EngineParticles.spinSpeed());
            default -> EngineParticles.spawnPrim(mc.level, center, radius, n, PRIMS[this.primIndex],
                    this.modeIndex, this.sizeScale, this.lightIndex);
        }
    }

    // ================================================================ 指令

    /** 执行一条玩家也能敲的命令。第三参 null = 跳过多人服确认窗（与命令方块那条路一致）。 */
    private static void runCommand(String raw) {
        String cmd = raw == null ? "" : raw.trim();
        while (cmd.startsWith("/")) {
            cmd = cmd.substring(1).trim();
        }
        if (cmd.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        ClientPacketListener conn = mc.getConnection();
        if (conn == null) {
            return;
        }
        Object provider = conn.getSuggestionsProvider();
        if (provider instanceof FabricClientCommandSource src) {
            ClientCommandInternals.executeCommand(cmd, src, null);
        }
    }

    // ================================================================ 绘制

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        int left = panelLeft();
        int top = panelTop();
        g.fill(left, top, left + PANEL_W, top + panelH(), 0xE0101418);
        g.outline(left, top, left + PANEL_W, top + panelH(), 0x60FFCC66);
        g.text(this.font, "粒子面板", left + PAD, top + 6, 0xFFCC66);
        g.text(this.font, "在场 " + EngineParticles.countManaged() + " 颗  /  组 "
                        + EngineParticles.currentGroup(),
                left + PAD + 62, top + 6, 0xFFA0A6B0);

        super.extractRenderState(g, mouseX, mouseY, partialTick);

        // 说明文字：init() 时记下坐标，等有画布了再画
        for (Note note : this.notes) {
            g.text(this.font, note.text(), note.x(), note.y(), 0xFF8A929E);
        }
        if (this.tab == TAB_SHAPE && contentH() > 180) {
            g.text(this.font, "呼吸/脉动/自转即时生效；颗数与大小要按「铺」",
                    left + PAD, top + panelH() - 40, 0xFF6E7682);
        }
    }

    private record Note(int x, int y, String text) { }

    private final List<Note> notes = new ArrayList<>();

    /**
     * 记一行说明文字，真正的绘制在 {@link #extractRenderState} 里。
     *
     * <p>为什么不在 {@code init()} 里直接画：{@code init()} 没有 {@code GuiGraphicsExtractor}，
     * 而说明文字的位置跟着布局走，所以只能先记下坐标、等有画布时再统一画。
     */
    private void line(int x, int y, String text) {
        this.notes.add(new Note(x, y, text));
    }

    private int panelLeft() {
        return Math.max(8, this.width - PANEL_W - 16);
    }

    private int panelH() {
        return Math.min(PANEL_H_MAX, Math.max(150, this.height - 16));
    }

    private int panelTop() {
        return Math.max(8, (this.height - panelH()) / 2);
    }

    /** 内容区顶部（页签下面）。 */
    private int contentTop() {
        return panelTop() + 44;
    }

    /** 内容区可用高度：扣掉底部按钮那一行。 */
    private int contentH() {
        return panelH() - 44 - 30;
    }

    // ================================================================ 控件

    private int slider(int x, int y, int w, String id, String label, double min, double max,
                       double current, java.util.function.DoubleFunction<String> fmt,
                       DoubleConsumer onChange) {
        ParamSlider s = new ParamSlider(x, y, w, 18, id, label,
                min, max, clamp(current, min, max), fmt, onChange);
        this.sliders.add(s);
        this.addRenderableWidget(s);
        return y + ROW_H;
    }

    private static List<Integer> indexes(int n) {
        List<Integer> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            out.add(i);
        }
        return out;
    }

    private static double clamp(double v, double min, double max) {
        return v < min ? min : (v > max ? max : v);
    }

    /**
     * 一个把 0..1 归一化值映射到实际区间的滑杆。
     *
     * <p>{@code AbstractSliderButton} 的 {@code value} 语义就是 0..1，{@code setValue} 会
     * clamp 之后<b>先调 {@code applyValue()} 再调 {@code updateMessage()}</b>，所以构造时
     * 不能先赋值再手动调 applyValue —— 会多跑一次副作用。这里只在构造末尾补一次
     * {@code updateMessage()}，把标题从「只有名字」变成「名字 + 数值」。
     */
    private static final class ParamSlider extends AbstractSliderButton {
        private final String id;
        private final String label;
        private final double min;
        private final double max;
        private final java.util.function.DoubleFunction<String> fmt;
        private final DoubleConsumer onChange;

        ParamSlider(int x, int y, int w, int h, String id, String label, double min, double max,
                    double current, java.util.function.DoubleFunction<String> fmt,
                    DoubleConsumer onChange) {
            super(x, y, w, h, Component.literal(label), normalize(current, min, max));
            this.id = id;
            this.label = label;
            this.min = min;
            this.max = max;
            this.fmt = fmt;
            this.onChange = onChange;
            this.updateMessage();
        }

        String id() {
            return this.id;
        }

        private static double normalize(double v, double min, double max) {
            if (max <= min) {
                return 0.0;
            }
            return (clamp(v, min, max) - min) / (max - min);
        }

        private double actual() {
            return this.min + this.value * (this.max - this.min);
        }

        void setActual(double v) {
            this.setValue(normalize(v, this.min, this.max));
        }

        String describe() {
            return this.label + " = " + this.fmt.apply(actual());
        }

        @Override
        protected void updateMessage() {
            this.setMessage(Component.literal(this.label + "  " + this.fmt.apply(actual())));
        }

        @Override
        protected void applyValue() {
            this.onChange.accept(actual());
        }
    }

    // ================================================================ 指令入口（供 /particlex panel 调用）

    /**
     * 从指令改一个滑杆，{@code /particlex panel <name> <value>}。
     *
     * <p>为什么要这条：滑杆是给鼠标拖的，而无头验收（{@code DebugServer} 发指令 + 截图）
     * 送不进鼠标事件。这里走的是 {@link AbstractSliderButton#setValue} —— 与真拖一次
     * 滑杆完全同一条路径（clamp → applyValue → updateMessage），不是绕过控件直接调引擎。
     */
    /**
     * 下拉被指令改掉之后，把面板自己的状态字段同步过来。
     *
     * <p>{@code CycleButton.setValue} 只写控件、不调 {@code OnValueChange} —— 所以真的点一下
     * 和用指令设一次，走的不是同一条路。这里补上那一半，否则滑杆显示的形状和实际铺出来的不一致。
     */
    private void applyCycle(String key, int index) {
        switch (key) {
            case "shape" -> {
                this.shapeIndex = clampIndex(index, SHAPES.length);
                if ("prim".equals(SHAPES[this.shapeIndex])) {
                    this.rebuildWidgets();
                }
            }
            case "prim" -> this.primIndex = clampIndex(index, PRIMS.length);
            case "mode" -> this.modeIndex = clampIndex(index, 3);
            case "light" -> this.lightIndex = clampIndex(index, 2);
            case "sprite" -> EngineSprite.setProfile(clampIndex(index, EngineSprite.profileCount()));
            default -> { }
        }
    }

    private static int clampIndex(int v, int n) {
        return Math.max(0, Math.min(n - 1, v));
    }

    public static String setParam(String name, double value) {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof EditorScreen screen)) {
            return "面板没开（先 /particlex panel）。";
        }
        for (ParamSlider slider : screen.sliders) {
            if (slider.id().equalsIgnoreCase(name)) {
                slider.setActual(value);
                return slider.describe();
            }
        }
        CycleButton<Integer> cycle = screen.cycles.get(name.toLowerCase(java.util.Locale.ROOT));
        if (cycle != null) {
            int index = (int) Math.round(value);
            cycle.setValue(index);
            // setValue 只写控件、不触发回调，所以这里要自己把状态同步过来
            screen.applyCycle(name.toLowerCase(java.util.Locale.ROOT), index);
            return name + " = " + index;
        }
        return "没有这个参数：" + name;
    }

    /** 面板里当前所有可调参数的名字，供 {@code /particlex panel list} 回显。 */
    public static String listParams() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof EditorScreen screen)) {
            return "面板没开（先 /particlex panel）。";
        }
        StringBuilder sb = new StringBuilder();
        for (ParamSlider s : screen.sliders) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(s.id());
        }
        for (String key : screen.cycles.keySet()) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(key);
        }
        return sb.isEmpty() ? "这一页没有可调项。" : sb.toString();
    }

    // ---------------------------------------------------------------- 供指令层调用（无头验收）

    /**
     * 按当前参数铺一批，等价于点面板上的「铺 / 重铺」。返回颗数。
     *
     * <p>无头验收（{@code DebugServer} 发指令 + 截图）要能驱动整块面板，只靠
     * {@code panel <name> <value>} 改滑杆还不够 —— 还得能触发「铺」这个动作。
     */
    public static int spawnNow() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof EditorScreen screen)) {
            return 0;
        }
        screen.respawn();
        return screen.count;
    }

    /** 切页签。指令层用 index 0..5 对应 造型/力场/外观/表达式/老通道/存取。 */
    public static void switchTabFromCommand(int index) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gui.screen() instanceof EditorScreen screen) {
            screen.switchTab(index);
        }
    }

    /** 当前页签名，供指令回显。 */
    public static String tabName() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof EditorScreen screen)) {
            return "面板没开";
        }
        return TAB_NAMES[screen.tab];
    }

    /** 当前形状名（{@code shell/ring/...}），供指令回显。 */
    public static String shapeLabel() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof EditorScreen screen)) {
            return "?";
        }
        return SHAPES[screen.shapeIndex];
    }

    /** 当前参数编成的命令方块指令，供 {@code /particlex panel batch} 取用。 */
    public static String batchCommandNow() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof EditorScreen screen)) {
            return "面板没开（先 /particlex panel）。";
        }
        return screen.batchCommand();
    }

    /** 导出当前参数的一整行 {@code 键=值}，供 {@code /particlex panel export} 回显。 */
    public static String exportParamsNow() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof EditorScreen screen)) {
            return "面板没开（先 /particlex panel）。";
        }
        return screen.exportParams();
    }
}
