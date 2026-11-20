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
    """背包或暂停菜单开着时，画面中央总有一大片不透明的浅灰面板。

    只看整块区域而不是某几行：创造模式背包的面板比暂停菜单高得多，
    按行取样会漏检，漏检就会截到菜单。
    """
    w, h = img.size
    px = img.load()
    grey = 0
    total = 0
    for y in range(int(h * 0.18), int(h * 0.80), 5):
        for x in range(int(w * 0.28), int(w * 0.72), 5):
            r, g, b = px[x, y]
            total += 1
            # 面板底色是 #C6C6C6 附近的低饱和浅灰；场景里很少有这样的连续区域
            if abs(r - g) < 10 and abs(g - b) < 10 and 150 < r < 225:
                grey += 1
    return total > 0 and grey > total * 0.45


for attempt in range(6):
    img = grab()
    if not ui_open(img):
        print("ui=closed")
        break
    subprocess.run([sys.executable, "tools/_key.py", "esc"], capture_output=True, timeout=30)
    time.sleep(0.8)
else:
    print("ui=STILL_OPEN")
