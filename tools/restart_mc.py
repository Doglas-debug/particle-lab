"""重新部署 + 重启 26.3：关游戏 → 拷 jar → 后台启动。

为什么不手工点：每次改代码都要重来一遍，而点菜单进入世界这串操作在无人值守时
会被焦点竞争打断。启动器给了 --quickPlaySingleplayer，直接进最近的世界。
"""

import json
import pathlib
import subprocess
import sys
import time

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.path.insert(0, r"E:/Minecraft-Particle/tools")

from launch_263 import INSTANCE, VERSION_JSON, build_command

JAR_SRC = pathlib.Path(r"E:/Minecraft-Particle/mod/build/libs/particle-lab-0.1.0.jar")
JAR_DST = INSTANCE / "mods" / "particle-lab-0.1.0.jar"
LOG = pathlib.Path(r"E:/Minecraft-Particle/_tools/tmp/mc.log")


def kill_game():
    subprocess.run(
        ["taskkill", "/IM", "java.exe", "/F"],
        capture_output=True,
    )
    time.sleep(2)


def latest_world():
    saves = INSTANCE / "saves"
    if not saves.exists():
        return None
    dirs = [p for p in saves.iterdir() if (p / "level.dat").exists()]
    if not dirs:
        return None
    return max(dirs, key=lambda p: (p / "level.dat").stat().st_mtime).name


def main():
    if "--no-kill" not in sys.argv:
        kill_game()
    JAR_DST.write_bytes(JAR_SRC.read_bytes())
    print(f"已部署 {JAR_DST.name} ({JAR_DST.stat().st_size}B)")

    version = json.loads(VERSION_JSON.read_text(encoding="utf-8"))
    cmd, missing = build_command(version, "SmoothWind")
    world = latest_world()
    if world and "--no-world" not in sys.argv:
        cmd += ["--quickPlaySingleplayer", world]
        print(f"直接进入世界：{world}")
    if missing:
        print(f"警告：{len(missing)} 个库缺失")

    with LOG.open("wb") as fh:
        proc = subprocess.Popen(
            cmd,
            stdout=fh,
            stderr=subprocess.STDOUT,
            # 工作目录必须是实例目录：模组的 ./particleImages 与 ./ 相对路径都靠它。
            # 缺了这行，cwd 会继承本脚本的调用者（项目根），图就找不到。
            cwd=str(INSTANCE),
            creationflags=0x00000008 | 0x00000200,   # DETACHED_PROCESS | NEW_PROCESS_GROUP
            close_fds=True,
        )
    print(f"pid={proc.pid} log={LOG}")


if __name__ == "__main__":
    main()
