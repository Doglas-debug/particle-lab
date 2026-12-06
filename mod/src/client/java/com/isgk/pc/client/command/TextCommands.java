package com.isgk.pc.client.command;

import com.isgk.pc.client.ClientMessages;
import com.isgk.pc.client.command.arg.ClientVec3Argument;
import com.isgk.pc.client.command.arg.DefaultedArgumentType;
import com.isgk.pc.client.command.arg.Vec3ArgumentType;
import com.isgk.pc.particle.ParticleSpec;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.arguments.ParticleArgument;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.world.phys.Vec3;

/**
 * {@code text} 命令：把一段文字栅格化成粒子。
 *
 * <p>参数链照抄上游 {@code TextCommand} 的 {@code .then()} 嵌套顺序：
 * {@code text <粒子> <坐标> <文字> [scaling] [表达式] [dpb] [速度] [寿命] [速度表达式] [速度步长] [组]}。
 *
 * <p><b>与上游唯一的实质差异是文字怎么变成像素</b>：上游用 MC 字体渲染进
 * {@code TextureTarget} 再 {@code glReadPixels} 回读，这条路在 26.3 已不存在
 * （{@code Font.drawInBatch} 被删、{@code RenderSystem.setProjectionMatrix} 换了签名、
 * 渲染栈换成 renderpearl）。这里改由 {@link TextRenderer} 直接读 MC 自己的字体资源
 * （{@code ascii.png} + unifont）拼位图 —— 字形和游戏内一致，且在命令执行线程里同步完成、
 * 不碰 GL 状态；只有资源读不到时才退回系统字体。
 */
final class TextCommands {
    private final CommandBuildContext buildContext;

    TextCommands(CommandBuildContext buildContext) {
        this.buildContext = buildContext;
    }

    /** {@code text <粒子> <坐标> <文字> [scaling] [表达式] [dpb] [速度] [寿命] [速度表达式] [速度步长] [组]}。 */
    LiteralArgumentBuilder<FabricClientCommandSource> text() {
        RequiredArgumentBuilder<FabricClientCommandSource, String> group = argument("group", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, Double> speedStep = argument("speedStep", stepArg());
        RequiredArgumentBuilder<FabricClientCommandSource, String> speedExpr = argument("speedExpression", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, Integer> age = argument("age", DefaultedArgumentType.IntArg.of(-1, Integer.MAX_VALUE, 0));
        RequiredArgumentBuilder<FabricClientCommandSource, Vec3ArgumentType.Triple> speed = argument("speed", Vec3ArgumentType.speed3());
        RequiredArgumentBuilder<FabricClientCommandSource, Double> dpb = argument("dpb", DefaultedArgumentType.DoubleArg.of(0.0, Double.MAX_VALUE, 10.0));
        RequiredArgumentBuilder<FabricClientCommandSource, String> expression = argument("expression", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, Double> scaling = argument("scaling", DefaultedArgumentType.DoubleArg.of(0.0, Double.MAX_VALUE, 1.0));
        RequiredArgumentBuilder<FabricClientCommandSource, String> content = argument("text", StringArgumentType.string());
        // 注意顺序：Brigadier 的 ArgumentBuilder.then() 会立刻调用 argument.build() 把子树"快照"下来，
        // 所以必须先挂完 content 的子节点，再把 content 挂到 pos 上；反过来的话 content 会被
        // 快照成一个没有子节点的叶子，后续 text <文字> <scaling> 一律报 Incorrect argument。
        content.then(scaling.then(expression.then(dpb.then(speed.then(age.then(
                speedExpr.then(speedStep.then(group))))))));
        RequiredArgumentBuilder<FabricClientCommandSource, ClientVec3Argument.Coords> pos =
                ClientCommandManager.argument("pos", ClientVec3Argument.vec3()).then(content);
        return ClientCommandManager.literal("text")
                .then(ClientCommandManager.argument("name", ParticleArgument.particle(this.buildContext)).then(pos));
    }

    private <T> RequiredArgumentBuilder<FabricClientCommandSource, T> argument(String name, ArgumentType<T> type) {
        return ClientCommandManager.argument(name, type).executes(this::run);
    }

    private static DefaultedArgumentType.DoubleArg stepArg() {
        return DefaultedArgumentType.DoubleArg.of(1.4E-45, Double.MAX_VALUE, 1.0);
    }

    private int run(CommandContext<FabricClientCommandSource> ctx) {
        ParticleSpec spec = new ParticleSpec();
        try {
            spec.particle = ParticleArgument.getParticle(ParticleLabCommand.toStackContext(ctx), "name");
        } catch (RuntimeException e) {
            ClientMessages.error(e);
            return 0;
        }
        spec.pos = ClientVec3Argument.resolve(ctx, "pos");
        spec.textContent = StringArgumentType.getString(ctx, "text");
        spec.scaling = DefaultedArgumentType.DoubleArg.get(ctx, "scaling", 1.0);
        spec.expression = DefaultedArgumentType.DoubleArg.getStringOrNull(ctx, "expression");
        spec.dpb = DefaultedArgumentType.DoubleArg.get(ctx, "dpb", 10.0);
        if (has(ctx, "speed")) {
            Vec3ArgumentType.Triple speed = Vec3ArgumentType.get(ctx, "speed");
            spec.vx = speed.x();
            spec.vy = speed.y();
            spec.vz = speed.z();
        }
        spec.age = DefaultedArgumentType.IntArg.get(ctx, "age", 0);
        spec.speedExpression = DefaultedArgumentType.DoubleArg.getStringOrNull(ctx, "speedExpression");
        spec.speedStep = DefaultedArgumentType.DoubleArg.get(ctx, "speedStep", 1.0);
        spec.group = ParticleRunner.pickGroup(DefaultedArgumentType.DoubleArg.getStringOrNull(ctx, "group"));
        ParticleRunner.run(spec, "text");
        return 1;
    }

    private static boolean has(CommandContext<FabricClientCommandSource> ctx, String name) {
        try {
            ctx.getArgument(name, Object.class);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
