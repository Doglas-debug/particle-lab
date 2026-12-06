package com.isgk.pc.client.command;

import com.isgk.pc.client.ClientMessages;
import com.isgk.pc.client.command.arg.ClientVec3Argument;
import com.isgk.pc.client.command.arg.DefaultedArgumentType;
import com.isgk.pc.client.command.arg.EnumArgumentType;
import com.isgk.pc.client.command.arg.FileArgumentType;
import com.isgk.pc.client.command.arg.RotateArgumentType;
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
 * 视频模式的四条命令：{@code video}、{@code video-matrix}、{@code custom-video}、
 * {@code custom-video-matrix}。
 *
 * <p>参数链与图像模式几乎是同一套 —— 上游这两个系列就是把 {@code ImageCommand} 的
 * 参数表换了个名字复制出来的。真正的差别在<b>生成时机</b>：图像是一次性铺完，
 * 视频是「第一帧铺满粒子，之后每帧只改颜色，粒子全灭就停」（见
 * {@code ParticleRunner} 里的视频消费者）。
 *
 * <p>与图像模式的另一个差异：视频路径来自 {@link VideoUtil#VIDEO_DIR}（{@code ./particleVideos}），
 * 图像来自 {@link ImageUtil#IMAGE_DIR}（{@code ./particleImages}）。两个目录都在游戏工作目录下。
 */
final class VideoCommands {
    private final CommandBuildContext buildContext;

    VideoCommands(CommandBuildContext buildContext) {
        this.buildContext = buildContext;
    }

    /** {@code video <粒子> <坐标> <路径> [scaling] [xRotate] [yRotate] [zRotate] [flip] [dpb] [speed] [age] [速度表达式] [速度步长] [组]}。 */
    LiteralArgumentBuilder<FabricClientCommandSource> video() {
        RequiredArgumentBuilder<FabricClientCommandSource, String> group = argument("group", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, Double> speedStep = argument("speedStep", stepArg());
        RequiredArgumentBuilder<FabricClientCommandSource, String> speedExpr = argument("speedExpression", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, Integer> age = argument("age", DefaultedArgumentType.IntArg.of(-1, Integer.MAX_VALUE, 0));
        RequiredArgumentBuilder<FabricClientCommandSource, Vec3ArgumentType.Triple> speed = argument("speed", Vec3ArgumentType.speed3());
        RequiredArgumentBuilder<FabricClientCommandSource, Double> dpb = argument("dpb", DefaultedArgumentType.DoubleArg.of(0.0, Double.MAX_VALUE, 10.0));
        RequiredArgumentBuilder<FabricClientCommandSource, String> flip = argument("flip", EnumArgumentType.flip());
        RequiredArgumentBuilder<FabricClientCommandSource, Integer> zRotate = argument("zRotate", RotateArgumentType.rotate());
        RequiredArgumentBuilder<FabricClientCommandSource, Integer> yRotate = argument("yRotate", RotateArgumentType.rotate());
        RequiredArgumentBuilder<FabricClientCommandSource, Integer> xRotate = argument("xRotate", RotateArgumentType.rotate());
        RequiredArgumentBuilder<FabricClientCommandSource, Double> scaling = argument("scaling", DefaultedArgumentType.DoubleArg.of(0.0, Double.MAX_VALUE, 0.1));
        RequiredArgumentBuilder<FabricClientCommandSource, String> path = argument("path", FileArgumentType.file(VideoUtil.VIDEO_DIR));

        path.then(scaling.then(xRotate.then(yRotate.then(zRotate.then(flip.then(dpb.then(speed.then(age.then(
                speedExpr.then(speedStep.then(group)))))))))));
        return ClientCommandManager.literal("video").then(named(path));
    }

    /** {@code video-matrix <粒子> <坐标> <路径> [scaling] <矩阵> [dpb] [speed] [age] [速度表达式] [速度步长] [组]}。 */
    LiteralArgumentBuilder<FabricClientCommandSource> videoMatrix() {
        RequiredArgumentBuilder<FabricClientCommandSource, String> group = argument("group", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, Double> speedStep = argument("speedStep", stepArg());
        RequiredArgumentBuilder<FabricClientCommandSource, String> speedExpr = argument("speedExpression", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, Integer> age = argument("age", DefaultedArgumentType.IntArg.of(-1, Integer.MAX_VALUE, 0));
        RequiredArgumentBuilder<FabricClientCommandSource, Vec3ArgumentType.Triple> speed = argument("speed", Vec3ArgumentType.speed3());
        RequiredArgumentBuilder<FabricClientCommandSource, Double> dpb = argument("dpb", DefaultedArgumentType.DoubleArg.of(0.0, Double.MAX_VALUE, 10.0));
        RequiredArgumentBuilder<FabricClientCommandSource, String> matrix = argument("matrix", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, Double> scaling = argument("scaling", DefaultedArgumentType.DoubleArg.of(0.0, Double.MAX_VALUE, 0.1));
        RequiredArgumentBuilder<FabricClientCommandSource, String> path = argument("path", FileArgumentType.file(VideoUtil.VIDEO_DIR));

        path.then(scaling.then(matrix.then(dpb.then(speed.then(age.then(speedExpr.then(speedStep.then(group))))))));
        return ClientCommandManager.literal("video-matrix").then(named(path));
    }

    /** {@code custom-video}：与 {@code video} 同参，多一个 {@code attr} 表达式控制属性。 */
    LiteralArgumentBuilder<FabricClientCommandSource> customVideo() {
        RequiredArgumentBuilder<FabricClientCommandSource, String> group = argument("group", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, Double> speedStep = argument("speedStep", stepArg());
        RequiredArgumentBuilder<FabricClientCommandSource, String> speedExpr = argument("speedExpression", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, String> attr = argument("attr", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, Double> dpb = argument("dpb", DefaultedArgumentType.DoubleArg.of(0.0, Double.MAX_VALUE, 10.0));
        RequiredArgumentBuilder<FabricClientCommandSource, String> flip = argument("flip", EnumArgumentType.flip());
        RequiredArgumentBuilder<FabricClientCommandSource, Integer> zRotate = argument("zRotate", RotateArgumentType.rotate());
        RequiredArgumentBuilder<FabricClientCommandSource, Integer> yRotate = argument("yRotate", RotateArgumentType.rotate());
        RequiredArgumentBuilder<FabricClientCommandSource, Integer> xRotate = argument("xRotate", RotateArgumentType.rotate());
        RequiredArgumentBuilder<FabricClientCommandSource, Double> scaling = argument("scaling", DefaultedArgumentType.DoubleArg.of(0.0, Double.MAX_VALUE, 0.1));
        RequiredArgumentBuilder<FabricClientCommandSource, String> path = argument("path", FileArgumentType.file(VideoUtil.VIDEO_DIR));

        path.then(scaling.then(xRotate.then(yRotate.then(zRotate.then(flip.then(dpb.then(attr.then(
                speedExpr.then(speedStep.then(group))))))))));
        return ClientCommandManager.literal("custom-video").then(named(path));
    }

    /** {@code custom-video-matrix}：自定义矩阵 + 属性表达式。 */
    LiteralArgumentBuilder<FabricClientCommandSource> customVideoMatrix() {
        RequiredArgumentBuilder<FabricClientCommandSource, String> group = argument("group", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, Double> speedStep = argument("speedStep", stepArg());
        RequiredArgumentBuilder<FabricClientCommandSource, String> speedExpr = argument("speedExpression", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, String> attr = argument("attr", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, Double> dpb = argument("dpb", DefaultedArgumentType.DoubleArg.of(0.0, Double.MAX_VALUE, 10.0));
        RequiredArgumentBuilder<FabricClientCommandSource, String> matrix = argument("matrix", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, Double> scaling = argument("scaling", DefaultedArgumentType.DoubleArg.of(0.0, Double.MAX_VALUE, 0.1));
        RequiredArgumentBuilder<FabricClientCommandSource, String> path = argument("path", FileArgumentType.file(VideoUtil.VIDEO_DIR));

        path.then(scaling.then(matrix.then(dpb.then(attr.then(speedExpr.then(speedStep.then(group)))))));
        return ClientCommandManager.literal("custom-video-matrix").then(named(path));
    }

    // ------------------------------------------------------------------ 组装

    private <T> RequiredArgumentBuilder<FabricClientCommandSource, T> argument(String name, ArgumentType<T> type) {
        return ClientCommandManager.argument(name, type).executes(this::run);
    }

    private static DefaultedArgumentType.DoubleArg stepArg() {
        return DefaultedArgumentType.DoubleArg.of(1.4E-45, Double.MAX_VALUE, 1.0);
    }

    private RequiredArgumentBuilder<FabricClientCommandSource, ParticleOptions> named(
            RequiredArgumentBuilder<FabricClientCommandSource, String> path) {
        RequiredArgumentBuilder<FabricClientCommandSource, ClientVec3Argument.Coords> pos =
                ClientCommandManager.argument("pos", ClientVec3Argument.vec3()).then(path);
        return ClientCommandManager.argument("name", ParticleArgument.particle(this.buildContext)).then(pos);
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
        spec.imagePath = FileArgumentType.getFile(ctx, "path");
        spec.scaling = DefaultedArgumentType.DoubleArg.get(ctx, "scaling", 0.1);
        if (has(ctx, "matrix")) {
            spec.imageMatrix = StringArgumentType.getString(ctx, "matrix");
        } else {
            spec.xRotate = rotateOr(ctx, "xRotate");
            spec.yRotate = rotateOr(ctx, "yRotate");
            spec.zRotate = rotateOr(ctx, "zRotate");
            String flip = DefaultedArgumentType.DoubleArg.getStringOrNull(ctx, "flip");
            spec.flipMode = switch (flip == null ? "not" : flip) {
                case "horizontally" -> 1;
                case "vertical" -> 2;
                default -> 0;
            };
            // vertical 在上游是「翻转矩阵 + 再转 180 度」两步，压成一个枚举值后在这里补第二步。
            if (spec.flipMode == 2) {
                spec.zRotate += 2;
            }
        }
        spec.dpb = DefaultedArgumentType.DoubleArg.get(ctx, "dpb", 10.0);
        Vec3 speed = getSpeed(ctx);
        spec.vx = speed.x;
        spec.vy = speed.y;
        spec.vz = speed.z;
        spec.age = DefaultedArgumentType.IntArg.get(ctx, "age", 0);
        spec.speedExpression = DefaultedArgumentType.DoubleArg.getStringOrNull(ctx, "speedExpression");
        spec.speedStep = DefaultedArgumentType.DoubleArg.get(ctx, "speedStep", 1.0);
        spec.group = ParticleRunner.pickGroup(DefaultedArgumentType.DoubleArg.getStringOrNull(ctx, "group"));

        if (has(ctx, "attr")) {
            spec.attrExpression = StringArgumentType.getString(ctx, "attr");
            ParticleRunner.run(spec, "custom-video");
        } else {
            ParticleRunner.run(spec, "video");
        }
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

    private static int rotateOr(CommandContext<FabricClientCommandSource> ctx, String name) {
        return has(ctx, name) ? RotateArgumentType.getRotate(ctx, name) : 0;
    }

    private static Vec3 getSpeed(CommandContext<FabricClientCommandSource> ctx) {
        if (!has(ctx, "speed")) {
            return Vec3.ZERO;
        }
        Vec3ArgumentType.Triple speed = Vec3ArgumentType.get(ctx, "speed");
        return new Vec3(speed.x(), speed.y(), speed.z());
    }
}
