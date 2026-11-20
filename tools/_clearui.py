"""确保游戏里没有开着的界面（背包/暂停菜单），开着就按 Esc 关掉。

为什么要它：截图脚本里固定的 "esc → 截图" 会来回切——没界面时 Esc 会*打开*
暂停菜单，于是截到的是菜单而不是场景。只能看图判断，不能盲按。
"""
import io, subprocess, sys, time
from PIL import Image

SHOT = "_tools/tmp/_clearui.png"


def grab():
    subprocess.run([sys.executable, "tools/mc_http.py", "shot", "--out", SHOT,
                    "--downscale", "1"], capture_output=True, timeout=60)
    return Image.open(SHOT).convert("RGB")


def ui_open(img):
    """暂停菜单/背包的特征：画面中间有一大片整齐的灰色按钮条。"""
    w, h = img.size
    px = img.load()
    for y in (150, 250, 300, 350):
        if y >= h:
            continue
        row = [px[x, y] for x in range(int(w * 0.30), int(w * 0.70), 7)]
        grey = sum(1 for r, g, b in row if abs(r - g) < 12 and abs(g - b) < 12 and 100 < r < 190)
        if grey > len(row) * 0.75:
            return True
    return False


for attempt in range(6):
    img = grab()
    if not ui_open(img):
        print("ui=closed")
        break
    subprocess.run([sys.executable, "tools/_key.py", "esc"], capture_output=True, timeout=30)
    time.sleep(0.8)
else:
    print("ui=STILL_OPEN")
