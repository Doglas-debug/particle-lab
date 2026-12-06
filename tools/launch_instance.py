"""生成指定实例的启动命令（不依赖 PCL 图形界面）。

为什么自己拼：PCL 的启动入口在 UI 里，命令行没有暴露；而版本 json 里的
libraries / arguments 是这个版本的全部事实，照它拼一遍即可，规则和 PCL 一致。

用法：
    python tools/launch_263.py            # 只打印命令
    python tools/launch_263.py --run      # 直接启动
    python tools/launch_263.py --run --user SmoothWind
"""

import argparse
import json
import os
import pathlib
import subprocess
import sys

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

GAME_ROOT = pathlib.Path(r"D:/PCL/.minecraft")

# 实例名可用 --instance 覆盖；默认仍是 26.3（历史脚本行为不变）。
DEFAULT_INSTANCE = "26.3-Fabric 0.20.1"
INSTANCE = GAME_ROOT / "versions" / DEFAULT_INSTANCE
VERSION_JSON = INSTANCE / (DEFAULT_INSTANCE + ".json")
LIBS = GAME_ROOT / "libraries"
ASSETS = GAME_ROOT / "assets"
# 1.21.4 是 Java 21 的目标版本；jdk-25 能跑但不是这台机器上该用的那个。
# 先用 --java 覆盖，取不到时回落到 jdk-25。
DEFAULT_JAVA = pathlib.Path(r"D:/Java/jdk-25/bin/java.exe")
OFFLINE_UUID = "00000FFFFFFFFFFFFFFFFFFFFFFCF41C"
OFFLINE_TOKEN = "00000FFFFFFFFFFFFFFFFFFFFFFCF41C"


def rules_allow(entry, os_name="windows", arch="x86_64", features=None):
    """按 Mojang 的 rules 语义判断某条 library / argument 是否适用本机。

    `features` 是启动参数里的可选能力位（demo / 自定义分辨率 / 快速进入世界），
    声明了没打开就等于条件不成立——这一条漏掉会把 `--demo` 和一堆 quickPlay 参数
    带进命令行。
    """
    if not isinstance(entry, dict):
        return True
    rules = entry.get("rules")
    if not rules:
        return True
    features = features or {}
    allowed = False
    for rule in rules:
        action = rule.get("action")
        os_rule = rule.get("os") or {}
        matched = True
        for key, want in (rule.get("features") or {}).items():
            if bool(features.get(key)) != bool(want):
                matched = False
        if "name" in os_rule and os_rule["name"] != os_name:
            matched = False
        if "arch" in os_rule:
            # Mojang 的 arch 只有 x86 / arm64 两种取值，x86 指 32 位。
            if os_rule["arch"] == "x86" and arch != "x86":
                matched = False
            if os_rule["arch"] == "arm64" and arch != "arm64":
                matched = False
        if matched:
            allowed = action == "allow"
    return allowed


def maven_to_path(name):
    """`group:artifact:version[:classifier]` → libraries 下的相对路径。"""
    parts = name.split(":")
    group, artifact, version = parts[0], parts[1], parts[2]
    classifier = parts[3] if len(parts) > 3 else None
    file_name = f"{artifact}-{version}"
    if classifier:
        file_name += f"-{classifier}"
    file_name += ".jar"
    return pathlib.Path(*group.split("."), artifact, version, file_name)


def _artifact_key(name):
    """`group:artifact:version[:classifier]` → `group:artifact[:classifier]`。"""
    parts = name.split(":")
    key = parts[0] + ":" + parts[1]
    if len(parts) > 3:
        key += ":" + parts[3]
    return key


def _version_tuple(version_str):
    """把版本号拆成可比较的元组，`9.7.1` / `9.6` / `1.0-SNAPSHOT` 都能用。"""
    out = []
    for chunk in version_str.replace("-", ".").split("."):
        out.append(int(chunk) if chunk.isdigit() else -1)
    return tuple(out)


def dedupe_libraries(libs):
    """同一个 group:artifact 只留最高版本。

    PCL 会自己消掉这种重复，但 1.21.4 这个实例的版本 json 里同时列了
    asm 9.6（原版）和 9.7.1（OptiFine 带上来的），Fabric loader 在
    `verifyClasspath` 里直接抛 `duplicate ASM classes found on classpath`。
    """
    best = {}
    order = []
    for lib in libs:
        key = _artifact_key(lib["name"])
        if key not in best:
            best[key] = lib
            order.append(key)
            continue
        prev = best[key]
        if _version_tuple(lib["name"].split(":")[2]) > _version_tuple(prev["name"].split(":")[2]):
            best[key] = lib
    return [best[k] for k in order]


def collect_classpath(version):
    entries = []
    missing = []
    for lib in dedupe_libraries(version.get("libraries", [])):
        if not rules_allow(lib):
            continue
        downloads = lib.get("downloads") or {}
        artifact = downloads.get("artifact")
        if artifact and artifact.get("path"):
            rel = pathlib.Path(artifact["path"])
        else:
            rel = maven_to_path(lib["name"])
        path = LIBS / rel
        if path.exists():
            entries.append(str(path))
        else:
            missing.append(str(path))
    entries.append(str(INSTANCE / (version["id"] + ".jar")))
    return entries, missing


