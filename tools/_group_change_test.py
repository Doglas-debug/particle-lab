"""验证 group change parameter 真的会移动粒子。

判据不是"没有报错"，而是改完之后画面里的粒子确实换了位置：
A 截图（原地）→ 改 → B 截图，差异必须集中在粒子所在区域，且形状改变。
"""
import pathlib, sys, time

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.path.insert(0, str(pathlib.Path(__file__).parent))
from mc_cmd import send
from _focus import find, focus
from _ab_shot import grab, mask_chat
from PIL import ImageChops

OUT = pathlib.Path(r"E:\Minecraft-Particle\_tools\tmp")


def main():
    ws = find()
    if not ws:
        print("找不到 Minecraft 窗口")
        return
    hwnd = ws[0][0]
    focus(hwnd)

    send(["/particlex clear-particle"], wait=1.5)
    time.sleep(0.6)
    # 一条 2 格长的水平线，挂在组 shift 上
    send(['/particlex parameter minecraft:flame ~ ~3 ~ 1 1 1 1 0 0 0 -2 2 "x=t;y=0;z=0" 0.1 -1 null 1.0 shift'],
         wait=2.0)
    time.sleep(1.0)
    a = grab(hwnd, OUT / "gc_a.png")

    # parameter 型：把整组抬到 y+2
    send(['/particlex group change parameter shift "x=x;y=y+2;z=z"'], wait=2.0)
    time.sleep(1.0)
    b = grab(hwnd, OUT / "gc_b.png")

    diff = ImageChops.difference(mask_chat(a), mask_chat(b)).convert("L")
    hot = diff.point(lambda v: 255 if v > 12 else 0)
    nz = sum(1 for v in hot.getdata() if v)
    print(f"差异像素: {nz}")
    print(f"差异 bbox: {hot.getbbox()}")
    print(f"截图: {OUT / 'gc_a.png'} / {OUT / 'gc_b.png'}")


if __name__ == "__main__":
    main()
