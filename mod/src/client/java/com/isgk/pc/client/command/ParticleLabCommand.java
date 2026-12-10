package com.isgk.pc.client.command;

import com.isgk.pc.client.ClientMessages;
import com.isgk.pc.client.LeaseRegistry;
import com.isgk.pc.client.ui.EditorScreen;
import com.isgk.pc.client.ParticleCap;
import com.isgk.pc.client.IParticle;
import com.isgk.pc.client.bench.BenchRunner;
import com.isgk.pc.client.bench.ExprBench;
import com.isgk.pc.client.engine.EngineParticle;
import com.isgk.pc.client.engine.EngineParticleGroup;
import com.isgk.pc.client.engine.EngineParticleRenderState;
import com.isgk.pc.client.engine.EngineParticles;
import com.isgk.pc.client.command.arg.ClientVec3Argument;
import com.isgk.pc.client.command.arg.Color4ArgumentType;
import com.isgk.pc.client.command.arg.DefaultedArgumentType;
import com.isgk.pc.client.command.arg.EnumArgumentType;
import com.isgk.pc.client.command.arg.Vec3ArgumentType;
import com.isgk.pc.client.command.arg.WordArgumentType;
import com.isgk.pc.expr.ExpressionUtil;
import com.isgk.pc.particle.ParticleSpec;
import com.isgk.pc.expr.GlobalVariableUtil;
import com.isgk.pc.expr.UserFunction;
import com.isgk.pc.expr.UserFunctionUtil;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.impl.command.client.ClientCommandInternals;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.arguments.ParticleArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/**
 * {@code /particlex} 命令树。
 *
 * <p>树的形状来自模组的真实注册代码（原版用 Brigadier 一层层 {@code .then()} 串起来），
 * 不是照文档抄的 —— 两者确有出入，例如 {@code group change} 的 {@code type} 排在 {@code group} 之前。
 *
 * <h2>为什么每一层都挂 {@code .executes()}</h2>
 * 原版每个参数都是一个可执行终点：只写到 {@code expression} 处就该能跑，后面全取默认值。
 * Brigadier 里表达"可选参数、随时可停"只有这一种写法：每层都注册执行体，
 * 执行体把"已经解析到的参数"填进 spec，其余留默认。
 */
public final class ParticleLabCommand {
    /**
     * 注册期拿到的 {@link CommandBuildContext}。粒子参数类型（{@code ParticleArgument}）
     * 在构造参数表时就需要它，而它只在注册回调里出现，所以存成静态。
     */
    private static CommandBuildContext buildContext;

    private ParticleLabCommand() {
    }

