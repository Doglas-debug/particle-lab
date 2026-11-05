"""标准化的实机探针：把相机、位置、时间固定死，再比对"执行前/执行后"的画面差异。

为什么需要它：之前多次把"看不见"误判成 bug，实际都是相机朝向与粒子位置对不上
（玩家出生在树上、视角朝天，粒子在脚下）。这里每次都先 /tp 到固定点、俯视 90 度，
让任何在玩家脚下生成的粒子必然落在画面中央。

用法：
  python tools/_probe.py --setup                 # 只做环境归位
  python tools/_probe.py --cmd "..." --cmd "..." # 归位 → A → 执行 → B → 差异
"""
import argparse, pathlib, sys, time

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.path.insert(0, str(pathlib.Path(__file__).parent))
from mc_cmd import send
from _focus import find, focus
from _ab_shot import grab, mask_chat
from PIL import ImageChops

OUT = pathlib.Path(r"E:\Minecraft-Particle\_tools\tmp")
FIXED_POS = "-133 120 -89"


def setup():
    send([
        "gamemode creative",
        "time set noon",
        "weather clear",
        "effect give @s minecraft:night_vision 999999 0 true",
        f"tp @s {FIXED_POS} 0 90",       # 正俯视
        "/particlex clear-particle",
    ], wait=2.5)
    time.sleep(0.8)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--setup", action="store_true")
    ap.add_argument("--cmd", action="append", default=[])
    ap.add_argument("--wait", type=float, default=1.5)
    a = ap.parse_args()

    ws = find()
    if not ws:
        print("找不到 Minecraft 窗口")
        return 1
    hwnd = ws[0][0]
    focus(hwnd)
    setup()
    if a.setup:
        print("环境已归位")
        return 0

    if not a.cmd:
        print("没有 --cmd")
        return 1

    before = grab(hwnd, OUT / "probe_a.png")
    send(a.cmd, wait=2.0)
    time.sleep(a.wait)
    after = grab(hwnd, OUT / "probe_b.png")

    diff = ImageChops.difference(mask_chat(before), mask_chat(after)).convert("L")
    hot = diff.point(lambda v: 255 if v > 12 else 0)
    nz = sum(1 for v in hot.getdata() if v)
    print(f"差异像素: {nz}")
    print(f"差异 bbox: {hot.getbbox()}")
    print(f"截图: {OUT / 'probe_a.png'} / {OUT / 'probe_b.png'}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
