package com.isgk.pc.client.ui;

import com.isgk.pc.client.command.ParticleLabCommand;
import com.isgk.pc.client.engine.EngineParticle;
import com.isgk.pc.client.engine.EngineParticles;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import java.util.function.DoubleConsumer;

/**
 * 粒子面板的探针：一个能打开、能拖滑杆、能重铺一批的最小界面。
 *
 * <p>它的目的不是好用，是回答三个问题：26.3 上这个界面到底写不写得出来、面板打开时
 * 后面的粒子还在不在画、拖滑杆能不能立刻看到变化。三个都成立，才值得做完整面板。
 *
 * <p>两个重写决定了它能不能用：
 * <ul>
 *   <li>{@link #isPauseScreen()} 返回 {@code false} —— 默认是 {@code true}，那会让世界暂停，
 *       粒子停在原地，滑杆怎么拖都是静止画面，等于什么都验证不了。</li>
 *   <li>{@link #isInGameUi()} 返回 {@code true} —— 这是「背景不糊」的开关。基类的
 *       {@code extractBackground} 里分两支：{@code isInGameUi()} 为真走
 *       {@code extractTransparentBackground}（一层半透明渐变），为假才走
 *       {@code extractBlurredBackground} + {@code extractMenuBackground}。不重写这个的话，
 *       面板一开整个世界被高斯模糊，看不到后面的粒子。</li>
 * </ul>
 *
 * <p><b>2026-11-25 实测</b>：{@code extractTransparentBackground} 叠的是
 * {@code fillGradient(0, 0, width, height, -1072689136, -804253680)} —— 约 75%~82% 黑，
 * 世界被压得只剩轮廓，粒子看不见。所以这里直接重写 {@link #extractBackground} 什么都不画：
 * 面板自己那块底色就够了，世界保持原亮度，「面板后面的粒子还在不在画」才验得出来。
 *
 * <p>面板靠右放。居中会正好挡住视线正前方的形状，探针要看的是面板后面的画面。
 *
 * <p>滑杆的「即时生效」分两种，界面上必须区分，否则会被当成坏了：
 * <ul>
 *   <li><b>亮度</b>是真的即时 —— {@code setTargetLuminance} 内部会遍历场上粒子重设颜色增益。</li>
 *   <li><b>呼吸 / 脉动</b>只写全局静态量，而粒子在生成那一刻把这些量拷贝进自己身上。
 *       拖它不影响已经在场的粒子，要按「重铺」才看得到。这是引擎原本的语义
 *       （见 {@code EngineParticles} 里「改速度时也作用到已在场的粒子」那条注释的反面），
 *       不是面板的 bug。</li>
 * </ul>
 */
public final class EditorScreen extends Screen {
    private static final int PANEL_W = 260;
    private static final int PANEL_H = 184;

    /** 探针铺的颗数。刻意用低颗数：探针要看的是「界面成立不成立」，不是满载表现。 */
    private static final int PROBE_COUNT = 600;

    /**
     * 探针重铺时用的大小倍数。和 {@code /particlex engine ring <count> <size>} 的 {@code size}
     * 是同一个量，所以半径必须套同一个式子（{@code shellRadius·√size·1.6}）算出来 ——
     * 面板自己另推一个半径，就等于「同样是 600 颗，面板铺的和指令铺的不一样大」。
     */
    private static final double PROBE_SIZE = 1.15;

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

    @Override
    protected void init() {
        int left = panelLeft();
        int top = panelTop();
        int x = left + 28;
        int w = PANEL_W - 56;
        int y = top + 26;

        // 呼吸：0..0.5，与 EngineParticles.setBreatheAmplitude 的夹取范围一致
        this.breathe = new ParamSlider(x, y, w, 20, "呼吸", 0.0, 0.5,
                EngineParticles.breatheAmplitude(),
                v -> EngineParticles.applyBreatheAmplitude((float) v));
        this.addRenderableWidget(this.breathe);
        y += 24;

        // 脉动：0..0.60。速度原样带回去 —— setPulse 的两个参数是绑在一起的，
        // 只改幅度却写一个固定速度，会顺手把别处设的速度洗掉。
        this.pulse = new ParamSlider(x, y, w, 20, "脉动", 0.0, 0.60,
                EngineParticles.pulseAmplitude(),
                v -> EngineParticles.setPulse((float) v, EngineParticles.pulseSpeed()));
        this.addRenderableWidget(this.pulse);
        y += 24;

        // 亮度：0.05..4.0，这一条是真正即时生效的
        this.bright = new ParamSlider(x, y, w, 20, "亮度", 0.05, 4.0,
                EngineParticles.targetLuminance(),
                v -> EngineParticles.setTargetLuminance((float) v));
        this.addRenderableWidget(this.bright);
        y += 28;

        int bw = (w - 4) / 2;
        this.addRenderableWidget(Button.builder(Component.literal("重铺"), b -> respawn())
                .bounds(x, y, bw, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("清空"), b -> EngineParticles.clearGroup(null))
                .bounds(x + w - bw, y, bw, 20).build());
    }

    private ParamSlider breathe;
    private ParamSlider pulse;
    private ParamSlider bright;

