package com.isgk.pc.client.ui;

import com.isgk.pc.client.ClientMessages;
import com.isgk.pc.client.command.ButterflySpawn;
import com.isgk.pc.client.command.CloudGen;
import com.isgk.pc.client.command.CloudUtil;
import com.isgk.pc.client.command.ImageUtil;
import com.isgk.pc.client.command.ParticleLabCommand;
import com.isgk.pc.client.command.ParticleRunner;
import com.isgk.pc.client.command.VideoUtil;
import com.isgk.pc.client.engine.EngineDefaults;
import com.isgk.pc.client.engine.EngineParticle;
import com.isgk.pc.client.engine.EngineParticleRenderState;
import com.isgk.pc.client.engine.EngineParams;
import com.isgk.pc.client.engine.EngineParticles;
import com.isgk.pc.client.engine.EnginePipeline;
import com.isgk.pc.client.shapes.ParameterShapes;
import com.isgk.pc.client.engine.EngineSprite;
import com.isgk.pc.client.engine.ShapeSketch;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.impl.command.client.ClientCommandInternals;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
    /** 小窗宽度。大窗按屏幕宽度算，见 {@link #panelW()}。 */
    private static final int PANEL_W = 268;
    private static final int PANEL_H_MAX = 306;
    /** 大窗离屏幕边缘留的空。 */
    private static final int LARGE_MARGIN = 8;

    /**
     * 大窗模式：整块屏幕都用来调参。<b>默认就是大窗</b>。
     *
     * <p>小窗 268×237 在逻辑分辨率 426×253 下只能塞下七八行，存取页常年要滚；
     * 大窗直接把面板铺到整个屏幕，一页放得下，边调边看粒子时再按「小窗」缩回去。
     * 默认值换过大窗 —— 用户实测下来这套界面「原版太小、太挡视野」，
     * 而小窗存在的意义只是「想一边转视角一边看粒子」，那就该按需要再切。
     */
    private boolean large = true;

    /**
     * 「填数」模式：所有滑杆换成输入框，可以填<b>超出量程</b>的值。
     *
     * <p>滑杆的量程是给「随手拖」设计的，精度只到 {@code 量程 / 条宽}（自转那种 ±3000
     * 一个像素十几度）。真要一个精确值（半径 0.0375），拖是拖不出来的。
     *
     * <p>做成<b>一个全局开关</b>而不是每根滑杆各配一个按钮：四十行控件各挂一个小开关，
     * 点错一格就得一个个找回来；而这个偏好属于「我习惯填数」这一级，不是逐参数的。
     */
    private boolean customInput = false;

    /**
     * 网格排布开关：打开后 {@link #slider} 自己往两列里塞，调用方只管一条条往下写。
     *
     * <p>为什么不让调用方算坐标：造型页有 6 条滑杆，力场页也有 6 条，一列排下来在
     * 253 逻辑像素高的窗口里必然溢出；而手写两列（像外观页早先那样）要把 {@code y}
     * 拆成 {@code y} 和 {@code y2} 两套游标，加一条滑杆就得改两处。
     */
    private boolean gridOn = false;
    private int gridX = 0;
    private int gridY = 0;
    private int gridW = 0;
    private int gridCol = 0;

    /**
     * 面板底色透明度，0x60（很淡，默认）→ 0xA0（半透明）→ 0xE0（不透明）三档循环。
     *
     * <p>挡视野的从来不是控件多，是背后那层深色底。默认给最淡那一档：粒子透过来看得见，
     * 控件位置又不用重新找；真看不清字了再按一下加深。
     */
    private int panelAlpha = 0x60;
    /** 从哪个粒子生成器方块打开的；{@code null} 表示从指令打开的普通面板。 */
    private net.minecraft.core.BlockPos boundPos;

    /** 绑定的方块属于哪套引擎：0 自研、1 老通道。来自服务端回包，打开时先按 0 画。 */
    private int boundEngine;

    /** 这一块的现状是否已经读回来过：只用来决定「第一次回包要不要把页签切过去」。 */
    private boolean blockSynced;

    /**
     * 方块参数缓存：坐标 → 面板参数行。
     *
     * <p>为什么要有缓存：方块实体在服务端，打开面板得先发一条请求，回包到之前界面已经
     * 在画了。同一会话里第二次打开同一个方块时直接用缓存，界面就不会先空一帧再跳回来。
     */
    private static final Map<Long, String> BLOCK_PANEL = new HashMap<>();

    /** 没绑定方块时面板自己的参数（会话内那份；落盘在 {@link PresetStore}）。 */
    private static String lastPanel;

    /** 参数只还原一次：切页签会反复走 {@code init()}，每回都还原会把刚拖的值冲掉。 */
    private boolean paramsRestored;

    /**
     * 上一次同步出去的<b>签名</b>（{@link #paramSignature()}）。和当前签名不同就说明用户改了东西。
     *
     * <p>不能直接用 {@link #exportParams()} 那一行：老通道页（轨迹/库）改的是
     * {@code composeOld()/composeLib()} 拼出来的指令，那两套东西根本不在参数行里，
     * 于是「参数行当基准、指令当现状」永远不相等 —— 打开面板就被判成改过，方块立刻被覆盖。
     */
    private String syncedParams = "";

    /**
     * 最近几次自己发出去的 {@code panel} 行（最多 {@value #SENT_MEMORY} 条）。
     *
     * <p>为什么要记住历史而不是只比最后一条：连拖几下或切页时连写两次，两条回声
     * 到达顺序不定，晚到的旧回声会被当成「服务端有更新」导进界面 ——
     * 实测现象是 {@code panel libidx 5} 之后界面又跳回上一个形状。
     */
    private final java.util.LinkedHashSet<String> sentPanels = new java.util.LinkedHashSet<>();

    /** {@link #sentPanels} 保留几条。面板一次操作最多连写两三下，8 条足够且不会积内存。 */
    private static final int SENT_MEMORY = 8;

    /**
     * 上一次和服务端对齐时方块里的 {@code panel} 行。只用来判断回包是不是自己刚写的那份。
     *
     * <p>与 {@link #syncedParams} 分开：那个是「我方状态有没有变」，这个是「方块里那份是不是我写的」。
     * 混用一个字段时，老通道页的签名（{@code sq|…}）永远不等于方块里的参数行，
     * 每次回包都当成新内容重新导入、重画控件。
     */
    private String blockPanel = "";

    /** 参数「变了但还没同步」的起点（毫秒），0 表示干净。 */
    private long dirtySince;

    /** 方块当前那条指令，只用于回显与「这份是不是我刚写的」判断。 */
    private String boundCommand = "";

    /**
     * 参数稳定多久才同步一次（毫秒）。
     *
     * <p>不能每帧都发：拖一次滑杆就是几百帧，一帧一条包会把连接打满，服务端也会每帧
     * 重写一次方块实体。400ms 足够让「手停下来」和「还在拖」区分开，又快到用户
     * 松手看一眼时数据已经落回去了。
     */
    private static final long SYNC_DELAY_MS = 400L;
    /** 一行控件的高度。18 是按钮的默认高度，但对面板来说太占地方 —— 收到 16 只用得着留 2 像素呼吸。 */
    private static final int ROW_H = 14;
    private static final int PAD = 6;
    /** 两列网格的列间距。8 像素只够分开两条滑杆，再多就是从左边一列看到右边一列要横跳。 */
    private static final int GRID_GAP = 8;
    /**
     * 右侧滚动条的宽度，以及内容控件要给它让出的宽度。
     *
     * <p>滚动条不是控件、是画上去的一条带子（画上去的东西不参与鼠标命中，也不占
     * {@code children()}），所以让位只能靠缩窄内容列 —— 不让的话最后一列滑杆的右端
     * 会被拇指压住，看得到改不了。
     */
    private static final int SB_W = 6;
    private static final int SB_BAND = SB_W + 6;

    private static final int TAB_SHAPE = 0;
    private static final int TAB_FORCE = 1;
    private static final int TAB_LOOK = 2;
    private static final int TAB_EXPR = 3;
    private static final int TAB_EFFECT = 4;
    private static final int TAB_TRACK = 5;
    private static final int TAB_MEDIA = 6;
    private static final int TAB_STORE = 7;
    private static final int TAB_LIB = 8;
    /** 大窗左侧分类栏宽度：九个分类竖排，两字名放得下还留一点边。 */
    private static final int RAIL_W = 96;
    /** 大窗右侧参数列宽度：再宽滑杆标签与数值离得太远，再窄芯片排不下。 */
    private static final int COL_W = 300;

    /**
     * 页签分两行：前 {@link #TAB_ROW1} 个是自研引擎的调参页，其余各占一行——
     * 「轨迹」走老通道、「媒体」是自研引擎的铺图铺字、「存取」两边都用。
     *
     * <p>为什么不能挤成一行：小窗只有 268 像素宽，八个页签每格 31 像素，
     * 「表达式」三个汉字就放不下；更要紧的是<b>两套引擎混在同一页</b>时
     * 「点哪个出哪套」看不出来（用户反馈的原话：「两个引擎同时出」「点到另一个引擎的形状」）。
     */
    private static final int TAB_ROW1 = 5;

    /** 两行页签的高度与起始偏移（相对面板顶）。第二行下面那行小字说当前页是哪套引擎。 */
    private static final int TAB_H = 12;
    /** 说明文字画小一号（0.8）。面板正文是原版 9px，全屏 F3 那排约 9 物理 px，0.8 仍远大于它。 */
    private static final float NOTE_SCALE = 0.8f;
    /** 说明文字与控件之间至少要留的空隙（逻辑像素）。小于它就算「贴住」，不只是「压住」才算。 */
    private static final int MIN_NOTE_GAP = 4;
    /** 说明文字按 0.8 倍画，实际占的高度是 7 而不是字体的 9 —— 判「过近」要按看到的算。 */
    private static final int NOTE_H = Math.round(9 * NOTE_SCALE);
    private static final int TAB_ROW1_Y = 17;
    private static final int TAB_ROW2_Y = 33;

    private static final String[] TAB_NAMES = {
            "造型", "力场", "外观", "表达式", "效果", "轨迹", "媒体", "存取", "库"};

    private int tab = TAB_SHAPE;

    // ---------------------------------------------------------------- 造型

    /** 面板能铺的形状。{@code prim} 那一族用 {@link #primKind} 再选一次。 */
    private static final String[] SHAPES = {"shell", "ring", "spiral", "nebula", "heart", "star", "butterfly", "prim"};
    private static final String[] SHAPE_LABELS = {"球壳", "环带", "螺旋", "星云", "心形", "星形", "蝴蝶", "图元"};

    /** 图元名，顺序与 {@code EnumArgumentType.shapeKind()} 一致。 */
    private static final String[] PRIMS = {
            "circle", "triangle", "pentagon", "sine", "cube", "tetra", "torus", "ball",
            "wave", "crystal", "heart3d", "star3d", "tesseract", "cell16", "cell24",
    };

    /**
     * 图元中文名，与 {@link #PRIMS} 一一对应。
     *
     * <p>为什么既有英文 id 又有中文名：id 是发给引擎的（{@code spawnPrim} 只认它），
     * 中文名只给按钮上用 —— 让人在十五个按钮里认得出「立方」和「环面」的区别，
     * 而不是在一串 {@code cube/tetra/torus} 里点十几次找一个。
     */
    private static final String[] PRIM_LABELS = {
            "圆环", "三角", "五边", "正弦", "立方", "四面", "环面", "球体",
            "波面", "晶体", "心形", "星形", "超立方", "十六胞", "廿四胞",
    };

    /** 形状半径（格）。与「粒子大小」分开：改半径不该顺带把每颗也放大。 */
    private double radius = 12.0;

    /**
     * 面板自己的分组名。
     *
     * <p>为什么面板必须独占一个组：{@code EngineParticles.clearGroup(null)} 的 null 语义是
     * 「清全部组」，而原来的「铺」和「清空」都传的 null —— 于是一次重铺会把命令方块铺的
     * 所有效果一起清掉。钉一个组名之后，面板只清自己这一组。
     *
     * <p>默认 {@code panel} 而不是 {@code default}：命令方块脚本几乎都落在默认组，
     * 面板要是也用 default，两者照样互踩。
     */
    private String group = "panel";

    private int shapeIndex = 1;      // 默认环带：正对镜头、看得出在转
    private int primIndex = 0;
    private int count = 400;
    private double sizeScale = 1.5;
    /**
     * 生成中心偏移（格）：铺的时候加在中心上，相对「生成本来在哪」偏一段。
     *
     * <p>库页也有一组同名的滑杆，但那组按形状 id 存键、只用于老通道的 parameter 指令；
     * 这组跟着面板参数走，两边各管各的，谁也改不动谁。
     */
    private double spawnOffX = 0.0;
    private double spawnOffY = 0.0;
    private double spawnOffZ = 0.0;
    private int modeIndex = EngineParticles.MODE_BILLBOARD;
    private int lightIndex = EngineParticle.LIGHT_FULL;
    /** 面板自己的引擎参数。滑杆读写这里，不再直接读写引擎的世界默认值。 */
    private final EngineParams params = new EngineParams();
    /** 上一次自研预览铺在哪。引力和涡流以它为心，不用再去动玩家的视角。 */
    private Vec3 previewCenter;

    // ---------------------------------------------------------------- 控件引用

    private final List<ParamSlider> sliders = new ArrayList<>();

    /** 填数模式下的输入框，与 {@link #sliders} 互斥（同一时刻只有一种在画）。 */
    private final List<ParamEdit> edits = new ArrayList<>();

    /** 造型页缩略图的边长（像素）。 */
    private static final int SKETCH_SIZE = 52;

    /**
     * 造型页缩略图的位置 {x, y, 边长}；不在造型页时为 null。
     *
     * <p>和说明文字一样，位置只能在 init() 里算（布局要跟着滚动和页签变），
     * 画却要等有画布时才能画，所以先记下来、在 extractRenderState 里统一画。
     */
    private int[] sketchBox = null;

    /**
     * 下拉类控件也登记一份，好让 {@code /particlex panel <名字> <值>} 能切。
     *
     * <p>为什么要覆盖下拉：无头验收（{@code DebugServer} 发指令 + 截图）送不进鼠标事件，
     * 形状和贴图都是 {@code CycleButton} 不是滑杆 —— 只认滑杆的话，「七种形状各铺一遍」
     * 这种检查就做不了。
     */
    private final java.util.Map<String, CycleButton<Integer>> cycles = new java.util.HashMap<>();

    /**
     * 内容区滚动量（像素）。
     *
     * <p>为什么要滚动而不是把面板做高：逻辑画面在 {@code guiScale} 自动档下只有 426×253，
     * 面板一旦高过它，底部那一行就会落到屏幕外 —— 更糟的是它和底部按钮**在同一个位置**，
     * 于是点「铺」会顺带点到藏在下面的滑杆。现在的做法是内容区固定高度、超出的行
     * 干脆不创建（不是隐藏：不可见的控件仍会吃点击事件，这就是穿透的来源）。
     */
    private double scroll;

    /** 正在拖右侧滚动条；{@code sbGrab} 是按下时指针相对拇指顶端的偏移。 */
    private boolean sbDragging;
    private double sbGrab;

    /** 右侧滚动条控件；没有溢出时是 null（既不画也不吃点击）。 */
    private ScrollBar scrollBar;

    /** 本轮布局实际用到的最底部，用来夹滚动范围。 */
    private int contentMaxY;
    private CycleButton<Integer> shapeButton;
    private CycleButton<Integer> primButton;
    private CycleButton<Integer> modeButton;
    private CycleButton<Integer> lightButton;
    private CycleButton<Integer> spriteButton;
    private EditBox exprBox;
    private EditBox oldBox;
    private EditBox storeBox;
    private EditBox groupBox;
    private EditBox presetBox;

    /**
     * 三个输入框的文本要单独存一份。
     *
     * <p>滚动会走 {@code rebuildWidgets()} → {@code init()}，控件全部重建；EditBox 的文本
     * 不在任何字段里，重建之后就空了。实测症状：导出一条指令、滚一下鼠标，指令没了。
     */
    private String storeText = "";
    private String presetText = "";
    private String oldText = "";

    /** 老通道页的默认示例命令。留在常量里，才知道「用户改过」与「还是默认值」的区别。 */
    /** 下标必须与 {@code EngineParticles.expressionMode()} 的编号一一对应（0 速度 / 1 偏移 / 2 绝对）。 */
    private static final String[] EXPR_MODE_LABELS = {"速度增量", "位置偏移", "绝对位置"};

    private static final String OLD_DEFAULT =
            "/particlex parameter minecraft:end_rod ~ ~2 ~ 1 1 1 1 0 0 0 -20 20 "
                    + "\"a=t*0.1;x=cos(a)*3;y=0;z=sin(a)*3\" 0.1";

    /**
     * 老通道页的表单状态。
     *
     * <p>这一页以前只有一个自由文本框：想换个形状得整条命令重敲，参数顺序记错一个就是
     * 「错误的命令参数」。现在表单负责拼前半截，拼出来的仍然写进那个文本框 ——
     * 表单是入口，文本框才是真相，手改不会被表单悄悄覆盖（改完再动滑杆除外）。
     */
    private static final String[] OLD_FAMILY =
            {"parameter", "polar-parameter", "tick-parameter", "tick-polar-parameter"};
    private static final String[] OLD_FAMILY_LABELS = {"参数", "极坐标", "逐刻", "逐刻极"};
    private static final String[] OLD_MEDIA_LABELS = {"无", "图片", "文字", "视频"};
    private static final String[] OLD_RGBA_LABELS = {"颜色固定", "颜色靠表达式"};
    private static final String[] OLD_PARTICLES =
            {"minecraft:end_rod", "minecraft:flame", "minecraft:heart", "minecraft:note"};
    private static final String[] OLD_PARTICLE_LABELS = {"end_rod", "flame", "heart", "note"};
    private int oldFamily = 0;
    private boolean oldRgba = false;
    private int oldMedia = 0;
    private int oldParticle = 0;
    private double oldStep = 0.1;
    private double oldBegin = -20.0;
    private double oldEnd = 20.0;
    private double oldAge = -1.0;
    private double oldScaling = 0.2;
    private double oldDpb = 10.0;
    private double oldPosY = 2.0;
    private String oldExpr = "a=t*0.1;x=cos(a)*3;y=0;z=sin(a)*3";
    private String oldContent = "";
    /** 0 = 图片，1 = 文字，2 = 视频，3 = 点云。这一小节走的是自研引擎（engine image / text / video / cloud）。 */
    private int mediaKind = 0;
    private String mediaArg = "heart16.png";
    private double mediaScaling = 0.5;
    private double mediaDpb = 4.0;
    /** 媒体目录扫描的节流：img2cloud 写出来的文件要能在 1 秒内自己出现在列表里。 */
    private static final long MEDIA_SCAN_MS = 800;
    private long mediaScannedAt;
    private String mediaSig = "";
    /** 点云生成块选中的图与模式（不落盘：每次开面板默认第一张、第一种）。 */
    private String cloudGenImage = "";
    private int cloudGenMode;

    public EditorScreen() {
        super(Component.literal("粒子面板"));
        // 上次关面板停在哪一页就回哪一页。命令行 panel tab 在这之后设置，仍然压得住它。
        this.tab = loadRememberedTab();
        // 库页不在这里还原：绑着方块时那套数值属于方块，要等 restoreParamsOnce() 从方块里读出来。
        // 无条件 restoreLibState() 会把全局记忆（上一块方块、上一次开游戏）盖回来 ——
        // 实测现象是改完库页形状后控件一重建就跳回上一个形状，随后写回又把方块改回去。
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /**
     * 什么都不画。基类这层是 75%~82% 黑，会把世界压到只剩轮廓。
     *
     * <p>1.21.4 的 {@code Screen} 没有 {@code extractBackground} / {@code isInGameUi}
     * （那是 26.x 的拆分式绘制），背景由 {@code renderBackground} 画，所以这里覆盖它。
     */
    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
    }

    // ================================================================ init

    @Override
    protected void init() {
        this.sliders.clear();
        this.edits.clear();
        this.cycles.clear();
        this.notes.clear();
        this.sketchBox = null;
        this.shapeButton = null;
        this.primButton = null;
        this.modeButton = null;
        this.lightButton = null;
        this.spriteButton = null;
        this.exprBox = null;
        this.oldBox = null;
        this.storeBox = null;
        this.scrollBar = null;
        // 还原必须排在 buildXxx 之前：滑杆的初值是建控件时从字段读的，晚了就白还原。
        this.restoreParamsOnce();

        int left = panelLeft();
        int top = panelTop();

        buildTabs(left, top);
        // 页签之后、底栏之前加进来的才算「内容控件」，越界清理只碰这一段
        int contentStart = this.children().size();

        int x = contentLeft() + 4;
        int w = contentW() - 8;
        this.contentMaxY = contentTop();
        int y = contentTop() - (int) this.scroll;

        switch (this.tab) {
            case TAB_SHAPE -> buildShapeTab(left, top, x, y, w);
            case TAB_FORCE -> buildForceTab(x, y, w);
            case TAB_LOOK -> buildLookTab(x, y, w);
            case TAB_EXPR -> buildExprTab(left, top, x, y, w);
            case TAB_EFFECT -> buildEffectTab(left, y);
            case TAB_TRACK -> buildTrackTab(left, x, y, w);
            case TAB_MEDIA -> buildMediaTab(left, x, y, w);
            case TAB_STORE -> buildStoreTab(left, top, x, y, w);
            case TAB_LIB -> buildLibTab(left, x, y, w);
            default -> { }
        }

        pruneOutOfBand(contentStart, this.children().size());
        buildFooter(left, top);

        // 滚动条做成真控件：在 Screen 上覆写 mouseClicked 实测收不到面板里的点击
        // （连点页签都不动），控件走的才是容器分发那条常规路径。
        if (overflowPixels() > 0) {
            this.scrollBar = new ScrollBar();
            this.addRenderableWidget(this.scrollBar);
            if (this.sbDragging) {
                // 拖拽途中每次 setScroll 都会重建控件，新控件要接回焦点，否则拖动到这里就断
                this.setFocused(this.scrollBar);
            }
        }

        // 夹住滚动：内容比可视区短时不允许留白，长了不许滚过底
        this.scroll = Math.max(0, Math.min(this.scroll, overflowPixels()));
        // 排完之后核对一遍：框压框、字压框都挑出来。它不参与布局，只负责喊
        checkOverlaps(contentStart);
    }

    // ---------------------------------------------------------------- 面板的「记忆」与布局自检

    /** 上一次关面板停在哪一页；-1 = 本进程还没读过文件。 */
    private static int rememberedTab = -1;

    /** 上次关面板时库页停在哪、参数各是多少 —— 重开面板原样回来。 */
    private static int rememberedLibIndex = -1;
    private static final java.util.Map<String, Double> rememberedLibNums = new java.util.HashMap<>();
    private static final java.util.Map<String, String> rememberedLibStrs = new java.util.HashMap<>();

    /** 面板自己的界面状态（页签 + 库页）。放 config 目录，跨世界、跨启动都记得。 */
    private static java.nio.file.Path uiStatePath() {
        return net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir()
                .resolve("particle-lab-ui.json");
    }

    private static int loadRememberedTab() {
        if (rememberedTab >= 0) {
            return rememberedTab;
        }
        int tab = TAB_SHAPE;
        try {
            java.nio.file.Path path = uiStatePath();
            if (java.nio.file.Files.exists(path)) {
                com.google.gson.JsonObject root = com.google.gson.JsonParser
                        .parseString(java.nio.file.Files.readString(path)).getAsJsonObject();
                if (root.has("tab")) {
                    int parsed = root.get("tab").getAsInt();
                    if (parsed >= 0 && parsed < TAB_NAMES.length) {
                        tab = parsed;
                    }
                }
                if (root.has("lib")) {
                    com.google.gson.JsonObject lib = root.getAsJsonObject("lib");
                    if (lib.has("index")) {
                        rememberedLibIndex = lib.get("index").getAsInt();
                    }
                    if (lib.has("num")) {
                        lib.getAsJsonObject("num").entrySet()
                                .forEach(e -> rememberedLibNums.put(e.getKey(), e.getValue().getAsDouble()));
                    }
                    if (lib.has("str")) {
                        lib.getAsJsonObject("str").entrySet()
                                .forEach(e -> rememberedLibStrs.put(e.getKey(), e.getValue().getAsString()));
                    }
                }
            }
        } catch (java.io.IOException | RuntimeException ignored) {
            // 读不出就是没有：退回造型页、库页用默认值
        }
        rememberedTab = tab;
        return tab;
    }

    /** 把上次存的库页状态搬进这一份面板。 */
    private void restoreLibState() {
        if (rememberedLibIndex >= 0 && rememberedLibIndex < ParameterShapes.COUNT) {
            this.libIndex = rememberedLibIndex;
        }
        this.libNums.putAll(rememberedLibNums);
        this.libStrs.putAll(rememberedLibStrs);
    }

    private void saveUiState() {
        // 静态缓存也要跟着更新：同一个进程里再开面板时 loadRememberedTab() 会直接返回缓存
        // （rememberedTab >= 0 那条短路），不会重读文件 —— 只写文件的话，重开就回到开场那份默认值。
        rememberedTab = this.tab;
        // 库页只在「没绑方块」时进全局记忆：绑着方块时那套数值是这块方块的，
        // 写进全局的话，下次开一块没调过库页的方块会先看到它。
        if (this.boundPos == null) {
            rememberedLibIndex = this.libIndex;
            rememberedLibNums.clear();
            rememberedLibNums.putAll(this.libNums);
            rememberedLibStrs.clear();
            rememberedLibStrs.putAll(this.libStrs);
        }
        try {
            com.google.gson.JsonObject root = new com.google.gson.JsonObject();
            root.addProperty("tab", this.tab);
            com.google.gson.JsonObject lib = new com.google.gson.JsonObject();
            lib.addProperty("index", this.libIndex);
            com.google.gson.JsonObject nums = new com.google.gson.JsonObject();
            this.libNums.forEach(nums::addProperty);
            lib.add("num", nums);
            com.google.gson.JsonObject strs = new com.google.gson.JsonObject();
            this.libStrs.forEach(strs::addProperty);
            lib.add("str", strs);
            root.add("lib", lib);
            java.nio.file.Path path = uiStatePath();
            java.nio.file.Files.createDirectories(path.getParent());
            java.nio.file.Files.writeString(path, new com.google.gson.GsonBuilder().create().toJson(root) + "\n");
        } catch (java.io.IOException | RuntimeException ignored) {
            // 存不下就只是下次回默认页，不值得打断关面板
        }
    }

    /**
     * 关掉未绑定的面板时清掉两套的预览组。
     *
     * <p>两套都清：人可能在造型页铺一颗、又去库页铺一片，两边都留了东西。
     * 绑了方块的走不到这里 —— 那些粒子由方块负责。
     */
    private void clearPreviewGroups() {
        int self = EngineParticles.clearGroup(this.group);
        int old = 0;
        for (net.minecraft.client.particle.Particle particle : ParticleRunner.getGroup(OLD_PREVIEW_GROUP)) {
            if (particle.isAlive()) {
                old++;
            }
        }
        ParticleRunner.removeGroup(OLD_PREVIEW_GROUP, null, null);
        this.previewCenter = null;
        if (self + old > 0) {
            ClientMessages.info("关面板：收走预览粒子 " + self + " + " + old + " 颗");
        }
    }

    /** 已经报过的重叠组合（整份签名），滚动、拖滑杆会反复重建，不能每次都喊。 */
    private static final java.util.Set<String> REPORTED_OVERLAPS = new java.util.HashSet<>();

    /** 当前页查出来的压盖条数；0 = 干净。给标题栏挂角标用，聊天那条一闪就没了。 */
    private int lastOverlapCount;

    /**
     * 布局自检：框压框、字压框都挑出来喊一声。
     *
     * <p>为什么要有：Minecraft 的控件被盖住也照样吃点击，「看得见却点不到」和
     * 「点得到却看不见」都是这么来的，光看截图不一定发现得了。它只核对、不改坐标 ——
     * 真正的修法永远是挪位置，而不是靠提示兜着。
     */
    private void checkOverlaps(int from) {
        if (this.minecraft == null || this.minecraft.player == null) {
            return;
        }
        java.util.List<String> hits = findOverlaps(from);
        this.lastOverlapCount = hits.size();
        if (hits.isEmpty()) {
            return;
        }
        java.util.List<String> sorted = new java.util.ArrayList<>(hits);
        java.util.Collections.sort(sorted);
        if (!REPORTED_OVERLAPS.add(String.join("|", sorted))) {
            return;
        }
        if (REPORTED_OVERLAPS.size() > 200) {
            REPORTED_OVERLAPS.clear();
        }
        StringBuilder detail = new StringBuilder();
        for (int i = 0; i < sorted.size(); i++) {
            detail.append(i == 0 ? "" : "；").append(sorted.get(i));
        }
        ClientMessages.warn("面板布局重叠 " + sorted.size() + " 处：" + detail);
        System.out.println("[particle-lab] 布局重叠 " + sorted.size() + " 处：");
        for (String hit : sorted) {
            System.out.println("  " + hit);
        }
    }

    /**
     * 把当前页的压盖组合列出来（不改坐标，只核对）。
     *
     * <p>三种都算：框压框、字压框、缩略图压控件。开成静态方法是为了让
     * {@code /particlex panel overlap} 能在无头情况下读到同一份判断 —— 否则只有一个
     * 一闪而过的聊天提示，改完布局也没法确认到底清没清。
     */
    public static String overlapReport() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gui == null || !(mc.screen instanceof EditorScreen screen)) {
            return "面板没开着";
        }
        java.util.List<String> hits = screen.findOverlaps(0);
        if (hits.isEmpty()) {
            return "这一页没有压盖";
        }
        java.util.List<String> sorted = new java.util.ArrayList<>(hits);
        java.util.Collections.sort(sorted);
        return "压盖 " + sorted.size() + " 处：" + String.join("；", sorted);
    }

    private java.util.List<String> findOverlaps(int from) {
        java.util.List<AbstractWidget> widgets = new java.util.ArrayList<>();
        java.util.List<? extends GuiEventListener> all = this.children();
        for (int i = Math.max(0, from); i < all.size(); i++) {
            if (all.get(i) instanceof AbstractWidget widget) {
                widgets.add(widget);
            }
        }
        java.util.List<String> hits = new java.util.ArrayList<>();
        for (int i = 0; i < widgets.size(); i++) {
            for (int j = i + 1; j < widgets.size(); j++) {
                if (overlap(widgets.get(i), widgets.get(j))) {
                    hits.add("框压框 " + widgetName(widgets.get(i)) + " × " + widgetName(widgets.get(j)));
                }
            }
        }
        for (Note note : this.notes) {
            if (note.y() + 9 < contentTop() || note.y() > contentBottom()) {
                continue;
            }
            int nw = this.font.width(note.text());
            for (AbstractWidget widget : widgets) {
                if (note.x() < widget.getX() + widget.getWidth() && widget.getX() < note.x() + nw
                        && note.y() < widget.getY() + widget.getHeight()
                        && widget.getY() < note.y() + 9) {
                    hits.add("字压框 “" + note.text() + "” × " + widgetName(widget));
                }
            }
        }
        // 缩略图不是控件，但它同样会被人排上来的滑杆压住 —— 单独按矩形核一遍
        int[] sketch = this.sketchBox;
        if (sketch != null && sketch[1] + sketch[2] >= contentTop() && sketch[1] <= contentBottom()) {
            int sx2 = sketch[0] + sketch[2];
            int sy2 = sketch[1] + sketch[2];
            for (AbstractWidget widget : widgets) {
                if (sketch[0] < widget.getX() + widget.getWidth() && widget.getX() < sx2
                        && sketch[1] < widget.getY() + widget.getHeight() && widget.getY() < sy2) {
                    hits.add("图框压控件 " + widgetName(widget));
                }
            }
        }
        // 「贴住」不等于「压住」：说明与控件只差一两像素时，矩形并不相交，原来的检查
        // 一句话都不说，看起来却糊成一片。这里按最小间隙再核一遍 —— 报的是「挤」，
        // 不是「重叠」，所以措辞与上面几类分开。
        for (Note note : this.notes) {
            if (note.y() + NOTE_H < contentTop() || note.y() > contentBottom()) {
                continue;
            }
            int nw = this.font.width(note.text());
            for (AbstractWidget widget : widgets) {
                if (note.x() >= widget.getX() + widget.getWidth() || widget.getX() >= note.x() + nw) {
                    continue;
                }
                int below = widget.getY() - (note.y() + NOTE_H);
                int above = note.y() - (widget.getY() + widget.getHeight());
                if (below >= 0 && below < MIN_NOTE_GAP) {
                    hits.add("字贴框 “" + note.text() + "” × " + widgetName(widget) + "（间距 " + below + "px）");
                } else if (above >= 0 && above < MIN_NOTE_GAP) {
                    hits.add("字贴框 “" + note.text() + "” × " + widgetName(widget) + "（间距 " + above + "px）");
                }
            }
        }
        // 字压字 / 字压图框：控件之间不相交，字却能摞在图上或彼此叠住 ——
        // 用户说的「很多重叠」多半是这两类，原来的检查只盯控件，所以永远报「没有压盖」。
        for (int i = 0; i < this.notes.size(); i++) {
            Note a = this.notes.get(i);
            if (a.y() + 9 < contentTop() || a.y() > contentBottom()) {
                continue;
            }
            int aw = this.font.width(a.text());
            for (int j = i + 1; j < this.notes.size(); j++) {
                Note b = this.notes.get(j);
                if (b.y() + 9 < contentTop() || b.y() > contentBottom()) {
                    continue;
                }
                int bw = this.font.width(b.text());
                if (a.x() < b.x() + bw && b.x() < a.x() + aw
                        && a.y() < b.y() + 9 && b.y() < a.y() + 9) {
                    hits.add("字压字 “" + a.text() + "” × “" + b.text() + "”");
                }
            }
            if (sketch != null && sketch[1] + sketch[2] >= contentTop() && sketch[1] <= contentBottom()
                    && a.x() < sketch[0] + sketch[2] && sketch[0] < a.x() + aw
                    && a.y() < sketch[1] + sketch[2] && sketch[1] < a.y() + 9) {
                hits.add("字压图框 “" + a.text() + "”");
            }
        }
        return hits;
    }

    private static boolean overlap(AbstractWidget a, AbstractWidget b) {
        return a.getX() < b.getX() + b.getWidth() && b.getX() < a.getX() + a.getWidth()
                && a.getY() < b.getY() + b.getHeight() && b.getY() < a.getY() + a.getHeight();
    }

    private static String widgetName(AbstractWidget widget) {
        String text = widget.getMessage().getString();
        return text.isEmpty() ? widget.getClass().getSimpleName() : "「" + text + "」";
    }

    /**
     * 把完全落在可视区外的内容控件摘掉。
     *
     * <p>不摘的后果是两类事故，都是实测踩过的：
     * <ul>
     *   <li>控件看不见却仍参与命中测试 —— 点「铺」同时点到排在下面的滑杆；</li>
     *   <li>它照样画画，于是按钮压在底栏上面，看起来像「底栏长在上面」。</li>
     * </ul>
     * 滑杆与芯片各自有一道同样的守卫，这里统一兜住剩下的控件（按钮、输入框），
     * 以后往页面里加东西不用自己记得守边界。
     *
     * <p>判据是「完全在区间内」，与滑杆那道一致：跨在边界上的半截控件按不可见处理。
     */
    private void pruneOutOfBand(int from, int to) {
        List<? extends GuiEventListener> all = this.children();
        int top = contentTop();
        int bottom = contentBottom();
        List<GuiEventListener> doomed = new ArrayList<>();
        for (int i = Math.max(0, from); i < to && i < all.size(); i++) {
            GuiEventListener child = all.get(i);
            if (!(child instanceof AbstractWidget widget)) {
                continue;
            }
            // 直接 addRenderableWidget 加进来的按钮/输入框不走 slider()/chips() 那一套，
            // 它们从不更新 contentMaxY。不在这里补记，溢出量就算少了：底部的行会被摘掉，
            // 而滚动量不足以把它们滚回来，等于永久不可达。
            this.contentMaxY = Math.max(this.contentMaxY, widget.getY() + widget.getHeight() + 3);
            if (widget.getY() < top || widget.getY() + widget.getHeight() > bottom) {
                doomed.add(child);
            }
        }
        for (GuiEventListener child : doomed) {
            this.removeWidget(child);
        }
    }

    private void buildTabs(int left, int top) {
        if (this.large) {
            // 大窗：九个分类竖排在左栏，横向那两行就说再见了。
            // 选中项前面加箭头、其余补空格，标签宽度一致，切换时不会左右跳。
            int railX = panelLeft() + PAD;
            int railY = contentTop();
            for (int i = 0; i < TAB_NAMES.length; i++) {
                final int index = i;
                String label = (i == this.tab ? "▶" : "  ") + TAB_NAMES[i];
                this.addRenderableWidget(Button.builder(Component.literal(label), b -> switchTab(index))
                        .bounds(railX, railY + i * (TAB_H + 4), railW(), TAB_H).build());
            }
            return;
        }
        int tabArea = contentW();
        for (int i = 0; i < TAB_NAMES.length; i++) {
            // 第一行是自研引擎的五个调参页，第二行三个各管一套引擎/通用
            boolean firstRow = i < TAB_ROW1;
            int cols = firstRow ? TAB_ROW1 : TAB_NAMES.length - TAB_ROW1;
            int col = firstRow ? i : i - TAB_ROW1;
            int tabW = tabArea / cols;
            final int index = i;
            String label = (i == this.tab ? "▶" : "") + TAB_NAMES[i];
            this.addRenderableWidget(Button.builder(Component.literal(label), b -> switchTab(index))
                    .bounds(contentLeft() + col * tabW, top + (firstRow ? TAB_ROW1_Y : TAB_ROW2_Y),
                            tabW - 2, TAB_H).build());
        }
    }

    private void buildFooter(int left, int top) {
        int bw = (columnW() - 15) / 6;
        int by = top + panelH() - 24;
        // 造型页（引擎造型）、库页（老通道形状）、轨迹页（把框里那行老通道指令再发一次）有东西可铺；
        // 别的页面上这颗按钮变灰，免得点了一下什么也没发生
        boolean canSpawn = this.tab == TAB_SHAPE || this.tab == TAB_LIB || this.tab == TAB_TRACK;
        Button spawnButton = Button.builder(Component.literal("铺 / 重铺"), b -> respawn())
                .bounds(contentLeft(), by, bw, 20).build();
        spawnButton.active = canSpawn;
        this.addRenderableWidget(spawnButton);
        this.addRenderableWidget(Button.builder(Component.literal("清空本组"), b ->
                        ClientMessages.info(clearOwnGroup()))
                .bounds(contentLeft() + bw + 3, by, bw, 20).build());
        // 大窗 / 小窗：整屏调参，或者缩到右边一角边看粒子边调
        this.addRenderableWidget(Button.builder(Component.literal(this.large ? "小窗" : "大窗"), b -> {
            this.large = !this.large;
            this.scroll = 0;
            this.rebuildWidgets();
        }).bounds(contentLeft() + (bw + 3) * 2, by, bw, 20).build());
        // 淡化：只改底色，不动布局，按一下就能透过面板看粒子
        this.addRenderableWidget(Button.builder(Component.literal("淡化"), b -> {
            this.panelAlpha = this.panelAlpha == 0x60 ? 0xA0 : (this.panelAlpha == 0xA0 ? 0xE0 : 0x60);
        }).bounds(contentLeft() + (bw + 3) * 3, by, bw, 20).build());
        // 填数 / 滑杆：一刀切换掉所有滑杆，填数时不受量程限制
        this.addRenderableWidget(Button.builder(
                Component.literal(this.customInput ? "滑杆" : "填数"), b -> {
                    this.commitEdits();
                    this.customInput = !this.customInput;
                    this.scroll = 0;
                    this.rebuildWidgets();
                }).bounds(contentLeft() + (bw + 3) * 4, by, bw, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("关面板"), b -> {
            this.commitEdits();
            onClose();
        }).bounds(contentLeft() + (bw + 3) * 5, by, bw, 20).build());
    }

    /** 把填数模式里所有输入框提交一遍。切页 / 关面板 / 切回滑杆前都要走一次。 */
    private void commitEdits() {
        for (ParamEdit edit : this.edits) {
            edit.commit();
        }
    }

    private void switchTab(int index) {
        if (this.tab == index) {
            return;
        }
        this.commitEdits();
        // 切页前先把「有没有还没写回的改动」问清楚：commitEdits 刚提交的输入框内容也算改动。
        boolean pending = this.dirtySince != 0L || !this.paramSignature().equals(this.syncedParams);
        this.tab = index;
        this.scroll = 0;
        // 切页本身不是改参数：基准跟着「我现在看的是哪一页」走。
        // 不对齐的话，`paramSignature()` 在两套引擎页上返回的是两种东西（指令 / 参数行），
        // 光是切一次页就会让 tick() 判成改过，400ms 后整份覆盖方块 ——
        // 实测过：打开一块 ColorBlock 方块、只切一次页，方块就被换成自研引擎了。
        // 有改动待写时不能对齐，那份改动要照常写回去。
        if (!pending) {
            this.syncedParams = this.paramSignature();
            this.dirtySince = 0L;
        }
        this.rebuildWidgets();
        this.saveUiState();
    }

    /**
     * 滚轮在面板里滚内容。面板外不拦，留给世界（换手之类的原版行为）。
     *
     * <p><b>默认滚页面，按住 Ctrl 才是微调滑杆。</b>反过来（滑杆见到滚轮就吃）在库页
     * 这种几十根滑杆首尾相接的页面上，滚轮几乎永远落在某根条上，页面根本滚不下去。
     * 微调也没丢：Ctrl 一格走全程的 1/200，与像素无关，比拖拽落得准。
     */
    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        long window = Minecraft.getInstance().getWindow().getWindow();
        if (InputConstants.isKeyDown(window, InputConstants.KEY_LCONTROL)
                || InputConstants.isKeyDown(window, InputConstants.KEY_RCONTROL)) {
            for (GuiEventListener child : this.children()) {
                if (child instanceof ParamSlider slider && slider.isMouseOver(mouseX, mouseY)) {
                    return slider.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
                }
            }
        }
        int left = panelLeft();
        int top = panelTop();
        if (mouseX >= left && mouseX < left + panelW() && mouseY >= top && mouseY < top + panelH()) {
            if (overflowPixels() > 0) {
                this.setScroll(this.scroll - scrollY * 12.0);
                return true;
            }
            return false;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    /**
     * 改滚动量并重排。
     *
     * <p>只有整像素变了才重建控件：拖拇指时每个鼠标事件都会进来，重建一次是五十来个
     * 控件全换新；不到一像素的位移肉眼看不出，却能把拖拽变成掉帧。
     */
    private void setScroll(double value) {
        double next = Math.max(0, Math.min(value, overflowPixels()));
        if (Math.abs(next - this.scroll) < 0.001) {
            return;
        }
        boolean pixelMoved = Math.round(next) != Math.round(this.scroll);
        this.scroll = next;
        if (pixelMoved) {
            this.rebuildWidgets();
        }
    }

    // ---------------------------------------------------------------- 右侧滚动条

    private int sbX() {
        return contentLeft() + columnW() - SB_W - 1;
    }

    private int sbTrackTop() {
        return contentTop();
    }

    private int sbTrackH() {
        return Math.max(1, contentBottom() - contentTop());
    }

    /** 拇指高度 = 可视区占「可视区 + 溢出」的比例；最少 14 像素，否则抓不住也显示不准。 */
    private int sbThumbH() {
        int track = sbTrackH();
        int over = overflowPixels();
        if (over <= 0) {
            return track;
        }
        return Math.max(14, (int) Math.round(track * (double) track / (track + over)));
    }

    private int sbThumbY() {
        int track = sbTrackH();
        int thumb = sbThumbH();
        int over = overflowPixels();
        if (over <= 0) {
            return sbTrackTop();
        }
        int travel = Math.max(1, track - thumb);
        return sbTrackTop() + (int) Math.round(travel * (this.scroll / (double) over));
    }

    /**
     * 右侧滚动条。
     *
     * <p>做成控件、而不是在 {@code Screen} 上覆写 {@code mouseClicked}/{@code mouseDragged}：
     * 实测那三个 override 收不到面板里的点击（连点页签都不动），而控件走的是容器分发这条
     * 常规路径 —— 原版和 Iris 的列表滚动条也是自己画、自己接鼠标的。
     *
     * <p>拖拽状态存在外层（{@code sbDragging}/{@code sbGrab}）：滚一格就重建一次控件，
     * 新实例是新对象，抓取偏移必须能带过去，否则拇指每帧跳回顶部。
     */
    private final class ScrollBar extends AbstractWidget {
        ScrollBar() {
            super(sbX() - 2, sbTrackTop(), SB_W + 4, sbTrackH(), Component.empty());
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partial) {
            int x = sbX();
            int top = sbTrackTop();
            int track = sbTrackH();
            int thumbY = sbThumbY();
            int thumb = sbThumbH();
            g.fill(x, top, x + SB_W, top + track, 0x38000000);
            g.fill(x, thumbY, x + SB_W, thumbY + thumb,
                    EditorScreen.this.sbDragging ? 0xE0FFCC66 : 0x88FFCC66);
        }

        @Override
        public void updateWidgetNarration(net.minecraft.client.gui.narration.NarrationElementOutput out) {
            // 纯视觉滚动条，读屏没有可念的内容
        }

        @Override
        public void onClick(double mouseX, double mouseY) {
            int thumb = sbThumbH();
            int thumbY = sbThumbY();
            // 点在拇指之外（轨道空白）：拇指居中跳过去，再当作「抓着拖」继续跟随，
            // 这样一次按下就能一路拉下去，不必点两下。
            EditorScreen.this.sbGrab = mouseY >= thumbY && mouseY <= thumbY + thumb
                    ? mouseY - thumbY : thumb / 2.0;
            EditorScreen.this.sbDragging = true;
            this.drag(mouseY);
        }

        @Override
        public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
            EditorScreen.this.sbDragging = true;
            this.drag(mouseY);
            return true;
        }

        @Override
        public boolean mouseReleased(double mouseX, double mouseY, int button) {
            EditorScreen.this.sbDragging = false;
            return true;
        }

        private void drag(double mouseY) {
            int travel = Math.max(1, sbTrackH() - sbThumbH());
            double pos = mouseY - EditorScreen.this.sbGrab - sbTrackTop();
            double frac = Math.max(0.0, Math.min(1.0, pos / travel));
            EditorScreen.this.setScroll(frac * overflowPixels());
        }
    }

    // ---------------------------------------------------------------- 造型页

    private void buildShapeTab(int left, int top, int x, int y, int w) {
        // 七种形状用一排芯片，不再用逐个点过去的 CycleButton —— 后者选形状要在同一格上
        // 点七次，而这里一眼就能看到全部并直接跳过去。
        int chipX = contentLeft();
        int chipW = contentW();
        y = chips(chipX, y, chipW, SHAPE_LABELS, this.shapeIndex, v -> {
            String previous = SHAPES[this.shapeIndex];
            this.shapeIndex = v;
            // 「半径」这根滑杆的默认值是 12 格，是按球壳那种十几米的形状定的；蝴蝶只有一格多宽，
            // 直接套 12 就是「三只翅膀一米宽的蝴蝶在 24 格见方的盒子里稀疏地飞」——
            // 和指令里 engine butterfly 敲出来完全不是一个东西。切到蝴蝶时收一档，
            // 之后再手动改就听用户的（切走再切回来不会又跳回去）。
            if (!"butterfly".equals(previous) && "butterfly".equals(SHAPES[v]) && this.radius > 6.0) {
                this.radius = ButterflySpawn.DEFAULT_PANEL_RADIUS;
            }
            this.rebuildWidgets();
        });

        // 图元是「抽屉」：只有选中「图元」这一族时才展开，摊成两行芯片。
        if ("prim".equals(SHAPES[this.shapeIndex])) {
            y = chips(chipX, y, chipW, PRIM_LABELS, this.primIndex, v -> {
                this.primIndex = v;
                this.rebuildWidgets();
            });
        }

        // 缩略图：光看「心形」「星形」这些名字不知道铺出来长什么样，尤其图元有十五种、
        // 其中三种还是四维投影。这里画一张示意图，取点与真正生成共用同一份代码
        // （EnginePrims.prim / heartLocal / starLocal），所以图上什么样、铺出来就什么样。
        this.sketchBox = new int[]{chipX, y, SKETCH_SIZE};
        this.line(chipX + SKETCH_SIZE + 6, y + 4, SHAPE_LABELS[this.shapeIndex]
                + (ShapeSketch.isPrimShape(SHAPES[this.shapeIndex]) ? " · " + PRIM_LABELS[this.primIndex] : ""));
        this.line(chipX + SKETCH_SIZE + 6, y + 16, "缩略图示意，非实际大小");
        // 留 8 而不是 4：滑杆紧贴图框时，两者的边框会叠在一起，看起来像图被人切了一刀
        y += SKETCH_SIZE + 8;

        // 滑杆走两列网格：单列时这一页在 253 逻辑像素高的窗口里必然溢出
        y = startGrid(x, y, w);
        y = slider(x, y, w, "radius", "半径", 2.0, 60.0, this.radius,
                v -> String.format("%.1f 格", v), v -> this.radius = v);
        y = slider(x, y, w, "psize", "粒子大小", 0.05, 12.0, this.sizeScale,
                v -> String.format("%.2f", v), v -> this.sizeScale = v);
        y = slider(x, y, w, "count", "颗数", 20, 20000, this.count,
                v -> String.valueOf((int) Math.round(v)),
                v -> this.count = (int) Math.round(v));
        y = endGrid();

        // 生成中心偏移：相对「铺」时本来会用的那个中心（绑了方块就是方块上方一格，
        // 没绑就是玩家视线上方）。只挪铺的位置，不改半径、不改参数。
        y = startGrid(x, y, w);
        y = slider(x, y, w, "offx", "偏移 X", -32.0, 32.0, this.spawnOffX,
                v -> String.format("%.1f 格", v), v -> this.spawnOffX = v);
        y = slider(x, y, w, "offy", "偏移 Y", -32.0, 32.0, this.spawnOffY,
                v -> String.format("%.1f 格", v), v -> this.spawnOffY = v);
        y = slider(x, y, w, "offz", "偏移 Z", -32.0, 32.0, this.spawnOffZ,
                v -> String.format("%.1f 格", v), v -> this.spawnOffZ = v);
        y = endGrid();

        y = this.modeRow(x, y, w);
        y = this.lightRow(x, y, w);

        y = startGrid(x, y, w);
        y = slider(x, y, w, "breathe", "呼吸", 0.0, 0.5, this.params.breathe,
                v -> String.format("%.3f", v),
                v -> {
                    this.params.breathe = (float) v;
                    this.touchEngine();
                });
        y = slider(x, y, w, "pulse", "脉动", 0.0, 0.60, this.params.pulse,
                v -> String.format("%.3f", v),
                v -> {
                    this.params.pulse = (float) v;
                    this.touchEngine();
                });
        y = slider(x, y, w, "spin", "自转", -3000, 3000, this.params.spin,
                v -> String.format("%.0f°/s", v),
                v -> {
                    this.params.spin = v;
                    this.touchEngine();
                });
        // 必须接返回值：endGrid() 返回的是「网格之后的第一行」。不接的话 y 还停在
        // 自转那一行的行首，紧跟着的轴芯片会精确地画在自转滑杆上面 —— 滑杆被盖住，
        // 点也点不到（控件还在，只是被压着）。
        y = endGrid();

        // 自转轴：四种正交/斜向方向，点一下换一个朝向。平面图元（圆形/三角/心形…）
        // 自带「朝镜头」的基，不受这里影响 —— 它们本来就该正对视野。
        y = chips(chipX, y, chipW, AXIS_LABELS, axisIndex(), v -> {
            double[] a = AXIS_PRESETS[v];
            this.params.axisX = a[0];
            this.params.axisY = a[1];
            this.params.axisZ = a[2];
            this.touchEngine();
            this.rebuildWidgets();
        });

        // 朝向：平面图形（环带/心形/三角/心3d…）贴在哪个平面上。
        // 自转轴管「绕自己转」，朝向管「立在哪儿」—— 想让环带像传送门那样立着不动，
        // 用这里的「竖 Z」；「跟视线」是默认，永远正对玩家。
        // 朝向只在生成时起作用：点完芯片要再「铺 / 重铺」才看得到。
        y = chips(chipX, y, chipW, ORIENT_LABELS, orientIndex(), v -> {
            double[] o = ORIENT_PRESETS[v];
            this.params.orientFixed = Math.abs(o[0]) + Math.abs(o[1]) + Math.abs(o[2]) > 1.0e-9;
            this.params.orientX = o[0];
            this.params.orientY = o[1];
            this.params.orientZ = this.params.orientFixed ? o[2] : 1.0;
            this.touchEngine();
            this.rebuildWidgets();
        });

        // 四维转速是全世界的设置（所有四维形体共用一组转角），不进面板参数，直接读写引擎。
        y = startGrid(x, y, w);
        y = slider(x, y, w, "rot4d", "四维转速", 0.0, 300.0, EngineParticles.rot4dSpeedMul() * 100.0,
                v -> String.format("%.0f%%", v),
                v -> EngineParticles.setRot4dSpeedMul(v / 100.0));
        y = slider(x, y, w, "life", "生命周期", 0.0, 60.0, this.lifeSeconds(),
                v -> v <= 0.0 ? "不朽" : String.format("%.1f 秒", v),
                v -> this.applyLifeSeconds(v));
        y = endGrid();
    }

    // ---------------------------------------------------------------- 造型库（老通道的 parameter 指令）

    /** 造型库里选中第几个形状（{@code ParameterShapes} 的下标，与网页那十八种逐个对应）。 */
    private int libIndex = 0;

    /**
     * 库页的参数值，key 是 {@code 形状id.参数key}。
     *
     * <p>按形状分开记：换到别的形状再换回来，上一组值还在。数字与选项分两张表 ——
     * 拼指令时前者进 {@code setNum}、后者进 {@code setStr}，混在一起到拼的时候还得再猜类型。
     */
    private final java.util.Map<String, Double> libNums = new java.util.HashMap<>();
    private final java.util.Map<String, String> libStrs = new java.util.HashMap<>();

    private static String[] libLabels() {
        String[] out = new String[ParameterShapes.COUNT];
        for (int i = 0; i < out.length; i++) {
            out[i] = ParameterShapes.name(i);
        }
        return out;
    }

    private String libKey(ParameterShapes.Param p) {
        return ParameterShapes.id(this.libIndex) + "." + p.key();
    }

    /** 形状自己的数值参数：改过就用改过的，没改过用这个形状声明的默认值。 */
    private double libShapeNum(ParameterShapes.Param p) {
        Double v = this.libNums.get(libKey(p));
        return v != null ? v : p.value();
    }

    /** 通用数值参数：默认值按形状查（有的形状天生就亮一点、老得快一点）。 */
    private double libCommonNum(ParameterShapes.Param p) {
        Double v = this.libNums.get(libKey(p));
        return v != null ? v : ParameterShapes.commonDefault(this.libIndex, p.key());
    }

    private static boolean isColorParam(ParameterShapes.Param p) {
        return "color".equals(p.key()) || "color2".equals(p.key());
    }

    private static double[] hexRgb(String hex) {
        String h = hex.startsWith("#") ? hex.substring(1) : hex;
        if (h.length() != 6) {
            return new double[] {1, 1, 1};
        }
        return new double[] {
            Integer.parseInt(h.substring(0, 2), 16) / 255.0,
            Integer.parseInt(h.substring(2, 4), 16) / 255.0,
            Integer.parseInt(h.substring(4, 6), 16) / 255.0,
        };
    }

    private static String hexOf(double r, double g, double b) {
        return String.format(java.util.Locale.ROOT, "#%02x%02x%02x",
                (int) Math.round(clamp01(r) * 255), (int) Math.round(clamp01(g) * 255),
                (int) Math.round(clamp01(b) * 255));
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : (v > 1 ? 1 : v);
    }

    /** 颜色参数当前值的三通道（没改过就用这个参数声明的默认色）。 */
    private double[] libRgb(ParameterShapes.Param p) {
        String hex = this.libStrs.get(libKey(p));
        return hexRgb(hex != null ? hex : p.choiceValue((int) p.value()));
    }

    /** 把三通道重新拼成颜色参数，写回表里。 */
    private void libSetRgb(ParameterShapes.Param p, double r, double g, double b) {
        this.libStrs.put(libKey(p), hexOf(r, g, b));
    }

    /** 选项参数（粒子种类 / 颜色 / 自转轴）的当前值。 */
    private String libChoice(ParameterShapes.Param p) {
        String v = this.libStrs.get(libKey(p));
        return v != null ? v : p.choiceValue((int) p.value());
    }

    /**
     * 把面板上的值整理成 {@code ParameterShapes} 要的那份。
     *
     * <p>全部显式给值，不靠引擎那边补默认 —— 面板显示什么、发出去就是什么，
     * 换形状时也不会一半用新形状的默认、一半用旧形状留下来的数。
     */
    private ParameterShapes.Values libValues() {
        ParameterShapes.Values values = new ParameterShapes.Values();
        for (ParameterShapes.Param p : ParameterShapes.params(this.libIndex)) {
            if (isColorParam(p)) {
                double[] c = libRgb(p);
                values.setStr(p.key(), hexOf(c[0], c[1], c[2]));
            } else if (p.isChoice()) {
                values.setStr(p.key(), libChoice(p));
            } else {
                values.setNum(p.key(), libShapeNum(p));
            }
        }
        for (ParameterShapes.Param p : ParameterShapes.allCommon()) {
            if (isColorParam(p)) {
                double[] c = libRgb(p);
                values.setStr(p.key(), hexOf(c[0], c[1], c[2]));
            } else if (p.isChoice()) {
                values.setStr(p.key(), libChoice(p));
            } else {
                values.setNum(p.key(), libCommonNum(p));
            }
        }
        return values;
    }

    /**
     * 库页当前的整条指令（{@code build()} 已经带 {@code particlex } 前缀）。
     *
     * <p>铺在<b>生成器方块</b>上，不是铺在玩家脚下：绑了方块就用方块的坐标，
     * 没绑（{@code /particlex panel} 直接开的面板）才退回玩家位置 —— 那时候没有
     * 生成器可依，玩家脚下是唯一说得通的原点。
     */
    private String composeLib() {
        return composeLib(this.boundPos != null ? this.blockLibPoint() : this.libRelativePoint(true));
    }

    /** 库页三轴偏移（格），来自「位置」那一组滑杆。 */
    private double libOff(ParameterShapes.Param p) {
        return this.libCommonNum(p);
    }

    /**
     * 相对坐标形态的坐标串：没绑方块时用，或者要粘进命令方块时用。
     *
     * @param withHeight 是否把「离地」也算进去（预览要算，命令方块里方块自己就是原点，不算）
     */
    private String libRelativePoint(boolean withHeight) {
        double y = (withHeight ? this.oldPosY : 0.0) + libOff(ParameterShapes.offY());
        return "~" + trim(libOff(ParameterShapes.offX()))
                + " ~" + trim(y)
                + " ~" + trim(libOff(ParameterShapes.offZ()));
    }

    /** 生成器方块中心 + 离地 + 三轴偏移后的绝对坐标。 */
    private String blockLibPoint() {
        Vec3 o = this.blockOrigin();
        return trim(o.x + libOff(ParameterShapes.offX())) + " "
                + trim(o.y + this.oldPosY + libOff(ParameterShapes.offY())) + " "
                + trim(o.z + libOff(ParameterShapes.offZ()));
    }

    /**
     * 生成器方块的原点：方块中心（{@code x+0.5, y+1, z+0.5}）。
     *
     * <p>为什么只留这一个出口：这个式子原先在四处各写一遍（老通道写进方块的坐标、
     * 自研引擎 {@code batch} 里的 {@code origin}、面板预览的球心、绑方块时「原点=准星方块」
     * 发出的 {@code engine origin}），其中最后一处漏了 {@code +0.5}，钉完原点后预览与
     * 写进方块的指令差半格 —— 不报错、不崩溃，只是位置对不齐。半格的偏差靠看是看不出来的，
     * 所以这类式子必须只有一个来源。
     */
    private Vec3 blockOrigin() {
        return blockCenter(this.boundPos);
    }

    /**
     * 方块中心（也就是「方块上方 1 格」那个生成原点）。
     *
     * <p>这是整份代码里唯一一处算这条式子 —— 绑定的方块、准星指着对方块、以后再加的
     * 第三个来源都从这里拿，别再各写一遍 {@code x + 0.5 / y + 1 / z + 0.5}。
     */
    private static Vec3 blockCenter(BlockPos pos) {
        return new Vec3(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5);
    }

    /**
     * 同 {@link #composeLib()}，但坐标显式给出 —— 写进方块时不能用 {@code ~}。
     *
     * <p>组名必须显式写进指令：{@code ParameterShapes} 不带组名时会退回它自己的默认组
     * {@code shape}，那批粒子就既不在面板的预览组里、也不在方块的租约组里 ——
     * 「清空本组」清不到、拆方块也不会跟着消失（实测过一次：在场上 2001 颗，三个组名全是空的）。
     */
    private String composeLib(String pos) {
        return ParameterShapes.build(this.libIndex, libValues(), pos, this.oldGroup()).command();
    }

    /**
     * 「库」页：网页编辑器那十八种形状，每种带自己的参数。
     *
     * <p>它发的是<b>老通道</b>的 {@code particlex parameter} 指令（ColorBlock 引擎），
     * 不是自研引擎那套七种几何：网页那边能调出来什么，这里就该铺出什么。
     * 一条 {@code parameter} 指令按 t 采样出一整片静态形状，所以铺一次是一帧成形，不吃每帧开销。
     */
    private void buildLibTab(int left, int x, int y, int w) {
        if (this.libIndex < 0 || this.libIndex >= ParameterShapes.COUNT) {
            this.libIndex = 0;
        }
        y = chips(contentLeft(), y, contentW(), libLabels(), this.libIndex, v -> {
            this.libIndex = v;
            this.rebuildWidgets();
            this.saveUiState();
        });
        y = wrapLine(ParameterShapes.name(this.libIndex) + " —— " + ParameterShapes.note(this.libIndex), y);
        y = wrapLine("老通道（ColorBlock 引擎）的 parameter 指令，铺出来的形状与网页编辑器一致。", y);
        y += 2;

        java.util.List<ParameterShapes.Param> own = ParameterShapes.params(this.libIndex);
        if (!own.isEmpty()) {
            y = libParams(x, y, w, own, false);
        }

        // 上一行滑杆的底边就在 y-1，小标题紧贴上去只剩 1 px —— 先让一让再写。
        y += MIN_NOTE_GAP - 1;
        this.line(contentLeft(), y, "位置（相对生成器）");
        y += 13;
        y = libParams(x, y, w, ParameterShapes.positionParams(), true);

        y += MIN_NOTE_GAP - 1;
        this.line(contentLeft(), y, "通用");
        y += 13;
        y = libParams(x, y, w, ParameterShapes.commonParams(), true);

        y += MIN_NOTE_GAP - 1;
        this.line(contentLeft(), y, "运动");
        y += 13;
        y = libParams(x, y, w, ParameterShapes.motionParams(), true);

        this.addRenderableWidget(Button.builder(Component.literal("参数回默认"), b -> {
            for (ParameterShapes.Param p : own) {
                this.libNums.remove(libKey(p));
                this.libStrs.remove(libKey(p));
            }
            for (ParameterShapes.Param p : ParameterShapes.allCommon()) {
                this.libNums.remove(libKey(p));
                this.libStrs.remove(libKey(p));
            }
            this.rebuildWidgets();
        }).bounds(x, y, w, 18).build());
        // 按钮高 18、最小间隙 4 —— 走 21 会剩 3px，被自己的排版自检判成「字贴框」。
        y += 22;
        // 这条指令几百个字符，不换行会横向铺满整个面板，跟滚动条、底栏按钮全相交。
        y = wrapLine("指令：" + composeLib(), y);
    }

    /**
     * 一组参数：数值两列网格、选项整行一篇。
     *
     * <p>不能把两者混在同一个网格里 —— 芯片按半列宽排，「螺旋（有接缝）」这种长标签会
     * 换行到下一行，正好压在同排右边那根滑杆上（截图里「圈数」被压住就是这么来的）。
     * 所以碰到选项先把网格收掉，排完再重新开一份。
     */
    /**
     * 颜色：上面八个预设，下面三根 R/G/B 滑杆。
     *
     * <p>预设与滑杆写的是同一个键 —— 点预设等于把三通道一次拨到位，拖滑杆等于自己调一个色，
     * 之后芯片不再高亮（当前色不在预设里）。没有弹出式取色器：面板本来就窄，
     * 三根滑杆一直看得见，调渐变两端时不用来回开关。
     */
    private int libColor(int x, int y, int w, ParameterShapes.Param p) {
        // 两行颜色挨着排时，没有标题就分不清哪排是「颜色」、哪排是「第二色」
        this.line(contentLeft(), y, p.label());
        y += 13;
        double[] rgb = libRgb(p);
        int selected = -1;
        for (int i = 0; i < p.choices().length; i++) {
            double[] c = hexRgb(p.choiceValue(i));
            if (Math.abs(c[0] - rgb[0]) < 0.004 && Math.abs(c[1] - rgb[1]) < 0.004
                    && Math.abs(c[2] - rgb[2]) < 0.004) {
                selected = i;
            }
        }
        final ParameterShapes.Param param = p;
        y = chips(contentLeft(), y, contentW(), p.choiceLabels(), selected, v -> {
            double[] c = hexRgb(param.choiceValue(v));
            libSetRgb(param, c[0], c[1], c[2]);
            this.rebuildWidgets();
        });
        String[] names = {"红", "绿", "蓝"};
        for (int i = 0; i < 3; i++) {
            final int channel = i;
            final ParameterShapes.Param target = p;
            y = slider(x, y, w, "lib_" + p.key() + "_" + i, names[i], 0, 1, rgb[i],
                    v -> String.format(java.util.Locale.ROOT, "%.2f", v),
                    v -> {
                        double[] c = libRgb(target);
                        c[channel] = v;
                        libSetRgb(target, c[0], c[1], c[2]);
                    });
        }
        return y;
    }

    private int libParams(int x, int y, int w, java.util.List<ParameterShapes.Param> params, boolean common) {
        boolean grid = false;
        for (ParameterShapes.Param p : params) {
            if (isColorParam(p)) {
                y = libColor(x, y, w, p);
            } else if (p.isChoice()) {
                if (grid) {
                    y = endGrid();
                    grid = false;
                }
                String cur = libChoice(p);
                int selected = 0;
                for (int k = 0; k < p.choices().length; k++) {
                    if (p.choices()[k].equals(cur)) {
                        selected = k;
                    }
                }
                final ParameterShapes.Param param = p;
                y = chips(contentLeft(), y, contentW(), p.choiceLabels(), selected, v -> {
                    this.libStrs.put(libKey(param), param.choiceValue(v));
                    this.rebuildWidgets();
                });
            } else {
                if (!grid) {
                    y = startGrid(x, y, w);
                    grid = true;
                }
                final ParameterShapes.Param param = p;
                double cur = common ? libCommonNum(p) : libShapeNum(p);
                y = slider(x, y, w, "lib_" + p.key(), p.label(), p.min(), p.max(), cur,
                        v -> String.format(java.util.Locale.ROOT, "%.2f", v),
                        v -> this.libNums.put(libKey(param), v));
            }
        }
        if (grid) {
            y = endGrid();
        }
        return y;
    }

    /**
     * 按内容宽把一行说明折开画，返回下一行的 y。
     *
     * <p>说明是中文长句，面板宽度只有两三百像素，不折就是画到控件上 —— 而且
     * 「字压框」比「框压框」更难发现（文字没有命中区域，看起来像背景）。
     */
    private int wrapLine(String text, int y) {
        int x = contentLeft();
        int width = contentW();
        StringBuilder current = new StringBuilder();
        for (int k = 0; k < text.length(); k++) {
            char c = text.charAt(k);
            if (current.length() > 0 && this.font.width(current.toString() + c) > width) {
                this.line(x, y, current.toString());
                y += 10;
                current.setLength(0);
            }
            current.append(c);
        }
        if (current.length() > 0) {
            this.line(x, y, current.toString());
            y += 10;
        }
        return y;
    }

    /** 自转轴的四个预设，与预览器里的「转轴预设」一致。 */
    private static final double[][] AXIS_PRESETS = {{0, 1, 0}, {1, 0, 0}, {0, 0, 1}, {1, 1, 0}};
    private static final String[] AXIS_LABELS = {"Y 轴", "X 轴", "Z 轴", "斜轴"};

    /** 当前轴落在哪个预设上（点积 > 0.999）；不在任何一个上返回 -1，四个芯片就都不带 ▶。 */
    private int axisIndex() {
        double ax = this.params.axisX;
        double ay = this.params.axisY;
        double az = this.params.axisZ;
        for (int i = 0; i < AXIS_PRESETS.length; i++) {
            double[] a = AXIS_PRESETS[i];
            double len = Math.sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]);
            if (ax * a[0] / len + ay * a[1] / len + az * a[2] / len > 0.999) {
                return i;
            }
        }
        return -1;
    }

    /** 平面图形朝向的四个预设：{0,0,0} = 跟随视线（引擎里等于 clearOrient）。 */
    private static final double[][] ORIENT_PRESETS = {{0, 0, 0}, {0, 0, 1}, {1, 0, 0}, {0, 1, 0}};
    private static final String[] ORIENT_LABELS = {"跟视线", "竖 Z", "竖 X", "平躺"};

    /** 当前朝向落在哪个预设上；跟随视线返回 0，钉了别的方向返回 -1。 */
    private int orientIndex() {
        if (!this.params.orientFixed) {
            return 0;
        }
        double[] o = {this.params.orientX, this.params.orientY, this.params.orientZ};
        for (int i = 1; i < ORIENT_PRESETS.length; i++) {
            double[] p = ORIENT_PRESETS[i];
            double len = Math.sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2]);
            if (o[0] * p[0] / len + o[1] * p[1] / len + o[2] * p[2] / len > 0.999) {
                return i;
            }
        }
        return -1;
    }

    /** 面板上「生命周期」滑杆的当前值（秒）；不朽时显示 0。 */
    private double lifeSeconds() {
        return this.params.lifeTicks <= 0 ? 0.0 : this.params.lifeTicks / 20.0;
    }

    /**
     * 把「生命周期（秒）」翻译成寿命参数并推给预览。
     *
     * <p>淡入 / 淡出按比例派生（前 10% 淡入、后 20% 淡出、尺寸 1.0 → 0.35），
     * 面板只放一根滑杆 —— 四个独立量塞进两列网格会挤掉自转那一行，而
     * 真正需要手调的其实只有「活多久」。要精细控制走 {@code /particlex engine life}。
     */
    private void applyLifeSeconds(double seconds) {
        if (seconds <= 0.0) {
            this.params.lifeTicks = -1;
            this.params.lifeFadeIn = 0.0f;
            this.params.lifeFadeOut = 0.0f;
            this.params.lifeStart = 1.0f;
            this.params.lifeEnd = 1.0f;
            return;
        }
        int ticks = (int) Math.round(seconds * 20.0);
        this.params.lifeTicks = ticks;
        this.params.lifeFadeIn = ticks * 0.10f;
        this.params.lifeFadeOut = ticks * 0.20f;
        this.params.lifeStart = 1.0f;
        this.params.lifeEnd = 0.35f;
    }

    /**
     * 一排「芯片」按钮：每个选项一个按钮，选中的前面带 {@code ▶}。
     *
     * <p>为什么不继续用 {@code CycleButton}：七种形状要在同一格上点七次才能到最后一个，
     * 而点过头就得再绕一圈。芯片一次显示全部，点哪儿去哪儿。
     *
     * <p>宽度按文字量出来（{@code font.width}），不够就换行 —— 中文标签是双字节宽的，
     * 写死格子宽会让「超立方」压到隔壁。
     */
    private int chips(int x, int y, int width, String[] labels, int selected,
                      java.util.function.IntConsumer pick) {
        int cx = x;
        int rowH = 12;
        for (int i = 0; i < labels.length; i++) {
            // 每个都按「带箭头的宽度」算，否则选中时整排会跳一下
            int bw = this.font.width("▶" + labels[i]) + 6;
            if (cx > x && cx + bw > x + width) {
                cx = x;
                y += rowH + 4;
            }
            final int index = i;
            String label = (i == selected ? "▶" : " ") + labels[i];
            if (y >= contentTop() && y + rowH <= contentBottom()) {
                this.addRenderableWidget(Button.builder(Component.literal(label), b -> pick.accept(index))
                        .bounds(cx, y, bw, rowH).build());
            }
            cx += bw + 2;
        }
        this.contentMaxY = Math.max(this.contentMaxY, y + rowH + 4);
        return y + rowH + 4;
    }

    /** 现成预设的芯片，点一下就取回来。 */
    private int presetChips(int x, int y, int width, List<String> names) {
        String[] labels = names.toArray(new String[0]);
        // selected 传 -1：预设不是「当前选中哪一个」，而是一排可以随时取回的快照
        return chips(x, y, width, labels, -1, i -> {
            ClientMessages.info(loadPreset(names.get(i)));
            this.rebuildWidgets();
        });
    }

    /** 摆放模式（面向镜头 / 直立 / 平躺），也是芯片。 */
    private int modeRow(int x, int y, int w) {
        String[] labels = {"面向镜头", "直立", "平躺"};
        int[] values = {EngineParticles.MODE_BILLBOARD, EngineParticles.MODE_UPRIGHT,
                EngineParticles.MODE_FLAT};
        int sel = this.modeIndex;
        int cx = x;
        for (int i = 0; i < labels.length; i++) {
            int bw = this.font.width("▶" + labels[i]) + 6;
            final int value = values[i];
            this.addRenderableWidget(Button.builder(
                    Component.literal((sel == value ? "▶" : " ") + labels[i]), b -> {
                        this.modeIndex = value;
                        this.rebuildWidgets();
                    }).bounds(cx, y, bw, 15).build());
            cx += bw + 2;
        }
        return y + 18;
    }

    /** 光照（全亮 / 跟随世界）。 */
    private int lightRow(int x, int y, int w) {
        String[] labels = {"全亮", "跟随世界"};
        int[] values = {EngineParticle.LIGHT_FULL, EngineParticle.LIGHT_WORLD};
        int cx = x;
        for (int i = 0; i < labels.length; i++) {
            int bw = this.font.width("▶" + labels[i]) + 6;
            final int value = values[i];
            this.addRenderableWidget(Button.builder(
                    Component.literal((this.lightIndex == value ? "▶" : " ") + labels[i]), b -> {
                        this.lightIndex = value;
                        this.rebuildWidgets();
                    }).bounds(cx, y, bw, 15).build());
            cx += bw + 2;
        }
        return y + 18;
    }

    // ---------------------------------------------------------------- 力场页

    private void buildForceTab(int x, int y, int w) {
        // 这几根滑杆改的是面板自己的参数：拖一下立刻打到预览组的粒子上，之后每一次铺也带着它。
        line(x, y, "拖动即作用到预览，之后铺的也带着；点「清力场」退回无力场");
        y += 12;
        y = startGrid(x, y, w);
        EngineParams p = this.params;
        y = slider(x, y, w, "gravity", "重力", -2.0, 2.0, p.gravity,
                v -> String.format("%.3f", v), v -> {
                    p.gravity = v;
                    this.touchEngine();
                });
        y = slider(x, y, w, "drag", "阻力", 0.0, 1.0, p.drag,
                v -> String.format("%.3f", v), v -> {
                    p.drag = v;
                    this.touchEngine();
                });
        y = slider(x, y, w, "wave", "波动", -2.0, 2.0, p.waveAccel,
                v -> String.format("%.3f", v), v -> {
                    p.waveAccel = v;
                    this.touchEngine();
                });
        y = slider(x, y, w, "vortex", "涡流", -3.0, 3.0, p.vortexStrength,
                v -> String.format("%.3f", v), v -> {
                    p.vortexStrength = v;
                    this.touchEngine();
                });
        // 引力吸向「形状中心」而不是玩家脚下：玩家一走开，吸向脚下就变成"重力大了一点"，
        // 看不出是个中心。中心取上一次铺的位置；还没铺过时只记参数，等铺的时候再落到粒子上。
        y = slider(x, y, w, "attract", "引力(吸向中心)", -3.0, 3.0, p.attract,
                v -> String.format("%.3f", v), v -> {
                    p.attract = v;
                    this.touchEngine();
                });
        y = slider(x, y, w, "capture", "捕获半径", 0.0, 32.0, p.capture,
                v -> String.format("%.1f", v), v -> {
                    p.capture = v;
                    this.touchEngine();
                });
        y = endGrid();
        this.addRenderableWidget(Button.builder(Component.literal("清力场"), b -> clearForces())
                .bounds(x, y, w, 15).build());
    }

    /**
     * 把力场清回零：面板参数归零，再推给预览。
     *
     * <p>以前这里是直接调引擎的 {@code apply*}，顺手把世界的默认值也改了；
     * 现在只动面板自己的参数，预览组的粒子经 {@link #touchEngine} 跟着变。
     */
    private void clearForces() {
        this.params.gravity = 0.0;
        this.params.drag = 1.0;
        this.params.waveAccel = 0.0;
        this.params.vortexStrength = 0.0;
        this.params.attract = 0.0;
        this.params.capture = 0.0;
        this.touchEngine();
        this.scroll = 0.0;
        this.rebuildWidgets();
    }

    // ---------------------------------------------------------------- 外观页

    private void buildLookTab(int x, int y, int w) {
        // 这一页有 9 个滑杆 + 1 个下拉。逻辑画面矮的时候（guiScale 自动档在 720p 上会选 3，
        // 逻辑高度只有 ~253）单列放不下，改两列。
        boolean twoCol = contentH() < 210;
        int colW = twoCol ? (w - GRID_GAP) / 2 : w;
        int x2 = x + colW + GRID_GAP;
        int y2 = y;

        // 亮度、色调、饱和是这一份效果自己的参数；下面尺寸以下那些是全世界的渲染设置，直接读写引擎。
        EngineParams p = this.params;
        y = slider(x, y, colW, "lum", "亮度", 0.05, 4.0, p.luminance,
                v -> String.format("%.2f", v), v -> {
                    p.luminance = (float) v;
                    this.touchEngine();
                });
        y = slider(x, y, colW, "hue", "色调", 0.0, 360.0, p.hue,
                v -> String.format("%.0f\u00b0", v),
                v -> {
                    p.hue = (float) v;
                    this.touchEngine();
                });
        y = slider(x, y, colW, "sat", "饱和", 0.0, 4.0, p.sat,
                v -> String.format("%.2f", v),
                v -> {
                    p.sat = (float) v;
                    this.touchEngine();
                });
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
                        v -> Component.literal(EngineSprite.profileName(v)))
                .withValues(indexes(EngineSprite.profileCount()))
                .withInitialValue(EngineSprite.profile())
                .displayOnlyValue()
                .create(cx, cy, colW, 18, Component.literal("贴图"),
                        (btn, v) -> EngineSprite.setProfile(v));
        this.cycles.put("sprite", this.spriteButton);
        this.addRenderableWidget(this.spriteButton);
        cy += 22;

        // 显示距离（engine range）：远于「远端」的粒子挂起 —— 不推进、不画，靠近就接着跑。
        // 放在外观页而不是造型页，是因为它不改形状，只改「看不见的地方要不要继续算」。
        // 标签统一四个字：两列时列宽只有约 110 像素，「全强度距离 24 格」会顶到数值上
        String lRange = "显示距离";
        String lFar = "挂起距离";
        cy = slider(cx, cy, colW, "range", lRange, 0.0, 512.0, p.rangeNear,
                v -> v <= 0 ? "不限" : String.format("%.0f 格", v),
                v -> {
                    p.rangeNear = v;
                    this.touchEngine();
                });
        // 远端专门调 0 才关掉：远端归零等于整条距离限制不要了，近端一起归零，
        // 否则滑杆上近端还留着 24、实际已经不限了。
        slider(cx, cy, colW, "rangefar", lFar, 0.0, 512.0, p.rangeFar,
                v -> v <= 0 ? "不限" : String.format("%.0f 格", v),
                v -> {
                    p.rangeFar = v;
                    if (v <= 0.0) {
                        p.rangeNear = 0.0;
                    }
                    this.touchEngine();
                });
    }

    // ---------------------------------------------------------------- 表达式页

    private void buildExprTab(int left, int top, int x, int y, int w) {
        this.exprBox = new EditBox(this.font, contentLeft(), y, contentW(), 18,
                Component.literal("表达式"));
        this.exprBox.setMaxLength(4096);
        this.exprBox.setValue(this.params.expression == null ? "" : this.params.expression);
        this.exprBox.setHint(Component.literal("vx=0.35  或  y=sin(t*0.1)*3"));
        this.addRenderableWidget(this.exprBox);
        y += ROW_H + 4;

        int bw = (w - 6) / 2;
        this.addRenderableWidget(Button.builder(Component.literal("应用表达式"), b -> {
            String src = this.exprBox == null ? "" : this.exprBox.getValue().trim();
            if (src.isEmpty()) {
                this.params.expression = "";
                this.touchEngine();
                return;
            }
            // 先验后存：写错的表达式不进参数，否则之后每推一次参数都要在按钮回调里炸一次
            if (!EngineDefaults.compiles(src)) {
                ClientMessages.warn("表达式编译失败，没有记下：" + src);
                return;
            }
            this.params.expression = src;
            this.touchEngine();
        }).bounds(contentLeft(), y, bw, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("清除表达式"), b -> {
            this.params.expression = "";
            this.touchEngine();
            if (this.exprBox != null) {
                this.exprBox.setValue("");
            }
        }).bounds(contentLeft() + bw + 6, y, bw, 20).build());
        y += 26;

        y = chips(contentLeft(), y, contentW(), EXPR_MODE_LABELS,
                this.params.expressionMode,
                v -> {
                    this.params.expressionMode = v;
                    // 推参数时会把表达式在新模式下重挂一次
                    this.touchEngine();
                    rebuildWidgets();
                });

        // 这一页以前只有控件没有用法，用户的原话是「表达式的作用我不清楚怎么用」。
        y += 2;
        line(contentLeft(), y, "怎么写：先选上面的模式，再写式子，最后按「应用表达式」");
        y += 12;
        line(contentLeft(), y, "例：位置偏移 + x=cos(t*0.1)*3;z=sin(t*0.1)*3 绕圈走");
        y += 12;
        line(contentLeft(), y, "点完立刻作用到在场粒子，不用重铺；场上空了先按底栏「铺」");
        y += 14;

        slider(x, y, w, "step", "步长", 0.001, 1.0, this.params.expressionStep,
                v -> String.format("%.4f", v),
                v -> {
                    // setExpression 的频率由 step 决定，改它要带着表达式重设一次
                    this.params.expressionStep = v;
                    this.touchEngine();
                });
    }

    // ---------------------------------------------------------------- 效果页（自研引擎）

    /**
     * 效果页：九个现成配方 + 重置。
     *
     * <p>从老通道页搬过来 —— 它们执行的是 {@code engine recipe}，出的是<b>自研引擎</b>粒子。
     * 留在老通道页时一排芯片里一半出自研、一半出老通道，点哪个出什么只能靠记。
     */
    private void buildEffectTab(int left, int y) {
        int chipX = contentLeft();
        int chipW = contentW();

        line(chipX, y, "自研引擎（EG）的现成效果：点一下直接出一套");
        y += 12;
        y = chips(chipX, y, chipW, RECIPE_LABELS, -1, i -> runRecipe(RECIPE_NAMES[i]));
        y = chips(chipX, y, chipW, new String[]{"重置整组状态"}, -1,
                i -> runInOwnGroup("particlex engine reset"));
        y += 2;
        line(chipX, y, "每套都先清预览组再铺，上一套的力场不会带进这一套。");
        y += 12;
        line(chipX, y, "九套都在自研引擎里，与「轨迹」页的老通道无关。");
        y += 12;
        line(chipX, y, "点第二颗会覆盖第一颗，不是叠一层。「重置整组状态」回到默认。");
        y += 8;

        line(chipX, y, "混合方式：决定叠在一起的粒子是相加发光还是互相压暗");
        y += 12;
        y = chips(chipX, y, chipW, BLEND_LABELS, EngineSprite.blend(), i -> {
            EngineSprite.setBlend(i);
            ClientMessages.info("粒子混合：" + EnginePipeline.blendName());
            this.rebuildWidgets();
        });
        line(chipX, y, "1.21.4 没有 26.3 那套按顺序无关的透明合成（OIT），");
        y += 12;
        line(chipX, y, "只能靠「按 alpha 加光」近似：叠得多才亮，单颗不会自己发光。");
        y += 12;

        line(chipX, y, "深度写入：粒子在云之前画，不写深度就会被云盖住");
        y += 12;
        y = chips(chipX, y, chipW, DEPTH_LABELS, EngineSprite.noDepthEnabled() ? 1 : 0, i -> {
            EngineSprite.setNoDepth(i == 1);
            ClientMessages.info(i == 1
                    ? "不写深度：叠起来更亮，但天空的云会盖住粒子"
                    : "写深度：云盖不住，但密集处只剩离你最近的那一层");
            this.rebuildWidgets();
        });
        line(chipX, y, "两者互斥：1.21.4 上「最亮」和「不被云遮」只能选一个。");
    }

    /** 混合三档的名字，与 {@code EnginePipeline.BLEND_NAMES} 的顺序一一对应。 */
    private static final String[] BLEND_LABELS = {"压暗", "加光", "全额加光"};

    /** 深度两组：0 = 写深度（不被云遮），1 = 不写（叠加更亮但被云遮）。 */
    private static final String[] DEPTH_LABELS = {"写深度", "不写深度"};

    /**
     * 在面板的预览组里跑一套配方。
     *
     * <p>进默认值作用域、把当前组设成预览组、先清这一组再发指令：配方的重置和力场只落在这一组，
     * 出来时世界的默认值原样还回去。以前它是裸跑的 —— 重置清掉的是世界默认值，
     * 配方里的重力留在那儿，下一份形状一铺就被拖走。
     */
    private void runRecipe(String name) {
        runInOwnGroup("particlex engine recipe " + name);
    }

    /** 在默认值作用域里、对着预览组执行一条自研引擎的指令（配方、重置、铺图铺字）。 */
    private void runInOwnGroup(String command) {
        String group = this.group;
        EngineDefaults.scope(() -> {
            EngineParticles.setCurrentGroup(group);
            EngineParticles.clearGroup(group);
            runCommand(command);
            // 刚铺的那批可能还在待加队列里，取不到中心就先留着
            this.previewCenter = EngineParticles.centerOf();
        });
    }

    // ---------------------------------------------------------------- 轨迹页（老通道）

    /**
     * 轨迹页：老通道引擎的表单（位置 = f(t)）。
     *
     * <p>这一页<b>只</b>放老通道的控件：九个效果芯片去了「效果」页，铺图/铺字去了「媒体」页。
     * 混在一页时用户看到的是「两个引擎同时出」—— 一排芯片里既有老通道的粒子类型，
     * 又有自研引擎的配方，谁出什么看不出来。
     */
    private void buildTrackTab(int left, int x, int y, int w) {
        int chipX = contentLeft();
        int chipW = contentW();

        line(chipX, y, "老通道（SQ）：位置 = f(t)，与自研引擎各走各的");
        y += 12;

        // 出口放在最上面：这一页只有它会把内容写进存档，其余控件都只是往下面那个框里拼字。
        this.addRenderableWidget(Button.builder(
                Component.literal(this.boundPos == null
                        ? "写进方块（先右键生成器）"
                        : "写进方块（老通道 · 红石触发）"),
                b -> ClientMessages.info(applyToBlock())).bounds(chipX, y, chipW, 18).build());
        // 21 = 按钮高 18 + 空隙 3；按最小间隙 4 要 22。
        y += 22;
        if (this.boundPos != null) {
            line(chipX, y, "按表单重拼再写进去：坐标钉在方块上，不用框里手改的 ~。");
            y += 13;
        }
        // 同样：这一页以前只列控件，不写它和「造型」页的区别、也不写先后顺序。
        line(chipX, y, "三步：选下面媒体与粒子 → 按「发送」看效果 → 满意再写进方块");
        y += 12;
        line(chipX, y, "这一页出的是老通道粒子，和「造型」页的引擎不是一套");
        y += 15;

        // 产出在最上面：所有控件都只是往这一行里拼字，拼完仍然可以手改、仍然可以存进方块
        this.oldBox = new EditBox(this.font, chipX, y, chipW, 18, Component.literal("老通道命令"));
        this.oldBox.setMaxLength(2048);
        this.oldBox.setValue(this.oldText.isEmpty() ? composeOld() : this.oldText);
        // 程序化 setValue 不一定触发 responder（实测 26.3 不触发），字段自己同步一次，
        // 否则第一次进这一页 oldText 一直是空串，导出的 oldcmd= 也就是空的
        this.oldText = this.oldBox.getValue();
        this.oldBox.setResponder(s -> this.oldText = s == null ? "" : s);
        this.addRenderableWidget(this.oldBox);
        y += ROW_H + 4;

        int bw = (w - 6) / 2;
        this.addRenderableWidget(Button.builder(Component.literal("发送"), b -> {
            String cmd = this.oldBox == null ? "" : this.oldBox.getValue().trim();
            runOldPreview(cmd);
        }).bounds(contentLeft(), y, bw, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("复制"), b -> {
            if (this.oldBox != null) {
                Minecraft.getInstance().keyboardHandler.setClipboard(this.oldBox.getValue());
            }
        }).bounds(contentLeft() + bw + 6, y, bw, 20).build());
        y += 26;

        line(chipX, y, "下面改任何一样都会重写上面那行；重写之后再手改也行。");
        y += 13;

        y = chips(chipX, y, chipW, OLD_MEDIA_LABELS, this.oldMedia, v -> {
            this.oldMedia = v;
            this.refreshOldCommand(true);
        });

        if (this.oldMedia == 0) {
            y = chips(chipX, y, chipW, OLD_FAMILY_LABELS, this.oldFamily, v -> {
                this.oldFamily = v;
                this.refreshOldCommand(true);
            });
            // 颜色从表达式里来（rgba 族）：少一个颜色参数，多一个 cr/cg/cb/alpha 要写
            y = chips(chipX, y, chipW, OLD_RGBA_LABELS, this.oldRgba ? 1 : 0, v -> {
                this.oldRgba = v == 1;
                this.refreshOldCommand(true);
            });
        }

        y = chips(chipX, y, chipW, OLD_PARTICLE_LABELS, this.oldParticle, v -> {
            this.oldParticle = v;
            this.refreshOldCommand(true);
        });

        if (this.oldMedia == 0) {
            EditBox expr = new EditBox(this.font, chipX, y, chipW, 18,
                    Component.literal("表达式：a=t*0.1;x=cos(a)*3;y=0;z=sin(a)*3"));
            expr.setMaxLength(512);
            expr.setValue(this.oldExpr);
            expr.setResponder(s -> {
                this.oldExpr = s == null ? "" : s;
                this.refreshOldCommand(false);
            });
            this.addRenderableWidget(expr);
            y += ROW_H + 4;
        } else {
            EditBox content = new EditBox(this.font, chipX, y, chipW, 18,
                    Component.literal(this.oldMedia == 2 ? "要显示的文字" : "文件名（看下面的目录）"));
            content.setMaxLength(256);
            content.setValue(this.oldContent);
            content.setResponder(s -> {
                this.oldContent = s == null ? "" : s;
                this.refreshOldCommand(false);
            });
            this.addRenderableWidget(content);
            y += ROW_H + 4;
        }

        y = startGrid(x, y, w);
        if (this.oldMedia == 0) {
            y = slider(x, y, w, "oldstep", "步长", 0.01, 2.0, this.oldStep,
                    v -> String.format("%.2f", v), v -> {
                        this.oldStep = v;
                        this.refreshOldCommand(false);
                    });
            y = slider(x, y, w, "oldbegin", "起", -360.0, 360.0, this.oldBegin,
                    v -> String.format("%.0f", v), v -> {
                        this.oldBegin = v;
                        this.refreshOldCommand(false);
                    });
            y = slider(x, y, w, "oldend", "止", -360.0, 360.0, this.oldEnd,
                    v -> String.format("%.0f", v), v -> {
                        this.oldEnd = v;
                        this.refreshOldCommand(false);
                    });
            y = slider(x, y, w, "oldage", "寿命", -1.0, 600.0, this.oldAge,
                    v -> v < 0.0 ? "不限" : String.format("%.0f 刻", v), v -> {
                        this.oldAge = v;
                        this.refreshOldCommand(false);
                    });
            y = slider(x, y, w, "oldy", "离地", -16.0, 32.0, this.oldPosY,
                    v -> String.format("%.1f", v), v -> {
                        this.oldPosY = v;
                        this.refreshOldCommand(false);
                    });
        } else {
            y = slider(x, y, w, "oldscaling", "缩放", 0.01, 2.0, this.oldScaling,
                    v -> String.format("%.2f", v), v -> {
                        this.oldScaling = v;
                        this.refreshOldCommand(false);
                    });
            if (this.oldMedia != 2) {
                y = slider(x, y, w, "olddpb", "每格几颗", 1.0, 64.0, this.oldDpb,
                        v -> String.format("%.0f", v), v -> {
                            this.oldDpb = v;
                            this.refreshOldCommand(false);
                        });
            }
        }
        y = endGrid();

        line(chipX, y, "老通道粒子不计入 engineParticles，看 /stats 的 SQ。");
        line(chipX, y + 11, "图片/视频放游戏目录下的 particleImages / particleVideos。");
    }

    // ---------------------------------------------------------------- 媒体页（自研引擎铺图 / 铺字）

    /**
     * 媒体页：用自研引擎铺图片或文字点阵（{@code engine image} / {@code engine text}）。
     *
     * <p>从老通道页搬来、单独成页：它出的是自研引擎粒子（计入 {@code engineParticles}，
     * 能接着用力场/表达式/生命周期），与「轨迹」页那条 {@code particlex image ...}
     * 是两套完全不同的东西，写在同一页里必然被当成同一个功能。
     */
    /**
     * 面板的媒体页芯片（图片 / 文字 / 视频 / 点云）。
     *
     * <p>点云单独一类：它不吃「每格几颗」，吃的是点云文件里的点。硬塞进图片那一档
     * 会让用户以为有个密度旋钮能改它，其实改不动。
     */
    private void buildMediaTab(int left, int x, int y, int w) {
        int chipX = contentLeft();
        int chipW = contentW();

        y = chips(chipX, y, chipW, MEDIA_KIND_LABELS, this.mediaKind, v -> {
            // 换类目时，当前文件名在新目录里不存在就退回本目录第一个文件 —— 留着上一类的
            // 名字，点「发送」只会报找不到文件，看起来像面板坏了。参数导入（panel params）
            // 也走这条回调，它给的文件名确实存在，不会被顶掉。
            if (v != 1 && !mediaFileExists(v, this.mediaArg)) {
                String[] files = mediaFiles(v);
                if (files.length > 0) {
                    this.mediaArg = files[0];
                }
            }
            this.mediaKind = v;
            rebuildWidgets();
        });

        if (this.mediaKind == 3) {
            // 选图 / 选模式 / 生成 放在文件名框前面：生成完会自己把名字填进去
            y = buildCloudGenBlock(chipX, y, chipW);
        }

        // 目录里的文件直接列出来点。以前只能手敲文件名，记错一个字符就是「找不到文件」。
        if (this.mediaKind != 1) {
            String[] files = mediaFiles(this.mediaKind);
            if (files.length == 0) {
                line(chipX, y, "目录是空的：" + mediaDirName(this.mediaKind) + "（放进文件后会自动出现）");
                y += 12;
            } else {
                String[] shown = files.length > MEDIA_CHIPS_MAX
                        ? java.util.Arrays.copyOf(files, MEDIA_CHIPS_MAX) : files;
                y = chips(chipX, y, chipW, shown, mediaFileIndex(shown, this.mediaArg), i -> {
                    this.mediaArg = files[i];
                    rebuildWidgets();
                });
            }
        }

        EditBox mediaBox = new EditBox(this.font, chipX, y, chipW, 18, Component.literal(
                this.mediaKind == 0 ? "文件名，如 heart16.png"
                        : (this.mediaKind == 2 ? "文件名，如 test32.mp4（放 particleVideos）"
                        : (this.mediaKind == 3 ? "文件名.txt（放 particleClouds，用 tools/img2cloud.py 生成）"
                        : "要铺成粒子的文字"))));
        mediaBox.setMaxLength(256);
        mediaBox.setValue(this.mediaArg);
        mediaBox.setResponder(s -> this.mediaArg = s == null ? "" : s);
        this.addRenderableWidget(mediaBox);
        y += ROW_H + 4;

        y = startGrid(x, y, w);
        y = slider(x, y, w, "mediascale", "缩放", 0.05, 4.0, this.mediaScaling,
                v -> String.format("%.2f", v), v -> this.mediaScaling = v);
        if (this.mediaKind != 3) {
            // 点云的密度由文件决定，这个滑杆对它无效——不画出来，免得以为拖了会有用
            y = slider(x, y, w, "mediadpb", "每格几颗", 0.5, 32.0, this.mediaDpb,
                    v -> String.format("%.1f", v), v -> this.mediaDpb = v);
        }
        y = endGrid();

        int mw = (w - 6) / 3;
        this.addRenderableWidget(Button.builder(Component.literal("发送"), b -> runInOwnGroup(composeMedia()))
                .bounds(contentLeft(), y, mw, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("复制"), b -> Minecraft.getInstance()
                .keyboardHandler.setClipboard(composeMedia()))
                .bounds(contentLeft() + mw + 3, y, mw, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("刷新"), b -> {
                    // 同名文件被覆盖时缓存里的旧图不会自己失效，手动刷新时顺手清掉
                    ImageUtil.clear();
                    this.mediaSig = mediaSignature();
                    this.rebuildWidgets();
                })
                .bounds(contentLeft() + (mw + 3) * 2, y, mw, 20).build());
        y += 26;
        if (this.mediaKind == 3) {
            line(chipX, y, "点数与高度在 config/particle-lab/cloudgen.properties 里调；生成完自动填文件名。");
        } else {
            line(chipX, y, "铺出来的是自研引擎粒子（算进 engineParticles），朝向跟 orient。");
            y += 12;
            line(chipX, y, "老通道的 image / text / video 在「轨迹」页，两套互不相干。");
        }
    }

    /**
     * 点云生成块：选图 → 选模式 → 生成。
     *
     * <p>算法仍在 {@code tools/img2cloud.py} 里 —— 面板只把「选图 + 跑脚本 + 填文件名」
     * 串起来，不重写一份深度模型。生成在后台线程跑，进度与失败原因都在聊天栏。
     */
    private int buildCloudGenBlock(int x, int y, int width) {
        String[] images = ImageUtil.getImages();
        java.util.Arrays.sort(images);
        if (images.length == 0) {
            line(x, y, "particleImages 里没有图片：" + ImageUtil.IMAGE_DIR.getPath());
            return y + 12;
        }
        if (mediaFileIndex(images, this.cloudGenImage) < 0) {
            this.cloudGenImage = images[0];
        }
        String[] shown = images.length > MEDIA_CHIPS_MAX
                ? java.util.Arrays.copyOf(images, MEDIA_CHIPS_MAX) : images;
        y = chips(x, y, width, shown, mediaFileIndex(shown, this.cloudGenImage), i -> {
            this.cloudGenImage = images[i];
            rebuildWidgets();
        });
        y = chips(x, y, width, CloudGen.MODE_LABELS, this.cloudGenMode, i -> {
            this.cloudGenMode = i;
            rebuildWidgets();
        });
        boolean busy = CloudGen.isRunning();
        this.addRenderableWidget(Button.builder(
                        Component.literal(busy ? "正在生成…（进度看聊天栏）" : "生成点云"),
                        b -> startCloudGen())
                .bounds(x, y, Math.min(width, 150), 20).build());
        return y + 24;
    }

    private void startCloudGen() {
        int mode = Math.max(0, Math.min(this.cloudGenMode, CloudGen.MODES.length - 1));
        // 点数/高度传 0：按 cloudgen.properties 里的默认值，面板上不再摆两个不常改的滑杆
        CloudGen.start(this.cloudGenImage, CloudGen.MODES[mode], 0, 0.0, name -> {
            // 回调经 Minecraft.execute 回到主线程，此时面板可能已经关了
            if (Minecraft.getInstance().screen == this) {   // 1.21.4 是字段，不是 gui.screen()
                this.mediaKind = 3;
                this.mediaArg = name;
                this.rebuildWidgets();
            }
        });
    }

    /** 当前类目目录下的文件名（排过序）；文字页没有目录。 */
    private static String[] mediaFiles(int kind) {
        String[] names = switch (kind) {
            case 2 -> VideoUtil.getVideos();
            case 3 -> CloudUtil.getClouds();
            default -> ImageUtil.getImages();
        };
        java.util.Arrays.sort(names);
        return names;
    }

    private static String mediaDirName(int kind) {
        return switch (kind) {
            case 2 -> "particleVideos";
            case 3 -> "particleClouds";
            default -> "particleImages";
        };
    }

    private static java.io.File mediaDir(int kind) {
        return switch (kind) {
            case 2 -> VideoUtil.VIDEO_DIR;
            case 3 -> CloudUtil.CLOUD_DIR;
            default -> ImageUtil.IMAGE_DIR;
        };
    }

    /** 当前类目的文件名在目录里是否真的存在（换类目时用来判断要不要顶掉）。 */
    private static boolean mediaFileExists(int kind, String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        return new java.io.File(mediaDir(kind), name.trim()).isFile();
    }

    /** 文件名在列表里的下标（Windows 大小写不敏感），找不到 {@code -1}。 */
    private static int mediaFileIndex(String[] files, String name) {
        if (name == null) {
            return -1;
        }
        for (int i = 0; i < files.length; i++) {
            if (files[i].equalsIgnoreCase(name.trim())) {
                return i;
            }
        }
        return -1;
    }

    /**
     * 三个媒体目录的「文件名 + 大小 + 修改时间」拼成的签名。
     *
     * <p>只看文件名不够：{@code img2cloud.py} 覆盖同名点云时名字没变、内容变了，
     * 光看名字会一直用缓存里的旧图。
     */
    private static String mediaSignature() {
        StringBuilder out = new StringBuilder();
        for (int kind : new int[]{0, 2, 3}) {
            java.io.File[] files = mediaDir(kind).listFiles();
            if (files == null) {
                continue;
            }
            java.util.Arrays.sort(files);
            for (java.io.File file : files) {
                if (file.isFile()) {
                    out.append(file.getName()).append('|').append(file.length()).append('|')
                            .append(file.lastModified()).append('\n');
                }
            }
        }
        return out.toString();
    }

    /**
     * 媒体页的目录扫描：每 {@link #MEDIA_SCAN_MS} 看一次三个目录，有变化就重建控件。
     *
     * <p>为什么必须轮询：{@code img2cloud.py} 在后台把文件写进 particleClouds，
     * 面板不重建就看不见它 —— 以前要么切一次页，要么自己把文件名敲进框里。
     * 不用 WatchService：文件事件常常连着来好几个（创建 / 写内容 / 改时间），
     * 合并完再重建这一点比事件语义更省事。
     */
    private void syncMediaScan() {
        if (this.tab != TAB_MEDIA) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - this.mediaScannedAt < MEDIA_SCAN_MS) {
            return;
        }
        this.mediaScannedAt = now;
        String sig = mediaSignature();
        if (sig.equals(this.mediaSig)) {
            return;
        }
        this.mediaSig = sig;
        ImageUtil.clear();
        this.rebuildWidgets();
    }

    /**
     * 当前页注册了哪些按钮/滑杆 —— 无头验收用。
     *
     * <p>面板上很多东西（芯片、按钮）不是参数，`panel export` 看不见它们；
     * 而截图只能看排版、点不动。这个方法把「有没有注册上」变成可断言的一行文本。
     */
    public static String widgetSummary() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gui == null || !(mc.screen instanceof EditorScreen screen)) {
            return "面板没开着";
        }
        List<String> labels = new ArrayList<>();
        for (GuiEventListener child : screen.children()) {
            if (child instanceof Button button) {
                labels.add(button.getMessage().getString().trim());
            } else if (child instanceof ParamSlider slider) {
                labels.add("[" + slider.describe() + "]");
            } else if (child instanceof ParamEdit edit) {
                labels.add("(" + edit.describe() + ")");
            } else if (child instanceof ScrollBar) {
                // 滚动条也列出来：它不在 children 里的时候，点不动是必然的，
                // 有个能一眼看到的标志比事后猜省事
                labels.add("⌷滚动条");
            }
        }
        return "共 " + labels.size() + " 个：" + String.join(" | ", labels);
    }

    /** 与 ParticleLabCommand.RECIPES 的九个名字一一对应；面板只负责发命令，效果定义在命令层。 */
    private static final String[] RECIPE_NAMES = {"orbit", "galaxy", "fountain", "breathe", "tunnel",
            "text", "heartimg", "rain", "sweep"};

    private static final String[] RECIPE_LABELS = {"环绕", "银河", "喷泉", "呼吸", "隧道",
            "文字(静)", "图片墙(静)", "下雨", "扫过"};

    private static final String[] MEDIA_KIND_LABELS = {"图片", "文字", "视频", "点云"};

    /**
     * 媒体页最多列多少个文件芯片。
     *
     * <p>目录里堆到几百个文件时不该把整页顶穿；超出部分仍然能手敲文件名（框还在）。
     */
    private static final int MEDIA_CHIPS_MAX = 40;

    /**
     * 点一下现成效果芯片。**必须带 particlex 前缀**：{@code runCommand} 不走聊天栏那条
     * 会补前缀的路径，直接把字符串交给指令派发器，少了前缀会被当成一个叫 engine 的顶层命令，
     * 不存在 → 什么都不发生，连报错都没有（这是 2026-11-28 用户点了没反应的原因）。
     */
    public static void runRecipeNow(String name) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gui != null && mc.screen instanceof EditorScreen screen) {
            screen.runRecipe(name);
            return;
        }
        runCommand("particlex engine recipe " + name);
    }

    /** 拼出这条铺图/铺字命令（带 particlex 前缀，复制出去能直接粘）。 */
    private String composeMedia() {
        String arg = this.mediaArg == null ? "" : this.mediaArg.trim();
        String tail = " " + trim(this.mediaScaling) + " " + trim(this.mediaDpb);
        if (this.mediaKind == 0) {
            return "particlex engine image " + arg + tail;
        }
        if (this.mediaKind == 2) {
            return "particlex engine video " + arg + tail;
        }
        if (this.mediaKind == 3) {
            // 点云只吃缩放：密度是文件里定的，没有"每格几颗"这个参数
            return "particlex engine cloud " + arg + " " + trim(this.mediaScaling);
        }
        // 文字里有空格就必须带引号，否则后半截会被当成缩放参数
        return "particlex engine text \"" + arg.replace("\"", "") + "\"" + tail;
    }

    /**
     * 把表单状态拼成一条老通道命令（不带前导斜杠，发送时 {@code runCommand} 会剥）。
     *
     * <p>顺序照 {@code ParticleLabCommand.parameter(...)} 与 {@code ImageCommands}/{@code VideoCommands}
     * 的参数链：名字 → 坐标 → 颜色(4，rgba 族没有) → 速度(3) → 起 → 止 → 表达式 → 步长
     * （逐刻族在步长和寿命之间多一个 cpt）。
     *
     * <p>媒体那三种一律写满到 age：{@code video} 的 age 默认 0，粒子活不过第一帧，
     * 省略不得；而这个默认值从命令行上完全看不出来，所以这里全部显式给。
     */
    private String composeOld() {
        return composeOld("~ ~" + trim(this.oldPosY) + " ~");
    }

    /**
     * 同 {@link #composeOld()}，但坐标显式给出。
     *
     * <p>写进方块时不能用 {@code ~}：那条命令是客户端按租约执行的，{@code ~} 会解析成
     * <b>玩家</b>的位置 —— 方块挪一格、玩家走两步，效果就跟方块分家了。
     */
    private String composeOld(String pos) {
        String particle = OLD_PARTICLES[this.oldParticle];
        String content = this.oldContent;
        if (this.oldMedia == 1) {
            return "particlex image " + particle + " " + pos + " "
                    + (content.isEmpty() ? "heart16.png" : content) + " "
                    + trim(this.oldScaling) + " 0 0 0 not " + trim(this.oldDpb) + " 0 0 0 "
                    + trim(this.oldAge);
        }
        if (this.oldMedia == 2) {
            // 文字只写到缩放为止：再往后是表达式与 dpb，要跳过去就必须先给一条表达式，
            // 给空串会让整条命令解析失败。少给默认值比给错强。
            return "particlex text " + particle + " " + pos + " \""
                    + (content.isEmpty() ? "AB" : content) + "\" " + trim(this.oldScaling);
        }
        if (this.oldMedia == 3) {
            return "particlex video " + particle + " " + pos + " "
                    + (content.isEmpty() ? "test32.mp4" : content) + " "
                    + trim(this.oldScaling) + " 0 0 0 not " + trim(this.oldDpb) + " 0 0 0 -1";
        }
        String family = (this.oldRgba ? "rgba-" : "") + OLD_FAMILY[this.oldFamily];
        StringBuilder sb = new StringBuilder("particlex ").append(family).append(' ')
                .append(particle).append(' ').append(pos).append(' ');
        if (!this.oldRgba) {
            sb.append("1 1 1 1 ");
        }
        sb.append("0 0 0 ").append(trim(this.oldBegin)).append(' ').append(trim(this.oldEnd))
                .append(" \"").append(this.oldExpr).append("\" ").append(trim(this.oldStep));
        if (this.oldAge >= 0.0) {
            if (this.oldFamily >= 2) {
                sb.append(" 10"); // 逐刻族的 cpt：每刻生成几颗，给默认值 10
            }
            sb.append(' ').append(trim(this.oldAge));
        }
        return sb.toString();
    }

    /**
     * 导出串是 {@code 键=值;键=值}，值里自带 {@code ; , =} 的只有表达式与命令本身。
     *
     * <p>不转义的话，一条 {@code a=t*0.1;x=cos(a)*3} 就会把整行拆成三截，
     * 表现是「复制出去的参数导回来只剩半个表达式」，而且不报错。
     */
    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case ';' -> sb.append("\\s");
                case ',' -> sb.append("\\c");
                case '=' -> sb.append("\\e");
                case '\n' -> sb.append("\\n");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String unesc(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) {
                sb.append(c);
                continue;
            }
            char n = s.charAt(++i);
            switch (n) {
                case 's' -> sb.append(';');
                case 'c' -> sb.append(',');
                case 'e' -> sb.append('=');
                case 'n' -> sb.append('\n');
                default -> sb.append(n);
            }
        }
        return sb.toString();
    }

    /** 导入参数之后把「已知状态」对齐，否则 tick() 会把刚导入的东西当成改动写回。 */
    void syncParamsBaseline() {
        this.syncedParams = paramSignature();
        this.dirtySince = 0;
    }

    /** 表单变了就重写文本框；{@code rebuild} 用在芯片这种要重画选中态的控件上。 */
    private void refreshOldCommand(boolean rebuild) {
        this.oldText = composeOld();
        if (this.oldBox != null) {
            this.oldBox.setValue(this.oldText);
        }
        if (rebuild) {
            this.rebuildWidgets();
        }
    }

    // ---------------------------------------------------------------- 存取页

    private void buildStoreTab(int left, int top, int x, int y, int w) {
        // 组名：面板铺出来的粒子落在这里，清空/重铺也只碰这一组
        line(contentLeft(), y, "组名：面板铺的粒子落这组，清空只清它，不碰命令方块的。");
        y += 13;
        this.groupBox = new EditBox(this.font, contentLeft(), y, contentW(), 18,
                Component.literal("组名"));
        this.groupBox.setMaxLength(32);
        this.groupBox.setValue(this.group);
        this.groupBox.setHint(Component.literal("组名（默认 panel，和命令方块分开）"));
        this.groupBox.setResponder(s -> {
            String v = s == null ? "" : s.trim();
            this.group = v.isEmpty() ? "panel" : v;
        });
        this.addRenderableWidget(this.groupBox);
        y += 20;

        // 从生成器方块进来时，这一颗是「把调好的参数写回方块」的唯一出口。
        // 它必须在该页最上面：底下会被底栏挤出可视区（见 pruneOutOfBand）。
        this.addRenderableWidget(Button.builder(
                Component.literal(this.boundPos == null ? "应用到此方块（先右键生成器）" : "应用到此方块（自研引擎）"),
                b -> ClientMessages.info(applyToBlock())).bounds(contentLeft(), y, contentW(), 18).build());
        y += 21;

        // 生成坐标：命令方块在墙上、人站在两步之外时，按玩家算出来的中心永远不是方块那儿。
        // 这两个按钮把原点钉死到「准星所指的方块」或退回玩家，铺和导出都按它算。
        int obw = (w - 6) / 2;
        this.addRenderableWidget(Button.builder(Component.literal("原点=准星方块"), b -> {
            if (!(Minecraft.getInstance().hitResult instanceof BlockHitResult hit)) {
                ClientMessages.warn("准星没指着方块：对着命令方块再看一眼，再点这个。");
                return;
            }
            BlockPos pos = hit.getBlockPos();
            // 必须是方块中心，不是方块角 —— 与 batch 里写进方块的 origin 同一处算法。
            Vec3 origin = blockCenter(pos);
            runCommand("particlex engine origin " + trim(origin.x) + " " + trim(origin.y)
                    + " " + trim(origin.z));
            ClientMessages.info("原点钉在 " + trim(origin.x) + " " + trim(origin.y) + " " + trim(origin.z)
                    + "（方块中心往上 1 格）");
        }).bounds(contentLeft(), y, obw, 18).build());
        this.addRenderableWidget(Button.builder(Component.literal("原点=玩家"), b -> {
            runCommand("particlex engine origin off");
            ClientMessages.info("原点已交回玩家：按站位和朝向算，站哪铺哪。");
        }).bounds(contentLeft() + obw + 6, y, obw, 18).build());
        y += 20;

        // 两个出口放在最上面。这一页真正要拿走的是这两条指令，其余是调参与备份；
        // 放到底下会被底栏挤出可视区（见 pruneOutOfBand），要滚才看得见。
        //
        // 名字必须写清「脉冲 / 循环」：这两条不是一个能用、一个更好，而是给两种方块用的。
        // 循环方块里放「脉冲」那条，每 tick 重跑一遍（run 不带 keep 的续期语义），
        // 上一批还没清完又铺一批 —— 表现就是同样的形状一层层叠上去。
        this.addRenderableWidget(Button.builder(Component.literal("复制指令 · 脉冲方块"), b -> {
            String cmd = batchCommand();
            this.storeText = cmd;
            Minecraft.getInstance().keyboardHandler.setClipboard(cmd);
            if (this.storeBox != null) {
                this.storeBox.setValue(cmd);
            }
        }).bounds(contentLeft(), y, contentW(), 18).build());
        y += 21;

        // 循环方块用这条：不是「每 tick 重跑一遍」，而是「同一份内容只执行一次、其余时候只续期」。
        this.addRenderableWidget(Button.builder(Component.literal("复制指令 · 循环方块（一直动）"), b -> {
            String cmd = leaseCommand();
            this.storeText = cmd;
            Minecraft.getInstance().keyboardHandler.setClipboard(cmd);
            if (this.storeBox != null) {
                this.storeBox.setValue(cmd);
            }
        }).bounds(contentLeft(), y, contentW(), 18).build());
        y += 23;

        // 预设：名字 + 存/删，下面是现成预设的芯片
        this.presetBox = new EditBox(this.font, contentLeft(), y, contentW(), 18,
                Component.literal("预设名"));
        this.presetBox.setMaxLength(32);
        this.presetBox.setHint(Component.literal("预设名，存/删都用它"));
        this.presetBox.setValue(this.presetText);
        this.presetBox.setResponder(s -> this.presetText = s == null ? "" : s);
        this.addRenderableWidget(this.presetBox);
        y += 20;

        int halfW = (contentW() - 6) / 2;
        this.addRenderableWidget(Button.builder(Component.literal("存为预设"), b -> {
            String name = this.presetBox == null ? "" : this.presetBox.getValue().trim();
            ClientMessages.info(savePreset(name));
        }).bounds(contentLeft(), y, halfW, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("删除预设"), b -> {
            String name = this.presetBox == null ? "" : this.presetBox.getValue().trim();
            ClientMessages.info(deletePreset(name));
        }).bounds(contentLeft() + halfW + 6, y, halfW, 20).build());
        y += 24;

        List<String> presets = PresetStore.names();
        if (presets.isEmpty()) {
            line(contentLeft(), y + 3, "还没有预设：上面输入名字，点「存为预设」");
            y += 14;
        } else {
            y = presetChips(contentLeft(), y, contentW(), presets);
        }

        this.storeBox = new EditBox(this.font, contentLeft(), y, contentW(), 18,
                Component.literal("参数"));
        this.storeBox.setMaxLength(8192);
        this.storeBox.setHint(Component.literal("键=值 一行，可直接粘给别人"));
        this.storeBox.setValue(this.storeText);
        this.storeBox.setResponder(s -> this.storeText = s == null ? "" : s);
        this.addRenderableWidget(this.storeBox);
        y += ROW_H + 4;

        // 四个小按钮挤一行：这一页要塞的东西太多，两行两列会把下面两个出口顶出可视区。
        int bw = (w - 9) / 4;
        this.addRenderableWidget(Button.builder(Component.literal("导出到框"), b -> {
            this.storeText = exportParams();
            if (this.storeBox != null) {
                this.storeBox.setValue(this.storeText);
            }
        }).bounds(contentLeft(), y, bw, 18).build());
        this.addRenderableWidget(Button.builder(Component.literal("从框导入"), b -> {
            if (this.storeBox != null) {
                importParams(this.storeBox.getValue());
                this.rebuildWidgets();
            }
        }).bounds(contentLeft() + bw + 3, y, bw, 18).build());
        // 「复制」必须按当前参数现生成，不能抄框里的旧文本 —— 框里可能是上一次导出留下的，
        // 参数早改了。实测症状：改完形状点复制，粘出来还是原来的星环。
        this.addRenderableWidget(Button.builder(Component.literal("复制"), b -> {
            this.storeText = exportParams();
            if (this.storeBox != null) {
                this.storeBox.setValue(this.storeText);
            }
            Minecraft.getInstance().keyboardHandler.setClipboard(this.storeText);
        }).bounds(contentLeft() + (bw + 3) * 2, y, bw, 18).build());
        this.addRenderableWidget(Button.builder(Component.literal("粘贴"), b -> {
            String text = Minecraft.getInstance().keyboardHandler.getClipboard();
            this.storeText = text;
            if (this.storeBox != null) {
                this.storeBox.setValue(text);
            }
        }).bounds(contentLeft() + (bw + 3) * 3, y, bw, 18).build());
        y += 24;

        line(contentLeft(), y, "脉冲 = 触发一次；循环+保持开启 = 一直动。别混用。");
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
        if (this.tab == TAB_LIB) {
            // 库页只有一条指令，不用 batch 打包；坐标是相对的，粘进命令方块就按方块自己算
            return "particlexs run @p " + composeLib(this.libRelativePoint(false));
        }
        return wrapBatch("particlexs run @p ", batchParts(true));
    }

    /**
     * 子命令条数到顶的警告。
     *
     * <p>为什么值得单独一条：{@code batch} 的参数个数在指令树里是写死的（{@link ParticleLabCommand#BATCH_MAX}），
     * 超出的那几条**在解析阶段**就被拒，而它前面那些照常执行 —— 于是表现为「聊天栏报一句
     * 错误的命令参数，但粒子确实铺出来了，只是少了几样」。不提醒的话没人会往"条数"上想。
     */
    private void warnIfTooMany(List<String> parts) {
        if (parts.size() > ParticleLabCommand.BATCH_MAX) {
            ClientMessages.warn("这一批子命令有 " + parts.size() + " 条，超过 batch 上限 "
                    + ParticleLabCommand.BATCH_MAX + "，最后 "
                    + (parts.size() - ParticleLabCommand.BATCH_MAX) + " 条会被丢掉。");
        }
    }

    /**
     * 常驻版：同一个租约名（用面板的组名）每 tick 只续期，内容没变就不重铺。
     *
     * <p>两点与 {@link #batchCommand()} 不同：
     * <ul>
     *   <li>不带 {@code group} —— 客户端会给租约单独一个 {@code lease-<名字>} 组，
     *       里面再写 group 会把这批粒子挪到别的组，超时就清不掉了；</li>
     *   <li>选择器是 {@code @a[distance=..64]} 而不是 {@code @p} —— 常驻效果是给「一片区域」
     *       看的，只发给最近的人会在人多时闪；而范围一卡，走远的人自然收不到、超时消失。</li>
     * </ul>
     */
    /**
     * 老通道命令写进方块时用的坐标：方块中心 + 顶面往上抬「离地」。
     *
     * <p>和自研引擎的 origin 对齐（方块上方 1 格），这样同一块方块换引擎时位置不跳。
     */
    private String blockOldPoint() {
        Vec3 o = this.blockOrigin();
        return trim(o.x) + " " + trim(o.y + this.oldPosY) + " " + trim(o.z);
    }

    private String leaseCommand() {
        return wrapBatch("particlexs keep @a[distance=..64] " + leaseName() + " ", batchParts(false));
    }

    /**
     * 这个方块自己要执行的那条指令：{@code particlex engine batch "..." "..."}。
     *
     * <p>不带 {@code particlexs run/keep} 前缀 —— 方块不是命令方块，它自己经
     * {@code LeasePayload} 把内容发给客户端，客户端按租约执行。
     */
    private String blockCommand() {
        return wrapBatch("", batchParts(true));
    }

    /**
     * 把当前参数写回右键的那个方块。参数存在服务端，所以必须过一次 C2S。
     *
     * <p>返回回显文字而不是自己发消息：「点按钮」和「敲指令」两条路都要能用同一份逻辑，
     * 而指令那条路要的是字符串（无头环境靠它验收）。
     *
     * <p>从「轨迹」「库」两页写进去是 ColorBlock 方块，从别的页写进去是自研引擎方块。
     * 判的是「当前页属于哪套引擎」({@link #onOldEngine()})，不看方块原来装的是哪套 ——
     * 界面按引擎分了组，写进去的自然跟着当前页走；同一次操作里不会再让你选一遍引擎。
     */
    private String applyToBlock() {
        if (this.boundPos == null) {
            return "这个面板不是从生成器打开的：先放一个粒子生成器，右键它再调。";
        }
        boolean old = this.onOldEngine();
        return this.writeBlock(this.blockCommandFor(old), old);
    }

    /** 这套引擎写进方块用的那条指令。两条引擎的坐标都是显式的，理由见 {@link #composeOld(String)}。 */
    private String blockCommandFor(boolean old) {
        if (this.tab == TAB_LIB) {
            // 库页的指令与轨迹页不是一回事：形状、参数、坐标都在库页这边拼
            return this.composeLib(this.blockLibPoint());
        }
        return old ? this.composeOld(this.blockOldPoint()) : this.blockCommand();
    }

    /**
     * 把一条指令连同面板参数写回绑定的方块。指令属于哪套引擎，这块方块之后就是哪套引擎的。
     *
     * <p>换引擎时租约会整组重铺，两套引擎在租约组里的旧粒子都会先清掉（见 {@code LeaseRegistry.keep}），
     * 所以不会出现「老的还在、新的叠上来」。
     *
     * @return 回显文字，由调用方决定说不说
     */
    private String writeBlock(String cmd, boolean old) {
        String panel = this.exportParams();
        int engine = old ? 1 : 0;
        // 服务端的回包到过（blockSynced）才知道这块方块原来是什么引擎；没到过就不下「换了」的结论
        boolean switched = this.blockSynced && this.boundEngine != engine;
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
                new com.isgk.pc.network.SetBlockParamsPayload(this.boundPos, panel, cmd, engine));
        this.blockPanel = panel;
        this.sentPanels.add(panel);
        while (this.sentPanels.size() > SENT_MEMORY) {
            java.util.Iterator<String> it = this.sentPanels.iterator();
            it.next();
            it.remove();
        }
        this.dirtySince = 0L;
        this.boundEngine = engine;
        this.boundCommand = cmd;
        this.syncedParams = this.paramSignature();
        this.storeText = cmd;
        if (this.storeBox != null) {
            this.storeBox.setValue(cmd);
        }
        String name = old ? "ColorBlock 引擎" : "自研引擎";
        String at = this.boundPos.getX() + " " + this.boundPos.getY() + " " + this.boundPos.getZ();
        if (switched) {
            return "已把方块 " + at + " 换成" + name + "并写回（" + cmd.length() + " 字符），1 秒后生效。";
        }
        return "已写回方块 " + at + "（" + name + "，" + cmd.length() + " 字符），1 秒后生效。";
    }

    /**
     * 从粒子生成器方块打开面板。
     *
     * <p>与 {@code /particlex panel} 打开的是同一个界面，差别只有一处：{@link #boundPos}
     * 有值，于是「应用」知道该写回哪一块，原点也钉在方块上。
     */
    public static void openAt(net.minecraft.core.BlockPos pos) {
        Minecraft mc = Minecraft.getInstance();
        EditorScreen screen = new EditorScreen();
        screen.boundPos = pos;
        screen.blockSynced = false;
        // 组名跟着方块走：一个方块一个组，拆掉的那块下次超时清的是它自己那组。
        screen.group = com.isgk.pc.block.ParticleBlockEntity.groupFor(pos);
        // 问一次服务端。方块实体是服务端存档，客户端这份默认不同步；回包到了会覆盖，
        // 到之前先按缓存画 —— 这一步失败（离线/没装模组的服务器）不该挡住开界面。
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
                new com.isgk.pc.network.BlockQueryPayload(pos));
        mc.setScreen(screen);
    }

    /**
     * 服务端把方块参数送回来了。
     *
     * <p>两件事：①更新缓存，下次打开同一块直接拿；②如果正开着这块的面板，把滑杆拨过去。
     * 判断「是不是自己刚发出去那份」很重要 —— 自己写、服务端回声、再灌回界面，
     * 会在拖滑杆时来回打架。
     */
    public static void acceptBlockParams(net.minecraft.core.BlockPos pos, String panel, String command, int engine) {
        if (pos == null) {
            return;
        }
        String line = panel == null ? "" : panel;
        BLOCK_PANEL.put(pos.asLong(), line);
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen screen)) {
            return;
        }
        if (screen.boundPos == null || !screen.boundPos.equals(pos)) {
            return;
        }
        screen.boundCommand = command == null ? "" : command;
        boolean firstSync = !screen.blockSynced;
        screen.blockSynced = true;
        screen.boundEngine = engine == 1 ? 1 : 0;
        // 从老通道方块打开：直接落在「轨迹」页。否则用户对着一整页自研引擎的控件，
        // 找不到那个能把内容写回这一块方块的出口。
        if (firstSync && screen.boundEngine == 1 && screen.tab == TAB_SHAPE) {
            screen.switchTab(TAB_TRACK);
        }
        // 方块里那份就是我刚写出去的：不用再导一遍，否则拖滑杆时会被自己的回声打断
        if (screen.blockPanel.equals(line)) {
            return;
        }
        // 更早那几次写出去的旧回声（到达顺序不定）：也是自己写的，不能当成「别人改了」
        if (screen.sentPanels.contains(line)) {
            return;
        }
        screen.blockPanel = line;
        screen.importParams(line);
        // 组名以坐标为准，不让存档里那份旧组名把它盖掉
        screen.group = com.isgk.pc.block.ParticleBlockEntity.groupFor(pos);
        // 基准跟着「导进来的这套状态」走，不是跟着参数行走 —— 见 paramSignature()
        screen.syncedParams = screen.paramSignature();
        screen.dirtySince = 0L;
        screen.rebuildWidgets();
    }

    /**
     * 第一次 {@code init()} 时把参数还原回来。
     *
     * <p>两条路：绑了方块就从方块（缓存）还原 —— 方块被拆掉，这份就跟着没了，正是要的；
     * 没绑就从 {@code panel-last.txt} 还原，重开游戏都还在。
     */
    private void restoreParamsOnce() {
        if (this.paramsRestored) {
            return;
        }
        this.paramsRestored = true;
        if (this.boundPos != null) {
            // 库页先清空再读方块那份：全局记忆（上一块方块、甚至上一次开游戏留下的）
            // 不能混进来，否则用户看到的就是「打开第二块方块，库页还是第一块的数值」。
            this.libIndex = 0;
            this.libNums.clear();
            this.libStrs.clear();
            this.group = com.isgk.pc.block.ParticleBlockEntity.groupFor(this.boundPos);
            String cached = BLOCK_PANEL.get(this.boundPos.asLong());
            if (cached != null && !cached.isEmpty()) {
                this.importParams(cached);
                this.group = com.isgk.pc.block.ParticleBlockEntity.groupFor(this.boundPos);
                this.blockPanel = cached;
            }
        } else {
            // 没绑方块：库页用全局记忆（这一份面板没有归属，跟着会话走）
            this.restoreLibState();
            String saved = lastPanel != null ? lastPanel : PresetStore.lastPanel();
            lastPanel = saved;
            if (saved != null && !saved.isEmpty()) {
                this.importParams(saved);
            }
        }
        this.syncedParams = this.paramSignature();
        this.dirtySince = 0L;
    }

    /**
     * 每 tick 看一眼参数变没变，稳定 {@link #SYNC_DELAY_MS} 之后同步一次。
     *
     * <p>为什么用轮询而不是让每条滑杆自己回调：面板上几十个控件、四种不同类型的回调
     * （滑杆/开关/芯片/输入框），每个都挂钩子就是几十处容易漏的地方；而「读一遍当前状态
     * 比一比」只有一处，新加控件不需要再记着去挂。
     */
    @Override
    public void tick() {
        super.tick();
        this.syncParams();
        // 媒体目录可能被外部改动（img2cloud 写完、用户丢文件进目录），面板要自己长出来
        this.syncMediaScan();
    }

    /**
     * 当前状态的签名：判断「用户改没改过」只认这一份。
     *
     * <p>哪一页就盯哪一套 —— 老通道页（轨迹/库）改的是指令，自研引擎页改的是参数行。
     * 基准（{@link #syncedParams}）也必须用同一个函数算，否则两边永远不相等：
     * 曾经基准是参数行、现状是指令，于是「打开面板没动任何东西」被判成改过，
     * 400ms 后整份覆盖方块（连空方块都被写成默认的 ring 400 颗）。
     *
     * <p>没绑方块时没有写回目标，签名只用来判断「改过没有」：用不带坐标的那份，别去读 boundPos。
     */
    private String paramSignature() {
        if (this.onOldEngine()) {
            return "sq|" + (this.boundPos != null ? this.blockCommandFor(true) : this.composeOld());
        }
        return this.exportParams();
    }

    private void syncParams() {
        // 回包还没到：方块里是什么都不知道，这时写回等于拿默认值把人家覆盖掉。
        // 回包到了 acceptBlockParams() 会把基准对齐，之后才算「用户改过」。
        if (this.boundPos != null && !this.blockSynced) {
            return;
        }
        String now = this.paramSignature();
        if (!now.equals(this.syncedParams)) {
            this.syncedParams = now;
            this.dirtySince = System.currentTimeMillis();
            return;
        }
        if (this.dirtySince == 0L) {
            return;
        }
        if (System.currentTimeMillis() - this.dirtySince < SYNC_DELAY_MS) {
            return;
        }
        this.dirtySince = 0L;
        this.flushParams(now);
    }

    /**
     * 真正落库：绑了方块走 C2S，没绑就写本地文件。
     *
     * <p>绑了方块时，指令和引擎种类按{@link #onOldEngine()} 定 —— 在哪一页改参数，方块就跟着换成哪套引擎。
     * 以前只给自研引擎写，绑着 ColorBlock 方块时直接早退：于是从那块方块打开面板、切到造型页拖滑杆，
     * 预览换了形状，方块纹丝不动，两边看起来像「各改各的」。
     *
     * <p>ColorBlock 这边每拖一下滑杆重发一次也不会越叠越多：方块走的是租约，指令一变整组先清再重铺。
     */
    private void flushParams(String params) {
        if (this.boundPos == null) {
            // 落盘的永远是自研引擎那一行：老通道的指令带坐标，换地方就过期，存了也没法回放
            this.lastPanel = this.exportParams();
            PresetStore.saveLastPanel(this.lastPanel);
            return;
        }
        boolean old = this.onOldEngine();
        int before = this.boundEngine;
        String message = this.writeBlock(this.blockCommandFor(old), old);
        // 自动写回平时不说话；换引擎例外 —— 方块上的效果会整个变样，不说一声没人知道为什么
        if (this.blockSynced && before != this.boundEngine) {
            ClientMessages.info(message);
        }
    }

    /**
     * 关面板时补一次同步。
     *
     * <p>最后 400ms 里改的东西还没到防抖点就被关掉了 —— 不在这里补，用户会看到
     * 「刚拖的那一下没了」。绑方块时只在真变过才写，避免「打开看一眼就关」也往方块里写一份。
     */
    @Override
    public void removed() {
        // 记住停在哪一页，下次开面板直接回到同一页
        saveUiState();
        // 最后那一下输入还没按回车就被关掉了 —— 不先提交，关面板这一步会把它丢掉
        this.commitEdits();
        String now = this.paramSignature();
        boolean changed = this.dirtySince != 0L || !now.equals(this.syncedParams);
        this.syncedParams = now;
        this.dirtySince = 0L;
        if (this.boundPos != null) {
            if (changed) {
                this.flushParams(now);
            }
        } else {
            this.flushParams(now);
        }
        // 未绑定的面板没有方块接管这些预览粒子：关掉就该收走，否则它们一直转在世界上没人清。
        // 绑了方块的不能清 —— 那些粒子归方块，方块拆掉或租约超时时自己收。
        if (this.boundPos == null) {
            clearPreviewGroups();
        }
        super.removed();
    }

    /**
     * 这条面板的租约名。
     *
     * <p>绑了方块就用方块的坐标名，不再用 {@link #group} —— 组名已经变成
     * {@code lease-blk...}，再拿它当租约名会拼成 {@code lease-lease-blk...}，
     * 超时清理就清不到真正的组。
     */
    private String leaseName() {
        if (this.boundPos != null) {
            return com.isgk.pc.block.ParticleBlockEntity.leaseIdFor(this.boundPos);
        }
        return this.group;
    }

    private String wrapBatch(String head, List<String> parts) {
        this.warnIfTooMany(parts);
        StringBuilder sb = new StringBuilder(head).append("particlex engine batch");
        for (String part : parts) {
            sb.append(" \"").append(part).append('\"');
        }
        return sb.toString();
    }

    private List<String> batchParts(boolean includeGroup) {
        List<String> parts = new ArrayList<>();
        Minecraft mc = this.minecraft;
        // 原点优先用引擎记着的那个（面板上「原点=准星方块」钉的），否则才退回玩家位置。
        // 命令方块在墙上、人站在两步之外时，按玩家算出来的中心永远不是方块那儿。
        // 从生成器方块进来时，原点就是那个方块 —— 参数存在方块上，效果也该长在方块那儿。
        // 面板上的「偏移 X/Y/Z」也加在这里：写进方块的指令与屏幕上铺出来的必须是同一个点，
        // 否则调好的位置一存进方块就差了那几格。
        if (this.boundPos != null) {
            Vec3 o = this.blockOrigin().add(this.spawnOffX, this.spawnOffY, this.spawnOffZ);
            parts.add("origin " + trim(o.x) + " " + trim(o.y) + " " + trim(o.z));
        } else {
            Vec3 fixed = ParticleLabCommand.originNow();
            if (fixed != null) {
                Vec3 o = fixed.add(this.spawnOffX, this.spawnOffY, this.spawnOffZ);
                parts.add("origin " + trim(o.x) + " " + trim(o.y) + " " + trim(o.z));
            } else if (mc != null && mc.player != null) {
                BlockPos p = mc.player.blockPosition();
                parts.add("origin " + trim(p.getX() + this.spawnOffX) + " "
                        + trim(p.getY() + this.spawnOffY) + " "
                        + trim(p.getZ() + this.spawnOffZ));
            }
        }

        // 组名放在 batch 最前面：命令方块那边的「当前组」是玩家自己上一次设的，
        // 不写死的话这套参数会落进别人的组，也会被别人的 clear 冲掉。
        if (includeGroup) {
            parts.add("group " + this.group);
        }
        // 铺之前先清自己的组。脉冲方块被反复触发、或循环方块里误放了「脉冲」那条时，
        // 不清就是一批批往上叠（实测 400 颗约 40 层，直到上限 16384），
        // 表现是「同样的形状一层层压上去」。keep 这条走 includeGroup=false，
        // 执行前 EngineParticles 的当前组已被 lease-<id> 接管，clear 清的同样是租约组。
        parts.add("clear");
        // 力场必须排在铺点之前。create() 让新粒子继承默认值，排在后面就只能打到「已经在场」的粒子；
        // 而 batch 里刚铺的那批还躺在待加队列里（粒子组是惰性构造的），apply 一颗都碰不到 ——
        // 表现就是「导出的力场看起来完全没生效」。
        double forceGravity = this.params.gravity;
        if (Math.abs(forceGravity) > 1e-6) {
            parts.add("gravity " + trim(forceGravity));
        }
        double forceDrag = this.params.drag;
        if (Math.abs(forceDrag - 1.0) > 1e-6) {
            parts.add("drag " + trim(forceDrag));
        }
        double forceWave = this.params.waveAccel;
        if (Math.abs(forceWave) > 1e-6) {
            parts.add("wave " + trim(forceWave) + " " + trim(this.params.waveSpeed));
        }
        double forceVortex = this.params.vortexStrength;
        if (Math.abs(forceVortex) > 1e-6) {
            parts.add("vortex " + trim(forceVortex) + " " + trim(this.params.vortexRadius));
        }
        double forceAttract = this.params.attract;
        if (Math.abs(forceAttract) > 1e-6) {
            // 指令层的 attract 在有 origin 时吸向那个固定点，也就等于形状中心
            parts.add("attract " + trim(forceAttract)
                    + (this.params.capture > 0.0 ? " " + trim(this.params.capture) : ""));
        }
        float breathe = this.params.breathe;
        if (breathe > 0.0f) {
            parts.add("breathe " + Math.round(breathe * 100.0f));
        }
        float pulse = this.params.pulse;
        if (pulse > 0.0f) {
            parts.add("pulse " + Math.round(pulse * 100.0f) + " "
                    + Math.round(this.params.pulseSpeed * 100.0f));
        }
        double spin = this.params.spin;
        if (Math.abs(spin) > 1e-6) {
            parts.add("spin " + Math.round(spin));
        }
        if (this.params.axisX != 0.0 || this.params.axisY != 1.0 || this.params.axisZ != 0.0) {
            parts.add("axis " + trim(this.params.axisX)
                    + " " + trim(this.params.axisY)
                    + " " + trim(this.params.axisZ));
        }
        if (Math.abs(EngineParticles.rot4dSpeedMul() - 1.0) > 1e-6) {
            parts.add("rot4d " + Math.round(EngineParticles.rot4dSpeedMul() * 100.0));
        }
        // 朝向也是「只对之后生成的生效」，必须排在铺点之前 —— 和 range 同一条理由。
        // 表达式本身也要带走：它是这一组的状态，新粒子在 create() 里继承，
        // 所以必须排在铺点之前（与 range/orient 同一条理由）。
        String exprSource = this.params.expression;
        if (exprSource != null && !exprSource.isEmpty() && !"(无)".equals(exprSource)) {
            parts.add("expr " + trim(this.params.expressionStep) + " " + exprSource);
        }
        if (this.params.expressionMode != 0) {
            // 模式要在铺点之前定下来：新生成的粒子在构造时继承它
            parts.add("expr mode " + (this.params.expressionMode == 2 ? "world" : "offset"));
        }
        if (this.params.orientFixed) {
            parts.add("orient " + trim(this.params.orientX) + " " + trim(this.params.orientY)
                    + " " + trim(this.params.orientZ));
        }
        // 生命周期同样要一起带走，否则面板上设了「6 秒后消失」，
        // 送进命令方块的那批粒子却是永生的。
        int lifeTicks = this.params.lifeTicks;
        if (lifeTicks > 0) {
            parts.add("life " + lifeTicks + " " + Math.round(lifeTicks * 0.10f)
                    + " " + Math.round(lifeTicks * 0.20f) + " 0.35");
        }
        parts.add("lum " + Math.round(this.params.luminance * 100.0f));
        if (Math.abs(this.params.hue) > 1e-6 || Math.abs(this.params.sat - 1.0f) > 1e-6) {
            parts.add("color " + trim(this.params.hue) + " " + trim(this.params.sat * 100.0));
        }

        // 显示距离也是"只对之后生成的生效"的一条，必须排在铺点之前：
        // 排后面的话，batch 里刚铺的那批还在待加队列里，一条都碰不到。
        double rangeNear = this.params.rangeNear;
        double rangeFar = this.params.rangeFar;
        if (rangeFar > 0.0) {
            parts.add("range " + trim(rangeNear) + " " + trim(rangeFar));
        }

        String shape = SHAPES[this.shapeIndex];
        // 半径与「每颗大小」在指令里是两个东西了：radius 钉半径，形状行的 size 只管粒子大小。
        // 以前只有一个 size 同时管两件事，写进方块时只能按「半径优先」反解，于是方块跑出来的
        // 每颗都比面板预览小（400 颗时 4.3 倍），看起来就是"重铺后大小变了"。
        parts.add("radius " + trim(this.radius));
        if ("butterfly".equals(shape)) {
            // 蝴蝶不吃「颗数」这个参数：它的两条参数是「只数」和「飞区半尺寸」。
            // 面板那边的 count 是颗粒数（球壳是 400 颗），换算成只数才不会把 400 当成飞区。
            // 大小同样要换算：面板滑杆的 1.5 是给大形状定的，直接喂给蝴蝶会宽到糊成光棒。
            parts.add("butterflies " + ButterflySpawn.flocksFor(this.count)
                    + " " + trim(this.radius) + " " + trim(ButterflySpawn.panelSize(this.sizeScale)));
        } else {
            String head = "prim".equals(shape) ? "prim " + PRIMS[this.primIndex] : shape;
            parts.add(head + " " + this.count + " " + trim(this.sizeScale));
        }

        return parts;
    }

    // ================================================================ 参数序列化（紧凑 键=值）

    /**
     * 库页状态压成一行：{@code 形状id.键:值}，用 {@code |} 分隔。
     *
     * <p>为什么必须进参数行：库页的数值原来是全局静态的（落盘 {@code particle-lab-ui.json}），
     * 打开第二块方块时显示的是上一块那套 —— 用户看到的就是「打开就是别人设好的参数」。
     * 库页也属于「这块方块长什么样」，得跟方块走。
     *
     * <p>用 {@code |} 与 {@code :} 而不是逗号：值里有十六进制颜色 {@code #7fd0ff}、
     * 键里有 {@code .}，都不冲突；外层参数行按 {@code ;} 切，这两层不会互相切碎。
     */
    private static String joinLib(java.util.Map<String, ?> map) {
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String, ?> e : new java.util.TreeMap<>(map).entrySet()) {
            if (sb.length() > 0) {
                sb.append('|');
            }
            sb.append(e.getKey()).append(':').append(e.getValue());
        }
        return sb.toString();
    }

    /** 反向：{@link #joinLib} 那行拆回 map。坏片段跳过，不让一处笔误废掉整行。 */
    private static void splitLib(String text, java.util.Map<String, Double> nums,
                                 java.util.Map<String, String> strs) {
        if (text == null || text.isEmpty()) {
            return;
        }
        for (String piece : text.split("\\|")) {
            int colon = piece.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String key = piece.substring(0, colon).trim();
            String value = piece.substring(colon + 1).trim();
            if (key.isEmpty()) {
                continue;
            }
            try {
                nums.put(key, Double.parseDouble(value));
            } catch (NumberFormatException notANumber) {
                strs.put(key, value);
            }
        }
    }

    /**
     * 导出成一整行 {@code 键=值}：面板自己的参数，加两套引擎各自的表单状态。
     *
     * <p>渲染外观（尺寸倍率 / 透明 / 白度 / 像素上限 / 距离衰减 / 拖影 / 贴图）和四维转速不在这里 ——
     * 它们是全世界的设置，放进参数行的话，重开面板、读预设都会顺手改掉全世界的样子。
     */
    private String exportParams() {
        EngineParams p = this.params;
        return String.join(";",
                "shape=" + SHAPES[this.shapeIndex],
                "prim=" + PRIMS[this.primIndex],
                "count=" + this.count,
                "offx=" + trim(this.spawnOffX),
                "offy=" + trim(this.spawnOffY),
                "offz=" + trim(this.spawnOffZ),
                "radius=" + trim(this.radius),
                "psize=" + trim(this.sizeScale),
                "mode=" + this.modeIndex,
                "light=" + this.lightIndex,
                "breathe=" + trim(p.breathe),
                "pulse=" + trim(p.pulse),
                "pspeed=" + trim(p.pulseSpeed),
                "spin=" + trim(p.spin),
                "lum=" + trim(p.luminance),
                "hue=" + trim(p.hue),
                "sat=" + trim(p.sat),
                "group=" + this.group,
                "axis=" + trim(p.axisX) + "," + trim(p.axisY) + "," + trim(p.axisZ),
                "exprmode=" + p.expressionMode,
                // 表达式天生带分号和等号，和下面老通道的表达式一样要转义
                "expr=" + esc(p.expression),
                "exprstep=" + trim(p.expressionStep),
                "orient=" + (p.orientFixed
                        ? trim(p.orientX) + "," + trim(p.orientY) + "," + trim(p.orientZ)
                        : "0,0,0"),
                "input=" + (this.customInput ? 1 : 0),
                "life=" + trim(this.lifeSeconds()),
                // 老通道表单：值里的 ; , = 都要转义，表达式天生带分号
                "oldmode=" + this.oldFamily,
                "oldmedia=" + this.oldMedia,
                "oldrgba=" + (this.oldRgba ? 1 : 0),
                "oldparticle=" + this.oldParticle,
                "oldstep=" + trim(this.oldStep),
                "oldbegin=" + trim(this.oldBegin),
                "oldend=" + trim(this.oldEnd),
                "oldage=" + trim(this.oldAge),
                "oldscaling=" + trim(this.oldScaling),
                "olddpb=" + trim(this.oldDpb),
                "oldy=" + trim(this.oldPosY),
                "oldexpr=" + esc(this.oldExpr),
                "oldcontent=" + esc(this.oldContent),
                "oldcmd=" + esc(this.oldText),
                // 媒体页（自研引擎铺图 / 铺字 / 视频）的表单状态，跟着面板一起存取
                "mediakind=" + this.mediaKind,
                "mediaarg=" + esc(this.mediaArg == null ? "" : this.mediaArg),
                "mediascale=" + trim(this.mediaScaling),
                "mediadpb=" + trim(this.mediaDpb),
                "gravity=" + trim(p.gravity),
                "drag=" + trim(p.drag),
                "wave=" + trim(p.waveAccel),
                "wspeed=" + trim(p.waveSpeed),
                "vortex=" + trim(p.vortexStrength),
                "vradius=" + trim(p.vortexRadius),
                "attract=" + trim(p.attract),
                "capture=" + trim(p.capture),
                "range=" + trim(p.rangeNear),
                "rangefar=" + trim(p.rangeFar),
                // 库页状态：不写进去的话，它只活在全局静态表里，打开第二块方块看到的是上一块的
                "libidx=" + this.libIndex,
                "libnum=" + joinLib(this.libNums),
                "libstr=" + joinLib(this.libStrs));
    }

    /**
     * 从 {@code 键=值} 恢复。只填面板自己的字段，不碰引擎。
     *
     * <p>以前这里逐项调引擎的 {@code apply*}：每读一次参数行，力场、自转、显示距离就被写进
     * 世界共用的默认值，引力那一项还要去算中心、顺手把玩家的俯仰角拉平。
     * 重开面板、读预设，不该动世界上的任何东西；参数要落到粒子上，等用户拖滑杆或点「铺」。
     *
     * <p>认不出的键直接忽略、坏数字跳过 —— 这行字是要在人之间传的，两个人装的版本不一样时
     * 多一个键是很正常的事，不该整行作废。旧参数行里的渲染外观和四维转速也是这样被忽略的。
     */
    private void importParams(String line) {
        if (line == null) {
            return;
        }
        EngineParams p = this.params;
        // 只按分号与换行切：axis/orient 的值本身就是 "x,y,z"，按逗号切会把它们切碎
        // （切碎后 length 不足 3，整条被静默忽略 —— 现象就是「点了 X 轴、跟视线，重开面板回默认」）。
        // 表达式里的逗号由 esc() 写成 \\c，不会到这里再被切开。
        for (String piece : line.split("[;\\n]")) {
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
                    // group 是字符串键，抢在所有 Double.parseDouble 之前处理，
                    // 否则 "panel" 会走到 NumberFormatException 分支被静默丢掉
                    case "group" -> this.group = value.isEmpty() ? "panel" : value;
                    // 量程外的数一律夹回来：滑杆的 normalize 只夹显示，字段留着原值的话
                    // 铺出来用的是那个值（实测出现过 radius=0.0375 —— 面板显示 2.0 格、实际看不见）
                    case "count" -> this.count = (int) Math.round(clamp(Double.parseDouble(value), 20, 20000));
                    case "offx" -> this.spawnOffX = clamp(Double.parseDouble(value), -128, 128);
                    case "offy" -> this.spawnOffY = clamp(Double.parseDouble(value), -128, 128);
                    case "offz" -> this.spawnOffZ = clamp(Double.parseDouble(value), -128, 128);
                    case "size", "psize" -> this.sizeScale = clamp(Double.parseDouble(value), 0.05, 12.0);
                    case "radius" -> this.radius = clamp(Double.parseDouble(value), 2.0, 60.0);
                    case "mode" -> this.modeIndex = (int) Math.round(Double.parseDouble(value));
                    case "light" -> this.lightIndex = (int) Math.round(Double.parseDouble(value));
                    case "breathe" -> p.breathe = (float) Double.parseDouble(value);
                    case "pulse" -> p.pulse = (float) Double.parseDouble(value);
                    case "pspeed" -> p.pulseSpeed = (float) Double.parseDouble(value);
                    case "spin" -> p.spin = Double.parseDouble(value);
                    case "exprmode" -> p.expressionMode =
                            (int) Math.round(Double.parseDouble(value));
                    case "expr" -> {
                        // 参数行是人手可以改的：写错的表达式不收，保留原来那条
                        String source = unesc(value);
                        if (source.isEmpty() || EngineDefaults.compiles(source)) {
                            p.expression = source;
                        }
                    }
                    case "exprstep" -> p.expressionStep = Double.parseDouble(value);
                    case "orient" -> {
                        String[] xyz = value.split(",");
                        if (xyz.length == 3) {
                            double ox = Double.parseDouble(xyz[0].trim());
                            double oy = Double.parseDouble(xyz[1].trim());
                            double oz = Double.parseDouble(xyz[2].trim());
                            p.orientFixed = Math.abs(ox) + Math.abs(oy) + Math.abs(oz) > 1.0e-9;
                            p.orientX = ox;
                            p.orientY = oy;
                            p.orientZ = p.orientFixed ? oz : 1.0;
                        }
                    }
                    case "axis" -> {
                        String[] xyz = value.split(",");
                        if (xyz.length == 3) {
                            p.axisX = Double.parseDouble(xyz[0].trim());
                            p.axisY = Double.parseDouble(xyz[1].trim());
                            p.axisZ = Double.parseDouble(xyz[2].trim());
                        }
                    }
                    case "input" -> this.customInput = Double.parseDouble(value) > 0.5;
                    case "life" -> this.applyLifeSeconds(Double.parseDouble(value));
                    case "oldmode" -> this.oldFamily = (int) Math.round(Double.parseDouble(value));
                    case "oldmedia" -> this.oldMedia = (int) Math.round(Double.parseDouble(value));
                    case "oldrgba" -> this.oldRgba = Double.parseDouble(value) > 0.5;
                    case "oldparticle" -> this.oldParticle = (int) Math.round(Double.parseDouble(value));
                    case "oldstep" -> this.oldStep = Double.parseDouble(value);
                    case "oldbegin" -> this.oldBegin = Double.parseDouble(value);
                    case "oldend" -> this.oldEnd = Double.parseDouble(value);
                    case "oldage" -> this.oldAge = Double.parseDouble(value);
                    case "oldscaling" -> this.oldScaling = Double.parseDouble(value);
                    case "olddpb" -> this.oldDpb = Double.parseDouble(value);
                    case "oldy" -> this.oldPosY = Double.parseDouble(value);
                    case "oldexpr" -> this.oldExpr = unesc(value);
                    case "oldcontent" -> this.oldContent = unesc(value);
                    case "oldcmd" -> this.oldText = unesc(value);
                    case "mediakind" -> this.mediaKind = (int) Math.round(Double.parseDouble(value));
                    case "mediaarg" -> this.mediaArg = unesc(value);
                    case "mediascale" -> this.mediaScaling = Double.parseDouble(value);
                    case "mediadpb" -> this.mediaDpb = Double.parseDouble(value);
                    case "lum" -> p.luminance = (float) Double.parseDouble(value);
                    case "hue" -> p.hue = (float) Double.parseDouble(value);
                    case "sat" -> p.sat = (float) Double.parseDouble(value);
                    // sizeMul / alpha / whiten / maxpx / atten / trail / sprite：旧参数行里的渲染外观，
                    // 是全世界的设置，不跟着一份参数走 —— 落到 default 被忽略
                    case "gravity" -> p.gravity = Double.parseDouble(value);
                    case "drag" -> p.drag = Double.parseDouble(value);
                    case "wave" -> p.waveAccel = Double.parseDouble(value);
                    case "wspeed" -> p.waveSpeed = Double.parseDouble(value);
                    case "vortex" -> p.vortexStrength = Double.parseDouble(value);
                    case "vradius" -> p.vortexRadius = Double.parseDouble(value);
                    case "attract" -> p.attract = Double.parseDouble(value);
                    case "capture" -> p.capture = Double.parseDouble(value);
                    case "range" -> p.rangeNear = Double.parseDouble(value);
                    case "rangefar" -> p.rangeFar = Double.parseDouble(value);
                    // 库页状态：整行替换而不是合并 —— 方块里没有的键就该回默认，
                    // 合并的话上一块留下的数值会一直漂在这块方块上。
                    case "libidx" -> this.libIndex = clampIndex(
                            (int) Math.round(Double.parseDouble(value)), ParameterShapes.COUNT);
                    case "libnum" -> {
                        this.libNums.clear();
                        splitLib(value, this.libNums, this.libStrs);
                    }
                    case "libstr" -> {
                        this.libStrs.clear();
                        splitLib(value, this.libNums, this.libStrs);
                    }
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

    // ================================================================ 两套引擎各管各的

    /** 未绑定时老通道（ColorBlock 引擎）的预览组。自研那套的预览组是 {@link #group}，默认 {@code panel}。 */
    private static final String OLD_PREVIEW_GROUP = "panel-cb";

    /**
     * 当前页属于哪套引擎：库、轨迹两页是老通道，其余是自研引擎。
     * 方块写回哪套、清空清哪套，都看这里。
     */
    private boolean onOldEngine() {
        return this.tab == TAB_TRACK || this.tab == TAB_LIB;
    }

    /**
     * 老通道这一侧的组。绑了方块就是那块方块的租约组 —— 两套引擎共用它，
     * 方块换引擎时租约整组重铺，不会留下一批旧引擎的粒子。
     */
    private String oldGroup() {
        return this.boundPos != null ? this.group : OLD_PREVIEW_GROUP;
    }

    /**
     * 把面板参数推给自研引擎：预览组里在场的粒子立刻变，之后铺的也按这一份来。
     *
     * <p>整个过程在默认值作用域里：出来时世界的默认值原样还回去，别的生成器、聊天指令
     * 都看不到这次改动。以前滑杆是直接写引擎默认值的，于是关掉面板重开、换一份预设，
     * 改的都是同一个世界变量。
     */
    /**
     * 面板开着时被 {@code /particlex engine recipe …} 改了引擎默认值：把那份抄回面板。
     *
     * <p>没有面板就什么都不做 —— 配方在聊天栏里直接敲的时候，本来也没有滑杆要同步。
     */
    public static void adoptEngineDefaults() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof EditorScreen screen) {
            screen.pullEngineDefaults();
        }
    }

    /** 抄回之后重建控件，让滑杆的初值就是新值（滑杆只在建的时候读一次字段）。 */
    private void pullEngineDefaults() {
        EngineDefaults.pull(this.params);
        this.rebuildWidgets();
        ClientMessages.info("面板参数已同步为这条效果的状态（滑杆显示的就是场上跑的那份）");
    }

    private void touchEngine() {
        if (this.minecraft == null || this.minecraft.level == null) {
            return;
        }
        String group = this.group;
        EngineDefaults.scope(() -> {
            EngineParticles.setCurrentGroup(group);
            EngineDefaults.push(this.params, this.previewCenter);
        });
    }

    /**
     * 清掉当前页这套引擎的预览组，另一套的粒子不动。
     *
     * <p>以前它只清自研引擎的 {@code panel} 组：在库页、轨迹页点下去，清的是别的东西，
     * 看起来就是「清空失效」。
     */
    private String clearOwnGroup() {
        boolean old = this.onOldEngine();
        String group = old ? this.oldGroup() : this.group;
        int n;
        if (old) {
            n = 0;
            for (net.minecraft.client.particle.Particle particle : ParticleRunner.getGroup(group)) {
                if (particle.isAlive()) {
                    n++;
                }
            }
            ParticleRunner.removeGroup(group, null, null);
        } else {
            n = EngineParticles.clearGroup(group);
            this.previewCenter = null;
        }
        return "已清空组 " + group + "：" + n + " 颗（"
                + (old ? "ColorBlock 引擎" : "自研引擎") + "，其他组不动）";
    }

    /**
     * 在老通道这一侧的预览组里发一条指令：先清这一组（重发不叠），把老通道的当前组设成它，发完还原。
     *
     * <p>老通道的指令不带组名时落在「当前租约组」，所以不用改指令文本。
     * 以前是裸发：粒子落进老通道当时所在的组，和别的效果混在一起，清空按钮也清不到。
     */
    private void runOldPreview(String command) {
        String group = this.oldGroup();
        String previous = ParticleRunner.activeGroup();
        ParticleRunner.removeGroup(group, null, null);
        ParticleRunner.setActiveGroup(group);
        try {
            runCommand(command);
        } finally {
            ParticleRunner.setActiveGroup(previous);
        }
    }

    // ================================================================ 生成

    /**
     * 底部的「铺 / 重铺」：**当前页干什么就干什么**。
     *
     * <p>以前库页里另有一颗「铺一份」，底部还留着这颗 —— 两颗按钮做同一件事，
     * 名字又只差一个字，很容易点错（用户反馈「容易按错，因为同时有铺和铺一次」）。
     * 现在全面板只有这一个入口：造型页重铺七种造型，库页铺当前形状。
     *
     * <p>整个过程在作用域里做：先清面板这一组并把它设为当前组，再把面板的参数记成默认值
     * （新粒子生成那一刻继承它们），最后铺。作用域出来时世界的默认值和原点原样还回去，
     * 所以重铺不会再去动别的方块、别的效果。
     */
    private void respawn() {
        if (this.tab == TAB_LIB) {
            // 库页发的是老通道指令，铺进老通道的预览组（runOldPreview 会先清这一组再发）
            runOldPreview(composeLib());
            return;
        }
        if (this.tab == TAB_TRACK) {
            // 轨迹页整个归老通道：底栏「铺 / 重铺」发的就是页面上那行指令，和「发送」按钮同一件事。
            // 以前这里会落进自研引擎那条路 —— 站在轨迹页按「铺」却出一批引擎粒子，
            // 正是「两个引擎同时出、不知道谁是谁」的那类困惑。
            runOldPreview(this.oldBox == null ? "" : this.oldBox.getValue().trim());
            return;
        }
        if (this.tab == TAB_MEDIA) {
            // 媒体页同理：这页铺的是图片/文字/视频/点云，底栏「铺」必须发这一行，
            // 否则落进造型分支，点「铺」出来一批蝴蝶 —— 看着像这一页根本没生效。
            runInOwnGroup(composeMedia());
            return;
        }
        Minecraft mc = this.minecraft;
        if (mc == null || mc.level == null) {
            return;
        }
        // 面板的半径是显式给的，不再从 sizeScale 反推 —— 那边一改，形状和每颗大小会一起变。
        double radius = this.radius;
        String shapeName = SHAPES[this.shapeIndex];
        Vec3 center;
        if (this.boundPos != null) {
            // 绑了方块：预览铺在方块上，和写进方块的指令（见 batchParts）用同一个原点。
            // 租约设的原点在它自己的作用域里已经还原了，不能再指望「上一次重铺留下的原点」。
            center = this.blockOrigin();
        } else if ("butterfly".equals(shapeName)) {
            // 蝴蝶不套球壳那套取景：它要飞在眼前，不能推到 2.5R 外再抬高半个半径 ——
            // 那样一群小虫会飘在画面上半部。取景规则与指令侧同源（ButterflySpawn.flyCenter）。
            center = ButterflySpawn.flyCenter(mc, radius);
        } else {
            center = ParticleLabCommand.panelCenter(radius);
        }
        if (center == null) {
            return;
        }
        // 偏移加在最后一步：中心怎么算的（方块 / 玩家视线）不变，只是整团挪一段。
        // 另起一个 final 局部量：下面的 lambda 要捕获它，直接改 center 会过不了编译。
        final Vec3 origin = center.add(this.spawnOffX, this.spawnOffY, this.spawnOffZ);
        String group = this.group;
        double spin = this.params.spinRadPerTick();
        EngineDefaults.scope(() -> {
            EngineParticles.setCurrentGroup(group);
            EngineParticles.clearGroup(group);
            EngineDefaults.push(this.params, origin);
            String shape = SHAPES[this.shapeIndex];
            int n = this.count;
            switch (shape) {
                case "shell" -> EngineParticles.spawnShell(mc.level, origin, radius, n,
                        this.modeIndex, this.sizeScale, this.lightIndex);
                case "ring" -> EngineParticles.spawnRing(mc.level, origin, radius, n,
                        this.modeIndex, this.sizeScale, this.lightIndex, spin);
                case "spiral" -> EngineParticles.spawnSpiral(mc.level, origin, radius, n, 3, 5,
                        this.modeIndex, this.sizeScale, this.lightIndex, spin);
                case "nebula" -> EngineParticles.spawnNebula(mc.level, origin, radius, n,
                        this.modeIndex, this.sizeScale, this.lightIndex, spin);
                case "heart" -> EngineParticles.spawnHeart(mc.level, origin, radius, n,
                        this.modeIndex, this.sizeScale, this.lightIndex, spin);
                case "star" -> EngineParticles.spawnStar(mc.level, origin, radius, n, 5,
                        this.modeIndex, this.sizeScale, this.lightIndex, spin);
                // 蝴蝶不吃「半径」那一套取景（中心不该被推到 2.5R 外再抬高半格），
                // 只借面板的半径当飞区半尺寸、颗数折算成只数。
                case "butterfly" -> ButterflySpawn.spawn(
                        ButterflySpawn.flocksFor(n), radius,
                        ButterflySpawn.panelSize(this.sizeScale));
                default -> EngineParticles.spawnPrim(mc.level, origin, radius, n, PRIMS[this.primIndex],
                        this.modeIndex, this.sizeScale, this.lightIndex);
            }
        });
        this.previewCenter = origin;
    }

    // ================================================================ 指令

    /** 执行一条玩家也能敲的命令。第三参 null = 跳过多人服确认窗（与命令方块那条路一致）。 */
    static void runCommand(String raw) {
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
            ClientCommandInternals.executeCommand(cmd);
        }
    }

    // ================================================================ 绘制

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int left = panelLeft();
        int top = panelTop();
        int bg = (this.panelAlpha << 24) | 0x101418;
        if (this.large) {
            // 三块分开画、中间那块不画 —— 空出来的就是「中间预览」：面板钉在屏幕右边，
            // 透过这条缝能直接看见粒子，不用为了看一眼先把面板关掉。
            int railRight = left + railW() + PAD * 2;
            int colX = contentLeft() - PAD / 2;
            g.fill(left, top, left + panelW(), top + 30, bg);
            g.fill(left, top + 30, railRight, top + panelH(), bg);
            g.fill(colX, top + 30, left + panelW(), top + panelH(), bg);
            // 两条竖线把缝的边界标出来，否则淡化到头时看不出面板到哪为止
            g.fill(railRight, top + 30, railRight + 1, top + panelH(), 0x40FFCC66);
            g.fill(colX, top + 30, colX + 1, top + panelH(), 0x40FFCC66);
        } else {
            g.fill(left, top, left + panelW(), top + panelH(), bg);
        }
        g.renderOutline(left, top, left + panelW(), top + panelH(), 0x60FFCC66);
        // 颜色必须写满 8 位：0xFFCC66 是 0x00FFCC66，alpha=0 等于什么都不画
        g.drawString(this.font, "粒子面板", left + PAD, top + 6, 0xFFFFCC66);
        g.drawString(this.font, "在场 " + EngineParticles.countManaged() + " 颗  /  组 "
                        + EngineParticles.currentGroup(),
                left + PAD + 62, top + 6, 0xFFA0A6B0);
        // 这一行回答「我现在调的到底是哪套引擎」：两行页签分开了控件，颗数还得当面写出来，
        // 否则老通道那页混着两套计数时，看到的世界里多出来的粒子说不清是谁生的。
        g.drawString(this.font, engineCaption(), this.large ? contentLeft() : left + PAD,
                this.large ? top + 18 : top + 50, 0xFF8A929E);

        super.render(g, mouseX, mouseY, partialTick);

        // 说明文字：init() 时记下坐标，等有画布了再画。
        // 越界的行必须跳过 —— 它们和控件走的是同一条规则，否则滚出可视区的说明
        // 会画在底栏按钮上面（控件被跳过了、文字没有，看起来就像"字压住了按钮"）。
        for (Note note : this.notes) {
            if (note.y() + 8 < contentTop() || note.y() + 8 > contentBottom()) {
                continue;
            }
            var pose = g.pose();
            pose.pushPose();
            pose.scale(NOTE_SCALE, NOTE_SCALE, 1.0f);
            g.drawString(this.font, note.text(),
                    Math.round(note.x() / NOTE_SCALE), Math.round(note.y() / NOTE_SCALE),
                    0xFF8A929E);
            pose.popPose();
        }
        this.drawSketch(g);

        // 内容超出可视区时给个提示，否则「自转那一行去哪了」会让人以为控件丢了。
        // 画在标题行右端：底栏上方那一带是内容区的尾巴，滑杆能排到那儿，提示会被压住。
        int hintRight = left + panelW() - PAD;
        if (overflowPixels() > 0) {
            String hint = this.scroll <= 0.5 ? "▼ 滚轮往下还有" : "▲ 滚轮可回滚";
            hintRight -= this.font.width(hint) + 8;
            g.drawString(this.font, hint, hintRight + 8, top + 6, 0xFF8A929E);
        }
        // 压盖角标：不点不看聊天也能发现这一页排崩了
        if (this.lastOverlapCount > 0) {
            String bad = "⚠ 重叠 " + this.lastOverlapCount + " 处";
            g.drawString(this.font, bad, hintRight - this.font.width(bad), top + 6, 0xFFFF8866);
        }
    }

    /**
     * 画造型页那张缩略图：先把局部点按「相机默认角度」转一下（yaw -0.6 / pitch 0.28，
     * 和预览器开场看到的一致），再正交投影到方框里，按深度给亮度。
     *
     * <p>正交而不是透视：52 像素里做透视，近端的点会挤在一起糊成一片，
     * 反而看不出轮廓。远近靠亮度区分足够。
     */
    private void drawSketch(GuiGraphics g) {
        int[] box = this.sketchBox;
        if (box == null) {
            return;
        }
        int x0 = box[0];
        int y0 = box[1];
        int size = box[2];
        if (y0 + size < contentTop() || y0 > contentBottom()) {
            return;
        }
        g.fill(x0, y0, x0 + size, y0 + size, 0x80161A20);
        g.renderOutline(x0, y0, x0 + size, y0 + size, 0x40FFCC66);

        String shape = SHAPES[this.shapeIndex];
        String prim = PRIMS[this.primIndex];
        int n = ShapeSketch.samples();
        double[] p = new double[3];
        double[] sx = new double[n];
        double[] sy = new double[n];
        double[] sz = new double[n];
        double maxAbs = 1.0e-6;

        double cp = Math.cos(0.28);
        double sp = Math.sin(0.28);
        double cyaw = Math.cos(-0.6);
        double syaw = Math.sin(-0.6);
        for (int i = 0; i < n; i++) {
            ShapeSketch.local(shape, prim, i, n, p);
            // 先绕 Y 转 yaw，再绕 X 转 pitch —— 与预览器 OrbitCamera 的默认姿态同序
            double rx = p[0] * cyaw - p[2] * syaw;
            double rz = p[0] * syaw + p[2] * cyaw;
            double ry = p[1] * cp - rz * sp;
            double dz = p[1] * sp + rz * cp;
            sx[i] = rx;
            sy[i] = ry;
            sz[i] = dz;
            maxAbs = Math.max(maxAbs, Math.max(Math.abs(rx), Math.abs(ry)));
        }
        double scale = (size / 2.0 - 4.0) / maxAbs;
        for (int i = 0; i < n; i++) {
            int px = (int) Math.round(x0 + size / 2.0 + sx[i] * scale);
            int py = (int) Math.round(y0 + size / 2.0 - sy[i] * scale);
            // 深一点的点暗一些：不画大小差异，靠亮度读出前后
            double t = Math.max(0.0, Math.min(1.0, (sz[i] * scale) / (size / 2.0) * 0.5 + 0.5));
            int lum = 0x80 + (int) Math.round(0x7F * t);
            int color = (0xFF << 24) | (lum << 16) | ((0xA0 + lum / 4) << 8) | 0xFF;
            g.fill(px, py, px + 2, py + 2, color);
        }
    }

    private record Note(int x, int y, String text) { }

    private final List<Note> notes = new ArrayList<>();

    /**
     * 记一行说明文字，真正的绘制在 {@link #extractRenderState} 里。
     *
     * <p>为什么不在 {@code init()} 里直接画：{@code init()} 没有 {@code GuiGraphics}，
     * 而说明文字的位置跟着布局走，所以只能先记下坐标、等有画布时再统一画。
     */
    private void line(int x, int y, String text) {
        this.notes.add(new Note(x, y, text));
    }

    private int panelW() {
        if (!this.large) {
            return PANEL_W;
        }
        // 大窗铺满可用宽度：左边分类、中间留一条能看见世界的缝、右边参数列。
        // 不能按「三栏最窄需要多宽」去撑 —— GUI 缩放 3 时逻辑宽度只有四百出头，
        // 撑到六百多会直接溢出屏幕（实测右侧整列被切掉）。所以这里只决定外框，
        // 分类栏与参数列各自的宽度由 railW()/contentW() 按可用空间算。
        return Math.min(this.width - LARGE_MARGIN * 2, 980);
    }

    /** 左侧分类栏宽度：屏幕够宽给 96，窄屏缩到 78，免得把参数列挤没。 */
    private int railW() {
        if (!this.large) {
            return 0;
        }
        return this.width >= 700 ? RAIL_W : 78;
    }

    /** 参数列宽度：屏幕够宽给 COL_W，窄屏按剩余空间缩，下限 240（再窄滑杆标签放不下）。 */
    private int colW() {
        if (!this.large) {
            return panelW() - PAD * 2;
        }
        int avail = panelW() - railW() - PAD * 3;
        return Math.max(240, Math.min(COL_W, avail - 12));
    }

    /** 参数列的左边。大窗钉在面板右侧，小窗就是面板左边加内边距。 */
    private int contentLeft() {
        return this.large ? panelLeft() + panelW() - PAD - colW() : panelLeft() + PAD;
    }

    /** 参数列的整列宽度（含右侧留给滚动条的那条带）。底栏按钮按整列宽排。 */
    private int columnW() {
        return this.large ? colW() : panelW() - PAD * 2;
    }

    /**
     * 内容可用宽度：扣掉右侧滚动条那条带。
     *
     * <p>滚动条是个真控件，会参与压盖自检；要是内容仍按整列宽排，芯片和说明文字
     * 就会和它相交（实测库页报三处）。所以宽度从这里一次扣掉，而不是让每条排布
     * 各自记得避开。
     */
    private int contentW() {
        return columnW() - SB_BAND;
    }

    private int panelLeft() {
        int margin = this.large ? LARGE_MARGIN : 16;
        return Math.max(LARGE_MARGIN, this.width - panelW() - margin);
    }

    private int panelH() {
        if (this.large) {
            return Math.max(150, this.height - LARGE_MARGIN * 2);
        }
        return Math.min(PANEL_H_MAX, Math.max(150, this.height - 16));
    }

    private int panelTop() {
        return Math.max(8, (this.height - panelH()) / 2);
    }

    /**
     * 内容比可视区高多少像素。{@code contentMaxY} 是跟着 {@code scroll} 一起移动过的绝对坐标
     * （内容从 {@code contentTop() - scroll} 开始排），直接拿它减 {@code contentBottom()} 会把
     * 滚动量算两遍：往下滚多少，算出来的溢出就少多少，滚到底时恰好变成 0，滚轮就再也回不去了。
     * 这里把滚动量加回去，得到与滚动位置无关的内容高度差。
     */
    private int overflowPixels() {
        return Math.max(0, this.contentMaxY + (int) Math.round(this.scroll) - contentBottom());
    }

    /** 内容区顶部（两行页签与那行引擎说明下面）。 */
    private int contentTop() {
        // 小窗：标题(6) + 两行页签(17/33) + 一条引擎说明(50) = 62；大窗页签挪进左栏，说明挪到标题下
        return panelTop() + (this.large ? 34 : 62);
    }

    /** 内容区可用高度：扣掉两行页签 + 引擎说明行与底部按钮那一行。 */
    private int contentH() {
        return panelH() - 62 - 28;
    }

    private int contentBottom() {
        return panelTop() + panelH() - 42;
    }

    /**
     * 页首那行小字：这一页动的是哪套引擎的哪一组，以及场上各有多少颗。
     *
     * <p>两个计数必须分开看：{@code EngineParticles.countManaged()} 是自研引擎（EG），
     * {@code ParticleRunner.countManaged()} 是 ColorBlock 引擎（老通道，/stats 里叫 SQ）。
     *
     * <p>组名写出来是为了让人一眼对上「清空本组」清的是哪一组。以前这行写的是
     * 「只受轨迹页命令影响」这类结论，而实际上当时两套引擎在共用默认值，那句话并不成立。
     */
    private String engineCaption() {
        return switch (this.tab) {
            case TAB_TRACK, TAB_LIB -> "ColorBlock 引擎 " + ParticleRunner.countManaged()
                    + " 颗 · 本页只动预览组 " + this.oldGroup();
            case TAB_STORE -> "自研引擎 " + EngineParticles.countManaged()
                    + " 颗 · ColorBlock " + ParticleRunner.countManaged() + " 颗";
            case TAB_MEDIA -> "自研引擎（EG）铺图 / 铺字 " + EngineParticles.countManaged()
                    + " 颗 · 只动预览组 " + this.group;
            default -> "自研引擎（EG）" + EngineParticles.countManaged()
                    + " 颗 · 只动预览组 " + this.group;
        };
    }

    // ================================================================ 控件

    private int slider(int x, int y, int w, String id, String label, double min, double max,
                       double current, java.util.function.DoubleFunction<String> fmt,
                       DoubleConsumer onChange) {
        if (this.gridOn) {
            // 网格模式忽略调用方给的 x/y/w：它一路 `y = slider(...)` 链下去，位置由这里算
            int cw = (this.gridW - GRID_GAP) / 2;
            x = this.gridX + this.gridCol * (cw + GRID_GAP);
            y = this.gridY;
            w = cw;
        }
        this.contentMaxY = Math.max(this.contentMaxY, y + ROW_H);
        // 完全在可视区外的行直接不建：Minecraft 的控件即使看不见也照样吃点击事件，
        // 「隐藏但仍在」正是「点铺会顺带点到自转」的成因。
        if (y + 13 >= contentTop() && y + 13 <= contentBottom()) {
            if (this.customInput) {
                // 名字画在左半（这半边没有控件，不会被盖），输入框占右半
                int lw = Math.min(56, w / 2);
                this.line(x, y + 4, label);
                ParamEdit e = new ParamEdit(this.font, x + lw, y, w - lw, 13,
                        id, label, current, fmt, onChange);
                this.edits.add(e);
                this.addRenderableWidget(e);
            } else {
                ParamSlider s = new ParamSlider(x, y, w, 13, id, label,
                        min, max, clamp(current, min, max), fmt, onChange);
                this.sliders.add(s);
                this.addRenderableWidget(s);
            }
        }
        if (!this.gridOn) {
            return y + ROW_H;
        }
        if (this.gridCol == 0) {
            this.gridCol = 1;
            return this.gridY;
        }
        this.gridCol = 0;
        this.gridY += ROW_H;
        return this.gridY;
    }

    /** 开始一段两列网格；返回值给调用方接着当 {@code y} 用。 */
    private int startGrid(int x, int y, int w) {
        this.gridOn = true;
        this.gridX = x;
        this.gridW = w;
        this.gridY = y;
        this.gridCol = 0;
        return y;
    }

    /** 结束网格，返回网格用掉的高度之后的第一行 {@code y}。 */
    private int endGrid() {
        // 停在左列说明这一行只填了一半，也要把整行高度算进去，否则后面的控件会压到它上面
        if (this.gridCol == 1) {
            this.gridY += ROW_H;
        }
        this.gridCol = 0;
        this.gridOn = false;
        // 滑杆高 13、行高 14，最后一行滑杆的底边就在 gridY-1 —— 紧接着写说明文字只剩 1px，
        // 会被 findOverlaps 的「字贴框」判据逮住（2026-12-02 用户报库页底部重叠两处就是这么来的）。
        // 在出口处一次让够，比每个调用点各补一次可靠。
        return this.gridY + MIN_NOTE_GAP - 1;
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
            // 1.21.4 的 AbstractSliderButton.setValue(double) 是 private，
            // 但 value 字段是 protected。这里手动复刻它那三步（赋值 -> applyValue -> updateMessage），
            // 语义与 setValue 完全一致，且不会多跑一次副作用。
            this.value = normalize(v, this.min, this.max);
            this.applyValue();
            this.updateMessage();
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

        /**
         * 滚轮微调：一格 = 量程的 1/200。
         *
         * <p>拖拽的分辨率由像素宽度决定（{@code range / 条宽}），量程大的滑杆
         * 一像素十几度，调不到想要的值。滚轮给一条与像素无关的步长，
         * 且不改变「拖拽仍然连续」这件事。
         */
        @Override
        public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
            double range = this.max - this.min;
            if (range <= 0.0 || scrollY == 0.0) {
                return false;
            }
            this.setActual(this.actual() + Math.signum(scrollY) * range / 200.0);
            return true;
        }
    }

    /**
     * 填数模式下的一个输入框：与滑杆同一格，但<b>不受量程限制</b>。
     *
     * <p>只在「输入完成」时提交（回车、切页、关面板、切回滑杆），中途不解析 ——
     * {@code -} 与 {@code 1.} 都是合法中间态，边打边解析会把它们当场变成 0 或 1，
     * 光标一跳就再也打不完整。解析失败退回上一次成功的值，不静默改 0。
     */
    private static final class ParamEdit extends EditBox {
        private final String id;
        private final String label;
        private final java.util.function.DoubleFunction<String> fmt;
        private final DoubleConsumer onChange;
        /** 上一次提交成功（或构造时读到）的原始值：文本解析失败时退回到它。 */
        private double last;

        ParamEdit(net.minecraft.client.gui.Font font, int x, int y, int w, int h,
                  String id, String label, double current,
                  java.util.function.DoubleFunction<String> fmt, DoubleConsumer onChange) {
            super(font, x, y, w, h, Component.literal(label));
            this.id = id;
            this.label = label;
            this.fmt = fmt;
            this.onChange = onChange;
            this.last = current;
            this.setMaxLength(24);
            this.setValue(plain(current));
            this.setResponder(v -> this.commit());
        }

        String id() {
            return this.id;
        }

        /** 提交当前文本。解析不出来就退回上一次的值 —— 不把「打了一半」当成 0。 */
        void commit() {
            try {
                double v = Double.parseDouble(this.getValue().trim().replace(',', '.'));
                if (!Double.isFinite(v)) {
                    throw new NumberFormatException("not finite");
                }
                // 量程只管拖拽；这里只挡明显离谱的数（NaN、1e308 之类把引擎算崩）
                v = Math.max(-1.0e6, Math.min(1.0e6, v));
                this.last = v;
                this.onChange.accept(v);
            } catch (RuntimeException e) {
                this.setValue(plain(this.last));
            }
        }

        /** 由指令改值（{@code panel <名字> <值>} 走这里），效果与填完回车一样。 */
        void setActual(double v) {
            this.last = v;
            this.setValue(plain(v));
            this.onChange.accept(v);
        }

        String describe() {
            // 这里要如实：滑杆用 fmt（「%.1f 格」）是为了整齐，填数模式下
            // 0.0375 被回显成「0.0 格」会让人以为值没进去。
            return this.label + " = " + plain(this.last);
        }

        /** 填进框里的写法：整数不带小数点，其余最多六位、去掉尾零。 */
        private static String plain(double v) {
            if (v == Math.rint(v) && Math.abs(v) < 1.0e9) {
                return Long.toString((long) v);
            }
            String s = String.format(java.util.Locale.ROOT, "%.6f", v);
            while (s.endsWith("0")) {
                s = s.substring(0, s.length() - 1);
            }
            if (s.endsWith(".")) {
                s = s.substring(0, s.length() - 1);
            }
            return s;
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
    /** 用芯片按钮选的那几项（不是 CycleButton，改值要重建控件）。 */
    private static final java.util.Set<String> CHIP_KEYS =
            java.util.Set.of("shape", "prim", "mode", "light", "sprite");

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

    /**
     * 大窗 / 小窗切换的无头入口：滚轮与按钮都送不进无头环境，验收只能靠指令。
     *
     * @return 切换后的状态，给调用方回显
     */
    public static String toggleLarge() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen screen)) {
            return "面板没开（先 /particlex panel）。";
        }
        screen.large = !screen.large;
        screen.scroll = 0;
        screen.rebuildWidgets();
        return screen.large ? "大窗：整块屏幕都用来调参" : "小窗：右下角一角，边看粒子边调";
    }

    /** 底色透明度循环（不透明 → 半透明 → 很淡）。 */
    public static String cycleAlpha() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen screen)) {
            return "面板没开（先 /particlex panel）。";
        }
        screen.panelAlpha = screen.panelAlpha == 0x60 ? 0xA0 : (screen.panelAlpha == 0xA0 ? 0xE0 : 0x60);
        return "面板底色：" + switch (screen.panelAlpha) {
            case 0xA0 -> "半透明";
            case 0x60 -> "很淡（能透过面板看粒子）";
            default -> "不透明";
        };
    }

    /** 把内容往上滚 {@code pixels} 像素（负数往下）。超出范围会被 {@code init()} 夹住。 */
    public static String scrollBy(int pixels) {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen screen)) {
            return "面板没开（先 /particlex panel）。";
        }
        // 先按上一轮的 contentMaxY 夹住再重建：滚过头的话重建出来的第一行会落在可视区外，
        // 而夹取发生在重建之后，那一行就再也回不来了（控件是 init() 里一次性建好的）。
        int max = screen.overflowPixels();
        screen.scroll = Math.max(0, Math.min(screen.scroll + pixels, max));
        screen.rebuildWidgets();
        return "滚动 " + (int) screen.scroll + "px";
    }

    /** 无头入口：问一句库页现在是什么形状（只读，不改任何东西）。 */
    public static String currentLibIndex() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen screen)) {
            return "面板没开（先 /particlex panel）。";
        }
        return "库页形状：" + ParameterShapes.name(screen.libIndex);
    }

    /** 无头入口：换库页形状（等价于点那颗形状芯片）。 */
    public static String setLibIndexFromCommand(int index) {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen screen)) {
            return "面板没开（先 /particlex panel）。";
        }
        if (index < 0 || index >= ParameterShapes.COUNT) {
            return "形状编号要 0.." + (ParameterShapes.COUNT - 1) + "，现在是 " + index;
        }
        screen.libIndex = index;
        // 换形状后参数项数完全变了，旧滚动量留在那儿会把新滑杆全推到折叠线以外
        screen.scroll = 0;
        screen.rebuildWidgets();
        screen.saveUiState();
        return "库页形状：" + ParameterShapes.name(index);
    }

    /**
     * 无头入口：改库页的「选择类」参数（着色、颜色、第二色、自转轴、粒子……）。
     *
     * <p>数值滑杆走 {@code panel <名字> <值>}，选择类没有对应入口 —— 验收时只能手点，
     * 桌面锁屏就没法测。这里按 key 找参数，值可以给内部值（{@code gradient}）
     * 也可以给界面上那行中文（{@code 双色渐变}）；颜色还接受 {@code #rrggbb}。
     */
    public static String setLibChoiceFromCommand(String key, String value) {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen screen)) {
            return "面板没开（先 /particlex panel）。";
        }
        // 与数值项同理：先认键、再判页，否则别的页上敲错键都会被报成「库页参数要在库页改」。
        boolean known = isLibChoiceKey(ParameterShapes.params(screen.libIndex), key)
                || isLibChoiceKey(ParameterShapes.allCommon(), key);
        if (!known) {
            return "库页没有选择项叫 " + key + "（数值项用 panel <名字> <值>）";
        }
        String gate = notOnLibPage(screen);
        if (gate != null) {
            return gate;
        }
        for (ParameterShapes.Param p : ParameterShapes.params(screen.libIndex)) {
            String hit = screen.applyLibChoice(p, key, value);
            if (hit != null) {
                screen.rebuildWidgets();
                return hit;
            }
        }
        for (ParameterShapes.Param p : ParameterShapes.allCommon()) {
            String hit = screen.applyLibChoice(p, key, value);
            if (hit != null) {
                screen.rebuildWidgets();
                return hit;
            }
        }
        return "库页没有选择项叫 " + key + "（数值项用 panel <名字> <值>）";
    }

    /** 命中就写进去并返回回显，没命中返回 null。 */
    private static boolean isLibChoiceKey(java.util.List<ParameterShapes.Param> params, String key) {
        for (ParameterShapes.Param p : params) {
            if (p.isChoice() && p.key().equalsIgnoreCase(key)) {
                return true;
            }
        }
        return false;
    }

    private String applyLibChoice(ParameterShapes.Param p, String key, String value) {
        if (!p.key().equalsIgnoreCase(key) || !p.isChoice()) {
            return null;
        }
        if (isColorParam(p)) {
            String hex = null;
            if (value.startsWith("#")) {
                hex = value;
            } else {
                // 也认预设那行中文：panel libstr color 粉
                for (int i = 0; i < p.choiceLabels().length; i++) {
                    if (p.choiceLabels()[i].equals(value) || p.choices()[i].equalsIgnoreCase(value)) {
                        hex = p.choiceValue(i);
                    }
                }
            }
            if (hex == null || !hex.matches("#[0-9a-fA-F]{6}")) {
                return "颜色要给 #rrggbb 或预设名（" + String.join(" / ", p.choiceLabels()) + "），现在是 " + value;
            }
            String norm = hex.toLowerCase(java.util.Locale.ROOT);
            this.libStrs.put(libKey(p), norm);
            return p.label() + " = " + norm;
        }
        for (int i = 0; i < p.choices().length; i++) {
            if (p.choices()[i].equalsIgnoreCase(value) || p.choiceLabels()[i].equals(value)) {
                this.libStrs.put(libKey(p), p.choiceValue(i));
                return p.label() + " = " + p.choiceLabels()[i];
            }
        }
        StringBuilder sb = new StringBuilder();
        for (String label : p.choiceLabels()) {
            sb.append(sb.length() == 0 ? "" : " / ").append(label);
        }
        return p.label() + " 只认 " + sb;
    }

    public static String setParam(String name, double value) {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen screen)) {
            return "面板没开（先 /particlex panel）。";
        }
        // 模式开关本身也是「参数」：无头环境只能靠这条命令切，切完必须重建控件，
        // 否则字段变了、画面上还是上一种形态，看起来像没生效。
        if ("input".equalsIgnoreCase(name)) {
            screen.commitEdits();
            screen.customInput = value > 0.5;
            screen.scroll = 0;
            screen.rebuildWidgets();
            return screen.customInput ? "填数模式：开（滑杆已换成输入框，可以填超出量程的值）"
                    : "填数模式：关（已换回滑杆）";
        }
        for (ParamEdit edit : screen.edits) {
            if (edit.id().equalsIgnoreCase(name)) {
                edit.setActual(value);
                return edit.describe();
            }
        }
        for (ParamSlider slider : screen.sliders) {
            if (slider.id().equalsIgnoreCase(name)) {
                slider.setActual(value);
                return slider.describe();
            }
        }
        String key = name.toLowerCase(java.util.Locale.ROOT);
        // 造型/图元/朝向/光照/精灵都换成了芯片按钮，不再是 CycleButton，统一走 applyCycle
        if (CHIP_KEYS.contains(key)) {
            int index = (int) Math.round(value);
            screen.applyCycle(key, index);
            screen.scroll = 0;
            screen.rebuildWidgets();
            return key + " = " + index;
        }
        CycleButton<Integer> cycle = screen.cycles.get(key);
        if (cycle != null) {
            int index = (int) Math.round(value);
            cycle.setValue(index);
            // setValue 只写控件、不触发回调，所以这里要自己把状态同步过来
            screen.applyCycle(key, index);
            return name + " = " + index;
        }
        // 库页的滑杆滚出可视区会被 pruneOutOfBand 摘掉，按名字就找不到控件了。
        // 退到「直接写状态」：验证脚本与无头入口都靠它，否则回显是假象。
        String lib = setLibNumFromCommand(name, value);
        if (lib != null) {
            return lib;
        }
        return "没有这个参数：" + name;
    }

    /** 库页参数只属于库页：在别的页上改它，控件不会重建，看起来就像没生效。 */
    private static String notOnLibPage(EditorScreen screen) {
        return screen.tab == TAB_LIB ? null : "库页参数要在「库」页上改（先 panel tab 8）。";
    }

    /**
     * 无头入口：按参数键直接写库页的一个数值项，命中返回回显、没命中返回 {@code null}。
     *
     * <p>{@code lib_} 前缀可有可无 —— 面板里的控件 id 是 {@code lib_<key>}，手敲时两种都认。
     */
    public static String setLibNumFromCommand(String key, double value) {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen screen)) {
            return null;
        }
        String bare = key.toLowerCase(java.util.Locale.ROOT);
        if (bare.startsWith("lib_")) {
            bare = bare.substring(4);
        }
        // 先认键、再判页：反过来的话，别的页上任何敲错的键都会被报成「库页参数要在库页改」，
        // 把「这个参数不存在」这条真信息盖掉（查一个不存在的键时最误导）。
        if (screen.libNumHit(ParameterShapes.params(screen.libIndex), bare, value, true) == null
                && screen.libNumHit(ParameterShapes.allCommon(), bare, value, true) == null) {
            return null;
        }
        String gate = notOnLibPage(screen);
        if (gate != null) {
            return gate;
        }
        String hit = screen.libNumHit(ParameterShapes.params(screen.libIndex), bare, value, false);
        if (hit == null) {
            hit = screen.libNumHit(ParameterShapes.allCommon(), bare, value, false);
        }
        if (hit == null) {
            return null;
        }
        screen.rebuildWidgets();
        return hit;
    }

    /** 在一组参数里找同名的数值项写进去；没命中返回 null。 */
    private String libNumHit(java.util.List<ParameterShapes.Param> params, String key, double value) {
        return libNumHit(params, key, value, false);
    }

    /** @param probeOnly 只判断键在不在，不写值（给「先认键、再判页」用） */
    private String libNumHit(java.util.List<ParameterShapes.Param> params, String key, double value,
                             boolean probeOnly) {
        for (ParameterShapes.Param p : params) {
            // 参数键是 camelCase（bobAmp、waveLen），手敲时不该逼人记大小写
            if (!p.key().equalsIgnoreCase(key) || p.isChoice() || isColorParam(p)) {
                continue;
            }
            if (probeOnly) {
                return p.key();
            }
            this.libNums.put(libKey(p), value);
            return p.label() + " = " + String.format(java.util.Locale.ROOT, "%.2f", value);
        }
        return null;
    }

    /** 面板里当前所有可调参数的名字，供 {@code /particlex panel list} 回显。 */
    public static String listParams() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen screen)) {
            return "面板没开（先 /particlex panel）。";
        }
        StringBuilder sb = new StringBuilder();
        for (ParamSlider s : screen.sliders) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(s.id());
        }
        for (ParamEdit e : screen.edits) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(e.id());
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
        if (!(mc.screen instanceof EditorScreen screen)) {
            return 0;
        }
        screen.respawn();
        return screen.count;
    }

    /** 切页签。指令层用 index 0..7，顺序见 {@code TAB_NAMES}。 */
    public static void switchTabFromCommand(int index) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof EditorScreen screen) {
            screen.switchTab(index);
        }
    }

    /**
     * 无头入口：把一整行 {@code 键=值;…} 灌进面板并重建控件。
     *
     * <p>两条用途：面板脚本化验证，以及把 {@code panel export} 复制出去的那行直接贴回来。
     * 用户手改过的东西一律以这行为准 —— 这行是「另一个面板的状态」，不该被当前状态修补。
     */
    public static void importParamsFromCommand(String line) {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen screen)) {
            return;
        }
        screen.commitEdits();
        screen.importParams(line);
        // 表单是「拼串的那一半」的唯一来源：导入之后必须重拼，否则文本框还留着上一条命令
        screen.refreshOldCommand(false);
        screen.syncParamsBaseline();
        screen.rebuildWidgets();
    }

    /** 当前页签名，供指令回显。 */
    public static String tabName() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen screen)) {
            return "面板没开";
        }
        return TAB_NAMES[screen.tab];
    }

    /** 当前页是不是「库」页（发老通道 parameter 指令的那一页）。 */
    /** 面板是不是停在「轨迹」页（老通道那条路）。 */
    public static boolean onTrackPage() {
        Minecraft mc = Minecraft.getInstance();
        return mc.screen instanceof EditorScreen screen && screen.tab == TAB_TRACK;
    }

    public static boolean onLibPage() {
        Minecraft mc = Minecraft.getInstance();
        return mc.screen instanceof EditorScreen screen && screen.tab == TAB_LIB;
    }

    /** 面板是不是停在「媒体」页（图片 / 文字 / 视频 / 点云）。 */
    public static boolean onMediaPage() {
        Minecraft mc = Minecraft.getInstance();
        return mc.screen instanceof EditorScreen screen && screen.tab == TAB_MEDIA;
    }

    /** 当前分组名，供指令回显。 */
    public static String groupName() {
        EditorScreen screen = open();
        return screen == null ? "?" : screen.group;
    }

    /** 当前形状名（{@code shell/ring/...}），供指令回显。 */
    public static String shapeLabel() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen screen)) {
            return "?";
        }
        return SHAPES[screen.shapeIndex];
    }

    private static EditorScreen open() {
        Minecraft mc = Minecraft.getInstance();
        return mc.screen instanceof EditorScreen screen ? screen : null;
    }

    /** 把当前参数存成预设。 */
    public static String savePreset(String name) {
        EditorScreen screen = open();
        if (screen == null) {
            return "面板没开（先 /particlex panel）。";
        }
        if (name == null || name.isBlank()) {
            return "先在上面填个预设名。";
        }
        if (screen.onOldEngine()) {
            return "「轨迹」「库」页是老通道，没有参数预设；用「复制」取指令，或切到自研页再存。";
        }
        boolean existed = PresetStore.save(name, screen.exportParams());
        return (existed ? "已覆盖预设 " : "已存预设 ") + name + "（" + PresetStore.names().size() + " 个）";
    }

    public static String deletePreset(String name) {
        EditorScreen screen = open();
        if (screen == null) {
            return "面板没开（先 /particlex panel）。";
        }
        if (name == null || name.isBlank()) {
            return "先在上面填个预设名。";
        }
        return PresetStore.delete(name) ? "已删除预设 " + name : "没有这个预设：" + name;
    }

    /** 取回一个预设（参数 + 组名），但**不重铺** —— 铺是另一个动作。 */
    public static String loadPreset(String name) {
        EditorScreen screen = open();
        if (screen == null) {
            return "面板没开（先 /particlex panel）。";
        }
        if (screen.onOldEngine()) {
            return "「轨迹」「库」页是老通道，读不了参数预设；切到自研页再取。";
        }
        String params = PresetStore.load().get(name);
        if (params == null) {
            return "没有这个预设：" + name;
        }
        screen.importParams(params);
        screen.rebuildWidgets();
        return "已取回预设 " + name + "（组 " + screen.group + "）；要看到它点「铺 / 重铺」";
    }

    public static String setGroupName(String name) {
        EditorScreen screen = open();
        if (screen == null) {
            return "面板没开（先 /particlex panel）。";
        }
        screen.group = name == null || name.isBlank() ? "panel" : name.trim();
        screen.rebuildWidgets();
        return "面板组名：" + screen.group;
    }

    public static List<String> presetNames() {
        return PresetStore.names();
    }

    /** 当前参数编成的命令方块指令，供 {@code /particlex panel batch} 取用。 */
    /** 常驻版指令的无头入口：给 {@code /particlex panel leasecmd} 用，便于在没有鼠标时验收。 */
    /**
     * 无头入口：把面板绑到某个方块上打开。等价于空手右键那个方块。
     *
     * <p>存在的理由很实际 —— 自动化验收里点不了鼠标，而「右键之后面板绑定的是哪一块、
     * 应用写回的是哪一块」正是这条链路最容易错的地方。
     */
    public static String openAtFromCommand(int x, int y, int z) {
        openAt(new net.minecraft.core.BlockPos(x, y, z));
        return "面板已绑定方块 " + x + " " + y + " " + z + "（原点就是这个方块上方 1 格）";
    }

    /** 无头入口：等价于点一次「应用到此方块」。 */
    public static String applyBoundNow() {
        EditorScreen screen = open();
        if (screen == null) {
            return "面板没开（先 /particlex panel，或右键一个粒子生成器）。";
        }
        return screen.applyToBlock();
    }

    public static String mediaCommandNow() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen screen)) {
            return "面板没开（先 /particlex panel）。";
        }
        return screen.composeMedia();
    }

    public static String leaseCommandNow() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen screen)) {
            return "面板没开（先 /particlex panel）。";
        }
        return screen.leaseCommand();
    }

    public static String batchCommandNow() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen screen)) {
            return "面板没开（先 /particlex panel）。";
        }
        return screen.batchCommand();
    }

    /** 导出当前参数的一整行 {@code 键=值}，供 {@code /particlex panel export} 回显。 */
    public static String exportParamsNow() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen screen)) {
            return "面板没开（先 /particlex panel）。";
        }
        return screen.exportParams();
    }
}
