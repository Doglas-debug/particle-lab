"""往 particle-lab 的文件投递通道写指令，并回读日志确认执行结果。

命令行顺序（照 ParticleLabCommand 的 brigadier 树）：
  parameter <粒子> <坐标> <颜色4> <速度3> <begin> <end> "<表达式>"
            [cpt(tick系)] [step] [age] [速度表达式] [速度步长] [组]

用文件而不是窗口打字：Esc 是暂停菜单开关，多按一次整条指令就丢，且没有任何报错。
"""

import pathlib
import re
import sys
import time

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

INST = pathlib.Path(r"D:\PCL\.minecraft\versions\26.3-Fabric 0.20.1")
PIPE = INST / "config" / "particle-lab" / "cmd.txt"
DONE = INST / "config" / "particle-lab" / "cmd.done.txt"
LOG = pathlib.Path(r"E:\Minecraft-Particle\_tools\tmp\mc.log")


def send(lines, wait=2.5, show=6):
    PIPE.parent.mkdir(parents=True, exist_ok=True)
    PIPE.write_text("\n".join(lines) + "\n", encoding="utf-8")
    deadline = time.time() + wait
    while time.time() < deadline:
        time.sleep(0.2)
        if not PIPE.exists():
            break
    time.sleep(0.4)
    print("已执行:")
    for ln in lines:
        print("  " + ln)
    tail = LOG.read_text(encoding="utf-8", errors="replace").splitlines()
    print("日志:")
    for ln in tail[-show:]:
        if "CHAT" in ln or "Syntax exception" in ln or "Exception" in ln:
            print("  " + ln)


if __name__ == "__main__":
    send(sys.argv[1:])