    /**
     * 从指令改一个滑杆，{@code /particlex panel <name> <value>}。
     *
     * <p>为什么要这条：滑杆是给鼠标拖的，而无头验收（{@code DebugServer} 发指令 + 截图）
     * 送不进鼠标事件。这里走的是 {@code AbstractSliderButton.setValue} —— 与真拖一次
     * 滑杆完全同一条路径（clamp → applyValue → updateMessage），不是绕过控件直接调引擎。
     */
    public static String setParam(String name, double value) {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof EditorScreen screen)) {
            return "面板没开（先 /particlex panel）。";
        }
        ParamSlider slider = switch (name) {
            case "breathe", "呼吸" -> screen.breathe;
            case "pulse", "脉动" -> screen.pulse;
            case "bright", "lum", "luminance", "亮度" -> screen.bright;
            default -> null;
        };
        if (slider == null) {
            return "没有这个参数：" + name + "（可选 breathe / pulse / bright）";
        }
        slider.setActual(value);
        return slider.describe();
    }

    /** 按当前参数重新铺一批环带。位置走 {@code engine origin} 那套，与指令打出来的完全一致。 */
    private void respawn() {
        if (this.minecraft == null || this.minecraft.level == null) {
            return;
        }
        double radius = EngineParticles.shellRadius(PROBE_COUNT) * Math.sqrt(PROBE_SIZE) * 1.6;
        Vec3 center = ParticleLabCommand.panelCenter(radius);
        if (center == null) {
            return;
        }
        EngineParticles.clearGroup(null);
        EngineParticles.spawnRing(this.minecraft.level, center, radius, PROBE_COUNT,
                EngineParticles.MODE_BILLBOARD, PROBE_SIZE, EngineParticle.LIGHT_FULL, 0.06);
    }

    /** 靠右 16 像素。放中间会挡住视线正前方的形状。 */
    private int panelLeft() {
        return Math.max(8, this.width - PANEL_W - 16);
    }

    private int panelTop() {
        return Math.max(8, (this.height - PANEL_H) / 2);
    }

    /**
     * 什么都不画。基类在这里铺一层 75%~82% 黑的渐变，世界会被压到只剩轮廓 ——
     * 探针要验的正是「面板后面那团粒子还看不看得见」。
     */
    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        int left = panelLeft();
        int top = panelTop();

        // 底色要自己画：isInGameUi() 走的是「半透明渐变」那一支，不画底的话滑杆上的浅色
        // 文字直接压在亮天空上会看不清。
        g.fill(left, top, left + PANEL_W, top + PANEL_H, 0xC8101418);
        g.outline(left, top, left + PANEL_W, top + PANEL_H, 0x60FFCC66);
        g.centeredText(this.font, "粒子面板 · 探针", left + PANEL_W / 2, top + 8, 0xFFCC66);

        // 必须调 super：基类的实现是遍历 renderables 逐个画，滑杆和按钮都在里面。
        super.extractRenderState(g, mouseX, mouseY, partialTick);

        g.text(this.font, "在场 " + EngineParticles.countManaged() + " 颗",
                left + 28, top + PANEL_H - 32, 0xFFA0A6B0);
        g.text(this.font, "亮度即时生效；呼吸/脉动改了要按重铺",
                left + 28, top + PANEL_H - 20, 0xFF6E7682);
    }

    /**
     * 一个把 0..1 归一化值映射到实际区间的滑杆。
     *
     * <p>{@code AbstractSliderButton} 的 {@code value} 语义就是 0..1，{@code setValue} 会
     * clamp 之后**先调 {@code applyValue()} 再调 {@code updateMessage()}**，所以构造时不能
     * 先赋值再手动调 applyValue —— 会多跑一次副作用。这里只在构造末尾补一次
     * {@code updateMessage()}，把标题从「只有名字」变成「名字 + 数值」。
     */
    private static final class ParamSlider extends AbstractSliderButton {
        private final String label;
        private final double min;
        private final double max;
        private final DoubleConsumer onChange;

        ParamSlider(int x, int y, int w, int h, String label, double min, double max,
                    double current, DoubleConsumer onChange) {
            super(x, y, w, h, Component.literal(label), normalize(current, min, max));
            this.label = label;
            this.min = min;
            this.max = max;
            this.onChange = onChange;
            this.updateMessage();
        }

        private static double normalize(double v, double min, double max) {
            if (max <= min) {
                return 0.0;
            }
            return (clamp(v, min, max) - min) / (max - min);
        }

        private static double clamp(double v, double min, double max) {
            return v < min ? min : (v > max ? max : v);
        }

        private double actual() {
            return this.min + this.value * (this.max - this.min);
        }

        /** 外部设值：走 setValue，与鼠标拖动同一条路径（会 clamp、会 applyValue、会 updateMessage）。 */
        void setActual(double v) {
            this.setValue(normalize(v, this.min, this.max));
        }

        String describe() {
            return this.label + " = " + String.format("%.3f", actual());
        }

        @Override
        protected void updateMessage() {
            double v = actual();
            String text = Math.abs(v) >= 10.0
                    ? String.format("%.1f", v)
                    : String.format("%.3f", v);
            this.setMessage(Component.literal(this.label + " " + text));
        }

        @Override
        protected void applyValue() {
            this.onChange.accept(actual());
        }
    }
}