    /** 由 {@code ParticleLabClient} 在客户端初始化时调用。 */
    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            buildContext = registryAccess;
            dispatcher.register(build());
        });
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> build() {
        return ClientCommandManager.literal("particlex")
                .then(ClientCommandManager.literal("functions").executes(ctx -> listFunctions()))
                .then(ClientCommandManager.literal("clear-particle").executes(ctx -> clearParticles()))
                .then(ClientCommandManager.literal("clear-cache").executes(ctx -> clearCache()))
                .then(normal())
                .then(conditional())
                .then(parameter("parameter", false, false, false))
                .then(parameter("polar-parameter", true, false, false))
                .then(parameter("tick-parameter", false, true, false))
                .then(parameter("tick-polar-parameter", true, true, false))
                .then(parameter("rgba-parameter", false, false, true))
                .then(parameter("rgba-polar-parameter", true, false, true))
                .then(parameter("rgba-tick-parameter", false, true, true))
                .then(parameter("rgba-tick-polar-parameter", true, true, true))
                .then(customParameter())
                .then(customNormal())
                .then(customConditional())
                .then(group())
                .then(globalVariable())
                .then(userFunction())
                .then(new ImageCommands(buildContext).image())
                .then(new ImageCommands(buildContext).imageMatrix())
                .then(new ImageCommands(buildContext).customImage())
                .then(new ImageCommands(buildContext).customImageMatrix())
                .then(new TextCommands(buildContext).text())
                .then(new VideoCommands(buildContext).video())
                .then(new VideoCommands(buildContext).videoMatrix())
                .then(new VideoCommands(buildContext).customVideo())
                .then(new VideoCommands(buildContext).customVideoMatrix())
                .then(stats()).then(cap()).then(bench()).then(panel()).then(lease()).then(engine());
    }

    // ------------------------------------------------------------------ 无参命令

    /**
     * 列出可用函数。
     *
     * <p>原版打印的是 {@code FunctionListCommand.FUNCTIONLIST} 常量文本；本模组的函数表是
     * {@code Math} 与 {@code ExFunctions} 反射合并出来的，所以直接从 {@code ExFunctions} 取，
     * 不再维护一份会过期的常量。
     */
    private static int listFunctions() {
        List<String> names = new ArrayList<>();
        for (Method m : com.isgk.pc.expr.ExFunctions.class.getDeclaredMethods()) {
            if (Modifier.isStatic(m.getModifiers()) && Modifier.isPublic(m.getModifiers())) {
                String name = m.getName();
                if (!names.contains(name)) {
                    names.add(name);
                }
            }
        }
        names.sort(String::compareTo);
        ClientMessages.info("自定义函数：" + String.join(", ", names) + "（Math 的全部静态函数也可用）");
        return 1;
    }

    private static int clearParticles() {
        ParticleRunner.clearAll();
        ClientMessages.info("已清除全部粒子。");
        return 1;
    }

    private static int clearCache() {
        ParticleRunner.clearCache();
        ClientMessages.info("已清除表达式缓存。");
        return 1;
    }

    // ------------------------------------------------------------------ custom-* 系列

    /**
     * {@code custom-parameter <normal|polar|tick|tick-polar> <粒子> <坐标> <begin> <end> "<表达式>"
     * [step] [cpt] [速度表达式] [速度步长] [组]}。
     *
     * <p>与 {@code parameter} 的区别：表达式除了写 {@code x/y/z}（或 {@code dis/s1/s2}），
     * 还能写 {@code size / light / gravity / friction / cr/cg/cb/alpha / vx/vy/vz / age}，
     * 每个粒子按自己那份 data 生成。命令行因此不再接收颜色与速度 —— 它们必然来自表达式，
     * 留在命令行只会产生"给了但被覆盖"的歧义。
     */
    private static LiteralArgumentBuilder<FabricClientCommandSource> customParameter() {
        LiteralArgumentBuilder<FabricClientCommandSource> node = ClientCommandManager.literal("custom-parameter");
        node.then(customParameterMode("normal", false, false));
        node.then(customParameterMode("polar", true, false));
        node.then(customParameterMode("tick", false, true));
        node.then(customParameterMode("tick-polar", true, true));
        return node;
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> customParameterMode(
            String literal, boolean polar, boolean tick) {
        RequiredArgumentBuilder<FabricClientCommandSource, String> group =
                ClientCommandManager.argument("group", StringArgumentType.string())
                        .executes(ctx -> runCustomParameter(ctx, polar, tick,
                                StringArgumentType.getString(ctx, "group")));

        RequiredArgumentBuilder<FabricClientCommandSource, Double> speedStep =
                ClientCommandManager.argument("speedStep", DefaultedArgumentType.DoubleArg.of(1.4E-45, Double.MAX_VALUE, 1.0))
                        .executes(ctx -> runCustomParameter(ctx, polar, tick, null))
                        .then(group);

        RequiredArgumentBuilder<FabricClientCommandSource, String> speedExpr =
                ClientCommandManager.argument("speedExpression", StringArgumentType.string())
                        .executes(ctx -> runCustomParameter(ctx, polar, tick, null))
                        .then(speedStep);

        ArgumentBuilder<FabricClientCommandSource, ?> afterStep = speedExpr;
        if (tick) {
            RequiredArgumentBuilder<FabricClientCommandSource, Integer> cpt =
                    ClientCommandManager.argument("cpt", DefaultedArgumentType.IntArg.of(1, Integer.MAX_VALUE, 10))
                            .executes(ctx -> runCustomParameter(ctx, polar, tick, null))
                            .then(speedExpr);
            afterStep = cpt;
        }

        RequiredArgumentBuilder<FabricClientCommandSource, Double> step =
                ClientCommandManager.argument("step", DefaultedArgumentType.DoubleArg.of(1.4E-45, Double.MAX_VALUE, 0.1))
                        .executes(ctx -> runCustomParameter(ctx, polar, tick, null))
                        .then(afterStep);

        RequiredArgumentBuilder<FabricClientCommandSource, String> expression =
                ClientCommandManager.argument("expression", StringArgumentType.string())
                        .executes(ctx -> runCustomParameter(ctx, polar, tick, null))
                        .then(step);

        RequiredArgumentBuilder<FabricClientCommandSource, Double> end =
                ClientCommandManager.argument("end", DefaultedArgumentType.DoubleArg.of(-Double.MAX_VALUE, Double.MAX_VALUE, 10.0))
                        .then(expression);

        RequiredArgumentBuilder<FabricClientCommandSource, Double> begin =
                ClientCommandManager.argument("begin", DefaultedArgumentType.DoubleArg.of(-Double.MAX_VALUE, Double.MAX_VALUE, -10.0))
                        .then(end);

        RequiredArgumentBuilder<FabricClientCommandSource, ClientVec3Argument.Coords> pos =
                ClientCommandManager.argument("pos", ClientVec3Argument.vec3()).then(begin);

        return ClientCommandManager.literal(literal)
                .then(ClientCommandManager.argument("name", particleArg()).then(pos));
    }

    /** custom 系的执行体：颜色/速度/寿命全部留给表达式，命令行只给形状参数。 */
    private static int runCustomParameter(CommandContext<FabricClientCommandSource> ctx,
                                          boolean polar, boolean tick, String group) {
        ParticleSpec spec = baseSpec(ctx);
        if (spec == null) {
            return 0;
        }
        spec.polar = polar;
        spec.tick = tick;
        spec.begin = ctx.getArgument("begin", Double.class);
        spec.end = ctx.getArgument("end", Double.class);
        spec.expression = StringArgumentType.getString(ctx, "expression");
        spec.step = DefaultedArgumentType.DoubleArg.get(ctx, "step", 0.1);
        spec.cpt = DefaultedArgumentType.IntArg.get(ctx, "cpt", tick ? 10 : 0);
        spec.speedExpression = DefaultedArgumentType.DoubleArg.getStringOrNull(ctx, "speedExpression");
        spec.speedStep = DefaultedArgumentType.DoubleArg.get(ctx, "speedStep", 1.0);
        spec.group = ParticleRunner.pickGroup(group);
        ParticleRunner.run(spec, "custom-parameter");
        return 1;
    }

    /**
     * {@code custom-normal <粒子> <坐标> <范围> "<表达式>" [数量] [寿命] [速度表达式] [速度步长] [组]}。
     *
     * <p>没有颜色与速度参数：它们来自表达式的 {@code cr/cg/cb/alpha} 与 {@code vx/vy/vz}。
     */
    private static LiteralArgumentBuilder<FabricClientCommandSource> customNormal() {
        RequiredArgumentBuilder<FabricClientCommandSource, String> group =
                ClientCommandManager.argument("group", StringArgumentType.string())
                        .executes(ctx -> runCustomNormal(ctx, StringArgumentType.getString(ctx, "group")));

        RequiredArgumentBuilder<FabricClientCommandSource, Double> speedStep =
                ClientCommandManager.argument("speedStep", DefaultedArgumentType.DoubleArg.of(1.4E-45, Double.MAX_VALUE, 1.0))
                        .executes(ctx -> runCustomNormal(ctx, null))
                        .then(group);

        RequiredArgumentBuilder<FabricClientCommandSource, String> speedExpr =
                ClientCommandManager.argument("speedExpression", StringArgumentType.string())
                        .executes(ctx -> runCustomNormal(ctx, null))
                        .then(speedStep);

        RequiredArgumentBuilder<FabricClientCommandSource, Integer> count =
                ClientCommandManager.argument("count", DefaultedArgumentType.IntArg.of(0, Integer.MAX_VALUE, 1))
                        .executes(ctx -> runCustomNormal(ctx, null))
                        .then(speedExpr);

        RequiredArgumentBuilder<FabricClientCommandSource, Vec3ArgumentType.Triple> range =
                ClientCommandManager.argument("range", Vec3ArgumentType.range3()).then(count);

        RequiredArgumentBuilder<FabricClientCommandSource, String> attr =
                ClientCommandManager.argument("attr", StringArgumentType.string())
                        .executes(ctx -> runCustomNormal(ctx, null))
                        .then(range);

        RequiredArgumentBuilder<FabricClientCommandSource, ClientVec3Argument.Coords> pos =
                ClientCommandManager.argument("pos", ClientVec3Argument.vec3()).then(attr);

        return ClientCommandManager.literal("custom-normal")
                .then(ClientCommandManager.argument("name", particleArg()).then(pos));
    }

    private static int runCustomNormal(CommandContext<FabricClientCommandSource> ctx, String group) {
        ParticleSpec spec = baseSpec(ctx);
        if (spec == null) {
            return 0;
        }
        Vec3ArgumentType.Triple range = Vec3ArgumentType.get(ctx, "range");
        spec.rx = range.x();
        spec.ry = range.y();
        spec.rz = range.z();
        spec.attrExpression = StringArgumentType.getString(ctx, "attr");
        spec.count = DefaultedArgumentType.IntArg.get(ctx, "count", 1);
        spec.speedExpression = DefaultedArgumentType.DoubleArg.getStringOrNull(ctx, "speedExpression");
        spec.speedStep = DefaultedArgumentType.DoubleArg.get(ctx, "speedStep", 1.0);
        spec.group = ParticleRunner.pickGroup(group);
        ParticleRunner.run(spec, "custom-normal");
        return 1;
    }

    /**
     * {@code custom-conditional <粒子> <坐标> <范围> "<表达式>" [步长] [寿命] [速度表达式] [速度步长] [组]}。
     */
    private static LiteralArgumentBuilder<FabricClientCommandSource> customConditional() {
        RequiredArgumentBuilder<FabricClientCommandSource, String> group =
                ClientCommandManager.argument("group", StringArgumentType.string())
                        .executes(ctx -> runCustomConditional(ctx, StringArgumentType.getString(ctx, "group")));

        RequiredArgumentBuilder<FabricClientCommandSource, Double> speedStep =
                ClientCommandManager.argument("speedStep", DefaultedArgumentType.DoubleArg.of(1.4E-45, Double.MAX_VALUE, 1.0))
                        .executes(ctx -> runCustomConditional(ctx, null))
                        .then(group);

        RequiredArgumentBuilder<FabricClientCommandSource, String> speedExpr =
                ClientCommandManager.argument("speedExpression", StringArgumentType.string())
                        .executes(ctx -> runCustomConditional(ctx, null))
                        .then(speedStep);

        RequiredArgumentBuilder<FabricClientCommandSource, Double> step =
                ClientCommandManager.argument("step", DefaultedArgumentType.DoubleArg.of(1.4E-45, Double.MAX_VALUE, 0.1))
                        .executes(ctx -> runCustomConditional(ctx, null))
                        .then(speedExpr);

        RequiredArgumentBuilder<FabricClientCommandSource, String> condition =
                ClientCommandManager.argument("condition", StringArgumentType.string())
                        .executes(ctx -> runCustomConditional(ctx, null))
                        .then(step);

        RequiredArgumentBuilder<FabricClientCommandSource, Vec3ArgumentType.Triple> range =
                ClientCommandManager.argument("range", Vec3ArgumentType.range3()).then(condition);

        RequiredArgumentBuilder<FabricClientCommandSource, String> attr =
                ClientCommandManager.argument("attr", StringArgumentType.string())
                        .executes(ctx -> runCustomConditional(ctx, null))
                        .then(range);

        RequiredArgumentBuilder<FabricClientCommandSource, ClientVec3Argument.Coords> pos =
                ClientCommandManager.argument("pos", ClientVec3Argument.vec3()).then(attr);

        return ClientCommandManager.literal("custom-conditional")
                .then(ClientCommandManager.argument("name", particleArg()).then(pos));
    }

    private static int runCustomConditional(CommandContext<FabricClientCommandSource> ctx, String group) {
        ParticleSpec spec = baseSpec(ctx);
        if (spec == null) {
            return 0;
        }
        Vec3ArgumentType.Triple range = Vec3ArgumentType.get(ctx, "range");
        spec.rx = range.x();
        spec.ry = range.y();
        spec.rz = range.z();
        spec.attrExpression = StringArgumentType.getString(ctx, "attr");
        spec.expression = StringArgumentType.getString(ctx, "condition");
        spec.step = DefaultedArgumentType.DoubleArg.get(ctx, "step", 0.1);
        spec.speedExpression = DefaultedArgumentType.DoubleArg.getStringOrNull(ctx, "speedExpression");
        spec.speedStep = DefaultedArgumentType.DoubleArg.get(ctx, "speedStep", 1.0);
        spec.group = ParticleRunner.pickGroup(group);
        ParticleRunner.run(spec, "custom-conditional");
        return 1;
    }

    // ------------------------------------------------------------------ stats

    /**
     * {@code /particlex stats}：把当前状态打成一行数字。
     *
     * <p>存在的理由是验证成本。靠截图看"粒子出来没有"每轮要几十秒，而且对"数量对不对"、
     * "新速度是不是真的生效"这类问题根本看不出来。这里直接问引擎：
     * 当前活着的粒子数、指定组的大小、几个代表粒子的位置与速度。
     * 有了它，实机验证从"看图"变成"比数字"。
     */
    /**
     * {@code /particlex panel} —— 打开粒子面板。
     *
     * <p>按键之外留一条指令入口：宏键、命令方块、以及本地 HTTP 调试通道都只能发指令，
     * 按不到键。没有它，「面板能不能打开」这件事在不碰键盘的情况下就无从验证。
     */
    /**
     * {@code /particlex lease}：看 / 清客户端手上那几份常驻租约。
     *
     * <p>租约只由命令方块通过 {@code particlexs keep} 建立，客户端这边没有「新建」入口 ——
     * 少了这一步，也就没有「面板里建了但命令方块里没有」的分叉。
     */
    private static LiteralArgumentBuilder<FabricClientCommandSource> lease() {
        return ClientCommandManager.literal("lease")
                .executes(ctx -> leaseList())
                .then(ClientCommandManager.literal("list").executes(ctx -> leaseList()))
                .then(ClientCommandManager.literal("clear").executes(ctx -> leaseClear()));
    }

    private static int leaseList() {
        ClientMessages.info(LeaseRegistry.describe());
        return LeaseRegistry.count();
    }

    private static int leaseClear() {
        int n = LeaseRegistry.clearAll();
        ClientMessages.info(n == 0
                ? "没有常驻租约要清。"
                : "已清掉 " + n + " 份常驻租约（对应的组一起清空了）。命令方块还在跑的话，下一 tick 会重新建起来。");
        return n;
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> panel() {
        return ClientCommandManager.literal("panel")
                .executes(ctx -> openPanel())
                .then(ClientCommandManager.literal("close").executes(ctx -> closePanel()))
                .then(ClientCommandManager.literal("list").executes(ctx -> listPanelParams()))
                .then(ClientCommandManager.literal("spawn").executes(ctx -> spawnFromPanel()))
                .then(ClientCommandManager.literal("export").executes(ctx -> exportPanelParams()))
                .then(ClientCommandManager.literal("batch").executes(ctx -> batchFromPanel()))
                .then(ClientCommandManager.literal("leasecmd").executes(ctx -> leaseCommandFromPanel()))
                .then(ClientCommandManager.literal("mediacmd").executes(ctx -> mediaCommandFromPanel()))
                .then(ClientCommandManager.literal("widgets").executes(ctx -> {
                    ClientMessages.info(EditorScreen.widgetSummary());
                    return 1;
                }))
                .then(ClientCommandManager.literal("overlap").executes(ctx -> {
                    ClientMessages.info(EditorScreen.overlapReport());
                    return 1;
                }))
                .then(ClientCommandManager.literal("recipe")
                        .then(ClientCommandManager.argument("name", StringArgumentType.word())
                                .executes(ctx -> {
                                    String name = StringArgumentType.getString(ctx, "name");
                                    EditorScreen.runRecipeNow(name);
                                    ClientMessages.info("面板路径：已点「" + name
                                            + "」那颗芯片（与真的点一下走同一条代码）。");
                                    return 1;
                                })))
                .then(ClientCommandManager.literal("at")
                        .then(ClientCommandManager.argument("x", DefaultedArgumentType.IntArg.of(-30000000, 30000000, 0))
                                .executes(ctx -> panelAt(
                                        DefaultedArgumentType.IntArg.get(ctx, "x", 0), 64, 0))
                                .then(ClientCommandManager.argument("y", DefaultedArgumentType.IntArg.of(-64, 320, 64))
                                        .executes(ctx -> panelAt(
                                                DefaultedArgumentType.IntArg.get(ctx, "x", 0),
                                                DefaultedArgumentType.IntArg.get(ctx, "y", 64), 0))
                                        .then(ClientCommandManager.argument("z", DefaultedArgumentType.IntArg.of(-30000000, 30000000, 0))
                                                .executes(ctx -> panelAt(
                                                        DefaultedArgumentType.IntArg.get(ctx, "x", 0),
                                                        DefaultedArgumentType.IntArg.get(ctx, "y", 64),
                                                        DefaultedArgumentType.IntArg.get(ctx, "z", 0)))))))
                .then(ClientCommandManager.literal("applyblock").executes(ctx -> panelApplyBlock()))
                .then(ClientCommandManager.literal("params")
                        .then(ClientCommandManager.argument("line", StringArgumentType.greedyString())
                                .executes(ctx -> importPanelParams(
                                        StringArgumentType.getString(ctx, "line")))))
                .then(ClientCommandManager.literal("wide").executes(ctx -> widePanel()))
                .then(ClientCommandManager.literal("fade").executes(ctx -> fadePanel()))
                .then(ClientCommandManager.literal("tab")
                        // 不带参数是「问当前在第几页」，不是「切回第一页」——
                        // 补无参分支时写成 switchPanelTab(0)，看一眼就把页面跳走了。
                        .executes(ctx -> {
                            ClientMessages.info("面板页：" + EditorScreen.tabName());
                            return 1;
                        })
                        .then(ClientCommandManager.argument("index", DefaultedArgumentType.IntArg.of(0, 8, 0))
                                .executes(ctx -> switchPanelTab(
                                        DefaultedArgumentType.IntArg.get(ctx, "index", 0)))))
                .then(ClientCommandManager.literal("preset")
                        .executes(ctx -> listPanelPresets())
                        .then(ClientCommandManager.argument("name", StringArgumentType.word())
                                .executes(ctx -> loadPanelPreset(StringArgumentType.getString(ctx, "name")))))
                .then(ClientCommandManager.literal("save")
                        .then(ClientCommandManager.argument("name", StringArgumentType.word())
                                .executes(ctx -> savePanelPreset(StringArgumentType.getString(ctx, "name")))))
                .then(ClientCommandManager.literal("del")
                        .then(ClientCommandManager.argument("name", StringArgumentType.word())
                                .executes(ctx -> deletePanelPreset(StringArgumentType.getString(ctx, "name")))))
                .then(ClientCommandManager.literal("group")
                        .then(ClientCommandManager.argument("name", StringArgumentType.word())
                                .executes(ctx -> setPanelGroup(StringArgumentType.getString(ctx, "name")))))
                .then(ClientCommandManager.literal("scroll")
                        .executes(ctx -> scrollPanel(0))
                        .then(ClientCommandManager.argument("pixels", DefaultedArgumentType.IntArg.of(-400, 400, 0))
                                .executes(ctx -> scrollPanel(
                                        DefaultedArgumentType.IntArg.get(ctx, "pixels", 0)))))
                .then(ClientCommandManager.literal("libidx")
                        // 同上：无参是查询。写成 setLibIndexFromCommand(0) 会把库页跳回第一个形状。
                        .executes(ctx -> {
                            ClientMessages.info(EditorScreen.currentLibIndex());
                            return 1;
                        })
                        .then(ClientCommandManager.argument("index", DefaultedArgumentType.IntArg.of(0, 17, 0))
                                .executes(ctx -> {
                                    ClientMessages.info(EditorScreen.setLibIndexFromCommand(
                                            DefaultedArgumentType.IntArg.get(ctx, "index", 0)));
                                    return 1;
                                })))
                .then(ClientCommandManager.literal("libstr")
                        .then(ClientCommandManager.argument("key", StringArgumentType.word())
                                .then(ClientCommandManager.argument("value", StringArgumentType.greedyString())
                                        .executes(ctx -> {
                                            ClientMessages.info(EditorScreen.setLibChoiceFromCommand(
                                                    StringArgumentType.getString(ctx, "key"),
                                                    StringArgumentType.getString(ctx, "value")));
                                            return 1;
                                        }))))
                .then(ClientCommandManager.argument("name", StringArgumentType.word())
                        .then(ClientCommandManager.argument("value", DoubleArgumentType.doubleArg())
                                .executes(ctx -> setPanelParam(
                                        StringArgumentType.getString(ctx, "name"),
                                        DoubleArgumentType.getDouble(ctx, "value")))));
    }

    /** 大窗/小窗切换（无头验收用；界面上是底部那颗「大窗」）。 */
    /** 无头入口：把面板绑到某个方块打开（等价于右键那个方块）。 */
    private static int panelAt(int x, int y, int z) {
        ClientMessages.info(EditorScreen.openAtFromCommand(x, y, z));
        return 1;
    }

    /** 无头入口：等价于点一次「应用到此方块」。 */
    private static int panelApplyBlock() {
        ClientMessages.info(EditorScreen.applyBoundNow());
        return 1;
    }

    private static int widePanel() {
        ClientMessages.info(EditorScreen.toggleLarge());
        return 1;
    }

    /** 面板底色透明度循环（无头验收用；界面上是底部那颗「淡化」）。 */
    private static int fadePanel() {
        ClientMessages.info(EditorScreen.cycleAlpha());
        return 1;
    }

    /** 打开面板。除了按键，还要有一条指令入口：无头验收送不进键盘事件。 */
    private static int openPanel() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            ClientMessages.warn("不在世界里，面板没有可编辑的对象。");
            return 0;
        }
        mc.setScreen(new EditorScreen());
        ClientMessages.info("粒子面板已打开（Esc 关闭）。");
        return 1;
    }

    private static int closePanel() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen)) {
            ClientMessages.warn("面板没开。");
            return 0;
        }
        mc.setScreen(null);
        ClientMessages.info("粒子面板已关闭。");
        return 1;
    }

    /**
     * 改一个滑杆，走 {@code AbstractSliderButton.setValue} —— 与真的拖一次滑杆同一条路径。
     *
     * <p>这不是「给自动化开的后门」：面板做好了以后，命令方块里也需要能预设某个滑杆的初值，
     * 而玩家拖出来的值本来就是这条路径写下去的。
     */
    private static int setPanelParam(String name, double value) {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen)) {
            ClientMessages.warn("面板没开（先 /particlex panel）。");
            return 0;
        }
        ClientMessages.info("滑杆：" + EditorScreen.setParam(name, value));
        return 1;
    }

    private static int listPanelParams() {
        ClientMessages.info("本轮参数：" + EditorScreen.listParams());
        return 1;
    }

    /** 按面板当前参数铺一批 —— 等价于点面板上的「铺 / 重铺」。 */
    private static int spawnFromPanel() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen screen)) {
            ClientMessages.warn("面板没开（先 /particlex panel）。");
            return 0;
        }
        int n = screen.spawnNow();
        if (EditorScreen.onMediaPage()) {
            // 媒体页铺的是图片/文字/视频/点云，颗数由文件决定，报面板的 count 是错的
            ClientMessages.info("面板：已把媒体页那一行发出去（组 " + screen.groupName() + "）");
            return 1;
        }
        if (EditorScreen.onTrackPage()) {
            // 轨迹页的「铺」发的是页面上那条老通道指令，颗数由引擎按 t 采样，不报面板的 count
            ClientMessages.info("面板：已把轨迹页那行指令发出去（老通道，预览组 panel-cb）");
            return 1;
        }
        if (EditorScreen.onLibPage()) {
            // 库页发的是老通道的一条 parameter 指令，颗数由它按 t 采样算，不再报自研引擎的 count
            ClientMessages.info("面板：已按库页的形状铺一批（老通道 parameter 指令）");
            return 1;
        }
        ClientMessages.info("面板：铺了 " + n + " 颗（形状 " + screen.shapeLabel() + "）");
        return n;
    }

    private static int exportPanelParams() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen screen)) {
            ClientMessages.warn("面板没开（先 /particlex panel）。");
            return 0;
        }
        ClientMessages.info("参数：" + screen.exportParamsNow());
        return 1;
    }

    /** 把面板参数编成一条能粘进命令方块的指令并回显（同时放进剪贴板）。 */
    private static int batchFromPanel() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen)) {
            ClientMessages.warn("面板没开（先 /particlex panel）。");
            return 0;
        }
        String cmd = EditorScreen.batchCommandNow();
        mc.keyboardHandler.setClipboard(cmd);
        ClientMessages.info("命令方块指令（已复制）：" + cmd);
        return 1;
    }

    /** 面板当前参数对应的常驻指令（复制到剪贴板并回显）。 */
    /** 无头取一次「铺图/铺字」命令，用来在不开界面时验证拼串。 */
    private static int mediaCommandFromPanel() {
        String command = EditorScreen.mediaCommandNow();
        ClientMessages.info("铺图/铺字命令：" + command);
        return 1;
    }

    private static int leaseCommandFromPanel() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen)) {
            ClientMessages.warn("面板没开（先 /particlex panel）。");
            return 0;
        }
        String cmd = EditorScreen.leaseCommandNow();
        mc.keyboardHandler.setClipboard(cmd);
        ClientMessages.info("常驻指令（已复制）：" + cmd);
        return 1;
    }

    private static int listPanelPresets() {
        java.util.List<String> names = EditorScreen.presetNames();
        if (names.isEmpty()) {
            ClientMessages.info("还没有预设（面板存取页里填名字点「存为预设」）。");
            return 0;
        }
        ClientMessages.info("预设（" + names.size() + "）：" + String.join(" · ", names));
        return names.size();
    }

    private static int loadPanelPreset(String name) {
        ClientMessages.info(EditorScreen.loadPreset(name));
        return 1;
    }

    private static int savePanelPreset(String name) {
        ClientMessages.info(EditorScreen.savePreset(name));
        return 1;
    }

    private static int deletePanelPreset(String name) {
        ClientMessages.info(EditorScreen.deletePreset(name));
        return 1;
    }

    private static int setPanelGroup(String name) {
        ClientMessages.info(EditorScreen.setGroupName(name));
        return 1;
    }

    private static int scrollPanel(int pixels) {
        String msg = EditorScreen.scrollBy(pixels);
        ClientMessages.info(msg);
        return 1;
    }

    /** {@code panel params <行>}：把一整个参数行灌回面板（无头验证 / 参数分享）。 */
    private static int importPanelParams(String line) {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen screen)) {
            ClientMessages.warn("面板没开（先 /particlex panel）。");
            return 0;
        }
        EditorScreen.importParamsFromCommand(line);
        ClientMessages.info("参数已导入面板（" + line.length() + " 字符）。");
        return 1;
    }

    private static int switchPanelTab(int index) {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof EditorScreen screen)) {
            ClientMessages.warn("面板没开（先 /particlex panel）。");
            return 0;
        }
        EditorScreen.switchTabFromCommand(index);
        ClientMessages.info("面板页：" + screen.tabName());
        return 1;
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> stats() {
        LiteralArgumentBuilder<FabricClientCommandSource> count =
                ClientCommandManager.literal("count").executes(ctx -> {
                    Minecraft mc = Minecraft.getInstance();
                    // 26.3 的 countParticles() 返回的是给调试屏用的描述串，不是计数。
                    String total = mc.particleEngine != null ? mc.particleEngine.countParticles() : "n/a";
                    ClientMessages.info("引擎：" + total + "；本模组托管："
                            + ParticleRunner.countManaged() + "；组数：" + ParticleRunner.groupCount());
                    return ParticleRunner.countManaged();
                });

        LiteralArgumentBuilder<FabricClientCommandSource> dump =
                ClientCommandManager.literal("dump")
                        .then(ClientCommandManager.argument("group", StringArgumentType.string())
                                .executes(ctx -> {
                                    String group = StringArgumentType.getString(ctx, "group");
                                    for (String line : ParticleRunner.describeGroup(group, 5)) {
                                        ClientMessages.info(line);
                                    }
                                    return 1;
                                }));

        return ClientCommandManager.literal("stats").then(count).then(dump);
    }

    /**
     * 调整每个渲染组的粒子数上限。
     *
     * <p>原版把这几个常量写死在 {@code ParticleGroup.add} 里（16384 硬上限、
     * 12288 起二次衰减），没有配置文件可改，所以只能由本模组改写判定
     * （见 {@code ParticleCap} 与 {@code ParticleGroupMixin}）。
     *
     * <p>不带参数时只报告当前值，方便确认改动有没有生效。
     */
    private static LiteralArgumentBuilder<FabricClientCommandSource> cap() {
        return ClientCommandManager.literal("cap")
                .executes(ctx -> {
                    int cap = ParticleCap.get();
                    ClientMessages.info(cap == ParticleCap.DEFAULT
                            ? "每渲染组上限：" + cap + "（原版默认）"
                            : "每渲染组上限：" + cap + "（已放开，默认 " + ParticleCap.DEFAULT + "）");
                    return cap;
                })
                .then(ClientCommandManager.argument("value", DefaultedArgumentType.IntArg.of(0, ParticleCap.MAX, ParticleCap.DEFAULT))
                        .executes(ctx -> {
                            int value = DefaultedArgumentType.IntArg.get(ctx, "value", 0);
                            int now = ParticleCap.set(value);
                            if (now == ParticleCap.DEFAULT) {
                                ClientMessages.info("每渲染组上限已恢复为原版默认 " + now + "。");
                            } else {
                                ClientMessages.info("每渲染组上限已设为 " + now
                                        + "。注意原版粒子也共用这个额度，调大之后卡顿会一起变多。");
                            }
                            return now;
                        }));
    }

    /**
     * {@code /particlex bench}：跑一组固定场景，输出每帧毫秒数。
     *
     * <p>存在的理由见 {@code engine/06-路线与验证.md} §1.2：整个自研引擎方案
     * 建立在「原版粒子在游戏里其实不够快」这个**未测量的前提**上。网页端的
     * 31.78ms/tick 不能外推——那是 JS 跑仿真，这里是 JVM 跑字节码，且网页不渲染。
     * 没有游戏内的数字，后面所有取舍（先做容量还是先做表现）都是猜的。
     *
     * <p>之所以不让人手动看 F3：fps 是毫秒的倒数，非线性。60→30fps 是每帧
     * 16.7→33.3ms（差 16.6ms），120→90fps 每帧只差 2.8ms，看着"掉了 30 帧"
     * 实际只差 2.8ms。判断拐点必须看毫秒且要取均值，这正是自动化该做的。
     */
    private static LiteralArgumentBuilder<FabricClientCommandSource> bench() {
        LiteralArgumentBuilder<FabricClientCommandSource> sweep =
                ClientCommandManager.literal("sweep").executes(ctx -> {
                    BenchRunner.startSweep();
                    ClientMessages.info("开始扫描（5 个数量级 + 3 组合成表达式 + 真实造型表达式），每个场景预热 "
                            + BenchRunner.warmupFrames() + " 帧采样 " + BenchRunner.sampleFrames()
                            + " 帧，结果逐条打在聊天栏，也可 GET /bench 取 JSON。");
                    return 1;
                });

        LiteralArgumentBuilder<FabricClientCommandSource> one =
                ClientCommandManager.literal("one")
                        .executes(ctx -> {
                            BenchRunner.startOne(1000, 0, 0);
                            ClientMessages.info("开始单场景：count=1000 chars=0 kind=0（全默认值）");
                            return 1;
                        })
                        .then(ClientCommandManager.argument("count", DefaultedArgumentType.IntArg.of(1, ParticleCap.MAX, 1000))
                                .then(ClientCommandManager.argument("chars", DefaultedArgumentType.IntArg.of(0, 4000, 0))
                                        .then(ClientCommandManager.argument("kind", DefaultedArgumentType.IntArg.of(0, 5, 0))
                                                .executes(ctx -> {
                                                    int count = DefaultedArgumentType.IntArg.get(ctx, "count", 1000);
                                                    int chars = DefaultedArgumentType.IntArg.get(ctx, "chars", 0);
                                                    int kind = DefaultedArgumentType.IntArg.get(ctx, "kind", 0);
                                                    BenchRunner.startOne(count, chars, kind);
                                                    ClientMessages.info("开始单场景：count=" + count
                                                            + " chars=" + chars + " kind=" + kind
                                                            + "（0/1=赋值 2=算术 3=数学 4=真实造型 5=真实造型关批量化）");
                                                    return 1;
                                                }))
                                        .executes(ctx -> {
                                            int count = DefaultedArgumentType.IntArg.get(ctx, "count", 1000);
                                            int chars = DefaultedArgumentType.IntArg.get(ctx, "chars", 0);
                                            BenchRunner.startOne(count, chars, 0);
                                            ClientMessages.info("开始单场景：count=" + count + " chars=" + chars);
                                            return 1;
                                        }))
                                .executes(ctx -> {
                                    int count = DefaultedArgumentType.IntArg.get(ctx, "count", 1000);
                                    BenchRunner.startOne(count, 0, 0);
                                    ClientMessages.info("开始单场景：count=" + count);
                                    return 1;
                                }));

        LiteralArgumentBuilder<FabricClientCommandSource> stop =
                ClientCommandManager.literal("stop").executes(ctx -> {
                    if (!BenchRunner.isRunning()) {
                        ClientMessages.info("没有在跑的基准测试。");
                        return 0;
                    }
                    BenchRunner.stop("手动中止");
                    return 1;
                });

        LiteralArgumentBuilder<FabricClientCommandSource> sample =
                ClientCommandManager.literal("sample").executes(ctx -> {
                    BenchRunner.startSample("只采样");
                    ClientMessages.info("开始只采样（不铺粒子、不清粒子）："
                            + "预热 " + BenchRunner.warmupFrames() + " 帧采样 "
                            + BenchRunner.sampleFrames() + " 帧。");
                    return 1;
                });

        return ClientCommandManager.literal("bench").then(sweep).then(one).then(sample).then(stop)
                .then(ClientCommandManager.literal("expr").executes(ctx -> {
                    ClientMessages.info("[exprbench] 开始纯 CPU 微基准（不碰粒子、不碰渲染）…");
                    String report = ExprBench.run();
                    for (String line : report.split("\n")) {
                        ClientMessages.info(line);
                    }
                    return 1;
                }));
    }

    /**
     * {@code /particlex engine}：自研引擎的验证入口。
     *
     * <p>它做的是「在旁边另开一条粒子通道」，不是替换原版：注册一个独立的
     * {@code ParticleRenderType}，粒子由 {@code EngineParticleGroup} 管理（容量闸门被
     * override 掉），渲染填 {@code QuadParticleRenderState} 交回原版 quad 粒子管线 ——
     * 那条管线在 Iris 的覆盖表里，所以光影开着也照常画，而且带光照。
     *
     * <p>能看出的差别（原版画不出来）：quad 不是永远正对相机的。平躺的那种躺在
     * XZ 平面上绕 Y 自转，侧面看是一条线；竖立的那种绕 Y 轴自转，正上方看是一条线。
     * 原版 {@code FacingCameraMode} 只有 LOOKAT_XYZ / LOOKAT_Y 两个常量，表达不了这些。
     */
    /**
     * spawn 的默认参数。定义处和 run 体的回落值必须用同一组常量 ——
     * 这里踩过两次：参数链上少传一层会静默回落成写死的旧值，命令回显说一套、实际跑另一套。
     *
     * <p>size 1.5：默认大小是给"看形状"用的，不是给"看粒子"用的。屏幕投影与 size 成正比，
     * 所以它正好是原来 3.0 的一半 —— 3.0 时一片 400 颗的环带粒子会互相压叠，形状轮廓糊成
     * 一坨；减半后颗粒感还在、轮廓清楚。要更亮更糊可以手动调大 size，或用 engine look
     * 单独放尺寸（后者不改变各个造型的默认值）。
     */
    private static final int SPAWN_COUNT = 200;
    private static final int SPAWN_MODE = EngineParticles.MODE_BILLBOARD;
    /**
     * 1.5 是"形状轮廓还看得出、粒子之间不互相压叠"的平衡点：正好是原来 3.0 的一半投影，
     * 中心的亮核仍够 bloom 采集。再小就缩成一个硬点（1.0 时屏幕上只剩几个像素），
     * 再大颗粒会叠成一片糊。实测 3.0 → 1.5 之后同一片环带的粒子之间有了空隙。
     */
    private static final double SPAWN_SIZE = 1.5;
    /** 六种造型共用的默认粒子大小，与 {@link #SPAWN_SIZE} 保持一致。 */
    private static final double SHAPE_SIZE = 1.5;

    /**
     * 蝴蝶的「每颗大小」默认值。
     *
     * <p>比别的形状小一个量级：一只蝴蝶 120 颗挤在不到半格展长里，用 1.5 的话颗粒自身
     * 比翅脉还宽，加法混合会把翅膀糊成一根光棒。0.12 时相邻颗粒刚好咬合、边缘还能看出点。
     */
    private static final double BUTTERFLY_SIZE = 0.12;
    /**
     * 点云的「每颗大小」默认值。
     *
     * <p>只在文件里显式给了 size 列、或者用户手填了 size 参数时才用得上；正常情况
     * 走 {@link CloudUtil#autoSize}，按实测点距推。
     */
    private static final double CLOUD_SIZE = 0.10;

    private static final int SPAWN_LIGHT = EngineParticle.LIGHT_FULL;

    private static LiteralArgumentBuilder<FabricClientCommandSource> engine() {
        LiteralArgumentBuilder<FabricClientCommandSource> spawn =
                ClientCommandManager.literal("spawn")
                        .then(ClientCommandManager.argument("count", DefaultedArgumentType.IntArg.of(1, 200000, SPAWN_COUNT))
                                .then(ClientCommandManager.argument("mode", DefaultedArgumentType.IntArg.of(0, 2, SPAWN_MODE))
                                        .then(ClientCommandManager.argument("size", DefaultedArgumentType.DoubleArg.of(0.1, 20.0, SPAWN_SIZE))
                                                .then(ClientCommandManager.argument("light", DefaultedArgumentType.IntArg.of(0, 1, SPAWN_LIGHT))
                                                        .executes(ctx -> spawnEngine(
                                                                DefaultedArgumentType.IntArg.get(ctx, "count", SPAWN_COUNT),
                                                                DefaultedArgumentType.IntArg.get(ctx, "mode", SPAWN_MODE),
                                                                DefaultedArgumentType.DoubleArg.get(ctx, "size", SPAWN_SIZE),
                                                                DefaultedArgumentType.IntArg.get(ctx, "light", SPAWN_LIGHT))))
                                                .executes(ctx -> spawnEngine(
                                                        DefaultedArgumentType.IntArg.get(ctx, "count", SPAWN_COUNT),
                                                        DefaultedArgumentType.IntArg.get(ctx, "mode", SPAWN_MODE),
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "size", SPAWN_SIZE),
                                                        SPAWN_LIGHT)))
                                        .executes(ctx -> spawnEngine(
                                                DefaultedArgumentType.IntArg.get(ctx, "count", SPAWN_COUNT),
                                                DefaultedArgumentType.IntArg.get(ctx, "mode", SPAWN_MODE),
                                                SPAWN_SIZE, SPAWN_LIGHT)))
                                .executes(ctx -> spawnEngine(
                                        DefaultedArgumentType.IntArg.get(ctx, "count", SPAWN_COUNT),
                                        SPAWN_MODE, SPAWN_SIZE, SPAWN_LIGHT)))
                        .executes(ctx -> spawnEngine(SPAWN_COUNT, SPAWN_MODE, SPAWN_SIZE, SPAWN_LIGHT));

        LiteralArgumentBuilder<FabricClientCommandSource> info =
                ClientCommandManager.literal("info").executes(ctx -> {
                    int managed = EngineParticles.countManaged();
                    // 挂起的不算「不在场」：它们还在组里、还占内存，只是不推进不画。
                    // 回显里单独列出来，否则开了 range 之后这颗数看着像掉粒子。
                    int suspended = EngineParticles.countSuspended();
                    ClientMessages.info("自研引擎：在场 " + managed
                            + (suspended > 0 ? " 颗（其中挂起 " + suspended + " 颗）" : " 颗")
                            + " | 图集 " + EngineParticles.spriteKey()
                            + " | 引擎统计 " + Minecraft.getInstance().particleEngine.countParticles()
                            + " | cap " + ParticleCap.get());
                    return managed;
                });

        LiteralArgumentBuilder<FabricClientCommandSource> bbox =
                ClientCommandManager.literal("bbox").executes(ctx -> {
                    EngineParticleGroup group = EngineParticleGroup.current();
                    Minecraft mc = Minecraft.getInstance();
                    Vec3 eye = mc.player == null ? Vec3.ZERO : mc.player.getEyePosition();
                    Vec3 look = mc.player == null ? Vec3.ZERO : mc.player.getLookAngle();
                    ClientMessages.info("包围盒 " + (group == null ? "无组"
                            : "[" + EngineParticles.currentGroup() + "] " + group.describeBounds(EngineParticles.currentGroup()))
                            + " | 眼(" + String.format("%.2f,%.2f,%.2f", eye.x, eye.y, eye.z)
                            + ") 视线(" + String.format("%.2f,%.2f,%.2f", look.x, look.y, look.z)
                            + ") pitch=" + String.format("%.1f", mc.player == null ? 0.0 : mc.player.getXRot()));
                    return 1;
                });

        LiteralArgumentBuilder<FabricClientCommandSource> clear =
                ClientCommandManager.literal("clear")
                        .executes(ctx -> {
                            EngineParticleGroup group = EngineParticleGroup.current();
                            if (group == null) {
                                ClientMessages.info("自研引擎还没有粒子组。");
                                return 0;
                            }
                            // 直接 remove 让 isAlive() 为 false，tickParticles 下一轮会把它们摘掉
                            ClientMessages.info("已清空分组 " + EngineParticles.currentGroup() + "："
                                    + group.clearGroup(EngineParticles.currentGroup()) + " 颗"
                                    + "（其它分组不受影响，`engine clear all` 才是全清）");
                            return 1;
                        })
                        .then(ClientCommandManager.literal("all").executes(ctx -> {
                            EngineParticleGroup group = EngineParticleGroup.current();
                            if (group == null) {
                                ClientMessages.info("自研引擎还没有粒子组。");
                                return 0;
                            }
                            ClientMessages.info("已清空全部分组：" + group.clearGroup(null) + " 颗。");
                            return 1;
                        }));

        LiteralArgumentBuilder<FabricClientCommandSource> group =
                ClientCommandManager.literal("group")
                        .then(ClientCommandManager.literal("diag").executes(ctx -> {
                            ClientMessages.info("分组自愈：" + EngineParticles.groupDiagnostics());
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("list").executes(ctx -> {
                            java.util.Map<String, Integer> counts = EngineParticles.groupCounts();
                            if (counts.isEmpty()) {
                                ClientMessages.info("还没有引擎粒子。");
                                return 0;
                            }
                            StringBuilder sb = new StringBuilder("分组（当前 = ")
                                    .append(EngineParticles.currentGroup()).append("）：");
                            boolean first = true;
                            for (java.util.Map.Entry<String, Integer> e : counts.entrySet()) {
                                if (!first) {
                                    sb.append(" · ");
                                }
                                sb.append(e.getKey()).append(' ').append(e.getValue());
                                first = false;
                            }
                            ClientMessages.info(sb.toString());
                            return counts.size();
                        }))
                        .then(ClientCommandManager.literal("default").executes(ctx -> {
                            EngineParticles.setCurrentGroup("default");
                            ClientMessages.info("当前分组：default（新粒子进这里，指令也只作用在这里）");
                            return 1;
                        }))
                        .then(ClientCommandManager.argument("name", StringArgumentType.word()).executes(ctx -> {
                            String name = StringArgumentType.getString(ctx, "name");
                            EngineParticles.setCurrentGroup(name);
                            ClientMessages.info("当前分组：" + EngineParticles.currentGroup()
                                    + "（现有 " + EngineParticles.countIn(EngineParticles.currentGroup())
                                    + " 颗；之后生成/力场/清理都只作用于这组）");
                            return 1;
                        }));

        LiteralArgumentBuilder<FabricClientCommandSource> channel =
                ClientCommandManager.literal("channel")
                        .executes(ctx -> applyChannel(0))
                        .then(ClientCommandManager.argument("id", DefaultedArgumentType.IntArg.of(0, 2, 0))
                                .executes(ctx -> applyChannel(DefaultedArgumentType.IntArg.get(ctx, "id", 0))));

        LiteralArgumentBuilder<FabricClientCommandSource> glow =
                ClientCommandManager.literal("glow")
                        .executes(ctx -> applyGlow(1))
                        .then(ClientCommandManager.argument("layers", DefaultedArgumentType.IntArg.of(1, 3, 1))
                                .executes(ctx -> applyGlow(DefaultedArgumentType.IntArg.get(ctx, "layers", 1))));

        LiteralArgumentBuilder<FabricClientCommandSource> breathe =
                ClientCommandManager.literal("breathe")
                        .executes(ctx -> applyBreathe(0))
                        .then(ClientCommandManager.argument("percent", DefaultedArgumentType.IntArg.of(0, 50, 0))
                                .executes(ctx -> applyBreathe(DefaultedArgumentType.IntArg.get(ctx, "percent", 0))));

        // speed 下界放到 0：写 pulse 0 0 是"关掉脉动"的自然写法，
        // 原来下界是 1，`pulse 0 0` 会报 "Integer must be between 1 and 40"
        // 而 percent 已经生效一半，最容易被当成"命令成功了"。
        LiteralArgumentBuilder<FabricClientCommandSource> pulse =
                ClientCommandManager.literal("pulse")
                        .executes(ctx -> applyPulse(0, 5))
                        .then(ClientCommandManager.argument("percent", DefaultedArgumentType.IntArg.of(0, 60, 0))
                                .executes(ctx -> applyPulse(
                                        DefaultedArgumentType.IntArg.get(ctx, "percent", 0), 5))
                                .then(ClientCommandManager.argument("speed", DefaultedArgumentType.IntArg.of(0, 40, 5))
                                        .executes(ctx -> applyPulse(
                                                DefaultedArgumentType.IntArg.get(ctx, "percent", 0),
                                                DefaultedArgumentType.IntArg.get(ctx, "speed", 5)))));

        LiteralArgumentBuilder<FabricClientCommandSource> pulsewave =
                ClientCommandManager.literal("pulsewave")
                        .executes(ctx -> applyPulseWave(0))
                        .then(ClientCommandManager.argument("on", DefaultedArgumentType.IntArg.of(0, 1, 0))
                                .executes(ctx -> applyPulseWave(DefaultedArgumentType.IntArg.get(ctx, "on", 0))));

        LiteralArgumentBuilder<FabricClientCommandSource> range =
                ClientCommandManager.literal("range")
                        .executes(ctx -> showRange())
                        .then(ClientCommandManager.literal("off").executes(ctx -> applyRange(0.0, 0.0)))
                        .then(ClientCommandManager.argument("near",
                                        DefaultedArgumentType.DoubleArg.of(0.0, 4096.0, 64.0))
                                .executes(ctx -> applyRange(
                                        DefaultedArgumentType.DoubleArg.get(ctx, "near", 64.0), 0.0))
                                .then(ClientCommandManager.argument("far",
                                                DefaultedArgumentType.DoubleArg.of(0.0, 4096.0, 80.0))
                                        .executes(ctx -> applyRange(
                                                DefaultedArgumentType.DoubleArg.get(ctx, "near", 64.0),
                                                DefaultedArgumentType.DoubleArg.get(ctx, "far", 80.0)))));

        LiteralArgumentBuilder<FabricClientCommandSource> gravity =
                ClientCommandManager.literal("gravity")
                        .executes(ctx -> applyGravity(0.05))
                        .then(ClientCommandManager.argument("accel",
                                        DefaultedArgumentType.DoubleArg.of(-20.0, 20.0, 0.05))
                                .executes(ctx -> applyGravity(
                                        DefaultedArgumentType.DoubleArg.get(ctx, "accel", 0.05))));

        LiteralArgumentBuilder<FabricClientCommandSource> drag =
                ClientCommandManager.literal("drag")
                        .executes(ctx -> applyDrag(0.96))
                        .then(ClientCommandManager.argument("keep",
                                        DefaultedArgumentType.DoubleArg.of(0.0, 1.0, 0.96))
                                .executes(ctx -> applyDrag(
                                        DefaultedArgumentType.DoubleArg.get(ctx, "keep", 0.96))));

        LiteralArgumentBuilder<FabricClientCommandSource> wind =
                ClientCommandManager.literal("wind")
                        .executes(ctx -> applyWind(0.02, 0.0, 0.0))
                        .then(ClientCommandManager.argument("x", DefaultedArgumentType.DoubleArg.of(-20.0, 20.0, 0.02))
                                .executes(ctx -> applyWind(
                                        DefaultedArgumentType.DoubleArg.get(ctx, "x", 0.02), 0.0, 0.0))
                                .then(ClientCommandManager.argument("y", DefaultedArgumentType.DoubleArg.of(-20.0, 20.0, 0.0))
                                        .executes(ctx -> applyWind(
                                                DefaultedArgumentType.DoubleArg.get(ctx, "x", 0.02),
                                                DefaultedArgumentType.DoubleArg.get(ctx, "y", 0.0), 0.0))
                                        .then(ClientCommandManager.argument("z",
                                                        DefaultedArgumentType.DoubleArg.of(-20.0, 20.0, 0.0))
                                                .executes(ctx -> applyWind(
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "x", 0.02),
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "y", 0.0),
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "z", 0.0))))));

        LiteralArgumentBuilder<FabricClientCommandSource> wave =
                ClientCommandManager.literal("wave")
                        .executes(ctx -> applyWave(0.04, 0.10))
                        .then(ClientCommandManager.argument("accel",
                                        DefaultedArgumentType.DoubleArg.of(-20.0, 20.0, 0.04))
                                .executes(ctx -> applyWave(
                                        DefaultedArgumentType.DoubleArg.get(ctx, "accel", 0.04), 0.10))
                                .then(ClientCommandManager.argument("speed",
                                                DefaultedArgumentType.DoubleArg.of(0.001, 20.0, 0.10))
                                        .executes(ctx -> applyWave(
                                                DefaultedArgumentType.DoubleArg.get(ctx, "accel", 0.04),
                                                DefaultedArgumentType.DoubleArg.get(ctx, "speed", 0.10)))));
        LiteralArgumentBuilder<FabricClientCommandSource> attract =
                ClientCommandManager.literal("attract")
                        .executes(ctx -> attractTo(0.30, 0.0))
                        .then(ClientCommandManager.argument("strength",
                                        DefaultedArgumentType.DoubleArg.of(-50.0, 50.0, 0.30))
                                // 单参数也要能跑：面板导出的 batch 里就是 "attract 0.4" 一条，
                                // 之前只把 executes 挂在 capture 上，这条会被判成「不完整的命令」。
                                .executes(ctx -> attractTo(
                                        DefaultedArgumentType.DoubleArg.get(ctx, "strength", 0.30), 0.0))
                                .then(ClientCommandManager.argument("capture",
                                                DefaultedArgumentType.DoubleArg.of(0.0, 64.0, 0.0))
                                        .executes(ctx -> attractTo(
                                                DefaultedArgumentType.DoubleArg.get(ctx, "strength", 0.30),
                                                DefaultedArgumentType.DoubleArg.get(ctx, "capture", 0.0)))));

        LiteralArgumentBuilder<FabricClientCommandSource> vortex =
                ClientCommandManager.literal("vortex")
                        .executes(ctx -> applyVortex(0.40, 4.0, 12.0))
                        .then(ClientCommandManager.argument("strength",
                                        DefaultedArgumentType.DoubleArg.of(-50.0, 50.0, 0.40))
                                .then(ClientCommandManager.argument("radius",
                                                DefaultedArgumentType.DoubleArg.of(0.1, 512.0, 4.0))
                                        .then(ClientCommandManager.argument("reach",
                                                        DefaultedArgumentType.DoubleArg.of(0.1, 1024.0, 12.0))
                                                .executes(ctx -> applyVortex(
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "strength", 0.40),
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "radius", 4.0),
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "reach", 12.0))))
                                        .executes(ctx -> applyVortex(
                                                DefaultedArgumentType.DoubleArg.get(ctx, "strength", 0.40),
                                                DefaultedArgumentType.DoubleArg.get(ctx, "radius", 4.0), 12.0)))
                                .executes(ctx -> applyVortex(
                                        DefaultedArgumentType.DoubleArg.get(ctx, "strength", 0.40), 4.0, 12.0)));
        LiteralArgumentBuilder<FabricClientCommandSource> zone =
                ClientCommandManager.literal("zone")
                        .executes(ctx -> applyZoneHere(8.0, 0.35))
                        .then(ClientCommandManager.literal("off").executes(ctx -> applyZoneOff()))
                        .then(ClientCommandManager.literal("at")
                                .then(ClientCommandManager.argument("x",
                                                DefaultedArgumentType.DoubleArg.of(-3.0E7, 3.0E7, 0.0))
                                        .executes(ctx -> applyZoneAt(
                                                DefaultedArgumentType.DoubleArg.get(ctx, "x", 0.0), 0.0, 0.0, 8.0, 0.35))
                                        .then(ClientCommandManager.argument("y",
                                                        DefaultedArgumentType.DoubleArg.of(-3.0E7, 3.0E7, 0.0))
                                                .executes(ctx -> applyZoneAt(
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "x", 0.0),
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "y", 0.0),
                                                        0.0, 8.0, 0.35))
                                                .then(ClientCommandManager.argument("z",
                                                                DefaultedArgumentType.DoubleArg.of(-3.0E7, 3.0E7, 0.0))
                                                        .executes(ctx -> applyZoneAt(
                                                                DefaultedArgumentType.DoubleArg.get(ctx, "x", 0.0),
                                                                DefaultedArgumentType.DoubleArg.get(ctx, "y", 0.0),
                                                                DefaultedArgumentType.DoubleArg.get(ctx, "z", 0.0),
                                                                8.0, 0.35))
                                                        .then(ClientCommandManager.argument("radius",
                                                                        DefaultedArgumentType.DoubleArg.of(0.1, 512.0, 8.0))
                                                                .then(ClientCommandManager.argument("soft",
                                                                                DefaultedArgumentType.DoubleArg.of(0.0, 1.0, 0.35))
                                                                        .executes(ctx -> applyZoneAt(
                                                                                DefaultedArgumentType.DoubleArg.get(ctx, "x", 0.0),
                                                                                DefaultedArgumentType.DoubleArg.get(ctx, "y", 0.0),
                                                                                DefaultedArgumentType.DoubleArg.get(ctx, "z", 0.0),
                                                                                DefaultedArgumentType.DoubleArg.get(ctx, "radius", 8.0),
                                                                                DefaultedArgumentType.DoubleArg.get(ctx, "soft", 0.35))))
                                                                .executes(ctx -> applyZoneAt(
                                                                        DefaultedArgumentType.DoubleArg.get(ctx, "x", 0.0),
                                                                        DefaultedArgumentType.DoubleArg.get(ctx, "y", 0.0),
                                                                        DefaultedArgumentType.DoubleArg.get(ctx, "z", 0.0),
                                                                        // 必须从 ctx 取：写死 8.0 会让 `zone at x y z 0.6` 静默用 8 格，
                                                                        // 实测表现为「球心偏半边了还是整团在掉」，看着像作用域没生效。
                                                                        DefaultedArgumentType.DoubleArg.get(ctx, "radius", 8.0),
                                                                        0.35)))))))
                        .then(ClientCommandManager.argument("radius",
                                        DefaultedArgumentType.DoubleArg.of(0.1, 512.0, 8.0))
                                .then(ClientCommandManager.argument("soft",
                                                DefaultedArgumentType.DoubleArg.of(0.0, 1.0, 0.35))
                                        .executes(ctx -> applyZoneHere(
                                                DefaultedArgumentType.DoubleArg.get(ctx, "radius", 8.0),
                                                DefaultedArgumentType.DoubleArg.get(ctx, "soft", 0.35))))
                                .executes(ctx -> applyZoneHere(
                                        DefaultedArgumentType.DoubleArg.get(ctx, "radius", 8.0), 0.35)));

        // 四维转角速度倍率。三个转角速度本身是互质常量（刻意不让它周期性回到原位），
        // 所以这里只开放一个整体倍率 —— 拆成三条独立速度会破坏那个性质。
        LiteralArgumentBuilder<FabricClientCommandSource> rot4d =
                ClientCommandManager.literal("rot4d")
                        .executes(ctx -> runRot4d(100.0))
                        .then(ClientCommandManager.argument("percent", DefaultedArgumentType.DoubleArg.of(0.0, 400.0, 100.0))
                                .executes(ctx -> runRot4d(
                                        DefaultedArgumentType.DoubleArg.get(ctx, "percent", 100.0))));

        LiteralArgumentBuilder<FabricClientCommandSource> axis =
                ClientCommandManager.literal("axis")
                        .executes(ctx -> applySpinAxis(0.0, 1.0, 0.0))
                        .then(ClientCommandManager.literal("reset")
                                .executes(ctx -> applySpinAxis(0.0, 1.0, 0.0)))
                        .then(ClientCommandManager.argument("x", DefaultedArgumentType.DoubleArg.of(-100.0, 100.0, 0.0))
                                .executes(ctx -> applySpinAxis(
                                        DefaultedArgumentType.DoubleArg.get(ctx, "x", 0.0), 1.0, 0.0))
                                .then(ClientCommandManager.argument("y", DefaultedArgumentType.DoubleArg.of(-100.0, 100.0, 1.0))
                                        .executes(ctx -> applySpinAxis(
                                                DefaultedArgumentType.DoubleArg.get(ctx, "x", 0.0),
                                                DefaultedArgumentType.DoubleArg.get(ctx, "y", 1.0), 0.0))
                                        .then(ClientCommandManager.argument("z", DefaultedArgumentType.DoubleArg.of(-100.0, 100.0, 0.0))
                                                .executes(ctx -> applySpinAxis(
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "x", 0.0),
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "y", 1.0),
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "z", 0.0))))));

        LiteralArgumentBuilder<FabricClientCommandSource> color =
                ClientCommandManager.literal("color")
                        .executes(ctx -> applyTint(0.0, 100.0))
                        .then(ClientCommandManager.literal("reset")
                                .executes(ctx -> applyTint(0.0, 100.0)))
                        .then(ClientCommandManager.argument("hue", DefaultedArgumentType.DoubleArg.of(-720.0, 720.0, 0.0))
                                .executes(ctx -> applyTint(DefaultedArgumentType.DoubleArg.get(ctx, "hue", 0.0), 100.0))
                                .then(ClientCommandManager.argument("saturation", DefaultedArgumentType.DoubleArg.of(0.0, 400.0, 100.0))
                                        .executes(ctx -> applyTint(
                                                DefaultedArgumentType.DoubleArg.get(ctx, "hue", 0.0),
                                                DefaultedArgumentType.DoubleArg.get(ctx, "saturation", 100.0)))));

        LiteralArgumentBuilder<FabricClientCommandSource> orient =
                ClientCommandManager.literal("orient")
                        .executes(ctx -> applyOrient(0.0, 0.0, 0.0))
                        .then(ClientCommandManager.literal("reset")
                                .executes(ctx -> applyOrient(0.0, 0.0, 0.0)))
                        .then(ClientCommandManager.argument("x", DefaultedArgumentType.DoubleArg.of(-100.0, 100.0, 0.0))
                                .executes(ctx -> applyOrient(
                                        DefaultedArgumentType.DoubleArg.get(ctx, "x", 0.0), 0.0, 0.0))
                                .then(ClientCommandManager.argument("y", DefaultedArgumentType.DoubleArg.of(-100.0, 100.0, 0.0))
                                        .executes(ctx -> applyOrient(
                                                DefaultedArgumentType.DoubleArg.get(ctx, "x", 0.0),
                                                DefaultedArgumentType.DoubleArg.get(ctx, "y", 0.0), 0.0))
                                        .then(ClientCommandManager.argument("z", DefaultedArgumentType.DoubleArg.of(-100.0, 100.0, 1.0))
                                                .executes(ctx -> applyOrient(
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "x", 0.0),
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "y", 0.0),
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "z", 1.0))))));

        LiteralArgumentBuilder<FabricClientCommandSource> spin =
                ClientCommandManager.literal("spin")
                        .executes(ctx -> applySpin(12.0))
                        .then(ClientCommandManager.literal("off")
                                .executes(ctx -> applySpin(0.0)))
                        .then(ClientCommandManager.argument("degreesPerSecond",
                                        DefaultedArgumentType.DoubleArg.of(-3000.0, 3000.0, 12.0))
                                .executes(ctx -> applySpin(
                                        DefaultedArgumentType.DoubleArg.get(ctx, "degreesPerSecond", 12.0))));

        LiteralArgumentBuilder<FabricClientCommandSource> forces =
                ClientCommandManager.literal("forces")
                        .then(ClientCommandManager.literal("clear").executes(ctx -> {
                            int n = EngineParticles.clearForces();
                            ClientMessages.info("力场已清空（位置保持不动），处理 " + n + " 颗");
                            return n;
                        }))
                        .then(ClientCommandManager.literal("check").executes(ctx -> {
                            ClientMessages.info(EngineParticles.verifyAdditivity());
                            return 1;
                        }));

        LiteralArgumentBuilder<FabricClientCommandSource> collide =
                ClientCommandManager.literal("collide")
                        .then(ClientCommandManager.argument("on", DefaultedArgumentType.IntArg.of(0, 1, 1))
                                .then(ClientCommandManager.argument("bounce",
                                                DefaultedArgumentType.DoubleArg.of(0.0, 4.0, 0.4))
                                        .then(ClientCommandManager.argument("scatter",
                                                        DefaultedArgumentType.DoubleArg.of(0.0, 20.0, 0.6))
                                                .then(ClientCommandManager.argument("friction",
                                                                DefaultedArgumentType.DoubleArg.of(0.0, 4.0, 0.55))
                                                        .executes(ctx -> applyCollide(
                                                                DefaultedArgumentType.IntArg.get(ctx, "on", 1) != 0,
                                                                DefaultedArgumentType.DoubleArg.get(ctx, "bounce", 0.4),
                                                                DefaultedArgumentType.DoubleArg.get(ctx, "scatter", 0.6),
                                                                DefaultedArgumentType.DoubleArg.get(ctx, "friction", 0.55))))
                                                .executes(ctx -> applyCollide(
                                                        DefaultedArgumentType.IntArg.get(ctx, "on", 1) != 0,
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "bounce", 0.4),
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "scatter", 0.6),
                                                        0.55)))
                                        .executes(ctx -> applyCollide(
                                                DefaultedArgumentType.IntArg.get(ctx, "on", 1) != 0,
                                                DefaultedArgumentType.DoubleArg.get(ctx, "bounce", 0.4),
                                                0.6, 0.55)))
                                .executes(ctx -> applyCollide(
                                        DefaultedArgumentType.IntArg.get(ctx, "on", 1) != 0, 0.4, 0.6, 0.55)))
                        .executes(ctx -> applyCollide(true, 0.4, 0.6, 0.55));

        // 每一层都从 ctx 取参数，而不是逐层手工往下传：漏传过 age，会静默回落默认值且不报错。
        LiteralArgumentBuilder<FabricClientCommandSource> life =
                ClientCommandManager.literal("life")
                        .executes(ctx -> runLife(ctx))
                        .then(ClientCommandManager.argument("ticks", DefaultedArgumentType.IntArg.of(1, 200000, 600))
                                .executes(ctx -> runLife(ctx))
                                .then(ClientCommandManager.argument("fadein", DefaultedArgumentType.IntArg.of(0, 200000, 40))
                                        .executes(ctx -> runLife(ctx))
                                        .then(ClientCommandManager.argument("fadeout",
                                                        DefaultedArgumentType.IntArg.of(0, 200000, 120))
                                                .executes(ctx -> runLife(ctx))
                                                .then(ClientCommandManager.argument("endscale",
                                                                DefaultedArgumentType.DoubleArg.of(0.0, 20.0, 0.35))
                                                        .executes(ctx -> runLife(ctx))
                                                        .then(ClientCommandManager.argument("curve",
                                                                        EnumArgumentType.lifeCurve())
                                                                .executes(ctx -> runLife(ctx)))))));
        LiteralArgumentBuilder<FabricClientCommandSource> expr =
                ClientCommandManager.literal("expr")
                        .then(ClientCommandManager.literal("mode")
                                .executes(ctx -> showExprMode())
                                .then(ClientCommandManager.literal("offset").executes(ctx -> setExprMode(1)))
                                .then(ClientCommandManager.literal("world").executes(ctx -> setExprMode(2)))
                                .then(ClientCommandManager.literal("delta").executes(ctx -> setExprMode(0))))
                        .then(ClientCommandManager.literal("clear").executes(ctx -> {
                            int n = EngineParticles.clearExpression();
                            ClientMessages.info("表达式已摘掉，处理 " + n + " 颗");
                            return n;
                        }))
                        .then(ClientCommandManager.argument("step", DefaultedArgumentType.DoubleArg.of(0.01, 10.0, 1.0))
                                .then(ClientCommandManager.argument("source", StringArgumentType.greedyString())
                                        .executes(ctx -> {
                                            double step = DefaultedArgumentType.DoubleArg.get(ctx, "step", 1.0);
                                            String source = StringArgumentType.getString(ctx, "source");
                                            int n;
                                            try {
                                                n = EngineParticles.applyExpression(source, step);
                                            } catch (RuntimeException e) {
                                                // 语法错时 Parser 直接抛 RuntimeException（消息如
                                                // 「need matrix, function call, ...」），-1 那条只接住「静默返回 null」。
                                                ClientMessages.warn("表达式编译失败：" + e.getMessage());
                                                return -1;
                                            }
                                            if (n < 0) {
                                                ClientMessages.warn("表达式编译失败（报错行在上面）：" + source);
                                            } else if (n == 0) {
                                                ClientMessages.info("表达式已记为当前组的默认值，"
                                                        + "之后铺的粒子会自动带上（现在场上 0 颗）：" + source);
                                            } else {
                                                ClientMessages.info("表达式已挂到 " + n + " 颗：t 步长 "
                                                        + step + "，" + source);
                                            }
                                            return n;
                                        })));

        LiteralArgumentBuilder<FabricClientCommandSource> look =
                ClientCommandManager.literal("look")
                        .executes(ctx -> applyLook(100, 0, 12))
                        .then(ClientCommandManager.argument("size", DefaultedArgumentType.IntArg.of(10, 400, 100))
                                .executes(ctx -> applyLook(
                                        DefaultedArgumentType.IntArg.get(ctx, "size", 100), 0, 12))
                                // alpha 下界是 0：0 表示「跟随粒子自己的 alpha」，不是"禁止"。
                                // 原来写 of(1, 400, 0)，默认值 0 低于下界，`look 100 0` 会被 brigadier 拒。
                                .then(ClientCommandManager.argument("alpha", DefaultedArgumentType.IntArg.of(0, 400, 0))
                                        .then(ClientCommandManager.argument("whiten",
                                                        DefaultedArgumentType.IntArg.of(0, 100, 12))
                                                .executes(ctx -> applyLook(
                                                        DefaultedArgumentType.IntArg.get(ctx, "size", 100),
                                                        DefaultedArgumentType.IntArg.get(ctx, "alpha", 0),
                                                        DefaultedArgumentType.IntArg.get(ctx, "whiten", 12))))
                                        .executes(ctx -> applyLook(
                                                DefaultedArgumentType.IntArg.get(ctx, "size", 100),
                                                DefaultedArgumentType.IntArg.get(ctx, "alpha", 0), 12)))
                                .executes(ctx -> applyLook(
                                        DefaultedArgumentType.IntArg.get(ctx, "size", 100), 0, 12)));
        LiteralArgumentBuilder<FabricClientCommandSource> sprite =
                ClientCommandManager.literal("sprite")
                        .executes(ctx -> applySprite(com.isgk.pc.client.engine.EngineSprite.PROFILE_PLATEAU))
                        .then(ClientCommandManager.argument("profile", DefaultedArgumentType.IntArg.of(
                                        0, com.isgk.pc.client.engine.EngineSprite.profileCount() - 1,
                                        com.isgk.pc.client.engine.EngineSprite.PROFILE_PLATEAU))
                                .executes(ctx -> applySprite(DefaultedArgumentType.IntArg.get(ctx, "profile",
                                        com.isgk.pc.client.engine.EngineSprite.PROFILE_PLATEAU))));

        LiteralArgumentBuilder<FabricClientCommandSource> lum =
                ClientCommandManager.literal("lum")
                        .executes(ctx -> applyLum(80))
                        // 上限开到 400%：光影的 bloom 有阈值，蓝色通道才 0.16 的暖色
                        // 在 100% 时亮度只有 0.55，压不住色调映射；要让它"发光"
                        // 必须能把颜色推到过曝区，剩下的交给 bloom 去扩散。
                        .then(ClientCommandManager.argument("percent",
                                        DefaultedArgumentType.IntArg.of(1, 4000, 80))
                                .executes(ctx -> applyLum(
                                        DefaultedArgumentType.IntArg.get(ctx, "percent", 80))));

        LiteralArgumentBuilder<FabricClientCommandSource> sort =
                ClientCommandManager.literal("sort")
                        .executes(ctx -> applySort(1))
                        .then(ClientCommandManager.argument("on",
                                        DefaultedArgumentType.IntArg.of(0, 1, 1))
                                .executes(ctx -> applySort(
                                        DefaultedArgumentType.IntArg.get(ctx, "on", 1))));

        LiteralArgumentBuilder<FabricClientCommandSource> trail =
                ClientCommandManager.literal("trail")
                        .executes(ctx -> applyTrail(0))
                        .then(ClientCommandManager.argument("segments", DefaultedArgumentType.IntArg.of(0, 4, 0))
                                .executes(ctx -> applyTrail(
                                        DefaultedArgumentType.IntArg.get(ctx, "segments", 0))));
        LiteralArgumentBuilder<FabricClientCommandSource> atten =
                ClientCommandManager.literal("atten")
                        .executes(ctx -> applyAtten(12.0))
                        .then(ClientCommandManager.argument("ref",
                                        DefaultedArgumentType.DoubleArg.of(0.0, 200.0, 12.0))
                                .executes(ctx -> applyAtten(
                                        DefaultedArgumentType.DoubleArg.get(ctx, "ref", 12.0))));

        LiteralArgumentBuilder<FabricClientCommandSource> maxpx =
                ClientCommandManager.literal("maxpx")
                        .executes(ctx -> applyMaxpx(40))
                        .then(ClientCommandManager.argument("pixels",
                                        DefaultedArgumentType.IntArg.of(0, 400, 40))
                                .executes(ctx -> applyMaxpx(
                                        DefaultedArgumentType.IntArg.get(ctx, "pixels", 40))));

        LiteralArgumentBuilder<FabricClientCommandSource> radius =
                ClientCommandManager.literal("radius")
                        .executes(ctx -> setShapeRadius(0.0))
                        .then(ClientCommandManager.argument("cells",
                                        DefaultedArgumentType.DoubleArg.of(0.0, 256.0, 0.0))
                                .executes(ctx -> setShapeRadius(
                                        DefaultedArgumentType.DoubleArg.get(ctx, "cells", 0.0))));

        LiteralArgumentBuilder<FabricClientCommandSource> shell =
                ClientCommandManager.literal("shell")
                        .executes(ctx -> spawnShape("shell", 400, SHAPE_SIZE, 1))
                        .then(ClientCommandManager.argument("count", DefaultedArgumentType.IntArg.of(1, 100000, 400))
                                .then(ClientCommandManager.argument("size",
                                                DefaultedArgumentType.DoubleArg.of(0.05, 64.0, SHAPE_SIZE))
                                        .executes(ctx -> spawnShape("shell",
                                                DefaultedArgumentType.IntArg.get(ctx, "count", 400),
                                                DefaultedArgumentType.DoubleArg.get(ctx, "size", SHAPE_SIZE),
                                                1)))
                                .executes(ctx -> spawnShape("shell",
                                        DefaultedArgumentType.IntArg.get(ctx, "count", 400), SHAPE_SIZE, 1)));

        LiteralArgumentBuilder<FabricClientCommandSource> ring =
                ClientCommandManager.literal("ring")
                        .executes(ctx -> spawnShape("ring", 400, SHAPE_SIZE, 1))
                        .then(ClientCommandManager.argument("count", DefaultedArgumentType.IntArg.of(1, 100000, 400))
                                .then(ClientCommandManager.argument("size",
                                                DefaultedArgumentType.DoubleArg.of(0.05, 64.0, SHAPE_SIZE))
                                        .executes(ctx -> spawnShape("ring",
                                                DefaultedArgumentType.IntArg.get(ctx, "count", 400),
                                                DefaultedArgumentType.DoubleArg.get(ctx, "size", SHAPE_SIZE),
                                                1)))
                                .executes(ctx -> spawnShape("ring",
                                        DefaultedArgumentType.IntArg.get(ctx, "count", 400), SHAPE_SIZE, 1)));
        LiteralArgumentBuilder<FabricClientCommandSource> spiral =
                ClientCommandManager.literal("spiral")
                        .executes(ctx -> spawnShape("spiral", 600, SHAPE_SIZE, 3))
                        .then(ClientCommandManager.argument("count", DefaultedArgumentType.IntArg.of(1, 100000, 600))
                                .then(ClientCommandManager.argument("size",
                                                DefaultedArgumentType.DoubleArg.of(0.05, 64.0, SHAPE_SIZE))
                                        .then(ClientCommandManager.argument("turns",
                                                        DefaultedArgumentType.IntArg.of(1, 12, 3))
                                                .executes(ctx -> spawnShape("spiral",
                                                        DefaultedArgumentType.IntArg.get(ctx, "count", 600),
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "size", SHAPE_SIZE),
                                                        DefaultedArgumentType.IntArg.get(ctx, "turns", 3))))
                                        .executes(ctx -> spawnShape("spiral",
                                                DefaultedArgumentType.IntArg.get(ctx, "count", 600),
                                                DefaultedArgumentType.DoubleArg.get(ctx, "size", SHAPE_SIZE), 3)))
                                .executes(ctx -> spawnShape("spiral",
                                        DefaultedArgumentType.IntArg.get(ctx, "count", 600), SHAPE_SIZE, 3)));
        LiteralArgumentBuilder<FabricClientCommandSource> nebula =
                ClientCommandManager.literal("nebula")
                        .executes(ctx -> spawnShape("nebula", 700, SHAPE_SIZE, 1))
                        .then(ClientCommandManager.argument("count", DefaultedArgumentType.IntArg.of(1, 100000, 700))
                                .then(ClientCommandManager.argument("size",
                                                DefaultedArgumentType.DoubleArg.of(0.05, 64.0, SHAPE_SIZE))
                                        .executes(ctx -> spawnShape("nebula",
                                                DefaultedArgumentType.IntArg.get(ctx, "count", 700),
                                                DefaultedArgumentType.DoubleArg.get(ctx, "size", SHAPE_SIZE),
                                                1)))
                                .executes(ctx -> spawnShape("nebula",
                                        DefaultedArgumentType.IntArg.get(ctx, "count", 700), SHAPE_SIZE, 1)));
        LiteralArgumentBuilder<FabricClientCommandSource> heart =
                ClientCommandManager.literal("heart")
                        .executes(ctx -> spawnShape("heart", 700, SHAPE_SIZE, 5))
                        .then(ClientCommandManager.argument("count", DefaultedArgumentType.IntArg.of(1, 100000, 700))
                                .then(ClientCommandManager.argument("size",
                                                DefaultedArgumentType.DoubleArg.of(0.05, 64.0, SHAPE_SIZE))
                                        .executes(ctx -> spawnShape("heart",
                                                DefaultedArgumentType.IntArg.get(ctx, "count", 700),
                                                DefaultedArgumentType.DoubleArg.get(ctx, "size", SHAPE_SIZE),
                                                5)))
                                .executes(ctx -> spawnShape("heart",
                                        DefaultedArgumentType.IntArg.get(ctx, "count", 700), SHAPE_SIZE, 5)));
        LiteralArgumentBuilder<FabricClientCommandSource> star =
                ClientCommandManager.literal("star")
                        .executes(ctx -> spawnShape("star", 700, SHAPE_SIZE, 5))
                        .then(ClientCommandManager.argument("count", DefaultedArgumentType.IntArg.of(1, 100000, 700))
                                .then(ClientCommandManager.argument("size",
                                                DefaultedArgumentType.DoubleArg.of(0.05, 64.0, SHAPE_SIZE))
                                        .then(ClientCommandManager.argument("points",
                                                        DefaultedArgumentType.IntArg.of(3, 12, 5))
                                                .executes(ctx -> spawnShape("star",
                                                        DefaultedArgumentType.IntArg.get(ctx, "count", 700),
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "size", SHAPE_SIZE),
                                                        DefaultedArgumentType.IntArg.get(ctx, "points", 5))))
                                        .executes(ctx -> spawnShape("star",
                                                DefaultedArgumentType.IntArg.get(ctx, "count", 700),
                                                DefaultedArgumentType.DoubleArg.get(ctx, "size", SHAPE_SIZE), 5)))
                                .executes(ctx -> spawnShape("star",
                                        DefaultedArgumentType.IntArg.get(ctx, "count", 700), SHAPE_SIZE, 5)));
        // 蝴蝶：参数顺序与别的形状不同 —— 第一参是「飞区半尺寸」而不是颗数。
        // 一只蝴蝶固定 120 颗（少于 60 只剩一圈点，多于 200 加法混合糊成一团），
        // 颗数是这个造型的内部常数，不该让人调；能调的只有「在哪片空里飞」和「每颗多大」。
        LiteralArgumentBuilder<FabricClientCommandSource> butterfly =
                ClientCommandManager.literal("butterfly")
                        .executes(ctx -> spawnButterfly(1, 0.0, BUTTERFLY_SIZE))
                        .then(ClientCommandManager.argument("span",
                                        DefaultedArgumentType.DoubleArg.of(0.4, 32.0, 1.6))
                                .then(ClientCommandManager.argument("size",
                                                DefaultedArgumentType.DoubleArg.of(0.05, 64.0, BUTTERFLY_SIZE))
                                        .executes(ctx -> spawnButterfly(1,
                                                DefaultedArgumentType.DoubleArg.get(ctx, "span", 1.6),
                                                DefaultedArgumentType.DoubleArg.get(ctx, "size", BUTTERFLY_SIZE))))
                                .executes(ctx -> spawnButterfly(1,
                                        DefaultedArgumentType.DoubleArg.get(ctx, "span", 1.6), BUTTERFLY_SIZE)));
        LiteralArgumentBuilder<FabricClientCommandSource> butterflies =
                ClientCommandManager.literal("butterflies")
                        .executes(ctx -> spawnButterfly(8, 0.0, BUTTERFLY_SIZE))
                        .then(ClientCommandManager.argument("count", DefaultedArgumentType.IntArg.of(1, 400, 8))
                                .then(ClientCommandManager.argument("span",
                                                DefaultedArgumentType.DoubleArg.of(0.4, 32.0, 3.0))
                                        .then(ClientCommandManager.argument("size",
                                                        DefaultedArgumentType.DoubleArg.of(0.05, 64.0, BUTTERFLY_SIZE))
                                                .executes(ctx -> spawnButterfly(
                                                        DefaultedArgumentType.IntArg.get(ctx, "count", 8),
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "span", 3.0),
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "size", BUTTERFLY_SIZE))))
                                        .executes(ctx -> spawnButterfly(
                                                DefaultedArgumentType.IntArg.get(ctx, "count", 8),
                                                DefaultedArgumentType.DoubleArg.get(ctx, "span", 3.0), BUTTERFLY_SIZE)))
                                .executes(ctx -> spawnButterfly(
                                        DefaultedArgumentType.IntArg.get(ctx, "count", 8), 0.0, BUTTERFLY_SIZE)));
        LiteralArgumentBuilder<FabricClientCommandSource> lastp = ClientCommandManager.literal("lastp")
                .executes(ctx -> {
                    EngineParticle p = EngineParticles.lastCreated;
                    ClientMessages.info(p == null ? "还没有 create() 过的粒子" : p.debugSummary());
                    return 1;
                });
        LiteralArgumentBuilder<FabricClientCommandSource> gallery =
                ClientCommandManager.literal("gallery").executes(ctx -> spawnGallery());

        // 媒体点阵：把一张图/一段字铺成引擎粒子。形状、大小、继承项都走 create()，
        // 与 ring / prim 那批完全同源，所以力场默认值、生命周期、显示距离一样生效。
        LiteralArgumentBuilder<FabricClientCommandSource> image = engineMedia("image");
        LiteralArgumentBuilder<FabricClientCommandSource> imageText = engineMedia("text");
        LiteralArgumentBuilder<FabricClientCommandSource> imageVideo = engineMedia("video");
        LiteralArgumentBuilder<FabricClientCommandSource> cloud = engineCloud();
        LiteralArgumentBuilder<FabricClientCommandSource> clouds =
                ClientCommandManager.literal("clouds").executes(ctx -> listClouds());
        LiteralArgumentBuilder<FabricClientCommandSource> cloudgen = engineCloudGen();

        LiteralArgumentBuilder<FabricClientCommandSource> prim =
                ClientCommandManager.literal("prim")
                        .then(ClientCommandManager.argument("kind", EnumArgumentType.shapeKind())
                                .executes(ctx -> spawnPrim(EnumArgumentType.get(ctx, "kind"), 700, SHAPE_SIZE))
                                .then(ClientCommandManager.argument("count",
                                                DefaultedArgumentType.IntArg.of(1, 100000, 700))
                                        .then(ClientCommandManager.argument("size",
                                                        DefaultedArgumentType.DoubleArg.of(0.05, 64.0, SHAPE_SIZE))
                                                .executes(ctx -> spawnPrim(
                                                        EnumArgumentType.get(ctx, "kind"),
                                                        DefaultedArgumentType.IntArg.get(ctx, "count", 700),
                                                        DefaultedArgumentType.DoubleArg.get(ctx, "size", SHAPE_SIZE))))
                                        .executes(ctx -> spawnPrim(
                                                EnumArgumentType.get(ctx, "kind"),
                                                DefaultedArgumentType.IntArg.get(ctx, "count", 700), SHAPE_SIZE))));

        LiteralArgumentBuilder<FabricClientCommandSource> probe =
                ClientCommandManager.literal("probe")
                        .executes(ctx -> {
                            ClientMessages.info(com.isgk.pc.client.engine.EngineParticles.probeColor());
                            return 1;
                        })
                        .then(ClientCommandManager.literal("lum").executes(ctx -> {
                            ClientMessages.info(com.isgk.pc.client.engine.EngineParticles.probeColor());
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("orient").executes(ctx -> {
                            ClientMessages.info(com.isgk.pc.client.engine.EngineParticles.probeOrient());
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("sprite").executes(ctx -> {
                            int cur = com.isgk.pc.client.engine.EngineSprite.current();
                            ClientMessages.info("当前档位 " + cur + "："
                                    + com.isgk.pc.client.engine.EngineSprite.profileName(cur));
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("life").executes(ctx -> {
                            ClientMessages.info(com.isgk.pc.client.engine.EngineParticles.probeLife());
                            return 1;
                        }));

        LiteralArgumentBuilder<FabricClientCommandSource> origin =
                ClientCommandManager.literal("origin")
                        .executes(ctx -> showOrigin())
                        .then(ClientCommandManager.literal("off").executes(ctx -> setOrigin(null)))
                        .then(ClientCommandManager.argument("pos", ClientVec3Argument.vec3())
                                .executes(ctx -> setOrigin(ClientVec3Argument.resolve(ctx, "pos"))));

        // 一条指令跑一串子命令，给命令方块与桥用：
        //   /particlex engine batch "origin 100 64 200" "breathe 0.12 0.3" "ring 400 3"
        // 用带引号的字符串而不是「分号分隔」：分号在表达式里是合法的语句分隔符
        // （`vx=0.1;vy=0.2`），拿它当分隔符迟早会切开一条合法表达式，而且切开之后
        // 不报错、只是少跑半句，属于最难查的一类错。引号里空格、分号、竖线都不用转义。
        LiteralArgumentBuilder<FabricClientCommandSource> batch = ClientCommandManager.literal("batch")
                .executes(ctx -> {
                    ClientMessages.warn("用法：engine batch \"子命令1\" [\"子命令2\" ...]，最多 " + BATCH_MAX + " 条。");
                    return 0;
                });
        RequiredArgumentBuilder<FabricClientCommandSource, String> batchArg = null;
        for (int k = BATCH_MAX; k >= 1; k--) {
            final int depth = k;
            RequiredArgumentBuilder<FabricClientCommandSource, String> arg =
                    ClientCommandManager.argument("cmd" + k, StringArgumentType.string());
            arg.executes(ctx -> runBatch(ctx, depth));
            if (batchArg != null) {
                arg.then(batchArg);
            }
            batchArg = arg;
        }
        batch.then(batchArg);

        LiteralArgumentBuilder<FabricClientCommandSource> blend =
                ClientCommandManager.literal("blend")
                        .then(ClientCommandManager.argument("mode", DefaultedArgumentType.IntArg.of(0, 2, 1))
                                .executes(ctx -> setBlend(DefaultedArgumentType.IntArg.get(ctx, "mode", 1))))
                        .executes(ctx -> setBlend(1));

        LiteralArgumentBuilder<FabricClientCommandSource> nodepth =
                ClientCommandManager.literal("nodepth")
                        .then(ClientCommandManager.argument("on", DefaultedArgumentType.IntArg.of(0, 1, 1))
                                .executes(ctx -> setNoDepth(DefaultedArgumentType.IntArg.get(ctx, "on", 1))))
                        .executes(ctx -> setNoDepth(1));

        LiteralArgumentBuilder<FabricClientCommandSource> root =
                ClientCommandManager.literal("engine").then(spawn).then(info).then(clear).then(channel).then(gallery)
                        .then(group).then(glow).then(breathe).then(look).then(sprite).then(lum).then(sort).then(maxpx).then(atten)
                        .then(trail).then(bbox)
                        .then(radius).then(shell)
                        .then(ring).then(spiral).then(nebula).then(heart).then(star)
                        .then(butterfly).then(butterflies).then(lastp).then(pulse).then(pulsewave)
                        .then(gravity).then(range).then(drag).then(wind).then(wave).then(attract).then(vortex).then(zone)
                        .then(axis).then(orient).then(spin).then(color).then(forces)
                        .then(life).then(rot4d).then(expr).then(blend).then(nodepth).then(collide).then(prim)
                        .then(image).then(imageText).then(imageVideo).then(cloud).then(clouds).then(cloudgen)
                        .then(origin).then(batch).then(probe);
        root.then(ClientCommandManager.literal("reset").executes(ctx -> resetEngine(ctx.getSource())));
        root.then(ClientCommandManager.literal("help").executes(ctx -> runEngineHelp()))
                .then(ClientCommandManager.literal("recipe")
                        .executes(ctx -> listRecipes())
                        .then(ClientCommandManager.argument("name", StringArgumentType.word())
                                .executes(ctx -> runRecipe(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "name")))));
        // 子命令名从树上读，不另抄一份清单 —— 抄的那份一定会与注册处漂开。
        // 要放在 help/recipe 挂上之后，否则这两条自己不在表里。
        List<String> registered = new ArrayList<>();
        // Builder 自己不留 children，build() 出来的节点才有。
        for (com.mojang.brigadier.tree.CommandNode<FabricClientCommandSource> child : root.build().getChildren()) {
            if (child instanceof com.mojang.brigadier.tree.LiteralCommandNode<?>) {
                registered.add(child.getName());
            }
        }
        ENGINE_SUBCOMMANDS = registered;
        return root;
    }

    /**
     * 一组现成的效果：名字、一句话说明，后面是依次执行的 {@code engine} 子命令。
     *
     * <p>为什么要有这个：能力散在四十多条子命令里，光靠读文档很难知道「组合起来长什么样」。
     * 每条都在 {@code clear} 之后重铺，所以连着看不会叠加。
     */
    /**
     * 把「整组状态」拉回默认：力场、波、涡流、吸引、呼吸、脉动、自转、四维转速、表达式、
     * 生命周期、显示距离、朝向、自转轴、碰撞、色调。
     *
     * <p>逐条走已有命令而不是直接写 static 字段：这些命令各自还会推给在场粒子、各自有夹取范围，
     * 重写一遍等于把它们的语义再实现一次，迟早不一致。生命周期是例外 ——
     * 命令层的 ticks 下限是 1，「恢复不朽」只能直接调 {@link EngineParticles#applyLife}。
     */
    private static int resetEngine(FabricClientCommandSource source) {
        String[] steps = {"gravity 0", "drag 1", "wave 0 0.15", "vortex 0 0.6 12", "attract 0",
                "breathe 0", "pulse 0 5", "spin 0", "rot4d 100", "expr clear", "expr mode delta",
                "range off", "orient reset", "axis 0 1 0", "collide 0", "color 0", "radius 0"};
        int ok = 0;
        List<String> failed = new ArrayList<>();
        // 空场上逐条重放会带出五六行「场上没有引擎粒子」，那是每条命令自己的提示；
        // 重置时它们没有信息量，关掉，最后只留一行汇总。
        quiet = true;
        com.isgk.pc.client.ClientMessages.mute(true);
        for (String step : steps) {
            // 返回值只代表「命令被受理」，参数错时会返回 false 吗 —— 会（解析失败直接 false），
            // 但执行期错误仍然是 true，所以这里统计「发出去了几条」。
            if (ClientCommandInternals.executeCommand("particlex engine " + step)) {
                ok++;
            } else {
                failed.add(step);
            }
        }
        quiet = false;
        com.isgk.pc.client.ClientMessages.mute(false);
        EngineParticles.applyLife(-1, 0.0f, 0.0f, 1.0f, 1.0f);
        ClientMessages.info("已重置：" + ok + "/" + steps.length + " 项回到默认，生命周期恢复「不朽」"
                + (failed.isEmpty() ? "。" : "；这几条没被受理：" + String.join(", ", failed)));
        return ok;
    }

    /** 重置期间关掉「场上没有粒子」这类逐条提示，避免刷屏。 */
    private static boolean quiet = false;

    private static final String[][] RECIPES = {
            {"orbit", "环带一边翻滚一边绕圈",
                    "clear", "expr mode offset", "expr 0.05 x=cos(t*0.15)*5;z=sin(t*0.15)*5",
                    "spin 45", "axis 1 0 0", "trail 4", "color 0.55", "ring 600 1.3"},
            {"galaxy", "星云慢转，波纹从里往外荡",
                    "clear", "expr clear", "spin 12", "rot4d 55",
                    "pulse 12 2", "pulsewave 1", "color 0.62", "nebula 700 1.4"},
            {"fountain", "整团往上涌再落回来",
                    "clear", "expr mode offset", "expr 0.06 y=5*sin(t*0.9)",
                    "color 0.5", "spawn 500 0 1.4"},
            {"breathe", "球壳一涨一缩，波纹从中间荡开",
                    "clear", "expr clear", "pulse 26 2", "pulsewave 1",
                    "color 0.5", "spawn 700 0 1.5"},
            {"tunnel", "线框环面高速转 + 前后摆动",
                    "clear", "expr mode offset", "expr 0.05 z=sin(t*0.25)*1.6",
                    "spin 120", "axis 0 0 1", "trail 3", "prim torus 800 1.2"},
            {"text", "把两个字铺成粒子，轻轻呼吸",
                    "clear", "expr clear", "breathe 12", "glow 1", "color 0.5", "text \"粒子\" 1 4"},
            {"heartimg", "心形图立成一面墙再呼吸",
                    "clear", "expr clear", "orient 0 0 1", "breathe 16", "glow 1",
                    "image heart16.png 1 2"},
            {"rain", "一层粒子往下沉，落到底之前淡出",
                    "clear", "expr clear", "gravity 0.01", "drag 0.90",
                    "life 240 10 40 0.4", "color 0.55", "spawn 500 2 1.3"},
            {"sweep", "星形高速自转 + 拖影 + 左右扫",
                    "clear", "expr mode offset", "expr 0.05 x=sin(t*0.12)*6",
                    "spin 150", "trail 4", "color 0.2", "star 900 1.2"},
    };

    private static int listRecipes() {
        ClientMessages.info("现成效果（/particlex engine recipe <名字>）：");
        for (String[] row : RECIPES) {
            ClientMessages.info("  " + row[0] + " —— " + row[1]);
        }
        ClientMessages.info("想看每一步都做了什么：先 recipe 再敲 engine help。");
        return 1;
    }

    private static int runRecipe(FabricClientCommandSource source, String name) {
        String[] recipe = null;
        for (String[] row : RECIPES) {
            if (row[0].equalsIgnoreCase(name)) {
                recipe = row;
                break;
            }
        }
        if (recipe == null) {
            List<String> names = new ArrayList<>();
            for (String[] row : RECIPES) {
                names.add(row[0]);
            }
            ClientMessages.warn("没有这个效果：" + name + "。有的是：" + String.join(" ", names));
            return 0;
        }
        // 上一条效果留下的重力/涡流会拖走这一条，所以每条效果都从一个干净的组开始。
        resetEngine(source);
        int ran = 0;
        for (int i = 2; i < recipe.length; i++) {
            String full = "particlex engine " + recipe[i];
            // 返回值只代表「命令被受理」：参数错时它照样返回 true，错误另发一行红字。
            // 所以这里统计的是「发出去了几条」，不是「每一步都成功」。
            if (ClientCommandInternals.executeCommand(full)) {
                ran++;
            } else {
                ClientMessages.warn("效果 " + name + " 第 " + (i - 1) + " 步没被受理：" + recipe[i]);
                break;
            }
        }
        ClientMessages.info("效果 " + name + "：依次发出 " + ran + "/" + (recipe.length - 2)
                + " 条，若其中有报错会在上面单独显示。");
        // 配方改的是引擎默认值，面板那份参数还停在旧位置 —— 抄回来，滑杆显示的才是场上跑的
        EditorScreen.adoptEngineDefaults();
        return ran;
    }

    /** 命令树里实际注册了哪些子命令，{@code engine help} 用。 */
    private static List<String> ENGINE_SUBCOMMANDS = new ArrayList<>();

    /**
     * 子命令的用法表。左=名字（与命令树一致），右=一句话用法。
     *
     * <p>名字那一侧不在这里维护：{@link #ENGINE_SUBCOMMANDS} 从树上读出来，
     * 这张表只管「怎么用」。漏写的会以「（还没写用法）」出现，而不是消失。
     */
    private static final String[][] ENGINE_USAGE = {
            {"spawn", "spawn [count] [mode] [size] [light]  在准星处铺一团"},
            {"info", "info  场上有多少颗、什么形状、多大半径"},
            {"clear", "clear [all|组名]  按组清空"},
            {"channel", "channel <0|1>  渲染通道（1 = 不写深度那条）"},
            {"gallery", "gallery  一次铺出所有形状对比"},
            {"group", "group <名字>  之后生成的都落进这个组"},
            {"glow", "glow <on>  流光贴图"},
            {"breathe", "breathe <percent>  呼吸幅度（三轴等比）"},
            {"look", "look <sizeMul> <alpha>  尺寸倍率与透明度上限"},
            {"sprite", "sprite <0..N>  换贴图图集里的第几格"},
            {"lum", "lum <0..100>  整体亮度"},
            {"sort", "sort <on>  按距离排序（远处先画）"},
            {"maxpx", "maxpx <n>  单颗最大像素"},
            {"atten", "atten <0..1>  距离衰减：远处变暗"},
            {"trail", "trail <n>  拖尾（每颗留几个历史点）"},
            {"bbox", "bbox  包围盒：宽度/高度/厚度 + 中心"},
            {"ring", "ring <count> <size>  环带（正对镜头竖直）"},
            {"shell", "shell <count> <size>  球壳（球面均布）"},
            {"radius", "radius [cells]  形状半径（格；0 = 按 size 自动推）"},
            {"spiral", "spiral <count> <size>  螺旋"},
            {"nebula", "nebula <count> <size>  星云（三维高斯云）"},
            {"heart", "heart <count> <size>  心形"},
            {"star", "star <count> <size>  五角星"},
            {"butterfly", "butterfly [span] [size]  一只蝴蝶（扇翅飞行，装饰用）"},
            {"butterflies", "butterflies [count] [span] [size]  一群蝴蝶，各自相位"},
            {"lastp", "lastp  最近一次 create() 出来的那颗的读数（排查用）"},
            {"pulse", "pulse <percent> <speed>  脉动（只推半径）"},
            {"pulsewave", "pulsewave <0|1>  脉动相位错开成波纹"},
            {"gravity", "gravity <accel>  重力（整组）"},
            {"range", "range [near] [far] | off  显示距离，远处挂起不算"},
            {"drag", "drag <0..1>  阻力（1 = 不减速）"},
            {"wind", "wind <x> <y> <z>  风"},
            {"wave", "wave <accel> <speed>  正弦摆动"},
            {"attract", "attract <strength> [capture]  吸向生成中心（负=排斥）"},
            {"vortex", "vortex <strength> <radius>  涡流"},
            {"zone", "zone ...  受力区域"},
            {"axis", "axis [x] [y] [z]  自转轴（默认 0 1 0）"},
            {"orient", "orient [x] [y] [z] | reset  平面图形朝哪（法线；reset=跟随视线）"},
            {"spin", "spin <degPerSec>  自转速度"},
            {"color", "color <hue> [saturation]  整体色调"},
            {"forces", "forces clear|check  清空力场 / 力场自检"},
            {"life", "life <ticks> [fadeIn] [fadeOut] [endScale]  生命周期"},
            {"rot4d", "rot4d <percent>  四维转速（100 = 原速）"},
            {"expr", "expr <step> <表达式> | expr mode <delta|offset|world> | expr clear"},
            {"blend", "blend <0|1|2>  混合方式：0=alpha-over 1=按alpha加光（默认）2=全额加光"},
            {"nodepth", "nodepth <0|1>  不写深度的管线"},
            {"collide", "collide <on>  与方块碰撞"},
            {"prim", "prim <形状> <count> <size>  线框图元：cube/tetra/torus/ball/wave/crystal/…"},
            {"image", "image <文件名> [缩放] [每格几颗]  把一张图铺成粒子（放到 particleImages 目录）"},
            {"cloud", "cloud <文件名> [缩放] [大小]  铺点云（particleClouds 目录，每行 x y z [r g b] [size]）"},
            {"clouds", "clouds  列出 particleClouds 目录下的点云文件"},
            {"cloudgen", "cloudgen <图片> [模式] [点数]  调本机 python 从图片生成点云（模式 "
                    + "edge/layer/relief/silhouette，点数默认取 cloudgen.properties）"},
            {"text", "text \"文字\" [缩放] [每格几颗]  把一段字铺成粒子"},
            {"video", "video <文件名> [缩放] [每格几颗]  逐帧铺点：首帧建粒子，之后只改颜色"},
            {"origin", "origin [x y z] | clear  生成中心（默认准星前方）"},
            {"batch", "batch \"cmd1\" \"cmd2\" …  一次最多 24 条，顺序有意义"},
            {"probe", "probe  逐颗取样（调试用）"},
            {"help", "help  就是这一屏"},
            {"recipe", "recipe [名字]  现成效果，一条命令看出来；不带名字列清单"},
            {"reset", "reset  把整组状态回默认（力场/表达式/生命周期/朝向…）；换效果前先敲一下"},
    };

    /** 逐条打印子命令用法；没有用法的那几条也会列出来，只是注明。 */
    private static int runEngineHelp() {
        ClientMessages.info("自研引擎：共 " + ENGINE_SUBCOMMANDS.size() + " 条子命令（/particlex engine <名字>）");
        for (String[] row : ENGINE_USAGE) {
            ClientMessages.info("  " + row[1]);
        }
        List<String> missing = new ArrayList<>();
        for (String name : ENGINE_SUBCOMMANDS) {
            boolean found = false;
            for (String[] row : ENGINE_USAGE) {
                if (row[0].equals(name)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                missing.add(name);
            }
        }
        if (!missing.isEmpty()) {
            ClientMessages.warn("这几条还没写用法：" + String.join(" ", missing));
        }
        ClientMessages.info("形状与参数怎么选：docs/引擎粒子-游戏内使用指南.md；面板用 /particlex panel。");
        return 1;
    }

    /**
     * 切换"不写深度"的粒子管线。
     *
     * <p>{@code on = 0} 回到原版 {@code TRANSLUCENT_PARTICLE}（写深度，会出暗斑），
     * 用来在同一帧、同一相机下做 A/B —— 跨构建比较会因为相机与相位不同而失效。
     */
    private static int setBlend(int mode) {
        com.isgk.pc.client.engine.EngineSprite.setBlend(mode);
        ClientMessages.info("粒子混合：" + com.isgk.pc.client.engine.EnginePipeline.blendName()
                + "（立即生效，不需要重新生成粒子）");
        return 1;
    }

    private static int setNoDepth(int on) {
        com.isgk.pc.client.engine.EngineSprite.setNoDepth(on != 0);
        String state = on != 0 ? "开（不写深度）" : "关（原版写深度）";
        String extra = "";
        if (on != 0) {
            String failure = com.isgk.pc.client.engine.EnginePipeline.noDepthFailure();
            extra = failure == null ? "，管线就绪" : "，管线失败：" + failure;
        }
        ClientMessages.info("粒子深度写入：" + state + extra + "。已重置贴图层的管线，下一帧生效。");
        return 1;
    }

    /** 生命周期曲线：作用到场上已有的粒子（不重铺，所以两次设置之间还是同一批）。 */
    /**
     * 渲染通道。
     *
     * <p>26.x 有三条：原版 quad 通道 / 自建 debugQuads / 自编译加法管线。
     * 1.21.4 只剩一条 —— 原版 CUSTOM 通道 + 我们自建的 {@code RenderType}，
     * 混合方式在 {@code RenderType} 上定死（{@link com.isgk.pc.client.engine.EnginePipeline})。
     * 所以这里保留命令与回显，但不再有可切换的通道：数字仍被记录，
     * 用于让老脚本不报错，实际渲染不受它影响。
     */
    private static int applyChannel(int id) {
        com.isgk.pc.client.engine.EngineParticleRenderState.setChannel(id);
        ClientMessages.info("渲染通道：" + id + "（1.21.4 只有一条自建通道，混合方式由 RenderType 决定）"
                + (com.isgk.pc.client.engine.EnginePipeline.failure() == null
                ? "" : " —— 初始化失败：" + com.isgk.pc.client.engine.EnginePipeline.failure()));
        return id;
    }

    /** 柔光层数：1 = 单张 quad，2/3 = 多层同心 quad。 */
    private static int applyGlow(int layers) {
        com.isgk.pc.client.engine.EngineParticleRenderState.setGlowLayers(layers);
        ClientMessages.info("柔光层数：" + layers
                + (layers == 1
                ? "（单张 quad，光晕交给光影 bloom）"
                : "（三层同心 quad，不依赖光影也有晕）"));
        return layers;
    }

    /** 呼吸幅度：百分比 0 = 静止。 */
    private static int applyBreathe(int percent) {
        int n = com.isgk.pc.client.engine.EngineParticles.applyBreatheAmplitude(percent / 100.0f);
        ClientMessages.info("呼吸幅度：" + percent + "%（0 = 静止；对场上 "
                + n + " 颗和之后生成的都生效）");
        return percent;
    }

    /** 脉动：百分比 + 速度；只推半径、不动高度。 */
    private static int applyPulse(int percent, int speed) {
        int n = com.isgk.pc.client.engine.EngineParticles.applyPulse(
                percent / 100.0f, speed / 100.0f);
        ClientMessages.info("脉动：" + percent + "% ，速度 " + speed
                + "（0 = 静止；只推半径、不动高度 —— 对场上 " + n
                + " 颗和之后生成的都生效）");
        return percent;
    }

    /** 脉动模式：0 整体呼吸 / 1 波纹。 */
    private static int applyPulseWave(int on) {
        com.isgk.pc.client.engine.EngineParticles.applyPulseWave(on == 1);
        ClientMessages.info(on == 1
                ? "脉动模式：波纹（相位沿角度错开）"
                : "脉动模式：整体呼吸（相位一致）");
        return on;
    }

    /** 重力加速度：格/tick²。 */
    private static int applyGravity(double accel) {
        int n = EngineParticles.applyGravity(accel);
        if (n > 0 || !quiet) {
            ClientMessages.info(n == 0
                    ? "重力 " + accel + " 已记为默认值，"
                            + "之后铺的粒子会继承（现在场上 0 颗）"
                    : "重力 " + accel + " 格/tick²，作用到 " + n + " 颗");
        }
        return n;
    }

    /** 阻力：每 tick 保留的比例。 */
    private static int applyDrag(double keep) {
        int n = EngineParticles.applyDrag(keep);
        ClientMessages.info("阻力：每 tick 保留 " + keep + "，作用到 " + n + " 颗");
        return n;
    }

    /** 风场：每 tick 施加的加速度分量。 */
    private static int applyWind(double x, double y, double z) {
        int n = EngineParticles.applyWind(x, y, z);
        ClientMessages.info("风场 (" + x + ", " + y + ", " + z
                + ")，作用到 " + n + " 颗");
        return n;
    }

    /** 正弦波（位移式）：{@code accel} 是摆幅、{@code speed} 是角速度。 */
    private static int applyWave(double accel, double speed) {
        int n = EngineParticles.applyWave(accel, speed);
        if (n == 0) {
            if (!quiet) {
                ClientMessages.info("正弦波：摆幅 " + accel + " @ 速度 " + speed
                        + " 已记为默认值，之后铺的粒子会继承（现在场上 0 颗）");
            }
            return 0;
        }
        ClientMessages.info("正弦波：摆幅 " + accel + " @ 速度 " + speed + "，作用到 " + n + " 颗");
        return n;
    }

    /** 观感三件套：尺寸倍率、alpha 上限（&lt;=0 表示跟随粒子）、白化比例。 */
    private static int applyLook(int size, int alpha, int whiten) {
        EngineParticleRenderState.setLook(size / 100.0f,
                alpha <= 0 ? -1.0f : alpha / 100.0f,
                whiten / 100.0f);
        ClientMessages.info("观感：尺寸 x" + (size / 100.0)
                + " | alpha " + (alpha <= 0 ? "跟随粒子" : alpha + "%")
                + " | 白化 " + whiten + "%");
        return size;
    }

    /** 粒子贴图档位。 */
    private static int applySprite(int profile) {
        com.isgk.pc.client.engine.EngineSprite.setProfile(profile);
        ClientMessages.info("粒子贴图 " + profile + "："
                + com.isgk.pc.client.engine.EngineSprite.profileName(profile));
        return profile;
    }

    /** 配色亮度：100 = 原色，越高越容易过曝出发光的白核。 */
    private static int applyLum(int percent) {
        com.isgk.pc.client.engine.EngineParticles.setTargetLuminance(percent / 100.0f);
        int applied = com.isgk.pc.client.engine.EngineParticles.applyLuminance();
        ClientMessages.info("配色亮度：" + percent + "%（重设 " + applied
                + " 颗；80 = 原色，越高越容易过曝出发光的白核）");
        return percent;
    }

    /** 深度排序开关。报的是刚发生的那一帧：只报开关状态会让「四万颗静默不排」看起来和「排了」一模一样。 */
    private static int applySort(int on) {
        com.isgk.pc.client.engine.EngineParticleRenderState.setDepthSort(on != 0);
        if (on == 0) {
            ClientMessages.info("深度排序：关（按生成顺序）");
            return 0;
        }
        int sorted = com.isgk.pc.client.engine.EngineParticleRenderState.lastSorted();
        int skipped = com.isgk.pc.client.engine.EngineParticleRenderState.lastSortSkipped();
        int cap = com.isgk.pc.client.engine.EngineParticleRenderState.maxSortedParticles();
        if (skipped > 0) {
            ClientMessages.warn("深度排序：开，但上一帧 " + skipped
                    + " 颗超过上限 " + cap + "，实际没有排序（按生成顺序提交）。"
                    + " 想让它生效就分组、把单组压到 " + cap + " 颗以内。");
        } else if (sorted > 0) {
            ClientMessages.info("深度排序：开，上一帧排了 " + sorted + " 颗（上限 " + cap + "）");
        } else {
            ClientMessages.info("深度排序：开，上一帧场上没有可见粒子（上限 " + cap + "）");
        }
        return 1;
    }

    /** 拖影段数：0 = 关。 */
    private static int applyTrail(int segments) {
        com.isgk.pc.client.engine.EngineParticleRenderState.setTrailCount(segments);
        ClientMessages.info("拖影：" + segments + " 段（0 = 关）");
        return 1;
    }

    /** 距离衰减参考距离：&lt;=0 关闭。 */
    private static int applyAtten(double ref) {
        com.isgk.pc.client.engine.EngineParticleRenderState.setDepthAtten((float) ref);
        ClientMessages.info(ref <= 0.0
                ? "距离衰减已关闭（远近一样亮）"
                : "距离衰减参考距离 " + ref + " 格（远处按 1/(1+d/" + ref + ") 变暗）");
        return (int) Math.round(ref);
    }

    /** 单颗最大屏幕直径：0 = 不限制。 */
    private static int applyMaxpx(int pixels) {
        com.isgk.pc.client.engine.EngineParticleRenderState.setMaxPixelSize(pixels);
        ClientMessages.info("单颗最大屏幕直径：" + (pixels == 0 ? "不限制" : pixels + " 像素"));
        return pixels;
    }

    /** 竖直涡流，轴过这团粒子自己的中心；{@code reach} 限制只卷这一团。 */
    /** 作用域球心放在视线前方 6 格，与 attract 同一套取点方式。 */
    private static int applyZoneHere(double radius, double soft) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            ClientMessages.warn("不在世界里。");
            return 0;
        }
        Vec3 center = mc.player.getEyePosition().add(mc.player.getLookAngle().scale(6.0));
        return applyZoneAt(center.x, center.y, center.z, radius, soft);
    }

    private static int applyZoneAt(double x, double y, double z, double radius, double soft) {
        int n = EngineParticles.setZone(new Vec3(x, y, z), radius, soft);
        ClientMessages.info(String.format(
                "力场作用域 球心 %.2f,%.2f,%.2f 半径 %.2f 软边 %.2f，作用到 %d 颗", x, y, z, radius, soft, n));
        return n;
    }

    /** 自转轴：只影响「绕世界轴公转」的形状，平面图元保持朝镜头。 */
    /** 色调：色相旋转（度）+ 饱和度倍率（%）。作用到已在场的粒子，之后生成的继承。 */
    private static int applyTint(double hueDegrees, double saturationPercent) {
        float sat = (float) (saturationPercent / 100.0);
        int n = EngineParticles.applyTint((float) hueDegrees, sat);
        if (hueDegrees == 0.0 && Math.abs(saturationPercent - 100.0) < 1.0E-6) {
            ClientMessages.info("色调：原色（色相 0°，饱和度 100%）—— 作用到 " + n + " 颗。");
            return 1;
        }
        ClientMessages.info(String.format(
                "色调：色相 %+.0f°，饱和度 %.0f%%，作用到 %d 颗；之后生成的形状继承这个色调",
                hueDegrees, saturationPercent, n));
        return 1;
    }

    /** 平面图形的朝向：0,0,0 = 跟随视线；否则钉一个法线方向（只影响之后生成的形状）。 */
    private static int applyOrient(double x, double y, double z) {
        double len = Math.sqrt(x * x + y * y + z * z);
        if (len < 1.0E-9) {
            EngineParticles.clearOrient();
            ClientMessages.info("朝向：跟随视线（默认）—— 之后生成的平面图形会自动正对你。");
            return 1;
        }
        EngineParticles.setOrient(x, y, z);
        ClientMessages.info(String.format(
                "朝向：法线 (%.2f, %.2f, %.2f)。之后生成的平面图形按这个方向立起来；"
                        + "已在场的不会转过来（位置在生成时就定了）", x / len, y / len, z / len));
        return 1;
    }

    /** 全局自转速度：度/秒 → 弧度/tick（20 tick = 1 秒），并作用到已在场的粒子。 */
    private static int applySpin(double degreesPerSecond) {
        double radPerTick = (degreesPerSecond * Math.PI / 180.0) / 20.0;
        int n = EngineParticles.applySpinSpeed(radPerTick);
        // 回显用夹取后的真实值：setSpinSpeed 把 |speed| 夹在 0.5 弧度/tick（±2864.8°/秒），
        // 报用户填的原始数字会让人以为 900 度/秒真的生效了。
        double effective = EngineParticles.spinSpeed();
        double effectiveDeg = effective * 20.0 * 180.0 / Math.PI;
        if (Math.abs(effective) < 1.0E-6) {
            ClientMessages.info("自转已停（转速 0）。之后生成的形状也不转，直到 engine spin 再开。");
        } else if (Math.abs(effectiveDeg - degreesPerSecond) > 0.05) {
            ClientMessages.info(String.format(
                    "自转速度：%.1f 度/秒（夹取自 %.1f，上限 ±573），作用到 %d 颗；之后生成的形状继承",
                    effectiveDeg, degreesPerSecond, n));
        } else {
            ClientMessages.info(String.format(
                    "自转速度：%.1f 度/秒（%.4f 弧度/tick），作用到 %d 颗；之后生成的形状继承这个速度",
                    effectiveDeg, effective, n));
        }
        return n;
    }

    private static int applySpinAxis(double x, double y, double z) {
        int n = EngineParticles.setSpinAxis(x, y, z);
        double len = Math.sqrt(x * x + y * y + z * z);
        if (len < 1.0E-9) {
            ClientMessages.info("自转轴：世界 Y（默认）");
        } else {
            ClientMessages.info(String.format(
                    "自转轴：(%.3f, %.3f, %.3f)，作用到 %d 颗；平面图元不受影响",
                    x / len, y / len, z / len, n));
        }
        return n;
    }

    private static int applyZoneOff() {
        int n = EngineParticles.clearZone();
        ClientMessages.info("力场作用域已关闭（恢复全场），处理 " + n + " 颗");
        return n;
    }

    /**
     * {@code engine range <near> [far]}：给当前分组设显示距离。
     *
     * <p>远于 far 的粒子<b>挂起</b>：不推进、不画，对象留在组里，走近就醒。
     * 这与 {@code engine clear} 不是一回事 —— 挂起的不丢状态（动画相位、表达式的 t 都冻在原地）。
     */
    private static int showExprMode() {
        switch (EngineParticles.expressionMode()) {
            case 1:
                ClientMessages.info("表达式模式：位置偏移。x/y/z = 在形状给的位置上再加多少（自转/呼吸/四维照常）");
                return 1;
            case 2:
                ClientMessages.info("表达式模式：绝对位置。x/y/z = 相对生成中心的位置（接管形状，自转/四维看不见）");
                return 1;
            default:
                ClientMessages.info("表达式模式：速度。vx/vy/vz = 每 tick 的速度增量（原语义）");
                return 1;
        }
    }

    private static int setExprMode(int mode) {
        EngineParticles.setExpressionMode(mode);
        if (mode == 1) {
            ClientMessages.info("表达式模式：位置偏移。x/y/z 是「在形状给的位置上再挪多少」，"
                    + "所以 x=cos(t*0.1)*3 会让整个形状绕着中心转圈，形状本身还在。");
        } else if (mode == 2) {
            ClientMessages.info("表达式模式：绝对位置。x/y/z 是相对生成中心的绝对坐标，"
                    + "写了的轴由表达式说了算；想让两颗粒子分处不同位置要用 s1/dis 这类逐颗量。");
        } else {
            ClientMessages.info("表达式模式：速度。写 vx/vy/vz = 每 tick 的速度增量。");
        }
        return 1;
    }

    private static int applyRange(double near, double far) {
        if (near <= 0.0 && far <= 0.0) {
            int n = EngineParticles.applyRange(0.0, 0.0);
            ClientMessages.info("显示距离已关闭，远近的粒子都照常推进" + (n > 0 ? "（" + n + " 颗恢复）" : ""));
            return n;
        }
        int n = EngineParticles.applyRange(near, far);
        double hi = EngineParticles.rangeFarOf(EngineParticles.currentGroup());
        double lo = EngineParticles.rangeNearOf(EngineParticles.currentGroup());
        // 不在这里报「现在挂起几颗」：挂起是下一 tick 在 customTick 里算出来的，
        // 设完当刻读必然是旧值（实测回显 0 颗、一 tick 后 info 报 800 颗）。要看当前值用
        // `engine range` 不带参数，那条晚一拍没有这个问题。
        ClientMessages.info("显示距离：" + lo + " 格内全强度，" + hi + " 格外挂起（作用到 " + n + " 颗）");
        return n;
    }

    private static int showRange() {
        double near = EngineParticles.rangeNearOf(EngineParticles.currentGroup());
        double far = EngineParticles.rangeFarOf(EngineParticles.currentGroup());
        if (far <= 0.0) {
            ClientMessages.info("显示距离：没设（当前分组所有粒子都照常推进）");
        } else {
            ClientMessages.info("显示距离：" + near + " 格内全强度，" + far + " 格外挂起，现在挂起 "
                    + EngineParticles.countSuspended() + " 颗");
        }
        return 0;
    }

    /**
     * 引力/排斥：吸向生成原点（设了的话）或者视线前方 6 格。
     *
     * <p>两个参数绑在一起写成方法，是因为要把同一段逻辑挂在命令树的两个节点上：
     * 只给强度（面板导出的形式）和强度 + 捕获半径。
     */
    private static int attractTo(double strength, double capture) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            ClientMessages.warn("不在世界里。");
            return 0;
        }
        // 吸引点放在视线前方 6 格：放在玩家脚下的话，所有粒子都往脚下掉，
        // 看起来只是"重力大了一点"，看不出是中心。
        // 设了生成原点就用它：命令方块 / 桥的场景里「引力点」要固定在方块那，
        // 而不是每个客户端按自己的视线各算一个。
        Vec3 fixed = originNow();
        Vec3 center = fixed != null
                ? fixed
                : mc.player.getEyePosition().add(mc.player.getLookAngle().scale(6.0));
        EngineParticles.setAttractorCapture(capture);
        // 走 applyAttractToCenter 而不是 applyAttractor：
        // 顺手把「吸向这个点」记成力场默认值，之后铺的粒子才自带引力。
        int n = EngineParticles.applyAttractToCenter(center, strength);
        ClientMessages.info((strength >= 0 ? "吸引" : "排斥") + "点 "
                + String.format("%.1f,%.1f,%.1f", center.x, center.y, center.z)
                + " 强度 " + strength
                + (EngineParticles.attractorCapture() > 0.0
                        ? " 捕获半径 " + EngineParticles.attractorCapture()
                        : "（捕获关，会弹弓飞出）")
                + "，作用到 " + n + " 颗");
        return n;
    }

    private static int applyVortex(double strength, double radius, double reach) {
        // 先让引擎记下默认值，再问「场上有没有粒子」——顺序反过来就回到「空场直接 return 0、
        // 什么都没留下」的老路，而 batch 里 vortex 永远排在铺点之前，等于永远不生效。
        Vec3 pivot = EngineParticles.centerOf();
        int n = EngineParticles.applyVortexAround(new Vec3(0.0, 1.0, 0.0), strength, radius, pivot, reach);
        if (pivot == null) {
            if (!quiet) {
                ClientMessages.info("涡流 绕Y轴 强度 " + strength + " 半径 " + radius
                        + " 已记为默认值，之后铺的粒子会继承（现在场上 0 颗）");
            }
            return 0;
        }
        ClientMessages.info("涡流 绕Y轴 强度 " + strength + " 半径 " + radius
                + " 作用半径 " + reach + "，中心 "
                + String.format("%.1f,%.1f,%.1f", pivot.x, pivot.y, pivot.z)
                + "，卷住 " + n + " 颗");
        return n;
    }

    /**
     * 开关碰撞。
     *
     * <p><b>默认关</b>：每颗每 tick 要分配 {@code AABB} + 两个 {@code Vec3} + 一个上下文对象，
     * 两万颗 × 20 tick/s 是每秒一百六十万次分配（见 {@code EngineParticle#stepCollide}）。
     * 验证落地用几百颗时这个代价可以忽略，铺满视野时不行。
     */
    private static int applyCollide(boolean on, double bounce, double scatter, double contactFriction) {
        int n = EngineParticles.applyCollide(on, bounce, scatter, contactFriction);
        if (n == 0) {
            if (!quiet) {
                ClientMessages.warn("场上没有引擎粒子。");
            }
            return 0;
        }
        if (on) {
            ClientMessages.info("碰撞 开启：" + n + " 颗，反弹 " + bounce + " 散开 " + scatter
                    + " 摩擦 " + contactFriction + "（要和重力一起用：engine gravity 0.02）");
        } else {
            ClientMessages.info("碰撞 关闭：" + n + " 颗，累计撞击 " + EngineParticles.totalHits() + " 次");
        }
        return n;
    }

    /** 生命周期：所有参数（含曲线）都从 ctx 单点取，避免漏传一层静默回落默认值。 */
    private static int runLife(CommandContext<FabricClientCommandSource> ctx) {
        int ticks = DefaultedArgumentType.IntArg.get(ctx, "ticks", 600);
        int fadeIn = DefaultedArgumentType.IntArg.get(ctx, "fadein", 40);
        int fadeOut = DefaultedArgumentType.IntArg.get(ctx, "fadeout", 120);
        double endScale = DefaultedArgumentType.DoubleArg.get(ctx, "endscale", 0.35);
        // 只有真的写了 curve 这一层才去读它：EnumArgumentType.get 走 getArgument，
        // 参数不存在时 Brigadier 直接抛 IllegalArgumentException（报「No such argument」），
        // 不会返回 null —— 所以先看解析出的节点里有没有这个名字。
        boolean hasCurve = ctx.getNodes().stream()
                .anyMatch(node -> "curve".equals(node.getNode().getName()));
        int curve = hasCurve ? EngineParticle.curveCode(EnumArgumentType.get(ctx, "curve"))
                : EngineParticle.CURVE_LINEAR;
        return applyLife(ticks, fadeIn, fadeOut, 1.0, endScale, curve);
    }

    private static int runRot4d(double percent) {
        double mul = percent / 100.0;
        EngineParticles.setRot4dSpeedMul(mul);
        ClientMessages.info(String.format("四维转速：%.0f%%%s", percent,
                mul == 0.0 ? "（4D 形状停住，只剩静态投影）" : ""));
        return 1;
    }

    private static int applyLife(int ticks, int fadeIn, int fadeOut, double startScale, double endScale, int curve) {
        int n = EngineParticles.applyLife(ticks, (float) fadeIn, (float) fadeOut,
                (float) startScale, (float) endScale, curve);
        if (n == 0) {
            if (!quiet) {
                ClientMessages.info("生命周期：" + ticks + " tick 已记为默认值，"
                        + "之后铺的粒子会继承（现在场上 0 颗）");
            }
            return 0;
        }
        ClientMessages.info("生命周期：" + ticks + " tick，淡入 " + fadeIn + " / 淡出 " + fadeOut
                + "，尺寸 " + startScale + " → " + endScale
                + "，曲线 " + EngineParticle.curveName(curve) + "，作用到 " + n + " 颗");
        return n;
    }

    /**
     * 生成有运动的形状：环带 / 螺旋 / 星云。
     *
     * <p>半径按「球壳半径 × 1.6」取，因为环和螺旋横着铺开，用球壳半径会显得挤；
     * 距离取 2.6 倍半径，比球壳的 3.2 倍近一点 —— 这些形状本身有纵深，不需要站那么远。
     * 角速度经实测取 0.012~0.030 弧度/tick（约 10~17 秒一圈）。第一版给的是 0.0035~0.008，
     * 两帧差只有千分之一个像素在变 —— 太慢等于没动。
     */
    /**
     * 把六种效果一次摆成一面「展示墙」：3 列 × 2 行，全部位于眼睛高度以上。
     *
     * <p>全部放在地平线以上是有原因的：只要中心在眼睛之上，行就不会被地形埋掉，
     * 而俯视角度（上一组形状常留下的 20°~30°）会直接让"前方"钻进地下。
     * 所以这里先拉平俯仰，再把两行都往上摆 —— 不需要知道地面高度。
     *
     * <p><b>不清场</b>：这是给人看的展示，已有的粒子保持在原处。
     */
    private static int spawnGallery() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            ClientMessages.warn("不在世界里，没法生成。");
            return 0;
        }
        mc.player.setXRot(0.0f);
        mc.player.setOldPosAndRot();
        Vec3 eye = mc.player.getEyePosition();
        Vec3 look = mc.player.getLookAngle();
        // 右手方向必须是 look × 世界上方。(0,1,0) × look 得到的是**左**手方向，
        // 拿它当 right 会把整面墙左右镜像 —— 第一版就是这样，星形跑到了最左。
        Vec3 right = look.cross(new Vec3(0.0, 1.0, 0.0));
        if (right.lengthSqr() < 1.0E-6) {
            right = new Vec3(1.0, 0.0, 0.0);
        }
        right = right.normalize();
        Vec3 up = right.cross(look).normalize();

        // 摆位算的是"每项半径 4.5，相邻两项中心至少隔 2×4.5×1.25 = 11.2 格"，
        // 否则会像第一版那样六个形状挤成一团（星形压在心形上、环带套进螺旋里）。
        // 距离 26 格 + 间距 13 格：六项横向铺开约 34°，竖直两行约 22°，都在 70°/100° 视野内。
        // 24 格。竖直半视野 35°（FOV 70），上排中心抬起 gapY+baseY=12.5，加半径 4.5 得
        // atan(17/24)=35.3°，正好触到上缘；再近就切顶，再远六项只占中间一小块。
        double distance = 24.0;
        double radius = 4.5;
        // 上下间距必须 > 2×半径，否则上排的球壳会压进下排的星云里（这两个都是"体积"，
        // 一重叠就分不出谁是谁）。左右同理，只是横向视野更宽，留的余量可以小些。
        double gapX = 11.5;
        double gapY = 10.0;
        double baseY = 2.5;

        // 球壳的脉动是这一墙里唯一的"整体起伏"，幅度给 30%、速度 0.15
        // （0.05 是 2 分钟一个周期，站在那儿看不出来；0.15 约 40 秒一轮）。
        EngineParticles.setPulse(0.30f, 0.15f);
        // 每项各占一个分组：展示墙上六个形状共用一个力场会互相拖拽（比如给球壳加重力，
        // 环带跟着往下掉）。分组之后 `engine group g0` + `engine gravity` 只会动那一项。
        String previous = EngineParticles.currentGroup();
        int total = 0;
        total += placeGrouped(mc, eye, look, right, up, distance, -gapX, baseY + gapY, radius, "shell", "g0");
        total += placeGrouped(mc, eye, look, right, up, distance, 0.0, baseY + gapY, radius, "ring", "g1");
        total += placeGrouped(mc, eye, look, right, up, distance, +gapX, baseY + gapY, radius, "spiral", "g2");
        total += placeGrouped(mc, eye, look, right, up, distance, -gapX, baseY, radius, "nebula", "g3");
        total += placeGrouped(mc, eye, look, right, up, distance, 0.0, baseY, radius, "heart", "g4");
        total += placeGrouped(mc, eye, look, right, up, distance, +gapX, baseY, radius, "star", "g5");
        EngineParticles.setCurrentGroup(previous);

        ClientMessages.info("展示墙：球壳(脉动)=g0 环带=g1 螺旋=g2 / 星云=g3 心形=g4 星形=g5，共 " + total
                + " 颗；当前分组仍是 " + EngineParticles.currentGroup()
                + "（`engine group g0` 切过去，力场就只作用在那一项上）");
        return total;
    }

    /** 摆一项到指定分组里，摆完把当前分组还原 —— 展示墙不该改掉用户正在用的组。 */
    private static int placeGrouped(Minecraft mc, Vec3 eye, Vec3 look, Vec3 right, Vec3 up,
                                    double depth, double lateral, double lift, double radius,
                                    String kind, String group) {
        String previous = EngineParticles.currentGroup();
        EngineParticles.setCurrentGroup(group);
        int n = placeEffect(mc, eye, look, right, up, depth, lateral, lift, radius, kind);
        EngineParticles.setCurrentGroup(previous);
        return n;
    }

    /** 在展示墙上摆一个效果。depth 是沿视线的前方距离，lateral 是右向偏移，lift 是上向偏移。 */
    private static int placeEffect(Minecraft mc, Vec3 eye, Vec3 look, Vec3 right, Vec3 up,
                                   double depth, double lateral, double lift, double radius, String kind) {
        Vec3 center = eye.add(look.scale(depth)).add(right.scale(lateral)).add(up.scale(lift));
        return EngineParticles.spawnGalleryItem(mc.level, center, radius, kind);
    }

    /**
     * 图元形状：与 {@code spawnShape} 分开是因为参数面不同 ——
     * 这里第五个参数是形状名（10 种之一），不是圈数/角数。
     *
     * <p>摆位与 {@code spawnShape} 一致：先拉平俯仰、取前方 3.2R、抬高 0.90R，
     * 但自转速度由形状自己定（立体转、平面不转），所以不在这里传 speed。
     */
    // ------------------------------------------------------------------ 生成原点与批量执行

    /**
     * {@code batch} 一条指令最多带几条子命令。
     *
     * <p>曾经是 8，够覆盖「原点 + 呼吸 + 脉动 + 造型 + 外观 + 表达式」—— 但面板后来陆续加了
     * 朝向、四维转速、生命周期、显示距离、五条力场默认值，一条完整的面板 batch 现在能到 21 条。
     * 超出去的不是"静默少一条"：解析阶段就报「错误的命令参数」，而它前面那些子命令照常执行
     * —— 症状是「报错但粒子确实铺出来了，只是少了几样」，很难一眼看出是数量上限。
     *
     * <p>这里按「面板最长的组合」留了余量；面板侧 {@code batchParts()} 还有一条到顶的警告。
     */
    public static final int BATCH_MAX = 24;

    /** batch 正在执行：不允许嵌套，否则「哪一条失败」会指到内层去。 */
    private static boolean batchRunning;

    /**
     * 生成原点。{@code null} = 沿用「眼睛 + 视线」的默认取景。
     *
     * <p>为什么需要它：默认那套取景是相对玩家眼睛算的 —— 距离 3.2R、抬高 0.9R、还要先把
     * 俯仰拉平。结果就是「同一串指令，两个人执行得到两个地方」。命令方块、{@code particlexs}
     * 桥、以后的编辑面板都需要一个写死在空间里的位置，否则没法描述「把环带放在这个角落」。
     *
     * <p>设了原点之后 {@code ring / spiral / nebula / heart / star / prim / spawn} 的球心
     * 直接就是它，{@code attract} 的引力点也改用它。<b>并且不再抬高 0.9R</b> ——
     * 那个抬高是为了让默认取景的形状不入地；位置由人写死之后再抬，就是「我放在这」变成
     * 「我放在这偏上两格」。
     */
    private static Vec3 spawnOrigin;

    /** 生成原点的快照：位置，以及它属于哪个世界。给 {@code EngineDefaults.scope} 抄走用。 */
    public record OriginState(Vec3 pos, ClientLevel level) {
    }

    /**
     * 设原点时所在的那个 {@code ClientLevel} 实例。
     *
     * <p>为什么不用 {@code level.dimension()} 判：维度 key 只区分主世界/下界/末地，而两个
     * <b>不同的存档</b>都是 {@code minecraft:overworld}。玩家换存档后原点还指着上一个世界的
     * 坐标，表现就是「粒子铺出来了、但看不见」—— 实测在超平坦存档里，原点停在另一个世界的
     * 高空，粒子被铺到离眼睛 266 格、比眼睛高 184 格的地方。
     *
     * <p>{@code ClientLevel} 每换一个世界/维度/重连都是新实例，用它判身份最严：
     * 「这个原点属于我当时站的那个世界吗」正是这里要回答的问题。
     */
    private static ClientLevel spawnOriginLevel;

    /**
     * 当前有效的生成原点；跨了世界/维度就自动失效并返回 {@code null}。
     *
     * <p>失效时要给一句提示。不提示的话，换存档后粒子会静默退回默认取景，而玩家看到的是
     * 「粒子上一次还在、这次没了」—— 与「根本没铺出来」在画面上是同一件事。
     */
    /** 引擎记着的固定原点；没设时返回 null（调用方自己退回玩家位置）。 */
    public static Vec3 originNow() {
        if (spawnOrigin == null) {
            return null;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.level != spawnOriginLevel) {
            spawnOrigin = null;
            spawnOriginLevel = null;
            ClientMessages.warn("自研引擎：生成原点属于另一个世界（或维度），已经自动清除，改回默认取景。"
                    + "要固定位置就重新 `engine origin <x y z>`。");
            return null;
        }
        return spawnOrigin;
    }

    /** 由 {@code ParticleRunner.onStartTick()} 每 tick 调一次：切世界的当场就清掉原点，不用等下一次生成。 */
    public static void checkOriginWorld() {
        originNow();
    }

    /**
     * 抄下生成原点。生成器方块的指令第一句是 {@code origin x y z}；作用域出来时不还原的话，
     * 原点会留在最后重铺的那块方块上，未绑定的面板再铺，形状就出现在那块方块的位置。
     */
    public static OriginState captureOrigin() {
        return new OriginState(spawnOrigin, spawnOriginLevel);
    }

    public static void restoreOrigin(OriginState state) {
        spawnOrigin = state.pos();
        spawnOriginLevel = state.level();
    }

    private static int setOrigin(Vec3 pos) {
        spawnOrigin = pos;
        spawnOriginLevel = pos == null ? null : Minecraft.getInstance().level;
        if (pos == null) {
            ClientMessages.info("自研引擎：生成原点已关闭，回到「眼睛 + 视线 × 3.2R，抬高 0.9R」取景。");
        } else {
            ClientMessages.info("自研引擎：生成原点 "
                    + String.format("%.2f,%.2f,%.2f", pos.x, pos.y, pos.z)
                    + "（ring / spiral / nebula / heart / star / prim / spawn 的球心，也是 attract 的引力点；"
                    + "不再自动抬高，`engine origin off` 关掉）");
        }
        return 1;
    }

    private static int showOrigin() {
        Vec3 origin = originNow();
        if (origin == null) {
            ClientMessages.info("自研引擎：没设生成原点，生成按「眼睛 + 视线 × 3.2R，抬高 0.9R」。");
        } else {
            ClientMessages.info("自研引擎：生成原点 "
                    + String.format("%.2f,%.2f,%.2f", origin.x, origin.y, origin.z)
                    + "，`engine origin off` 关掉。");
        }
        return 1;
    }

    /**
     * 面板要用的球心：与指令打出来的取景完全一致。
     *
     * <p>存在的理由是「面板不该自己再算一遍」—— 一旦面板和 {@code engine ring} 各自推导
     * 一次球心，同一个半径在两边就会落在不同地方，而这种偏差只有在两个都画出来时才发现。
     * 返回 {@code null} 表示当前没有玩家/世界（面板在标题界面打开时），调用方直接跳过。
     */
    public static Vec3 panelCenter(double radius) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return null;
        }
        return spawnCenter(mc, radius);
    }

    private static String centerNote(Minecraft mc, Vec3 center) {
        if (originNow() != null) {
            return String.format("中心 %.1f,%.1f,%.1f", center.x, center.y, center.z);
        }
        return "前方 " + String.format("%.1f", center.distanceTo(mc.player.getEyePosition())) + " 格";
    }

    /**
     * 算这一组的球心。
     *
     * <p>没有原点时是原来那套取景（几何约束见 {@link #spawnShape} 的注释）；设了就原样用，
     * 既不动视角也不抬高 —— 位置是人指定的，再动就成了「放在别处」。
     */
    private static Vec3 spawnCenter(Minecraft mc, double radius) {
        Vec3 origin = originNow();
        if (origin != null) {
            return origin;
        }
        mc.player.setXRot(0.0f);
        mc.player.setOldPosAndRot();
        // 取景距离从 3.2R 收到 2.5R、抬高从 0.9R 降到 0.5R：原来的取景把东西放到二十多格
        // 外的半空里，铺出来的效果在屏幕上只占中间一小块。2.5R 仍站在球壳外面，
        // 前后距离差不会大到糊成一片。
        double distance = radius * 2.5;
        return mc.player.getEyePosition()
                .add(mc.player.getLookAngle().scale(distance))
                .add(0.0, radius * 0.50, 0.0);
    }

    /**
     * 跑 {@code batch "..." "..."} 里的一串子命令。
     *
     * <p>每个片段交给 {@link ClientCommandInternals#executeCommand} 解析，走的是与玩家逐条敲
     * 完全相同的那张命令表 —— 语法错误会按原样进聊天栏（带 {@code <--[HERE]} 的位置提示），
     * 不需要在这里再写一套错误文案。
     *
     * <p>前缀可以省：{@code "ring 400 3"} 会自动补成 {@code particlex engine ring 400 3}；
     * 想跑引擎之外的指令就写全（{@code "particlex clear-particle"}）。
     */
    private static int runBatch(CommandContext<FabricClientCommandSource> ctx, int count) {
        if (batchRunning) {
            ClientMessages.warn("batch 里不能再套 batch。");
            return 0;
        }
        List<String> parts = new ArrayList<>();
        for (int k = 1; k <= count; k++) {
            String piece = DefaultedArgumentType.DoubleArg.getStringOrNull(ctx, "cmd" + k);
            if (piece != null && !piece.trim().isEmpty()) {
                parts.add(piece);
            }
        }
        if (parts.isEmpty()) {
            ClientMessages.warn("batch 需要至少一条子命令。");
            return 0;
        }
        FabricClientCommandSource source = ctx.getSource();
        batchRunning = true;
        int ran = 0;
        try {
            for (int k = 0; k < parts.size(); k++) {
                String fragment = parts.get(k).trim();
                while (fragment.startsWith("/")) {
                    fragment = fragment.substring(1).trim();
                }
                if (fragment.isEmpty()) {
                    continue;
                }
                String full = fragment.startsWith("particlex ")
                        ? fragment
                        : "particlex engine " + fragment;
                if (ClientCommandInternals.executeCommand(full)) {
                    ran++;
                } else {
                    ClientMessages.warn("batch 第 " + (k + 1) + " 条没跑成（后面的不再执行）：" + fragment);
                    break;
                }
            }
        } finally {
            batchRunning = false;
        }
        ClientMessages.info("自研引擎：batch 执行了 " + ran + "/" + parts.size() + " 条。");
        return ran;
    }

    /**
     * {@code engine image} / {@code engine text} 共用的命令链。
     *
     * <p>用局部变量一层层搭而不是一条 {@code .then()} 长链：这两条各有三层可选参数，
     * 内联写的时候括号数错一个就是"需要';'"，而错的位置指向链尾、看不出是哪一层。
     *
     * <p>文字的取值用 {@code string()}（要引号），与老通道 {@code text} 一致：
     * 用 {@code greedyString()} 的话后面 {@code [缩放] [每格几颗]} 会被一起吞进文字里。
     */
    private static LiteralArgumentBuilder<FabricClientCommandSource> engineMedia(String name) {
        boolean text = "text".equals(name);
        String source = text ? "content" : "path";
        RequiredArgumentBuilder<FabricClientCommandSource, String> flipArg =
                ClientCommandManager.argument("flip", StringArgumentType.word())
                        .executes(ctx -> spawnEngineMedia(ctx, name));
        RequiredArgumentBuilder<FabricClientCommandSource, Double> rotateArg =
                ClientCommandManager.argument("rotate", DefaultedArgumentType.DoubleArg.of(-360.0, 360.0, 0.0))
                        .executes(ctx -> spawnEngineMedia(ctx, name))
                        .then(flipArg);
        RequiredArgumentBuilder<FabricClientCommandSource, Double> dpbArg =
                ClientCommandManager.argument("dpb", DefaultedArgumentType.DoubleArg.of(0.2, 64.0, 4.0))
                        .executes(ctx -> spawnEngineMedia(ctx, name))
                        .then(rotateArg);
        RequiredArgumentBuilder<FabricClientCommandSource, Double> scalingArg =
                ClientCommandManager.argument("scaling", DefaultedArgumentType.DoubleArg.of(0.02, 8.0, 0.5))
                        .executes(ctx -> spawnEngineMedia(ctx, name))
                        .then(dpbArg);
        RequiredArgumentBuilder<FabricClientCommandSource, String> sourceArg = text
                ? ClientCommandManager.argument(source, StringArgumentType.string())
                : ClientCommandManager.argument(source, AnyWord.create());
        sourceArg.executes(ctx -> spawnEngineMedia(ctx, name)).then(scalingArg);
        return ClientCommandManager.literal(name)
                .executes(ctx -> {
                    ClientMessages.warn(mediaUsage(name));
                    return 0;
                })
                .then(sourceArg);
    }

    /**
     * 不要求引号、允许中文的文件名参数。
     *
     * <p>Brigadier 的 {@code StringArgumentType.word()} 只认 ASCII 的字母数字与
     * {@code _ - . +}（{@code StringReader.isAllowedInUnquotedString} 里写死的判断），
     * 中文文件名一进去就在参数位置报「参数后应有空格分隔」—— 症状是文件名明明没空格却解析不过。
     * {@code string()} 又要用户记得加引号。这里自己读「到空白为止」，两种写法都不用。
     */
    private static final com.mojang.brigadier.exceptions.SimpleCommandExceptionType EMPTY_NAME =
            new com.mojang.brigadier.exceptions.SimpleCommandExceptionType(
                    net.minecraft.network.chat.Component.literal("要给个文件名"));

    private static final class AnyWord implements com.mojang.brigadier.arguments.ArgumentType<String> {
        static AnyWord create() {
            return new AnyWord();
        }

        @Override
        public String parse(com.mojang.brigadier.StringReader reader)
                throws com.mojang.brigadier.exceptions.CommandSyntaxException {
            int start = reader.getCursor();
            while (reader.canRead() && !Character.isWhitespace(reader.peek())) {
                reader.skip();
            }
            if (reader.getCursor() == start) {
                throw EMPTY_NAME.createWithContext(reader);
            }
            return reader.getString().substring(start, reader.getCursor());
        }

        @Override
        public java.util.Collection<String> getExamples() {
            return java.util.List.of("cat.png", "李伟华.mp4");
        }
    }

    /** 点云通道：{@code cloud [文件名] [缩放] [大小]}，文件名用 {@link WordArgumentType} 现算补全。 */
    private static LiteralArgumentBuilder<FabricClientCommandSource> engineCloud() {
        RequiredArgumentBuilder<FabricClientCommandSource, Double> sizeArg =
                ClientCommandManager.argument("size", DefaultedArgumentType.DoubleArg.of(0.05, 64.0, CLOUD_SIZE))
                        .executes(ctx -> spawnEngineCloud(ctx));
        RequiredArgumentBuilder<FabricClientCommandSource, Double> scaleArg =
                ClientCommandManager.argument("scale", DefaultedArgumentType.DoubleArg.of(0.01, 64.0, 1.0))
                        .executes(ctx -> spawnEngineCloud(ctx))
                        .then(sizeArg);
        RequiredArgumentBuilder<FabricClientCommandSource, String> sourceArg =
                ClientCommandManager.argument("path", WordArgumentType.cloudFiles())
                        .executes(ctx -> spawnEngineCloud(ctx))
                        .then(scaleArg);
        return ClientCommandManager.literal("cloud")
                .executes(ctx -> {
                    ClientMessages.warn("用法：engine cloud <文件名> [缩放] [大小]，点云放 "
                            + CloudUtil.CLOUD_DIR.getPath() + " 下。");
                    return 0;
                })
                .then(sourceArg);
    }

    /** {@code engine clouds}：列出目录里有什么，省得开资源管理器。 */
    private static int listClouds() {
        String[] names = CloudUtil.getClouds();
        if (names.length == 0) {
            ClientMessages.warn("点云目录是空的：" + CloudUtil.CLOUD_DIR.getPath()
                    + "（每行一个点：x y z [r g b] [size] [alpha]）");
            return 0;
        }
        java.util.Arrays.sort(names);
        ClientMessages.info("点云目录 " + CloudUtil.CLOUD_DIR.getPath() + "：");
        for (String name : names) {
            ClientMessages.info("  " + name);
        }
        return names.length;
    }

    /**
     * {@code engine cloudgen <图片> [模式] [点数]}：在游戏里跑 {@code tools/img2cloud.py} 生成点云。
     *
     * <p>生成要几秒到几十秒、还得本机有 python + torch，所以失败原因留在聊天栏里，
     * 面板只负责「选图 → 点一下 → 名字自动填进文件名框」。
     * 点数与高度不常改，省略时取 {@code cloudgen.properties} 里的 points / height。
     */
    private static LiteralArgumentBuilder<FabricClientCommandSource> engineCloudGen() {
        RequiredArgumentBuilder<FabricClientCommandSource, Integer> pointsArg =
                ClientCommandManager.argument("points",
                                DefaultedArgumentType.IntArg.of(500, 131072, CloudGen.DEFAULT_POINTS))
                        .executes(ctx -> runCloudGen(ctx));
        RequiredArgumentBuilder<FabricClientCommandSource, String> modeArg =
                ClientCommandManager.argument("mode", StringArgumentType.word())
                        .executes(ctx -> runCloudGen(ctx))
                        .then(pointsArg);
        RequiredArgumentBuilder<FabricClientCommandSource, String> imageArg =
                ClientCommandManager.argument("image", AnyWord.create())
                        .executes(ctx -> runCloudGen(ctx))
                        .then(modeArg);
        return ClientCommandManager.literal("cloudgen")
                .executes(ctx -> {
                    ClientMessages.warn("用法：engine cloudgen <图片> [模式] [点数]；模式 = "
                            + String.join("/", CloudGen.MODES) + "。图片放 "
                            + ImageUtil.IMAGE_DIR.getPath() + " 下。");
                    return 0;
                })
                .then(imageArg);
    }

    /** 校验参数并起一次生成；返回值只用于命令结果（1 起了 / 0 没起）。 */
    private static int runCloudGen(CommandContext<FabricClientCommandSource> ctx) {
        String image = DefaultedArgumentType.DoubleArg.getStringOrNull(ctx, "image");
        if (image == null || image.isEmpty()) {
            ClientMessages.warn("要给个图片文件名。engine cloudgen <图片>。");
            return 0;
        }
        String mode = DefaultedArgumentType.DoubleArg.getStringOrNull(ctx, "mode");
        if (mode == null) {
            mode = CloudGen.MODES[0];
        } else if (java.util.Arrays.asList(CloudGen.MODES).indexOf(mode) < 0) {
            ClientMessages.warn("不认识的模式：" + mode + "；可选 " + String.join("/", CloudGen.MODES) + "。");
            return 0;
        }
        // points 省略时给 0，让 CloudGen 去读配置里的默认值 —— 命令层不猜配置
        int points = DefaultedArgumentType.IntArg.get(ctx, "points", 0);
        // 命令行调用没有面板可刷，成功后的文件名已经在聊天栏里；面板那条路自己带回调
        return CloudGen.start(image, mode, points, 0.0, null) ? 1 : 0;
    }

    /**
     * {@code engine cloud}：把一个点云文件铺成引擎粒子。
     *
     * <p>取景不用 {@link #spawnCenter} 那套 2.5R —— 点云可能又高又窄（一栋楼），
     * 按水平半尺寸算距离会站得太近，整片糊在屏幕上。这里按外接球的半径估：
     * 距离 = 2.2R + 2，再抬 R×0.4，让底面大致落在视线中间偏下。
     */
    private static int spawnEngineCloud(CommandContext<FabricClientCommandSource> ctx) {
        String path = DefaultedArgumentType.DoubleArg.getStringOrNull(ctx, "path");
        double scale = DefaultedArgumentType.DoubleArg.get(ctx, "scale", 1.0);
        // 不给 size 就按点距自动定：点云密疏由文件决定，写死一个值必然一半场景对不上
        double askedSize = DefaultedArgumentType.DoubleArg.get(ctx, "size", Double.NaN);
        if (path == null || path.isEmpty()) {
            ClientMessages.warn("要给个点云文件名。engine cloud <文件名>。");
            return 0;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            ClientMessages.warn("不在世界里，没法生成。");
            return 0;
        }
        CloudUtil.Cloud cloud;
        try {
            cloud = CloudUtil.read(path);
        } catch (IOException e) {
            ClientMessages.warn(e.getMessage());
            return 0;
        }
        if (cloud.count <= 0) {
            ClientMessages.warn(path + " 里一个点都没有。");
            return 0;
        }
        double radius = cloud.radius() * scale;
        double height = cloud.height() * scale;
        double sizeScale = Double.isNaN(askedSize) ? CloudUtil.autoSize(cloud) * scale : askedSize;
        Vec3 center = cloudCenter(mc, radius, height);
        int spawned = EngineParticles.spawnCloud(mc.level, center, cloud, scale, ParticleCap.get(),
                EngineParticles.MODE_BILLBOARD, sizeScale, EngineParticle.LIGHT_FULL);
        if (spawned == 0) {
            ClientMessages.warn(path + " 没铺出任何粒子。");
            return 0;
        }
        ClientMessages.info("自研引擎：" + path + " " + cloud.count + " 个点 → " + spawned + " 颗"
                + centerNote(mc, center)
                + String.format("，外接 %.1f×%.1f×%.1f 格", cloud.width() * scale,
                cloud.height() * scale, cloud.depth() * scale)
                + String.format("，点距约 %.3f 格", cloud.spacing() * scale)
                + "，大小 x" + String.format("%.3f", sizeScale)
                + (Double.isNaN(askedSize) ? "（按点距自动）" : "")
                + "，图集 " + EngineParticles.spriteKey());
        int cap = ParticleCap.get();
        if (spawned >= cap) {
            ClientMessages.warn("已经到每组 " + cap + " 颗上限，剩下的点没有铺。"
                    + "用 `particlex cap` 抬上限，或先给文件做抽稀。");
        } else if (cloud.count > spawned) {
            ClientMessages.warn("还有 " + (cloud.count - spawned) + " 个点没铺（受每组上限限制）。");
        }
        return spawned;
    }

    /**
     * 点云的取景：模型中心放在「准星落点上方半个身高」，按外接球半径退到 2.2R + 2 格。
     *
     * <p>之前这里抬的是半径的 0.4 倍，对 20 格高的巨构就是抬高 5 格再加整个身高，
     * 结果整块飘到玩家头顶上方、屏幕里只剩一片光点。底面贴准星落点才对 ——
     * 巨构就该从地上长出来、要仰头看。
     */
    private static Vec3 cloudCenter(Minecraft mc, double radius, double height) {
        Vec3 origin = originNow();
        if (origin != null) {
            return origin.add(0.0, height * 0.5, 0.0);
        }
        mc.player.setXRot(0.0f);
        mc.player.setOldPosAndRot();
        double distance = radius * 2.2 + 2.0;
        return mc.player.getEyePosition()
                .add(mc.player.getLookAngle().scale(distance));
    }

    /** 三种媒体点阵的用法提示：目录不同、文字要引号，共用一个分支会误导。 */
    private static String mediaUsage(String name) {
        return switch (name) {
            case "text" -> "用法：engine text \"文字\" [缩放] [每格几颗] [平面内转角] [翻转]，文字会先画成位图再铺点。";
            case "video" -> "用法：engine video <文件名> [缩放] [每格几颗] [平面内转角] [翻转]，视频放 "
                    + VideoUtil.VIDEO_DIR.getPath() + " 下（MP4/MOV），缩放 0.5 时按帧缩小一半再铺点。";
            default -> "用法：engine image <文件名> [缩放] [每格几颗] [平面内转角] [翻转]，图片放 "
                    + ImageUtil.IMAGE_DIR.getPath() + " 下。翻转写 h 左右翻 / v 上下翻。";
        };
    }

    /** 从命令树取「图/字/视频 + 缩放 + 每格几颗」，再分派到三条各自的实现。 */
    private static int spawnEngineMedia(CommandContext<FabricClientCommandSource> ctx, String name) {
        boolean text = "text".equals(name);
        String source = DefaultedArgumentType.DoubleArg.getStringOrNull(ctx, text ? "content" : "path");
        double scaling = DefaultedArgumentType.DoubleArg.get(ctx, "scaling", 0.5);
        double dpb = DefaultedArgumentType.DoubleArg.get(ctx, "dpb", 4.0);
        double rotate = DefaultedArgumentType.DoubleArg.get(ctx, "rotate", 0.0);
        int flip = flipCode(DefaultedArgumentType.DoubleArg.getStringOrNull(ctx, "flip"));
        if (source == null || source.isEmpty()) {
            ClientMessages.warn(text ? "要铺什么字？engine text \"文字\"。"
                    : ("video".equals(name) ? "要给个视频文件名。" : "要给个图片文件名。"));
            return 0;
        }
        return switch (name) {
            case "text" -> spawnEngineText(source, scaling, dpb, rotate, flip);
            case "video" -> spawnEngineVideo(source, scaling, dpb, rotate, flip);
            default -> spawnEngineImage(source, scaling, dpb, rotate, flip);
        };
    }

    /**
     * {@code engine image}：把一张图铺成引擎粒子。
     *
     * <p>缩放作用在图片像素数上（0.5 = 半宽半高），{@code dpb} 是每格挤几颗 —— 两者一起决定
     * 成品在世界里多大：宽度 ≈ 图片宽 × 缩放 ÷ dpb 格。默认 0.5 / 4 对 16×16 的图标是 2 格宽，
     * 站在三五格外看得清；想要一面墙就调大缩放。
     */
    private static int spawnEngineImage(String path, double scaling, double dpb, double rotate, int flip) {
        BufferedImage source;
        try {
            source = ImageUtil.readImage(path, scaling, true);
        } catch (IOException e) {
            ClientMessages.warn("读不到图片 " + path + "：" + e.getMessage()
                    + "（放到 " + ImageUtil.IMAGE_DIR.getPath() + " 下再试）");
            return 0;
        }
        return spawnEngineBitmap(source, path, scaling, dpb, rotate, flip);
    }

    /** {@code engine text}：先把文字画成位图，再走同一条铺点路径。 */
    private static int spawnEngineText(String content, double scaling, double dpb, double rotate, int flip) {
        if (content == null || content.isEmpty()) {
            ClientMessages.warn("要铺什么字？engine text <文字>。");
            return 0;
        }
        BufferedImage source = TextRenderer.toImage(content, scaling);
        return spawnEngineBitmap(source, content, scaling, dpb, rotate, flip);
    }

    /**
     * {@code engine video}：首帧铺点，之后逐帧改颜色。
     *
     * <p>位置只算一次 —— 老通道视频每帧重算位置矩阵，因为那边没有力场；引擎粒子铺出来之后
     * 就会接力场、表达式、生命周期，重算位置等于每帧把那些结果覆盖掉。
     */
    private static int spawnEngineVideo(String path, double scaling, double dpb, double rotate, int flip) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            ClientMessages.warn("不在世界里，没法生成。");
            return 0;
        }
        Vec3 center = spawnCenter(mc, Math.max(1.0, 4.0 / dpb));
        VideoUtil.decoder(path, new EngineVideoConsumer(center, scaling, dpb, rotate, flip));
        return 1;
    }

    /**
     * 位图 → 引擎粒子。
     *
     * <p>{@code spacing = 1/dpb}：dpb 是「每格几颗」，所以相邻像素间隔 1/dpb 格。
     * 与老通道的 {@code offset = (col,row)/dpb} 是同一个口径，参数互抄不会错位。
     */
    private static int spawnEngineBitmap(BufferedImage source, String label, double scaling, double dpb,
                                         double rotate, int flip) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            ClientMessages.warn("不在世界里，没法生成。");
            return 0;
        }
        if (source == null) {
            ClientMessages.warn("没能把 " + label + " 变成位图。");
            return 0;
        }
        Vec3 center = spawnCenter(mc, Math.max(1.0, 4.0 / dpb));
        double spacing = 1.0 / dpb;
        int spawned = EngineParticles.spawnImage(mc.level, center, source, spacing, 16384,
                EngineParticles.MODE_BILLBOARD, 1.6, EngineParticle.LIGHT_FULL, rotate, flip);
        if (spawned == 0) {
            ClientMessages.warn(label + " 里没有不透明的像素，所以没有铺出任何粒子。");
            return 0;
        }
        ClientMessages.info("自研引擎：" + label + " " + source.getWidth() + "×" + source.getHeight()
                + " → " + spawned + " 颗" + centerNote(mc, center));
        if (spawned >= 16384) {
            ClientMessages.warn("已经到 16384 颗上限，剩下的像素没有铺。把缩放调小或每格几颗调大。");
        }
        return spawned;
    }

    /** 翻转写法：h 左右翻、v 上下翻，其它（含没写）都不翻。 */
    private static int flipCode(String name) {
        if (name == null) {
            return 0;
        }
        if ("h".equalsIgnoreCase(name) || "horizontally".equalsIgnoreCase(name)) {
            return 1;
        }
        if ("v".equalsIgnoreCase(name) || "vertical".equalsIgnoreCase(name)) {
            return 2;
        }
        return 0;
    }

    private static int spawnPrim(String kind, int count, double sizeScale) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            ClientMessages.warn("不在世界里，没法生成。");
            return 0;
        }
        double radius = shapeRadius(count, sizeScale, 1.6);
        Vec3 center = spawnCenter(mc, radius);
        int spawned = EngineParticles.spawnPrim(mc.level, center, radius, count, kind,
                EngineParticles.MODE_BILLBOARD, sizeScale, EngineParticle.LIGHT_FULL);
        if (spawned == 0) {
            ClientMessages.warn("未知的图元形状：" + kind);
            return 0;
        }
        ClientMessages.info("自研引擎：" + primName(kind) + " " + centerNote(mc, center)
                + " " + spawned + " 颗，半径 " + String.format("%.1f", radius)
                + "，大小 x" + sizeScale + "，图集 " + EngineParticles.spriteKey());
        return spawned;
    }

    private static String primName(String kind) {
        return switch (kind) {
            case "circle" -> "圆形（正 48 边形）";
            case "triangle" -> "三角形";
            case "pentagon" -> "五边形";
            case "sine" -> "正弦";
            case "cube" -> "正方体（12 条棱，自转）";
            case "tetra" -> "三棱锥（6 条棱，自转）";
            case "torus" -> "圆环（大圆 × 小圆，自转）";
            case "ball" -> "实心球（体积均匀，自转）";
            case "wave" -> "波面（网格 × 正弦）";
            case "crystal" -> "水晶（立方体 60% + 三棱锥 40%，自转）";
            case "heart3d" -> "立体心形（心形垫，沿 z 鼓起，自转）";
            case "star3d" -> "立体星形（五角星挤出成宝石，自转）";
            case "tesseract" -> "超立方体（16 顶点 / 32 棱，四维旋转投影）";
            case "cell16" -> "十六胞体（8 顶点 / 24 棱，四维旋转投影）";
            case "cell24" -> "二十四胞体（24 顶点 / 96 棱，四维旋转投影）";
            default -> kind;
        };
    }

    private static int setShapeRadius(double cells) {
        EngineParticles.setShapeRadius(cells);
        if (cells <= 0.0) {
            ClientMessages.info("形状半径：按 size 自动推（颗数越多、size 越大，半径越大）。");
        } else {
            ClientMessages.info("形状半径：" + String.format("%.2f", EngineParticles.shapeRadius())
                    + " 格 —— 之后的形状生成用它当半径，size 只决定每颗粒子大小。");
        }
        return 1;
    }

    /**
     * 形状半径：{@code engine radius} 显式给过就用它，否则按颗数与 size 推。
     *
     * @param gain 球壳与形状的取景距离系数不同（形状 1.6、engine spawn 1.0），由调用方给
     */
    private static double shapeRadius(int count, double sizeScale, double gain) {
        double explicit = EngineParticles.shapeRadius();
        return explicit > 0.0 ? explicit : EngineParticles.shellRadius(count) * Math.sqrt(sizeScale) * gain;
    }

    private static int spawnShape(String kind, int count, double sizeScale, int turns) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            ClientMessages.warn("不在世界里，没法生成。");
            return 0;
        }
        double radius = shapeRadius(count, sizeScale, 1.6);
        // 距离与抬高必须一起解，两条约束：
        //   ① 形状下缘不入地 —— 抬高 ≥ R - 眼高，取 0.90R；
        //   ② 形状上缘不出画面 —— atan(0.90/k) + atan(1/k) ≤ 竖直半视野(35°)，
        //      k=3.2 时 15.1° + 17.4° = 32.5°，留了余量。
        // 抬高 0.90R 后中心在视线之上约 15°，这是"完整 + 不埋地 + 尽量大"的交点；
        // 想再大只能转视角，但直接改 LocalPlayer 的 yaw/pitch 会被服务端同步覆盖回去（实测无效），
        // 所以这里只靠几何，不碰视角。
        // 先把俯仰拉平：上一组形状留在地上的视角经常是俯视 20°~30°，
        // 此时"前方"直接钻到地下，抬高 0.9R 也补不回来（实测中心落在地面以下 5.6 格）。
        // 只改 pitch 不改 yaw —— 朝哪个方向放是随玩家意的，但必须水平看过去。
        Vec3 center = spawnCenter(mc, radius);
        int spawned = switch (kind) {
            // 转速统一走全局设置：以前每种造型写死各自的数，换形状就变转速、而且改不了。
            case "shell" -> EngineParticles.spawnShell(mc.level, center, radius, count,
                    EngineParticles.MODE_BILLBOARD, sizeScale, EngineParticle.LIGHT_FULL);
            case "ring" -> EngineParticles.spawnRing(mc.level, center, radius, count,
                    EngineParticles.MODE_BILLBOARD, sizeScale, EngineParticle.LIGHT_FULL,
                    EngineParticles.spinSpeed());
            case "spiral" -> EngineParticles.spawnSpiral(mc.level, center, radius, count, 2, Math.max(1, turns),
                    EngineParticles.MODE_BILLBOARD, sizeScale, EngineParticle.LIGHT_FULL,
                    EngineParticles.spinSpeed());
            case "heart" -> EngineParticles.spawnHeart(mc.level, center, radius, count,
                    EngineParticles.MODE_BILLBOARD, sizeScale, EngineParticle.LIGHT_FULL,
                    EngineParticles.spinSpeed());
            case "star" -> EngineParticles.spawnStar(mc.level, center, radius, count, Math.max(3, turns),
                    EngineParticles.MODE_BILLBOARD, sizeScale, EngineParticle.LIGHT_FULL,
                    EngineParticles.spinSpeed());
            // 星云要"细颗粒 + 多"：颗粒大了是撒豆子，颗粒小了、数量上去了才是雾
            default -> EngineParticles.spawnNebula(mc.level, center, radius, count * 8,
                    EngineParticles.MODE_BILLBOARD, sizeScale * 0.45, EngineParticle.LIGHT_FULL,
                    EngineParticles.spinSpeed());
        };
        ClientMessages.info("自研引擎：" + switch (kind) {
                    case "shell" -> "球壳（球面均布）";
                    case "ring" -> "环带";
                    case "spiral" -> "螺旋（" + Math.max(1, turns) + " 圈，差速旋臂）";
                    case "heart" -> "心形";
                    case "star" -> "星形（" + Math.max(3, turns) + " 角）";
                    default -> "星云";
                } + " " + centerNote(mc, center) + " " + spawned
                + " 颗，半径 " + String.format("%.1f", radius)
                + "，大小 x" + sizeScale + "，图集 " + EngineParticles.spriteKey());
        return spawned;
    }

    /**
     * 蝴蝶/蝴蝶群。参数语义与别的形状不同（第一参是只数或飞区半尺寸，不是颗数），
     * 所以不走 {@link #spawnShape} 那条 switch；具体取景与生成在 {@link ButterflySpawn}。
     */
    private static int spawnButterfly(int flocks, double span, double sizeScale) {
        return ButterflySpawn.spawn(flocks, span, sizeScale);
    }

    private static int spawnEngine(int count, int mode, double sizeScale, int lightMode) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            ClientMessages.warn("不在世界里，没法生成。");
            return 0;
        }
        // 球心放到球外面：站在球心只能看到一小块内壁，看不出球形。
        // 距离取 radius * 3.2：站得越近，近侧粒子和远侧粒子的距离差越大，
        // 投影出来就是"近处大、远处小"的凹凸感。拉到 3.2 倍，前后距离差从 3.5 倍降到 1.5 倍以内。
        // 粒子放大后要同步放大半径，否则它们会挤成一片糊掉 ——
        // 按面积的平方根缩放正好保持壳面覆盖率不变。
        double radius = shapeRadius(count, sizeScale, 1.0);
        // 和形状同一套取景规则（见 spawnShape）：拉平俯仰、3.2R 距离、抬高 0.9R。
        // 之前只有"前方 3.2R"没有抬高，俯视 20° 时球心直接落到地面以下，
        // 屏幕上只剩顶上薄薄一层壳 —— 看起来像"球消失了"，其实是埋在地里。
        Vec3 center = spawnCenter(mc, radius);
        int spawned = EngineParticles.spawnShell(mc.level, center, radius, count, mode, sizeScale, lightMode);
        ClientMessages.info("自研引擎：" + centerNote(mc, center) + " 铺了 " + spawned
                + " 颗，半径 " + String.format("%.1f", radius) + "（mode="
                + switch (mode) {
                    case EngineParticles.MODE_UPRIGHT -> "竖立";
                    case EngineParticles.MODE_FLAT -> "平躺";
                    default -> "正对相机";
                } + "，大小 x" + sizeScale
                + "，光照 " + (lightMode == EngineParticle.LIGHT_FULL ? "自发光" : "跟随世界")
                + "，图集 " + EngineParticles.spriteKey() + "）");
        return spawned;
    }

    // ------------------------------------------------------------------ global-variable / user-function

    /**
     * {@code global-variable <define|undefine|peek> ...}。
     *
     * <p>原版把 define / undefine 做成服务端命令、发包给同维度的所有客户端，客户端只注册 peek。
     * 我们没有服务端侧（模组纯客户端），而且这三个操作本就只影响本客户端的表达式求值，
     * 所以全部落在本地 —— 行为等价，联机时也不用服务器装模组。
     *
     * <p>{@code type} 用 {@code word} 而不是固定枚举：原版是 {@code SuggestStringArgumentType}，
     * 只给补全、不做校验，非法值在 {@code define} 里抛 {@code IllegalArgumentException}。
     * 这里保持一致（见下方的 try/catch，把异常转成聊天栏错误）。
     */
    private static LiteralArgumentBuilder<FabricClientCommandSource> globalVariable() {
        LiteralArgumentBuilder<FabricClientCommandSource> undefine =
                ClientCommandManager.literal("undefine")
                        .then(ClientCommandManager.argument("name", StringArgumentType.word())
                                .executes(ctx -> defineGlobalVariable(ctx, null)));

        LiteralArgumentBuilder<FabricClientCommandSource> define =
                ClientCommandManager.literal("define")
                        .then(ClientCommandManager.argument("type", StringArgumentType.word())
                                .then(ClientCommandManager.argument("name", StringArgumentType.word())
                                        .then(ClientCommandManager.argument("value", StringArgumentType.string())
                                                .executes(ctx -> defineGlobalVariable(
                                                        ctx, StringArgumentType.getString(ctx, "type"))))));

        LiteralArgumentBuilder<FabricClientCommandSource> peek =
                ClientCommandManager.literal("peek")
                        .then(ClientCommandManager.argument("name", StringArgumentType.word())
                                .executes(ctx -> peekGlobalVariable(ctx)));

        return ClientCommandManager.literal("global-variable")
                .then(define)
                .then(undefine)
                .then(peek);
    }

    /** {@code type == null} 表示 undefine。 */
    private static int defineGlobalVariable(CommandContext<FabricClientCommandSource> ctx, String type) {
        String name = StringArgumentType.getString(ctx, "name");
        if (type == null) {
            GlobalVariableUtil.undefine(name);
            ClientMessages.info("已删除全局变量 '" + name + "'。");
            return 1;
        }
        String value = StringArgumentType.getString(ctx, "value");
        try {
            switch (type) {
                case "int" -> GlobalVariableUtil.define(name, GlobalVariableUtil.Type.Integer,
                        Integer.parseInt(value));
                case "double" -> GlobalVariableUtil.define(name, GlobalVariableUtil.Type.Double,
                        Double.parseDouble(value));
                case "quat" -> GlobalVariableUtil.define(name, GlobalVariableUtil.Type.Quaternion,
                        ExpressionUtil.toQuaternion(value));
                default -> {
                    ClientMessages.error(new IllegalArgumentException("未知类型 '" + type + "'，可选 int / double / quat。"));
                    return 0;
                }
            }
        } catch (RuntimeException e) {
            ClientMessages.error(e);
            return 0;
        }
        ClientMessages.info("已定义全局变量 '" + name + "' = " + value + "（" + type + "）。");
        return 1;
    }

    private static int peekGlobalVariable(CommandContext<FabricClientCommandSource> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        ctx.getSource().sendFeedback(Component.literal(GlobalVariableUtil.peek(name)));
        return 1;
    }

    /**
     * {@code user-function <define|undefine|list> ...}。
     *
     * <p>名字与每个形参都要过 {@code ^[a-zA-Z_][a-zA-Z0-9_]*$}（上游 {@code UserFunctionCommand}
     * 的 {@code validator}）。不校验的话，非法名字会一路进到 ASM 生成阶段才炸，
     * 报错位置离用户输入很远。
     */
    private static LiteralArgumentBuilder<FabricClientCommandSource> userFunction() {
        LiteralArgumentBuilder<FabricClientCommandSource> list =
                ClientCommandManager.literal("list").executes(ctx -> listUserFunctions());

        LiteralArgumentBuilder<FabricClientCommandSource> undefine =
                ClientCommandManager.literal("undefine")
                        .then(ClientCommandManager.argument("name", StringArgumentType.word())
                                .executes(ctx -> undefineUserFunction(ctx)));

        LiteralArgumentBuilder<FabricClientCommandSource> define =
                ClientCommandManager.literal("define")
                        .then(ClientCommandManager.argument("name", StringArgumentType.word())
                                .then(ClientCommandManager.argument("args", StringArgumentType.string())
                                        .then(ClientCommandManager.argument("body", StringArgumentType.string())
                                                .executes(ctx -> defineUserFunction(ctx)))));

        return ClientCommandManager.literal("user-function")
                .then(define)
                .then(undefine)
                .then(list);
    }

    private static final java.util.regex.Pattern IDENTIFIER =
            java.util.regex.Pattern.compile("^[a-zA-Z_][a-zA-Z0-9_]*$");

    private static int defineUserFunction(CommandContext<FabricClientCommandSource> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        String args = StringArgumentType.getString(ctx, "args");
        String body = StringArgumentType.getString(ctx, "body");
        if (!IDENTIFIER.matcher(name).matches()) {
            ClientMessages.error(new IllegalArgumentException("函数名 '" + name + "' 不是合法标识符。"));
            return 0;
        }
        for (String a : args.split(",")) {
            if (!a.isBlank() && !IDENTIFIER.matcher(a.trim()).matches()) {
                ClientMessages.error(new IllegalArgumentException("形参 '" + a.trim() + "' 不是合法标识符。"));
                return 0;
            }
        }
        try {
            UserFunctionUtil.define(name, UserFunction.create(name, args, body));
        } catch (RuntimeException e) {
            ClientMessages.error(e);
            return 0;
        }
        ClientMessages.info("已定义函数 '" + name + "(" + args + ")'。");
        return 1;
    }

    private static int undefineUserFunction(CommandContext<FabricClientCommandSource> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        UserFunctionUtil.undefine(name);
        ClientMessages.info("已删除函数 '" + name + "'。");
        return 1;
    }

    private static int listUserFunctions() {
        List<String> names = UserFunctionUtil.list();
        ClientMessages.info(names.isEmpty() ? "当前没有自定义函数。" : "自定义函数：" + String.join(", ", names));
        return 1;
    }

    // ------------------------------------------------------------------ normal

    /**
     * {@code /particlex normal <粒子> <坐标> <颜色> <速度> <范围> [数量] [寿命] [速度表达式] [速度步长] [组]}
     */
    private static LiteralArgumentBuilder<FabricClientCommandSource> normal() {
        RequiredArgumentBuilder<FabricClientCommandSource, String> groupArg =
                ClientCommandManager.argument("group", StringArgumentType.string())
                        .executes(ctx -> runNormal(ctx));

        RequiredArgumentBuilder<FabricClientCommandSource, Double> speedStepArg =
                ClientCommandManager.argument("speedStep", DefaultedArgumentType.DoubleArg.of(1.4E-45, Double.MAX_VALUE, 1.0))
                        .executes(ctx -> runNormal(ctx))
                        .then(groupArg);

        RequiredArgumentBuilder<FabricClientCommandSource, String> speedExprArg =
                ClientCommandManager.argument("speedExpression", StringArgumentType.string())
                        .executes(ctx -> runNormal(ctx))
                        .then(speedStepArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Integer> ageArg =
                ClientCommandManager.argument("age", DefaultedArgumentType.IntArg.of(-1, Integer.MAX_VALUE, 0))
                        .executes(ctx -> runNormal(ctx))
                        .then(speedExprArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Integer> countArg =
                ClientCommandManager.argument("count", DefaultedArgumentType.IntArg.of(0, Integer.MAX_VALUE, 1))
                        .executes(ctx -> runNormal(ctx))
                        .then(ageArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Vec3ArgumentType.Triple> rangeArg =
                ClientCommandManager.argument("range", Vec3ArgumentType.range3())
                        .executes(ctx -> runNormal(ctx))
                        .then(countArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Vec3ArgumentType.Triple> speedArg =
                ClientCommandManager.argument("speed", Vec3ArgumentType.speed3()).then(rangeArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Color4ArgumentType.Color4> colorArg =
                ClientCommandManager.argument("color", Color4ArgumentType.color4()).then(speedArg);

        RequiredArgumentBuilder<FabricClientCommandSource, ClientVec3Argument.Coords> posArg =
                ClientCommandManager.argument("pos", ClientVec3Argument.vec3()).then(colorArg);

        return ClientCommandManager.literal("normal")
                .then(ClientCommandManager.argument("name", particleArg()).then(posArg));
    }

    /*
     * 所有可选参数都在这里从 ctx 取，而不是由每个 .executes() 逐层手工传下来。
     * 曾经是逐层传的：链上少传一层，那个参数就静默回落到默认值 —— age 与 count 都这样丢过，
     * 表现是"给了 -1 却按默认寿命死掉"，而且不报错。单点取值让"漏传"这个失败模式消失。
     */
    /**
     * 把命令行里那四个颜色分量搬到 spec 上。
     *
     * <p>以前这一步只写在 {@code runParameter} 的 {@code !rgba} 分支里，normal 与 conditional
     * 从头到尾没读过 color —— 于是 {@code spec.r/g/b/a} 一直是构造器的默认 1.0，也就是纯白。
     * 网页预览读的是指令文本里的 color，所以"预览能改色、进游戏全是白"。
     *
     * <p>取不到 color 时静默返回而不是报错：{@code custom-*} 与 {@code rgba-*} 的链上没有这个参数，
     * 它们本来就不用 spec 的颜色（前者看 attr 表达式，后者看 data.cr/cg/cb/alpha）。
     */
    private static void applyColor(CommandContext<FabricClientCommandSource> ctx, ParticleSpec spec) {
        Color4ArgumentType.Color4 color;
        try {
            color = Color4ArgumentType.getColor4(ctx, "color");
        } catch (RuntimeException e) {
            return;
        }
        spec.r = color.r();
        spec.g = color.g();
        spec.b = color.b();
        spec.a = color.a();
    }

    private static int runNormal(CommandContext<FabricClientCommandSource> ctx) {
        ParticleSpec spec = baseSpec(ctx);
        if (spec == null) {
            return 0;
        }
        Vec3ArgumentType.Triple range = Vec3ArgumentType.get(ctx, "range");
        spec.rx = range.x();
        spec.ry = range.y();
        spec.rz = range.z();
        applyColor(ctx, spec);
        spec.count = DefaultedArgumentType.IntArg.get(ctx, "count", 1);
        spec.age = DefaultedArgumentType.IntArg.get(ctx, "age", 0);
        spec.speedExpression = DefaultedArgumentType.DoubleArg.getStringOrNull(ctx, "speedExpression");
        spec.speedStep = DefaultedArgumentType.DoubleArg.get(ctx, "speedStep", 1.0);
        spec.group = ParticleRunner.pickGroup(DefaultedArgumentType.DoubleArg.getStringOrNull(ctx, "group"));
        ParticleRunner.run(spec, "normal");
        return 1;
    }

    // ------------------------------------------------------------------ conditional

    /**
     * {@code /particlex conditional <粒子> <坐标> <颜色> <速度> <范围> <表达式> [步长] [寿命] [速度表达式] [速度步长] [组]}
     */
    private static LiteralArgumentBuilder<FabricClientCommandSource> conditional() {
        RequiredArgumentBuilder<FabricClientCommandSource, String> groupArg =
                ClientCommandManager.argument("group", StringArgumentType.string())
                        .executes(ctx -> runConditional(ctx));

        RequiredArgumentBuilder<FabricClientCommandSource, Double> speedStepArg =
                ClientCommandManager.argument("speedStep", DefaultedArgumentType.DoubleArg.of(1.4E-45, Double.MAX_VALUE, 1.0))
                        .executes(ctx -> runConditional(ctx))
                        .then(groupArg);

        RequiredArgumentBuilder<FabricClientCommandSource, String> speedExprArg =
                ClientCommandManager.argument("speedExpression", StringArgumentType.string())
                        .executes(ctx -> runConditional(ctx))
                        .then(speedStepArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Integer> ageArg =
                ClientCommandManager.argument("age", DefaultedArgumentType.IntArg.of(-1, Integer.MAX_VALUE, 0))
                        .executes(ctx -> runConditional(ctx))
                        .then(speedExprArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Double> stepArg =
                ClientCommandManager.argument("step", DefaultedArgumentType.DoubleArg.of(1.4E-45, Double.MAX_VALUE, 0.1))
                        .executes(ctx -> runConditional(ctx))
                        .then(ageArg);

        RequiredArgumentBuilder<FabricClientCommandSource, String> exprArg =
                ClientCommandManager.argument("expression", StringArgumentType.string())
                        .executes(ctx -> runConditional(ctx))
                        .then(stepArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Vec3ArgumentType.Triple> rangeArg =
                ClientCommandManager.argument("range", Vec3ArgumentType.range3()).then(exprArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Vec3ArgumentType.Triple> speedArg =
                ClientCommandManager.argument("speed", Vec3ArgumentType.speed3()).then(rangeArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Color4ArgumentType.Color4> colorArg =
                ClientCommandManager.argument("color", Color4ArgumentType.color4()).then(speedArg);

        RequiredArgumentBuilder<FabricClientCommandSource, ClientVec3Argument.Coords> posArg =
                ClientCommandManager.argument("pos", ClientVec3Argument.vec3()).then(colorArg);

        return ClientCommandManager.literal("conditional")
                .then(ClientCommandManager.argument("name", particleArg()).then(posArg));
    }

    private static int runConditional(CommandContext<FabricClientCommandSource> ctx) {
        ParticleSpec spec = baseSpec(ctx);
        if (spec == null) {
            return 0;
        }
        Vec3ArgumentType.Triple range = Vec3ArgumentType.get(ctx, "range");
        spec.rx = range.x();
        spec.ry = range.y();
        spec.rz = range.z();
        applyColor(ctx, spec);
        spec.expression = StringArgumentType.getString(ctx, "expression");
        spec.step = DefaultedArgumentType.DoubleArg.get(ctx, "step", 0.1);
        spec.age = DefaultedArgumentType.IntArg.get(ctx, "age", 0);
        spec.speedExpression = DefaultedArgumentType.DoubleArg.getStringOrNull(ctx, "speedExpression");
        spec.speedStep = DefaultedArgumentType.DoubleArg.get(ctx, "speedStep", 1.0);
        spec.group = ParticleRunner.pickGroup(DefaultedArgumentType.DoubleArg.getStringOrNull(ctx, "group"));
        ParticleRunner.run(spec, "conditional");
        return 1;
    }

    // ------------------------------------------------------------------ parameter 家族

    /**
     * 八个 parameter 变体共用一条链，差别只有：是否极坐标、是否 tick、是否 rgba，
     * 以及随之变化的三种形态 —— rgba 系没有 color，tick 系在 step 与 age 之间多一个 cpt。
     *
     * <p>原版是几个 helper（{@code getStart} / {@code getColoe} / {@code getMid} / {@code getCpt} / {@code getEnd}）
     * 拼起来的；这里保持同样的分层，只是把"可选层"显式写出来。
     */
    private static LiteralArgumentBuilder<FabricClientCommandSource> parameter(
            String name, boolean polar, boolean tick, boolean rgba) {

        RequiredArgumentBuilder<FabricClientCommandSource, String> groupArg =
                ClientCommandManager.argument("group", StringArgumentType.string())
                        .executes(ctx -> runParameter(ctx, polar, tick, rgba));

        RequiredArgumentBuilder<FabricClientCommandSource, Double> speedStepArg =
                ClientCommandManager.argument("speedStep", DefaultedArgumentType.DoubleArg.of(1.4E-45, Double.MAX_VALUE, 1.0))
                        .executes(ctx -> runParameter(ctx, polar, tick, rgba))
                        .then(groupArg);

        RequiredArgumentBuilder<FabricClientCommandSource, String> speedExprArg =
                ClientCommandManager.argument("speedExpression", StringArgumentType.string())
                        .executes(ctx -> runParameter(ctx, polar, tick, rgba))
                        .then(speedStepArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Integer> ageArg =
                ClientCommandManager.argument("age", DefaultedArgumentType.IntArg.of(-1, Integer.MAX_VALUE, 0))
                        .executes(ctx -> runParameter(ctx, polar, tick, rgba))
                        .then(speedExprArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Double> stepArg =
                ClientCommandManager.argument("step", DefaultedArgumentType.DoubleArg.of(1.4E-45, Double.MAX_VALUE, 0.1))
                        .executes(ctx -> runParameter(ctx, polar, tick, rgba));

        if (tick) {
            // tick 系：step → cpt → age → …
            RequiredArgumentBuilder<FabricClientCommandSource, Integer> cptArg =
                    ClientCommandManager.argument("cpt", DefaultedArgumentType.IntArg.of(1, Integer.MAX_VALUE, 10))
                            .executes(ctx -> runParameter(ctx, polar, true, rgba))
                            .then(ageArg);
            stepArg.then(cptArg);
        } else {
            stepArg.then(ageArg);
        }

        RequiredArgumentBuilder<FabricClientCommandSource, String> exprArg =
                ClientCommandManager.argument("expression", StringArgumentType.string())
                        .executes(ctx -> runParameter(ctx, polar, tick, rgba))
                        .then(stepArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Double> endArg =
                ClientCommandManager.argument("end", DefaultedArgumentType.DoubleArg.of(-Double.MAX_VALUE, Double.MAX_VALUE, 10.0))
                        .then(exprArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Double> beginArg =
                ClientCommandManager.argument("begin", DefaultedArgumentType.DoubleArg.of(-Double.MAX_VALUE, Double.MAX_VALUE, -10.0))
                        .then(endArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Vec3ArgumentType.Triple> speedArg =
                ClientCommandManager.argument("speed", Vec3ArgumentType.speed3()).then(beginArg);

        RequiredArgumentBuilder<FabricClientCommandSource, ClientVec3Argument.Coords> posArg =
                ClientCommandManager.argument("pos", ClientVec3Argument.vec3())
                        .then(rgba ? speedArg
                                : ClientCommandManager.argument("color", Color4ArgumentType.color4()).then(speedArg));

        return ClientCommandManager.literal(name)
                .then(ClientCommandManager.argument("name", particleArg()).then(posArg));
    }

    private static int runParameter(CommandContext<FabricClientCommandSource> ctx, boolean polar, boolean tick,
                                    boolean rgba) {
        ParticleSpec spec = baseSpec(ctx);
        if (spec == null) {
            return 0;
        }
        spec.polar = polar;
        spec.tick = tick;
        spec.rgbaFromExpression = rgba;
        if (!rgba) {
            applyColor(ctx, spec);
        }
        Vec3ArgumentType.Triple speed = Vec3ArgumentType.get(ctx, "speed");
        spec.vx = speed.x();
        spec.vy = speed.y();
        spec.vz = speed.z();
        spec.begin = DefaultedArgumentType.DoubleArg.get(ctx, "begin", -10.0);
        spec.end = DefaultedArgumentType.DoubleArg.get(ctx, "end", 10.0);
        spec.expression = StringArgumentType.getString(ctx, "expression");
        spec.step = DefaultedArgumentType.DoubleArg.get(ctx, "step", 0.1);
        if (tick) {
            spec.cpt = DefaultedArgumentType.IntArg.get(ctx, "cpt", 10);
        }
        spec.age = DefaultedArgumentType.IntArg.get(ctx, "age", 0);
        spec.speedExpression = DefaultedArgumentType.DoubleArg.getStringOrNull(ctx, "speedExpression");
        spec.speedStep = DefaultedArgumentType.DoubleArg.get(ctx, "speedStep", 1.0);
        spec.group = ParticleRunner.pickGroup(DefaultedArgumentType.DoubleArg.getStringOrNull(ctx, "group"));
        ParticleRunner.run(spec, "parameter");
        return 1;
    }

    // ------------------------------------------------------------------ group

    /**
     * {@code group remove <组> [表达式] [坐标]}；{@code group change <类型> <组> <表达式> [条件] [坐标]}。
     *
     * <p>用局部变量一层层搭，而不是写成一条 {@code .then()} 长链 —— 八个参数嵌套下来
     * 括号数错一个就是编译错误，读的时候也查不出是哪一层。
     */
    private static LiteralArgumentBuilder<FabricClientCommandSource> group() {
        RequiredArgumentBuilder<FabricClientCommandSource, ClientVec3Argument.Coords> removePosArg =
                ClientCommandManager.argument("pos", ClientVec3Argument.vec3())
                        .executes(ctx -> runGroupRemove(ctx,
                                StringArgumentType.getString(ctx, "expression"),
                                ClientVec3Argument.resolve(ctx, "pos")));

        RequiredArgumentBuilder<FabricClientCommandSource, String> removeExprArg =
                ClientCommandManager.argument("expression", StringArgumentType.string())
                        .executes(ctx -> runGroupRemove(ctx, StringArgumentType.getString(ctx, "expression"), null))
                        .then(removePosArg);

        RequiredArgumentBuilder<FabricClientCommandSource, String> removeGroupArg =
                ClientCommandManager.argument("group", StringArgumentType.string())
                        .executes(ctx -> runGroupRemove(ctx, null, null))
                        .then(removeExprArg);

        LiteralArgumentBuilder<FabricClientCommandSource> removeLiteral =
                ClientCommandManager.literal("remove").then(removeGroupArg);

        RequiredArgumentBuilder<FabricClientCommandSource, ClientVec3Argument.Coords> changePosArg =
                ClientCommandManager.argument("pos", ClientVec3Argument.vec3())
                        .executes(ctx -> runGroupChange(ctx, null, ClientVec3Argument.resolve(ctx, "pos")));

        RequiredArgumentBuilder<FabricClientCommandSource, String> changeCondArg =
                ClientCommandManager.argument("conditionalExpression", StringArgumentType.string())
                        .executes(ctx -> runGroupChange(ctx, StringArgumentType.getString(ctx, "conditionalExpression"), null))
                        .then(changePosArg);

        RequiredArgumentBuilder<FabricClientCommandSource, String> changeExprArg =
                ClientCommandManager.argument("expression", StringArgumentType.string())
                        .executes(ctx -> runGroupChange(ctx, null, null))
                        .then(changeCondArg);

        RequiredArgumentBuilder<FabricClientCommandSource, String> changeGroupArg =
                ClientCommandManager.argument("group", StringArgumentType.string())
                        .then(changeExprArg);

        RequiredArgumentBuilder<FabricClientCommandSource, String> changeTypeArg =
                ClientCommandManager.argument("type", EnumArgumentType.groupChangeType())
                        .then(changeGroupArg);

        LiteralArgumentBuilder<FabricClientCommandSource> changeLiteral =
                ClientCommandManager.literal("change").then(changeTypeArg);

        return ClientCommandManager.literal("group")
                .then(removeLiteral)
                .then(changeLiteral);
    }

    private static int runGroupRemove(CommandContext<FabricClientCommandSource> ctx, String expression, Vec3 center) {
        String group = StringArgumentType.getString(ctx, "group");
        Vec3 origin = center != null ? center : ctx.getSource().getPosition();
        ParticleRunner.removeGroup(group, expression, origin);
        return 1;
    }

    /**
     * 改一组粒子的运动。两个 {@code type} 的语义差别在 {@link ParticleRunner#changeGroup} 里。
     *
     * <p>这里只负责从 brigadier 取参数：{@code expression} 恒有，
     * {@code conditionalExpression} 与 {@code pos} 可选（未给出时传 null，
     * 交给下游按"不过滤 / 原点"处理）。
     */
    private static int runGroupChange(CommandContext<FabricClientCommandSource> ctx,
                                      String conditionalExpression, Vec3 center) {
        String type = ctx.getArgument("type", String.class);
        String group = StringArgumentType.getString(ctx, "group");
        String expression = StringArgumentType.getString(ctx, "expression");
        ParticleRunner.changeGroup(type, group, expression, conditionalExpression, center);
        return 1;
    }

    // ------------------------------------------------------------------ 公共

    /**
     * 粒子参数类型。{@code ParticleArgument.particle(buildContext)} 需要注册期的
     * {@link CommandBuildContext}，它只在注册回调里出现，所以用静态字段中转。
     */
    private static com.mojang.brigadier.arguments.ArgumentType<net.minecraft.core.particles.ParticleOptions> particleArg() {
        return ParticleArgument.particle(buildContext);
    }

    /** 三种模式共有的 name / pos。返回 null 表示失败（已报错）。 */
    private static ParticleSpec baseSpec(CommandContext<FabricClientCommandSource> ctx) {
        net.minecraft.core.particles.ParticleOptions options;
        try {
            options = ParticleArgument.getParticle(toStackContext(ctx), "name");
        } catch (RuntimeException e) {
            ClientMessages.error(e);
            return null;
        }
        ParticleSpec spec = new ParticleSpec();
        spec.particle = options;
        spec.pos = ClientVec3Argument.resolve(ctx, "pos");
        return spec;
    }

    /**
     * {@code ParticleArgument.getParticle} 的签名要求 {@code CommandContext<CommandSourceStack>}，
     * 而客户端指令拿到的是 {@code CommandContext<FabricClientCommandSource>}。
     *
     * <p>它内部只做 {@code context.getArgument(name, ParticleOptions.class)}，与 source 类型无关，
     * 所以这个强转是安全的 —— 比复制一份解析器省事，也不会随版本漂移。
     */
    @SuppressWarnings("unchecked")
    static CommandContext<net.minecraft.commands.CommandSourceStack> toStackContext(
            CommandContext<FabricClientCommandSource> ctx) {
        return (CommandContext<net.minecraft.commands.CommandSourceStack>) (CommandContext<?>) ctx;
    }
}
