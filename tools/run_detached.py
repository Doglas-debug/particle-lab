"""后台启动 26.3，脱离当前 shell（bash 的 timeout / 作业终止不会连带杀掉游戏）。"""

import subprocess
import sys

sys.path.insert(0, r"E:/Minecraft-Particle/tools")
import json
import pathlib
sys.stdout.reconfigure(encoding="utf-8", errors="replace")

from launch_263 import INSTANCE, VERSION_JSON, build_command

DETACHED_PROCESS = 0x00000008
CREATE_NEW_PROCESS_GROUP = 0x00000200

version = json.loads(VERSION_JSON.read_text(encoding="utf-8"))
# 带存档名就直接进世界，省掉主菜单点"单人游戏"这一步（锁屏时点不了）。
# 不传则停主菜单，与以前行为一致。
world = sys.argv[1] if len(sys.argv) > 1 else None
cmd, missing = build_command(version, "SmoothWind", world)
log = pathlib.Path(r"E:/Minecraft-Particle/_tools/tmp/mc.log")
with log.open("wb") as fh:
    proc = subprocess.Popen(
        cmd,
        stdout=fh,
        stderr=subprocess.STDOUT,
        # 与 restart_mc.py 同理：工作目录必须是实例目录，模组的 ./particleImages 靠它解析。
        cwd=str(INSTANCE),
        creationflags=DETACHED_PROCESS | CREATE_NEW_PROCESS_GROUP,
        close_fds=True,
    )
print(f"pid={proc.pid} log={log}")
