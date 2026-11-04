"""用相对鼠标移动转动游戏视角。

为什么需要：玩家出生在树上、视角朝天，粒子生成在脚下时屏幕上看不见任何东西，
于是"命令成功"和"粒子存在"这两件事无法用截图区分。相对移动比绝对坐标可靠：
SendInput 的 MOUSEEVENTF_MOVE 走的是游戏自己的 raw input，不受窗口位置影响。
"""

import ctypes
import sys
import time
from ctypes import wintypes

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

u = ctypes.windll.user32
k32 = ctypes.windll.kernel32

MOUSEEVENTF_MOVE = 0x0001


class MOUSEINPUT(ctypes.Structure):
    _fields_ = [("dx", wintypes.LONG), ("dy", wintypes.LONG),
                ("mouseData", wintypes.DWORD), ("dwFlags", wintypes.DWORD),
                ("time", wintypes.DWORD), ("dwExtraInfo", ctypes.POINTER(ctypes.c_ulong))]


class _U(ctypes.Union):
    _fields_ = [("mi", MOUSEINPUT), ("padding", ctypes.c_byte * 32)]


class INPUT(ctypes.Structure):
    _fields_ = [("type", wintypes.DWORD), ("u", _U)]


def find_window(substr="26.3"):
    out = []
    CB = ctypes.WINFUNCTYPE(ctypes.c_bool, wintypes.HWND, wintypes.LPARAM)

    def cb(h, _):
        if u.IsWindowVisible(h):
            n = u.GetWindowTextLengthW(h)
            if n:
                b = ctypes.create_unicode_buffer(n + 1)
                u.GetWindowTextW(h, b, n + 1)
                if substr in b.value:
                    out.append((h, b.value))
        return True

    u.EnumWindows(CB(cb), 0)
    return out


def focus(hwnd):
    fg = u.GetForegroundWindow()
    me = k32.GetCurrentThreadId()
    other = u.GetWindowThreadProcessId(fg, None)
    u.AttachThreadInput(me, other, True)
    u.ShowWindow(hwnd, 9)
    u.SetForegroundWindow(hwnd)
    u.BringWindowToTop(hwnd)
    u.AttachThreadInput(me, other, False)
    time.sleep(0.4)
    return u.GetForegroundWindow() == hwnd


def move(dx, dy):
    inp = INPUT(type=0)          # INPUT_MOUSE
    inp.u.mi = MOUSEINPUT(dx, dy, 0, MOUSEEVENTF_MOVE, 0, None)
    u.SendInput(1, ctypes.byref(inp), ctypes.sizeof(INPUT))


def main():
    dx = int(sys.argv[1]) if len(sys.argv) > 1 else 0
    dy = int(sys.argv[2]) if len(sys.argv) > 2 else 0
    wins = find_window()
    if not wins:
        print("找不到 Minecraft 窗口")
        return 1
    hwnd = wins[0][0]
    if not focus(hwnd):
        print("抢焦点失败")
        return 1
    # 分多次小步移动，游戏每帧累积一次，避免一次大跳被忽略
    steps = 20
    for _ in range(steps):
        move(dx // steps, dy // steps)
        time.sleep(0.02)
    print(f"look dx={dx} dy={dy}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
