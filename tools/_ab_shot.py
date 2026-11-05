"""清场 → 截图 A → 生成 → 截图 B → 像素差，用差异像素数客观判断粒子有没有画出来。

两个必须处理的干扰，否则差异恒为 0 或整屏乱跳：
1. MC 默认 pauseOnLossFocus —— 窗口失焦就弹 Game Menu，截到的是菜单不是游戏画面。
2. 聊天栏会盖住左下角，B 里新增的指令回显会污染差异。所以求差前把聊天区遮掉。

判断「画出来了没有」的判据是差异像素数（阈值 12）与差异区 bbox —— 不是肉眼看图。
"""
import ctypes, pathlib, sys, time
from ctypes import wintypes
from PIL import Image, ImageChops, ImageDraw

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.path.insert(0, str(pathlib.Path(__file__).parent))
from mc_cmd import send
from _focus import find, focus

user32 = ctypes.WinDLL("user32", use_last_error=True)
gdi32 = ctypes.WinDLL("gdi32", use_last_error=True)

MENU_PIXEL = (111, 111, 111)   # Game Menu 按钮的灰色，用来识别「其实截到的是菜单」


def grab(hwnd, path):
    rect = wintypes.RECT()
    user32.GetClientRect(hwnd, ctypes.byref(rect))
    w, h = rect.right, rect.bottom
    hdc = user32.GetDC(hwnd)
    memdc = gdi32.CreateCompatibleDC(hdc)
    bmp = gdi32.CreateCompatibleBitmap(hdc, w, h)
    gdi32.SelectObject(memdc, bmp)
    user32.PrintWindow(hwnd, memdc, 3)      # PW_CLIENTONLY | PW_RENDERFULLCONTENT

    class BMI(ctypes.Structure):
        _fields_ = [("biSize", wintypes.DWORD), ("biWidth", wintypes.LONG),
                    ("biHeight", wintypes.LONG), ("biPlanes", wintypes.WORD),
                    ("biBitCount", wintypes.WORD), ("biCompression", wintypes.DWORD),
                    ("biSizeImage", wintypes.DWORD), ("biXPelsPerMeter", wintypes.LONG),
                    ("biYPelsPerMeter", wintypes.LONG), ("biClrUsed", wintypes.DWORD),
                    ("biClrImportant", wintypes.DWORD)]

    bi = BMI(ctypes.sizeof(BMI), w, -h, 1, 32, 0, 0, 0, 0, 0, 0)
    buf = ctypes.create_string_buffer(w * h * 4)
    gdi32.GetDIBits(memdc, bmp, 0, h, buf, ctypes.byref(bi), 0)
    im = Image.frombuffer("RGBA", (w, h), buf, "raw", "BGRA", 0, 1).convert("RGB")
    gdi32.DeleteObject(bmp)
    gdi32.DeleteDC(memdc)
    user32.ReleaseDC(hwnd, hdc)
    im.save(path)
    return im


def mask_chat(im):
    """把聊天区与快捷栏涂成统一色，它们每帧都可能变，不属于粒子。"""
    im = im.copy()
    d = ImageDraw.Draw(im)
    w, h = im.size
    d.rectangle([0, int(h * 0.52), int(w * 0.62), h], fill=(0, 0, 0))
    d.rectangle([int(w * 0.28), int(h * 0.78), int(w * 0.72), h], fill=(0, 0, 0))
    return im


def main():
    cmds = sys.argv[1:]
    if not cmds:
        print("用法: python tools/_ab_shot.py '<particlex 命令>' [...]")
        return
    ws = find()
    if not ws:
        print("找不到 Minecraft 窗口")
        return
    hwnd = ws[0][0]
    out = pathlib.Path(r"E:\Minecraft-Particle\_tools\tmp")
    out.mkdir(parents=True, exist_ok=True)

    focus(hwnd)
    send(["/particlex clear-particle"], wait=1.5)
    time.sleep(0.8)                       # 让聊天栏与上一批粒子完全消失
    a = grab(hwnd, out / "ab_a.png")
    if a.getpixel((a.width // 2, 155)) == MENU_PIXEL:
        print("【中止】A 截图里是 Game Menu，不是游戏画面")
        return

    send(cmds, wait=2.0)
    time.sleep(1.2)
    b = grab(hwnd, out / "ab_b.png")
    if b.getpixel((b.width // 2, 155)) == MENU_PIXEL:
        print("【中止】B 截图里是 Game Menu，不是游戏画面")
        return

    diff = ImageChops.difference(mask_chat(a), mask_chat(b)).convert("L")
    hot = diff.point(lambda v: 255 if v > 12 else 0)
    nz = sum(1 for v in hot.getdata() if v)
    print(f"差异像素（阈值>12）: {nz} / {diff.width * diff.height}")
    print(f"差异区域 bbox: {hot.getbbox()}")
    print(f"截图: {out / 'ab_a.png'} / {out / 'ab_b.png'}")


if __name__ == "__main__":
    main()
