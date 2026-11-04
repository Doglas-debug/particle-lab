"""给 Minecraft 窗口发一条聊天命令。

VkKeyScanW 走键盘布局 + 当前输入法：中文输入法会把字母当拼音吃掉，实测
'/particlex parameter ... "x=t;y=t^2"' 进游戏变成 '2 · 1 1 1 ... “相同”'。
所以两处都改：
  1. 用 KEYEVENTF_UNICODE 直接注入字符（VK_PACKET），不经布局也不经 Shift；
  2. 打字前 ImmAssociateContext(hwnd, 0) 解除该窗口的输入法关联，打完恢复。
"""

import ctypes
import pathlib
import sys
import time
from ctypes import wintypes

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

u = ctypes.windll.user32
k32 = ctypes.windll.kernel32
imm32 = ctypes.windll.imm32

INPUT_KEYBOARD = 1
KEYEVENTF_KEYUP = 0x0002
KEYEVENTF_UNICODE = 0x0004
VK_RETURN = 0x0D
VK_T = 0x54
VK_ESCAPE = 0x1B


class KEYBDINPUT(ctypes.Structure):
    _fields_ = [("wVk", wintypes.WORD), ("wScan", wintypes.WORD),
                ("dwFlags", wintypes.DWORD), ("time", wintypes.DWORD),
                ("dwExtraInfo", ctypes.POINTER(ctypes.c_ulong))]


class _INPUTUNION(ctypes.Union):
    _fields_ = [("ki", KEYBDINPUT), ("padding", ctypes.c_byte * 32)]


class INPUT(ctypes.Structure):
    _fields_ = [("type", wintypes.DWORD), ("u", _INPUTUNION)]


def key(vk, up=False):
    inp = INPUT(type=INPUT_KEYBOARD)
    inp.u.ki = KEYBDINPUT(vk, 0, KEYEVENTF_KEYUP if up else 0, 0, None)
    u.SendInput(1, ctypes.byref(inp), ctypes.sizeof(INPUT))
    time.sleep(0.05)


def type_text(text):
    """逐字符以 Unicode 注入；一个 UTF-16 码元一条 SendInput。"""
    for ch in text:
        buf = ch.encode("utf-16-le")
        for i in range(0, len(buf), 2):
            code = int.from_bytes(buf[i:i + 2], "little")
            for flags in (KEYEVENTF_UNICODE, KEYEVENTF_UNICODE | KEYEVENTF_KEYUP):
                inp = INPUT(type=INPUT_KEYBOARD)
                inp.u.ki = KEYBDINPUT(0, code, flags, 0, None)
                u.SendInput(1, ctypes.byref(inp), ctypes.sizeof(INPUT))
            time.sleep(0.012)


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
    time.sleep(0.5)
    return u.GetForegroundWindow() == hwnd


LOG = r"E:\Minecraft-Particle\_tools	mp\mc.log"
# 截一小段用于判定的特征：聊天记录里会原样出现命令的开头
PROBE_LEN = 24


def log_size():
    try:
        return pathlib.Path(LOG).stat().st_size
    except OSError:
        return 0


def log_new_text(offset):
    try:
        with open(LOG, "r", encoding="utf-8", errors="replace") as f:
            f.seek(offset)
            return f.read()
    except OSError:
        return ""


def attempt(hwnd, text, esc_count):
    """一次尝试：Esc 若干次清场 → T 开聊天 → 注入 → 回车。"""
    for _ in range(esc_count):
        key(VK_ESCAPE)
        key(VK_ESCAPE, up=True)
        time.sleep(0.35)
    key(VK_T)
    time.sleep(0.45)
    type_text(text)
    time.sleep(0.35)
    key(VK_RETURN)
    key(VK_RETURN, up=True)


def send(text):
    """发一条命令，并用日志回读确认它真的进了聊天栏。

    为什么必须回读：Esc 是暂停菜单的开关，按盲了会把暂停菜单打开，后面的 T 和
    打字就全落空（实测第二次发命令时整条丢失，日志里一条记录都没有）。
    这里按 1/2/0 次 Esc 轮换重试，每次都用日志确认。
    """
    wins = find_window()
    if not wins:
        print("找不到 Minecraft 窗口")
        return 1
    hwnd = wins[0][0]
    if not focus(hwnd):
        print("抢焦点失败")
        return 1
    probe = text[:PROBE_LEN]
    old_imc = imm32.ImmAssociateContext(hwnd, 0)
    try:
        for esc_count in (1, 2, 0, 1, 2):
            offset = log_size()
            attempt(hwnd, text, esc_count)
            time.sleep(0.8)
            fresh = log_new_text(offset)
            if probe in fresh:
                print("sent:", text)
                return 0
            print(f"  未确认（esc={esc_count}），重试…")
    finally:
        imm32.ImmAssociateContext(hwnd, old_imc)
    print("发送失败:", text)
    return 1


if __name__ == "__main__":
    sys.exit(send(sys.argv[1] if len(sys.argv) > 1 else "/particlex"))
