package com.isgk.pc.client.command;

import com.isgk.pc.client.ClientMessages;
import com.isgk.pc.client.command.arg.ClientVec3Argument;
import com.isgk.pc.client.command.arg.DefaultedArgumentType;
import com.isgk.pc.client.command.arg.EnumArgumentType;
import com.isgk.pc.client.command.arg.FileArgumentType;
import com.isgk.pc.client.command.arg.RotateArgumentType;
import com.isgk.pc.client.command.arg.Vec3ArgumentType;
import com.isgk.pc.particle.ParticleSpec;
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
 * 图像模式的四条命令：{@code image}、{@code image-matrix}、{@code custom-image}、
 * {@code custom-image-matrix}。
 *
 * <p>单独一个类，是因为这四条的命令树加起来有四百多行，混在 {@link ParticleLabCommand} 里
 * 会把其它命令挤得看不见。四条命令的可选参数高度重合（scaling / dpb / 速度 / 寿命 / 组），
 * 差别只有两处：旋转那组 vs 任意矩阵，以及有没有 {@code attr} 属性表达式。
 *
 * <p>参数链照抄上游 {@code ImageCommand} / {@code ImageMatrixCommand} /
 * {@code CustomImageCommand} / {@code CustomImageMatrixCommand} 的注册顺序 ——
 * 它们的 {@code .then()} 嵌套顺序就是用户实际要打的参数顺序。
 */
final class ImageCommands {
    private final CommandBuildContext buildContext;

    ImageCommands(CommandBuildContext buildContext) {
        this.buildContext = buildContext;
    }

    /**
     * {@code image <粒子> <坐标> <路径> [scaling] [xRotate] [yRotate] [zRotate] [flip] [dpb]
     * [speed] [age] [速度表达式] [速度步长] [组]}。
     */
    LiteralArgumentBuilder<FabricClientCommandSource> image() {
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
        RequiredArgumentBuilder<FabricClientCommandSource, String> path = argument("path", FileArgumentType.file(ImageUtil.IMAGE_DIR));

        path.then(scaling.then(xRotate.then(yRotate.then(zRotate.then(flip.then(dpb.then(speed.then(age.then(speedExpr.then(speedStep.then(group)))))))))));
        return ClientCommandManager.literal("image").then(named(path));
    }

    /**
     * {@code image-matrix <粒子> <坐标> <路径> [scaling] <矩阵> [dpb] [speed] [age]
     * [速度表达式] [速度步长] [组]}。
     *
     * <p>矩阵串交给 {@code MatrixUtil.toMat}：{@code "E3"} 是三阶单位阵，
     * {@code "(1,0,0,,0,1,0,,0,0,1)"} 是手写三行（{@code ,,} 分隔行）。
     */
    LiteralArgumentBuilder<FabricClientCommandSource> imageMatrix() {
        RequiredArgumentBuilder<FabricClientCommandSource, String> group = argument("group", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, Double> speedStep = argument("speedStep", stepArg());
        RequiredArgumentBuilder<FabricClientCommandSource, String> speedExpr = argument("speedExpression", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, Integer> age = argument("age", DefaultedArgumentType.IntArg.of(-1, Integer.MAX_VALUE, 0));
        RequiredArgumentBuilder<FabricClientCommandSource, Vec3ArgumentType.Triple> speed = argument("speed", Vec3ArgumentType.speed3());
        RequiredArgumentBuilder<FabricClientCommandSource, Double> dpb = argument("dpb", DefaultedArgumentType.DoubleArg.of(0.0, Double.MAX_VALUE, 10.0));
        RequiredArgumentBuilder<FabricClientCommandSource, String> matrix = argument("matrix", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, Double> scaling = argument("scaling", DefaultedArgumentType.DoubleArg.of(0.0, Double.MAX_VALUE, 0.1));
        RequiredArgumentBuilder<FabricClientCommandSource, String> path = argument("path", FileArgumentType.file(ImageUtil.IMAGE_DIR));

        path.then(scaling.then(matrix.then(dpb.then(speed.then(age.then(speedExpr.then(speedStep.then(group))))))));
        return ClientCommandManager.literal("image-matrix").then(named(path));
    }

    /** {@code custom-image}：与 {@code image} 同参，多一个 {@code attr} 表达式控制属性。 */
    LiteralArgumentBuilder<FabricClientCommandSource> customImage() {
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
        RequiredArgumentBuilder<FabricClientCommandSource, String> path = argument("path", FileArgumentType.file(ImageUtil.IMAGE_DIR));

        path.then(scaling.then(xRotate.then(yRotate.then(zRotate.then(flip.then(dpb.then(attr.then(speedExpr.then(speedStep.then(group))))))))));
        return ClientCommandManager.literal("custom-image").then(named(path));
    }

    /** {@code custom-image-matrix}：自定义矩阵 + 属性表达式。 */
    LiteralArgumentBuilder<FabricClientCommandSource> customImageMatrix() {
        RequiredArgumentBuilder<FabricClientCommandSource, String> group = argument("group", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, Double> speedStep = argument("speedStep", stepArg());
        RequiredArgumentBuilder<FabricClientCommandSource, String> speedExpr = argument("speedExpression", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, String> attr = argument("attr", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, Double> dpb = argument("dpb", DefaultedArgumentType.DoubleArg.of(0.0, Double.MAX_VALUE, 10.0));
        RequiredArgumentBuilder<FabricClientCommandSource, String> matrix = argument("matrix", StringArgumentType.string());
        RequiredArgumentBuilder<FabricClientCommandSource, Double> scaling = argument("scaling", DefaultedArgumentType.DoubleArg.of(0.0, Double.MAX_VALUE, 0.1));
        RequiredArgumentBuilder<FabricClientCommandSource, String> path = argument("path", FileArgumentType.file(ImageUtil.IMAGE_DIR));

        path.then(scaling.then(matrix.then(dpb.then(attr.then(speedExpr.then(speedStep.then(group)))))));
        return ClientCommandManager.literal("custom-image-matrix").then(named(path));
    }

    // ------------------------------------------------------------------ 组装

    /**
     * 建一个参数节点，并把执行体挂到它上面。
     *
     * <p>四条命令的每一层都能立刻执行 —— 省略后面的参数就取默认值。Brigadier 里表达
     * 「可选参数、随时可停」只有这一种写法：每层都 {@code .executes()}。
     */
    private <T> RequiredArgumentBuilder<FabricClientCommandSource, T> argument(
            String name, com.mojang.brigadier.arguments.ArgumentType<T> type) {
        return ClientCommandManager.argument(name, type).executes(this::run);
    }

    private static DefaultedArgumentType.DoubleArg stepArg() {
        return DefaultedArgumentType.DoubleArg.of(1.4E-45, Double.MAX_VALUE, 1.0);
    }

    /** {@code <粒子> <坐标> <路径 ...>}：四条命令共用的头三层。 */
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
            ParticleRunner.run(spec, "custom-image");
        } else {
            ParticleRunner.run(spec, "image");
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
