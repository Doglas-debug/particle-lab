#!/usr/bin/env python3
"""把 ExParticle 1.21.1 的纯算法层移植进我们的 26.3 工程。

只做三件事：
  1. 复制文件到 mod/src/main/java/com/isgk/pc/expr/
  2. 包名 net.hackermdch.exparticle.util -> com.isgk.pc.expr
  3. CodeGen 里写死的类名字符串同步替换（ASM 描述符，漏一处就会 LinkageError）

不做任何语义改写 —— 这一层的行为已被 P0 的十万条对拍钉死过，改它就等于放弃对拍基线。
"""
import re
import shutil
import sys
from pathlib import Path

SRC = Path(r"E:/Minecraft-Particle/_research/decomp/v3/net/hackermdch/exparticle/util")
DST = Path(r"E:/Minecraft-Particle/mod/src/main/java/com/isgk/pc/expr")

# 纯算法层：零 MC 依赖（ExFunctions 依赖 Mth，单独处理）
FILES = [
    "EnumToken.java", "Token.java", "Lexer.java", "Expression.java", "Parser.java",
    "Optimize.java", "MatrixUtil.java", "ParticleStruct.java", "IExecutable.java",
    "ICacheAble.java", "CodeGen.java", "ExFunctions.java", "GlobalVariableUtil.java",
    "UserFunction.java",
]

OLD_PKG = "net.hackermdch.exparticle"
NEW_PKG = "com.isgk.pc"

# 去重后 = 25 条（见下方 verify）
def rewrite(text: str) -> str:
    # import / 包名
    text = text.replace(f"package {OLD_PKG}.util;", f"package {NEW_PKG}.expr;")
    text = text.replace(f"import {OLD_PKG}.util.", f"import {NEW_PKG}.expr.")
    # UserFunctionUtil 引用的是主类，这里还没有，先改成后面会创建的位置
    text = text.replace(f"import {OLD_PKG}.ExParticle;", f"import {NEW_PKG}.ParticleLab;")
    text = text.replace("ExParticle.LOGGER", "ParticleLab.LOGGER")
    # CodeGen 里 ASM 写死的内部类名与签名（这些是字符串字面量，import 替换碰不到）。
    # 注意签名形如 "(Lnet/hackermdch/...;)I"，L 前面是 "(" 不是引号，所以不能按引号前缀匹配。
    text = text.replace("Lnet/hackermdch/exparticle/util/", f"L{NEW_PKG.replace('.', '/')}/expr/")
    text = text.replace("net/hackermdch/exparticle/util/", f"{NEW_PKG.replace('.', '/')}/expr/")
    # CFR 反编译残留
    text = re.sub(r"^ \* Could not load the following classes:\n( \*  .*\n)+", "", text, flags=re.M)
    return text


def main() -> int:
    DST.mkdir(parents=True, exist_ok=True)
    for name in FILES:
        src = SRC / name
        if not src.exists():
            print(f"MISSING {src}", file=sys.stderr)
            return 1
        out = rewrite(src.read_text(encoding="utf-8"))
        (DST / name).write_text(out, encoding="utf-8")
        print(f"  {name:24s} {len(out):6d} bytes")

    # 校验：不能有任何残留
    leftovers = []
    for p in DST.glob("*.java"):
        t = p.read_text(encoding="utf-8")
        for pat in ("hackermdch", "exparticle"):
            if pat in t:
                for i, line in enumerate(t.splitlines(), 1):
                    if pat in line:
                        leftovers.append(f"{p.name}:{i}: {line.strip()}")
    if leftovers:
        print("\n残留：", file=sys.stderr)
        for l in leftovers:
            print("  " + l, file=sys.stderr)
        return 1
    print("\nOK 无残留")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
