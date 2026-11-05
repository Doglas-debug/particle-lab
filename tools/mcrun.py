"""运行若干条 /particlex 命令，只回显这次执行产生的新日志。

存在的理由：tools/mc_cmd.py 每次都会打印日志尾部若干行，连续调用时旧行会混进来，
让人分不清哪条回显属于哪条命令（甚至把上次的错误当成本次的结果）。
这里按字节偏移只读新追加的部分。

用法（必须带 MSYS_NO_PATHCONV=1，否则 bash 会把 /particlex 改写成路径）：
    MSYS_NO_PATHCONV=1 python tools/mcrun.py "/particlex stats count"
"""
import os
import pathlib
import subprocess
import sys
import time

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

ROOT = pathlib.Path(__file__).resolve().parent.parent
LOG = ROOT / "_tools" / "tmp" / "mc.log"
MC_CMD = ROOT / "tools" / "mc_cmd.py"


def run(*commands, gap=1.2):
    before = LOG.stat().st_size if LOG.exists() else 0
    for command in commands:
        completed = subprocess.run(
            [sys.executable, str(MC_CMD), command],
            env={**os.environ, "MSYS_NO_PATHCONV": "1"},
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
        )
        if completed.returncode != 0:
            print(f"[mcrun] 投递失败：{command}")
            print(completed.stdout[-800:], completed.stderr[-800:])
        time.sleep(gap)
    time.sleep(1.0)
    with LOG.open("rb") as handle:
        handle.seek(before)
        fresh = handle.read().decode("utf-8", "replace")
    for line in fresh.splitlines():
        if "CHAT" in line or "Exception" in line or "Syntax exception" in line:
            print(line)


if __name__ == "__main__":
    run(*sys.argv[1:])