def natives_dirs(version):
    """LWJGL 用 natives classifier 的独立 jar，需要解压；PCL 放在版本目录的 -natives 里。"""
    target = INSTANCE / (version["id"] + "-natives")
    target.mkdir(exist_ok=True)
    import zipfile

    for lib in version.get("libraries", []):
        if not rules_allow(lib):
            continue
        classifiers = (lib.get("downloads") or {}).get("classifiers") or {}
        for key, info in classifiers.items():
            if "natives" not in key:
                continue
            rel = pathlib.Path(info["path"])
            jar = LIBS / rel
            if not jar.exists():
                continue
            with zipfile.ZipFile(jar) as z:
                for member in z.namelist():
                    if member.endswith("/") or member.startswith("META-INF"):
                        continue
                    out = target / pathlib.Path(member).name
                    if not out.exists():
                        out.write_bytes(z.read(member))
    return target


def build_command(version, username, world=None):
    classpath, missing = collect_classpath(version)
    natives = natives_dirs(version)
    natives_arg = str(natives)

    substitutions = {
        "auth_player_name": username,
        "version_name": version["id"],
        "game_directory": str(INSTANCE),
        "assets_root": str(ASSETS),
        "assets_index_name": str(version.get("assets") or version["assetIndex"]["id"]),
        "auth_uuid": OFFLINE_UUID,
        "auth_access_token": OFFLINE_TOKEN,
        "clientid": "",
        "auth_xuid": "",
        "user_type": "msa",
        "version_type": "PCL",
        "user_properties": "{}",
        "natives_directory": natives_arg,
        "launcher_name": "PCL",
        "launcher_version": "383",
        "classpath": ";".join(classpath),
        "resolution_width": "856",
        "resolution_height": "480",
        "quickPlayPath": "",
        # 直接进单人存档：置空的话 version json 里的 rules 条件不成立，
        # `--quickPlaySingleplayer` 整条被跳过，进游戏停在主菜单。
        "quickPlaySingleplayer": world or "",
        "quickPlayMultiplayer": "",
        "quickPlayRealms": "",
        "classpath_separator": ";",
        "library_directory": str(LIBS),
    }

    def flatten(obj):
        if isinstance(obj, str):
            yield obj
        elif isinstance(obj, list):
            for item in obj:
                yield from flatten(item)
        elif isinstance(obj, dict):
            yield from flatten(obj.get("value", []))

    features = {"has_custom_resolution": True}
    if world:
        # 这个 feature 位不打开，`--quickPlaySingleplayer` 那条 rule 匹配失败，参数就不会进命令行。
        features["is_quick_play_singleplayer"] = True
    jvm_args = []
    for entry in version.get("arguments", {}).get("jvm", []):
        if not rules_allow(entry, features=features):
            continue
        for token in flatten(entry):
            # natives_directory 需要真实路径，其余 ${} 交给下面统一替换。
            jvm_args.append(token)

    game_args = []
    for entry in version.get("arguments", {}).get("game", []):
        if not rules_allow(entry, features=features):
            continue
        game_args.extend(flatten(entry))

    default_jvm = version.get("arguments", {}).get("default-user-jvm", [])

    def subst(token):
        for key, value in substitutions.items():
            token = token.replace("${" + key + "}", value)
        return token

    cmd = [str(JAVA)]
    default_jvm_args = [subst(a) for a in flatten(default_jvm)]
    # PCL 的 default-user-jvm 同时给了 ZGC 和 G1，JVM 会报
    # "Multiple garbage collectors selected"。G1 那组带调参，留它。
    if any("UseG1GC" in a for a in default_jvm_args):
        default_jvm_args = [a for a in default_jvm_args if "UseZGC" not in a]
    cmd += default_jvm_args
    # arguments.jvm 里自带一条 `-cp ${classpath}`，先剔掉再自己加，否则会出现两个 -cp。
    cleaned = []
    skip_next = False
    for token in jvm_args:
        if skip_next:
            skip_next = False
            continue
        if token == "-cp":
            skip_next = True
            continue
        cleaned.append(subst(token))
    cmd += cleaned
    cmd += ["-cp", substitutions["classpath"], version["mainClass"]]
    cmd += [subst(a) for a in game_args]
    # `-DFabricMcEmu= net.minecraft.client.main.Main ` 在 json 里带首尾空格，
    # Fabric loader 会把它当类名解析，必须去掉。
    cmd = [a.strip() if a.startswith("-DFabricMcEmu=") else a for a in cmd]
    return cmd, missing


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--run", action="store_true")
    parser.add_argument("--user", default="SmoothWind")
    parser.add_argument(
        "--instance",
        default=DEFAULT_INSTANCE,
        help="versions/ 下的实例目录名，默认 26.3-Fabric 0.20.1",
    )
    parser.add_argument("--java", default=str(DEFAULT_JAVA), help="java.exe 路径")
    parser.add_argument(
        "--world",
        default=None,
        help="启动后直接进这个单人存档（存档目录名）。不给就停在主菜单。",
    )
    args = parser.parse_args()

    global INSTANCE, VERSION_JSON, JAVA
    INSTANCE = GAME_ROOT / "versions" / args.instance
    VERSION_JSON = INSTANCE / (args.instance + ".json")
    JAVA = pathlib.Path(args.java)
    if not VERSION_JSON.exists():
        raise SystemExit(f"找不到版本 json：{VERSION_JSON}")
    if not JAVA.exists():
        raise SystemExit(f"找不到 java：{JAVA}")

    version = json.loads(VERSION_JSON.read_text(encoding="utf-8"))
    cmd, missing = build_command(version, args.user, args.world)

    if missing:
        print(f"警告：{len(missing)} 个库文件缺失（PCL 可能用了别的路径）")
        for path in missing[:5]:
            print("  ", path)
    print(f"classpath 条目数：{len(cmd)} 个参数")
    if not args.run:
        print(subprocess.list2cmdline(cmd))
        return 0
    print("启动中……（关掉游戏窗口即返回）")
    return subprocess.call(cmd)


if __name__ == "__main__":
    sys.exit(main())
