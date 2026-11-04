package com.isgk.pc.client.command;

import com.isgk.pc.client.ClientMessages;
import com.isgk.pc.client.IParticle;
import com.isgk.pc.client.command.arg.ClientVec3Argument;
import com.isgk.pc.client.command.arg.Color4ArgumentType;
import com.isgk.pc.client.command.arg.DefaultedArgumentType;
import com.isgk.pc.client.command.arg.EnumArgumentType;
import com.isgk.pc.client.command.arg.Vec3ArgumentType;
import com.isgk.pc.expr.ExpressionUtil;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.arguments.ParticleArgument;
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
        return ClientCommands.literal("particlex")
                .then(ClientCommands.literal("functions").executes(ctx -> listFunctions()))
                .then(ClientCommands.literal("clear-particle").executes(ctx -> clearParticles()))
                .then(ClientCommands.literal("clear-cache").executes(ctx -> clearCache()))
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
                .then(group());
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

    // ------------------------------------------------------------------ normal

    /**
     * {@code /particlex normal <粒子> <坐标> <颜色> <速度> <范围> [数量] [寿命] [速度表达式] [速度步长] [组]}
     */
    private static LiteralArgumentBuilder<FabricClientCommandSource> normal() {
        RequiredArgumentBuilder<FabricClientCommandSource, String> groupArg =
                ClientCommands.argument("group", StringArgumentType.string())
                        .executes(ctx -> runNormal(ctx, 1, 0, null, 1.0, StringArgumentType.getString(ctx, "group")));

        RequiredArgumentBuilder<FabricClientCommandSource, Double> speedStepArg =
                ClientCommands.argument("speedStep", DefaultedArgumentType.DoubleArg.of(1.4E-45, Double.MAX_VALUE, 1.0))
                        .executes(ctx -> runNormal(ctx, DefaultedArgumentType.IntArg.get(ctx, "count", 1),
                                DefaultedArgumentType.IntArg.get(ctx, "age", 0),
                                StringArgumentType.getString(ctx, "speedExpression"),
                                DefaultedArgumentType.DoubleArg.get(ctx, "speedStep", 1.0), null))
                        .then(groupArg);

        RequiredArgumentBuilder<FabricClientCommandSource, String> speedExprArg =
                ClientCommands.argument("speedExpression", StringArgumentType.string())
                        .executes(ctx -> runNormal(ctx, DefaultedArgumentType.IntArg.get(ctx, "count", 1),
                                DefaultedArgumentType.IntArg.get(ctx, "age", 0),
                                StringArgumentType.getString(ctx, "speedExpression"), 1.0, null))
                        .then(speedStepArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Integer> ageArg =
                ClientCommands.argument("age", DefaultedArgumentType.IntArg.of(-1, Integer.MAX_VALUE, 0))
                        .executes(ctx -> runNormal(ctx, DefaultedArgumentType.IntArg.get(ctx, "count", 1),
                                DefaultedArgumentType.IntArg.get(ctx, "age", 0), null, 1.0, null))
                        .then(speedExprArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Integer> countArg =
                ClientCommands.argument("count", DefaultedArgumentType.IntArg.of(0, Integer.MAX_VALUE, 1))
                        .executes(ctx -> runNormal(ctx, DefaultedArgumentType.IntArg.get(ctx, "count", 1), 0, null, 1.0, null))
                        .then(ageArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Vec3ArgumentType.Triple> rangeArg =
                ClientCommands.argument("range", Vec3ArgumentType.range3())
                        .executes(ctx -> runNormal(ctx, 1, 0, null, 1.0, null))
                        .then(countArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Vec3ArgumentType.Triple> speedArg =
                ClientCommands.argument("speed", Vec3ArgumentType.speed3()).then(rangeArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Color4ArgumentType.Color4> colorArg =
                ClientCommands.argument("color", Color4ArgumentType.color4()).then(speedArg);

        RequiredArgumentBuilder<FabricClientCommandSource, ClientVec3Argument.Coords> posArg =
                ClientCommands.argument("pos", ClientVec3Argument.vec3()).then(colorArg);

        return ClientCommands.literal("normal")
                .then(ClientCommands.argument("name", particleArg()).then(posArg));
    }

    private static int runNormal(CommandContext<FabricClientCommandSource> ctx, int count, int age,
                                 String speedExpression, double speedStep, String group) {
        ParticleSpec spec = baseSpec(ctx);
        if (spec == null) {
            return 0;
        }
        Vec3ArgumentType.Triple range = Vec3ArgumentType.get(ctx, "range");
        spec.rx = range.x();
        spec.ry = range.y();
        spec.rz = range.z();
        spec.count = count;
        spec.age = age;
        spec.speedExpression = speedExpression;
        spec.speedStep = speedStep;
        spec.group = group;
        ParticleRunner.run(spec, "normal");
        return 1;
    }

    // ------------------------------------------------------------------ conditional

    /**
     * {@code /particlex conditional <粒子> <坐标> <颜色> <速度> <范围> <表达式> [步长] [寿命] [速度表达式] [速度步长] [组]}
     */
    private static LiteralArgumentBuilder<FabricClientCommandSource> conditional() {
        RequiredArgumentBuilder<FabricClientCommandSource, String> groupArg =
                ClientCommands.argument("group", StringArgumentType.string())
                        .executes(ctx -> runConditional(ctx, 0.1, 0, null, 1.0, StringArgumentType.getString(ctx, "group")));

        RequiredArgumentBuilder<FabricClientCommandSource, Double> speedStepArg =
                ClientCommands.argument("speedStep", DefaultedArgumentType.DoubleArg.of(1.4E-45, Double.MAX_VALUE, 1.0))
                        .executes(ctx -> runConditional(ctx, DefaultedArgumentType.DoubleArg.get(ctx, "step", 0.1),
                                DefaultedArgumentType.IntArg.get(ctx, "age", 0),
                                StringArgumentType.getString(ctx, "speedExpression"),
                                DefaultedArgumentType.DoubleArg.get(ctx, "speedStep", 1.0), null))
                        .then(groupArg);

        RequiredArgumentBuilder<FabricClientCommandSource, String> speedExprArg =
                ClientCommands.argument("speedExpression", StringArgumentType.string())
                        .executes(ctx -> runConditional(ctx, DefaultedArgumentType.DoubleArg.get(ctx, "step", 0.1),
                                DefaultedArgumentType.IntArg.get(ctx, "age", 0),
                                StringArgumentType.getString(ctx, "speedExpression"), 1.0, null))
                        .then(speedStepArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Integer> ageArg =
                ClientCommands.argument("age", DefaultedArgumentType.IntArg.of(-1, Integer.MAX_VALUE, 0))
                        .executes(ctx -> runConditional(ctx, DefaultedArgumentType.DoubleArg.get(ctx, "step", 0.1),
                                DefaultedArgumentType.IntArg.get(ctx, "age", 0), null, 1.0, null))
                        .then(speedExprArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Double> stepArg =
                ClientCommands.argument("step", DefaultedArgumentType.DoubleArg.of(1.4E-45, Double.MAX_VALUE, 0.1))
                        .executes(ctx -> runConditional(ctx, DefaultedArgumentType.DoubleArg.get(ctx, "step", 0.1), 0, null, 1.0, null))
                        .then(ageArg);

        RequiredArgumentBuilder<FabricClientCommandSource, String> exprArg =
                ClientCommands.argument("expression", StringArgumentType.string())
                        .executes(ctx -> runConditional(ctx, 0.1, 0, null, 1.0, null))
                        .then(stepArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Vec3ArgumentType.Triple> rangeArg =
                ClientCommands.argument("range", Vec3ArgumentType.range3()).then(exprArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Vec3ArgumentType.Triple> speedArg =
                ClientCommands.argument("speed", Vec3ArgumentType.speed3()).then(rangeArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Color4ArgumentType.Color4> colorArg =
                ClientCommands.argument("color", Color4ArgumentType.color4()).then(speedArg);

        RequiredArgumentBuilder<FabricClientCommandSource, ClientVec3Argument.Coords> posArg =
                ClientCommands.argument("pos", ClientVec3Argument.vec3()).then(colorArg);

        return ClientCommands.literal("conditional")
                .then(ClientCommands.argument("name", particleArg()).then(posArg));
    }

    private static int runConditional(CommandContext<FabricClientCommandSource> ctx, double step, int age,
                                      String speedExpression, double speedStep, String group) {
        ParticleSpec spec = baseSpec(ctx);
        if (spec == null) {
            return 0;
        }
        Vec3ArgumentType.Triple range = Vec3ArgumentType.get(ctx, "range");
        spec.rx = range.x();
        spec.ry = range.y();
        spec.rz = range.z();
        spec.expression = StringArgumentType.getString(ctx, "expression");
        spec.step = step;
        spec.age = age;
        spec.speedExpression = speedExpression;
        spec.speedStep = speedStep;
        spec.group = group;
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
                ClientCommands.argument("group", StringArgumentType.string())
                        .executes(ctx -> runParameter(ctx, polar, tick, rgba, 0.1, 0,
                                StringArgumentType.getString(ctx, "speedExpression"),
                                DefaultedArgumentType.DoubleArg.get(ctx, "speedStep", 1.0),
                                StringArgumentType.getString(ctx, "group")));

        RequiredArgumentBuilder<FabricClientCommandSource, Double> speedStepArg =
                ClientCommands.argument("speedStep", DefaultedArgumentType.DoubleArg.of(1.4E-45, Double.MAX_VALUE, 1.0))
                        .executes(ctx -> runParameter(ctx, polar, tick, rgba, 0.1, 0,
                                StringArgumentType.getString(ctx, "speedExpression"),
                                DefaultedArgumentType.DoubleArg.get(ctx, "speedStep", 1.0), null))
                        .then(groupArg);

        RequiredArgumentBuilder<FabricClientCommandSource, String> speedExprArg =
                ClientCommands.argument("speedExpression", StringArgumentType.string())
                        .executes(ctx -> runParameter(ctx, polar, tick, rgba, 0.1, 0,
                                StringArgumentType.getString(ctx, "speedExpression"), 1.0, null))
                        .then(speedStepArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Integer> ageArg =
                ClientCommands.argument("age", DefaultedArgumentType.IntArg.of(-1, Integer.MAX_VALUE, 0))
                        .executes(ctx -> runParameter(ctx, polar, tick, rgba, 0.1,
                                DefaultedArgumentType.IntArg.get(ctx, "age", 0), null, 1.0, null))
                        .then(speedExprArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Double> stepArg =
                ClientCommands.argument("step", DefaultedArgumentType.DoubleArg.of(1.4E-45, Double.MAX_VALUE, 0.1))
                        .executes(ctx -> runParameter(ctx, polar, tick, rgba,
                                DefaultedArgumentType.DoubleArg.get(ctx, "step", 0.1), 0, null, 1.0, null));

        if (tick) {
            // tick 系：step → cpt → age → …
            RequiredArgumentBuilder<FabricClientCommandSource, Integer> cptArg =
                    ClientCommands.argument("cpt", DefaultedArgumentType.IntArg.of(1, Integer.MAX_VALUE, 10))
                            .executes(ctx -> runParameter(ctx, polar, true, rgba,
                                    DefaultedArgumentType.DoubleArg.get(ctx, "step", 0.1), 0, null, 1.0, null))
                            .then(ageArg);
            stepArg.then(cptArg);
        } else {
            stepArg.then(ageArg);
        }

        RequiredArgumentBuilder<FabricClientCommandSource, String> exprArg =
                ClientCommands.argument("expression", StringArgumentType.string())
                        .executes(ctx -> runParameter(ctx, polar, tick, rgba, 0.1, 0, null, 1.0, null))
                        .then(stepArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Double> endArg =
                ClientCommands.argument("end", DefaultedArgumentType.DoubleArg.of(-Double.MAX_VALUE, Double.MAX_VALUE, 10.0))
                        .then(exprArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Double> beginArg =
                ClientCommands.argument("begin", DefaultedArgumentType.DoubleArg.of(-Double.MAX_VALUE, Double.MAX_VALUE, -10.0))
                        .then(endArg);

        RequiredArgumentBuilder<FabricClientCommandSource, Vec3ArgumentType.Triple> speedArg =
                ClientCommands.argument("speed", Vec3ArgumentType.speed3()).then(beginArg);

        RequiredArgumentBuilder<FabricClientCommandSource, ClientVec3Argument.Coords> posArg =
                ClientCommands.argument("pos", ClientVec3Argument.vec3())
                        .then(rgba ? speedArg
                                : ClientCommands.argument("color", Color4ArgumentType.color4()).then(speedArg));

        return ClientCommands.literal(name)
                .then(ClientCommands.argument("name", particleArg()).then(posArg));
    }

    private static int runParameter(CommandContext<FabricClientCommandSource> ctx, boolean polar, boolean tick,
                                    boolean rgba, double step, int age, String speedExpression,
                                    double speedStep, String group) {
        ParticleSpec spec = baseSpec(ctx);
        if (spec == null) {
            return 0;
        }
        spec.polar = polar;
        spec.tick = tick;
        spec.rgbaFromExpression = rgba;
        if (!rgba) {
            Color4ArgumentType.Color4 color = Color4ArgumentType.getColor4(ctx, "color");
            spec.r = color.r();
            spec.g = color.g();
            spec.b = color.b();
            spec.a = color.a();
        }
        Vec3ArgumentType.Triple speed = Vec3ArgumentType.get(ctx, "speed");
        spec.vx = speed.x();
        spec.vy = speed.y();
        spec.vz = speed.z();
        spec.begin = DefaultedArgumentType.DoubleArg.get(ctx, "begin", -10.0);
        spec.end = DefaultedArgumentType.DoubleArg.get(ctx, "end", 10.0);
        spec.expression = StringArgumentType.getString(ctx, "expression");
        spec.step = DefaultedArgumentType.DoubleArg.get(ctx, "step", step);
        if (tick) {
            spec.cpt = DefaultedArgumentType.IntArg.get(ctx, "cpt", 10);
        }
        spec.age = age;
        spec.speedExpression = speedExpression;
        spec.speedStep = speedStep;
        spec.group = group;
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
                ClientCommands.argument("pos", ClientVec3Argument.vec3())
                        .executes(ctx -> runGroupRemove(ctx,
                                StringArgumentType.getString(ctx, "expression"),
                                ClientVec3Argument.resolve(ctx, "pos")));

        RequiredArgumentBuilder<FabricClientCommandSource, String> removeExprArg =
                ClientCommands.argument("expression", StringArgumentType.string())
                        .executes(ctx -> runGroupRemove(ctx, StringArgumentType.getString(ctx, "expression"), null))
                        .then(removePosArg);

        RequiredArgumentBuilder<FabricClientCommandSource, String> removeGroupArg =
                ClientCommands.argument("group", StringArgumentType.string())
                        .executes(ctx -> runGroupRemove(ctx, null, null))
                        .then(removeExprArg);

        LiteralArgumentBuilder<FabricClientCommandSource> removeLiteral =
                ClientCommands.literal("remove").then(removeGroupArg);

        RequiredArgumentBuilder<FabricClientCommandSource, ClientVec3Argument.Coords> changePosArg =
                ClientCommands.argument("pos", ClientVec3Argument.vec3())
                        .executes(ctx -> runGroupChange(ctx, StringArgumentType.getString(ctx, "expression")));

        RequiredArgumentBuilder<FabricClientCommandSource, String> changeCondArg =
                ClientCommands.argument("conditionalExpression", StringArgumentType.string())
                        .executes(ctx -> runGroupChange(ctx, StringArgumentType.getString(ctx, "expression")))
                        .then(changePosArg);

        RequiredArgumentBuilder<FabricClientCommandSource, String> changeExprArg =
                ClientCommands.argument("expression", StringArgumentType.string())
                        .executes(ctx -> runGroupChange(ctx, StringArgumentType.getString(ctx, "expression")))
                        .then(changeCondArg);

        RequiredArgumentBuilder<FabricClientCommandSource, String> changeGroupArg =
                ClientCommands.argument("group", StringArgumentType.string())
                        .then(changeExprArg);

        RequiredArgumentBuilder<FabricClientCommandSource, String> changeTypeArg =
                ClientCommands.argument("type", EnumArgumentType.groupChangeType())
                        .then(changeGroupArg);

        LiteralArgumentBuilder<FabricClientCommandSource> changeLiteral =
                ClientCommands.literal("change").then(changeTypeArg);

        return ClientCommands.literal("group")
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
     * 改一组粒子的运动。
     *
     * <p>{@code type} 有两种：{@code speedexpression}（换掉速度表达式，即改变位移方式）
     * 与 {@code parameter}（换掉位置表达式）。两者在这里都落到 {@code setExe}，
     * 差别只在语义上 —— 原版也是同一个 {@code ParticleMixin.customMove} 消费它。
     */
    private static int runGroupChange(CommandContext<FabricClientCommandSource> ctx, String expression) {
        String type = ctx.getArgument("type", String.class);
        String group = StringArgumentType.getString(ctx, "group");
        List<net.minecraft.client.particle.Particle> particles = ParticleRunner.getGroup(group);
        if (particles.isEmpty()) {
            ClientMessages.warn("组 '" + group + "' 里没有粒子。");
            return 0;
        }
        var exe = ExpressionUtil.parse(expression);
        for (var particle : particles) {
            if (!particle.isAlive()) {
                continue;
            }
            IParticle ip = (IParticle) particle;
            ip.setExe(exe);
            ip.setStep(1.0);
            ip.setCustomMove(exe != null);
        }
        ClientMessages.info("已更新组 '" + group + "' 的 " + type + "。");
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
    private static CommandContext<net.minecraft.commands.CommandSourceStack> toStackContext(
            CommandContext<FabricClientCommandSource> ctx) {
        return (CommandContext<net.minecraft.commands.CommandSourceStack>) (CommandContext<?>) ctx;
    }
}
