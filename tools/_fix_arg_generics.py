import re, pathlib, sys

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

BASE = pathlib.Path(r"E:/Minecraft-Particle/mod/src/client/java/com/isgk/pc/client/command/arg")


def patch(path: pathlib.Path, pairs):
    s = path.read_text(encoding="utf-8")
    original = s
    for old, new in pairs:
        if old not in s:
            print(f"  SKIP (not found) in {path.name}: {old[:60]!r}")
            continue
        s = s.replace(old, new)
    if s != original:
        path.write_text(s, encoding="utf-8")
        print(f"  patched {path.name}")
    else:
        print(f"  unchanged {path.name}")


# ---- Color4ArgumentType: 包名与 helper 泛型
patch(BASE / "Color4ArgumentType.java", [
    ("package com.isgk.pc.command.arg;", "package com.isgk.pc.client.command.arg;"),
    ("public static Color4 getColor4(CommandContext<CommandSourceStack> context, String name) {",
     "public static Color4 getColor4(CommandContext<?> context, String name) {"),
    ("import net.minecraft.commands.CommandSourceStack;\n", ""),
])

# ---- Vec3ArgumentType
patch(BASE / "Vec3ArgumentType.java", [
    ("public static Triple get(CommandContext<CommandSourceStack> context, String name) {",
     "public static Triple get(CommandContext<?> context, String name) {"),
    ("public static Vec3 getVec(CommandContext<CommandSourceStack> context, String name) {",
     "public static Vec3 getVec(CommandContext<?> context, String name) {"),
    ("import net.minecraft.commands.CommandSourceStack;\n", ""),
])

# ---- EnumArgumentType
patch(BASE / "EnumArgumentType.java", [
    ("public static String get(CommandContext<CommandSourceStack> context, String name) {",
     "public static String get(CommandContext<?> context, String name) {"),
    ("import net.minecraft.commands.CommandSourceStack;\n", ""),
])

# ---- DefaultedArgumentType
patch(BASE / "DefaultedArgumentType.java", [
    ("public static double get(CommandContext<CommandSourceStack> context, String name, double fallback) {",
     "public static double get(CommandContext<?> context, String name, double fallback) {"),
    ("public static int get(CommandContext<CommandSourceStack> context, String name, int fallback) {",
     "public static int get(CommandContext<?> context, String name, int fallback) {"),
    ("import net.minecraft.commands.CommandSourceStack;\n", ""),
])

print("done")
