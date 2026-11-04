package com.isgk.pc.client.command.arg;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.util.Arrays;
import java.util.Collection;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/**
 * 三维坐标，支持绝对（{@code 12.5}）、相对（{@code ~} / {@code ~3}）与局部（{@code ^1 ^ ^}）三种写法。
 *
 * <h2>为什么不直接用原版的 {@code Vec3Argument}</h2>
 * 原版那个类型返回 {@code Coordinates}，而 {@code Coordinates.getPosition(...)} 的签名
 * 要求一个 {@code CommandSourceStack}（服务端类型）。客户端指令拿到的是
 * {@code FabricClientCommandSource}，两者没有继承关系，硬转会在运行时 NPE。
 *
 * <p>所以这里自己解析并自己换算：相对坐标以玩家位置为原点，局部坐标再叠一层朝向旋转。
 * 语义与原版一致（这也是 `/tp ~ ~ ~` 的行为）。
 */
public final class ClientVec3Argument implements ArgumentType<ClientVec3Argument.Coords> {
    private static final Collection<String> EXAMPLES = Arrays.asList("0 0 0", "~ ~ ~", "^ ^ ^", "~1.5 ~ ~");
    private static final SimpleCommandExceptionType INCOMPLETE =
            new SimpleCommandExceptionType(Component.translatable("argument.pos3d.incomplete"));

    public static ClientVec3Argument vec3() {
        return new ClientVec3Argument();
    }

    public static Vec3 resolve(CommandContext<FabricClientCommandSource> ctx, String name) {
        return ctx.getArgument(name, Coords.class).resolve(ctx.getSource());
    }

    @Override
    public Coords parse(StringReader reader) throws CommandSyntaxException {
        // 三个分量之间必须恰好一个空格。少在这里跳过，第二个分量会把分隔符当成
        // 数字的起始位置（实测报 "Expected double at position 39: ...~<--[HERE]"）。
        Axis x = readAxis(reader);
        skipSeparator(reader);
        Axis y = readAxis(reader);
        skipSeparator(reader);
        Axis z = readAxis(reader);
        return new Coords(x, y, z);
    }

    private static void skipSeparator(StringReader reader) throws CommandSyntaxException {
        if (!reader.canRead() || reader.peek() != ' ') {
            throw INCOMPLETE.createWithContext(reader);
        }
        reader.skip();
    }

    private static Axis readAxis(StringReader reader) throws CommandSyntaxException {
        int start = reader.getCursor();
        char c = reader.canRead() ? reader.peek() : 0;
        if (c == '^') {
            reader.skip();
            double v = reader.canRead() && reader.peek() != ' ' ? reader.readDouble() : 0.0;
            return new Axis(true, v);
        }
        if (c == '~') {
            reader.skip();
            double v = reader.canRead() && reader.peek() != ' ' ? reader.readDouble() : 0.0;
            return new Axis(false, v);
        }
        if (!reader.canRead()) {
            throw INCOMPLETE.createWithContext(reader);
        }
        double v = reader.readDouble();
        return new Axis(null, v);
    }

    /**
     * 一个坐标分量。{@code local == null} 表示绝对坐标；{@code true} 表示 {@code ^} 局部；
     * {@code false} 表示 {@code ~} 相对。
     */
    public record Axis(Boolean local, double value) {
    }

    /** 三个分量。解析结果，尚未绑定到任何玩家。 */
    public record Coords(Axis x, Axis y, Axis z) {
        public Vec3 resolve(FabricClientCommandSource source) {
            Vec3 origin = source.getPosition();
            boolean anyLocal = this.x.local != null && this.x.local
                    || this.y.local != null && this.y.local
                    || this.z.local != null && this.z.local;

            if (anyLocal) {
                // ^ 是"以玩家朝向为基准"的左/上/前坐标系。
                // 原版用的是眼位置而不是脚位置；客户端 source 给的是玩家位置，
                // 这里补上眼睛高度差会让语义更准，但需要玩家实体 —— 拿不到时退回玩家位置。
                Vec2 rot = source.getRotation();
                double yaw = Math.toRadians(rot.y);
                double pitch = Math.toRadians(rot.x);
                Vec3 forward = new Vec3(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));
                Vec3 left = new Vec3(-Math.cos(yaw), 0.0, -Math.sin(yaw));
                Vec3 up = forward.cross(left).scale(-1.0);
                double lx = this.x.local != null && this.x.local ? this.x.value : 0.0;
                double ly = this.y.local != null && this.y.local ? this.y.value : 0.0;
                double lz = this.z.local != null && this.z.local ? this.z.value : 0.0;
                return origin.add(left.scale(lx)).add(up.scale(ly)).add(forward.scale(lz));
            }

            double dx = component(this.x, origin.x);
            double dy = component(this.y, origin.y);
            double dz = component(this.z, origin.z);
            return new Vec3(dx, dy, dz);
        }

        private static double component(Axis c, double origin) {
            if (c.local == null) {
                return c.value;   // 绝对坐标
            }
            if (c.local) {
                return 0.0;       // 局部坐标在非 local 分支里不会走到
            }
            return origin + c.value;   // ~ 相对
        }
    }

    @Override
    public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
        return Suggestions.empty();
    }

    @Override
    public Collection<String> getExamples() {
        return EXAMPLES;
    }
}
