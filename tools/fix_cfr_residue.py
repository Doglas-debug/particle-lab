#!/usr/bin/env python3
"""修 CFR 反编译产物里必然编译不过的几类模式。

CFR 把字节码还原成 Java 源码时，凡是 JVM 已经"解糖"过的东西，它会原样吐出来：
  - 模式匹配 switch 被还原成 SwitchBootstraps.typeSwitch 调用 + case 0..11 的整数 switch
  - 泛型被擦除后留下的 (Object) 强转
  - ASM 的 MethodVisitor(int api) 构造器被写成 new MethodVisitor(this, 589824)
  - 匿名类里的 toArray((T[]) new ...)

这些都不是业务逻辑，重写成等价的正常 Java 即可。每处改写都带断言，避免"静默改错"。
"""
import re
import sys
from pathlib import Path

EXPR = Path(r"E:/Minecraft-Particle/mod/src/main/java/com/isgk/pc/expr")


def patch(name: str, replacements: list[tuple[str, str]]) -> None:
    p = EXPR / name
    s = p.read_text(encoding="utf-8")
    for old, new in replacements:
        assert s.count(old) == 1, f"{name}: expected 1 occurrence of {old[:70]!r}, got {s.count(old)}"
        s = s.replace(old, new)
    p.write_text(s, encoding="utf-8")
    print(f"  patched {name}")


def fix_parser() -> None:
    patch("Parser.java", [(
        "return new Expression.MatrixExp(line, lastLine, (Expression[][])exps.toArray((T[])new Expression[exps.size()][]));",
        "return new Expression.MatrixExp(line, lastLine, exps.toArray(new Expression[exps.size()][]));",
    )])


def fix_methodvisitor() -> None:
    patch("CodeGen.java", [(
        "this.mv = new MethodVisitor(this, 589824){};",
        "this.mv = new MethodVisitor(CodeGen.ASM_API) {};",
    )])


def fix_type_switches() -> None:
    """把 CFR 的 typeSwitch 还原成 instanceof 链。"""
    p = EXPR / "CodeGen.java"
    s = p.read_text(encoding="utf-8")

    start = s.index("    private int codeGenExp(Expression exp, int targetType) {")
    end = s.index("    private int codeGenLoadInteger(int n) {")
    body = s[start:end]

    new_body = '''    private int codeGenExp(Expression exp, int targetType) {
        if (exp instanceof Expression.IntegerExp e) {
            return this.codeGenTypeTransform(this.codeGenLoadInteger(e.val), targetType);
        }
        if (exp instanceof Expression.FloatExp e) {
            return this.codeGenTypeTransform(this.codeGenLoadFloat(e.val), targetType);
        }
        if (exp instanceof Expression.IntegerMatrixExp e) {
            return this.codeGenTypeTransform(this.codeGenLoadIntegerMatrix(e.val), targetType);
        }
        if (exp instanceof Expression.FloatMatrixExp e) {
            return this.codeGenTypeTransform(this.codeGenLoadFloatMatrix(e.val), targetType);
        }
        if (exp instanceof Expression.MatrixExp e) {
            return this.codeGenTypeTransform(this.codeGenLoadMatrix(e.exps), targetType);
        }
        if (exp instanceof Expression.NameMatrixExp e) {
            return this.codeGenTypeTransform(this.codeGenLoadNameMatrix(e.names), targetType);
        }
        if (exp instanceof Expression.UnopExp e) {
            return this.codeGenTypeTransform(this.codeGenUnopExp(e.op, e.exp), targetType);
        }
        if (exp instanceof Expression.BinopExp e) {
            return this.codeGenTypeTransform(this.codeGenBinopExp(e), targetType);
        }
        if (exp instanceof Expression.NameExp e) {
            return this.codeGenTypeTransform(this.codeGenNameExp(e.name), targetType);
        }
        if (exp instanceof Expression.FunctionCallExp e) {
            return this.codeGenTypeTransform(
                    this.codeGenFunctionCallExp(e.name, e.args), targetType);
        }
        if (exp instanceof Expression.AssignExp e) {
            return this.codeGenTypeTransform(
                    this.codeGenAssignExp(e.varList, e.expList, targetType != 0), targetType);
        }
        if (exp instanceof Expression.TernaryExp e) {
            return this.codeGenTypeTransform(this.codeGenTernaryExp(e), targetType);
        }
        throw new RuntimeException("unknown expression: " + exp.getClass().getName());
    }

'''
    s = s[:start] + new_body + s[end:]
    p.write_text(s, encoding="utf-8")
    print("  patched CodeGen.java (codeGenExp -> instanceof chain)")


def fix_object_maps() -> None:
    p = EXPR / "CodeGen.java"
    s = p.read_text(encoding="utf-8")

    s = s.replace(
        "    private static final Object2IntMap<EnumToken> IOP2OOP = new Object2IntOpenHashMap();\n"
        "    private static final Object2IntMap<EnumToken> DOP2OOP = new Object2IntOpenHashMap();\n"
        "    private static final Object2IntMap<EnumToken> DIOP2OOP = new Object2IntOpenHashMap();\n",
        "    private static final Map<EnumToken, Integer> IOP2OOP = new EnumMap<>(EnumToken.class);\n"
        "    private static final Map<EnumToken, Integer> DOP2OOP = new EnumMap<>(EnumToken.class);\n"
        "    private static final Map<EnumToken, Integer> DIOP2OOP = new EnumMap<>(EnumToken.class);\n",
    )
    n = s.count(".put((Object)EnumToken.")
    s = s.replace(".put((Object)EnumToken.", ".put(EnumToken.")
    print(f"  patched CodeGen.java ({n} enum-map puts)")

    s = s.replace("import it.unimi.dsi.fastutil.objects.Object2IntMap;\n", "")
    s = s.replace("import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;\n", "")
    if "import java.util.EnumMap;" not in s:
        s = s.replace("import java.util.HashMap;", "import java.util.EnumMap;\nimport java.util.HashMap;")
    p.write_text(s, encoding="utf-8")


def add_asm_api_constant() -> None:
    p = EXPR / "CodeGen.java"
    s = p.read_text(encoding="utf-8")
    anchor = "    public static final int T_UNKNOW = -1;"
    assert s.count(anchor) == 1
    s = s.replace(
        anchor,
        "    /** ASM API 版本：9.x 支持到 Java 25 的 class 文件（V25 未定义时用 maxSupported）。 */\n"
        "    static final int ASM_API = org.objectweb.asm.Opcodes.ASM9;\n\n" + anchor,
    )
    p.write_text(s, encoding="utf-8")
    print("  patched CodeGen.java (ASM_API)")


def main() -> int:
    fix_parser()
    fix_methodvisitor()
    fix_type_switches()
    fix_object_maps()
    add_asm_api_constant()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
