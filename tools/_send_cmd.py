"""给 Minecraft 窗口发一条聊天命令：先把窗口抢到前台，再走剪贴板粘贴。

为什么不用 desktop_control 逐个按键：焦点会在两次工具调用之间被 DSH 抢走，
按键就落到了别处（实测打进了输入法的候选窗）。
"""

import ctypes
import sys
import time
from ctypes import wintypes

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

u = ctypes.windll.user32
k32 = ctypes.windll.kernel32

INPUT_KEYBOARD = 1
KEYEVENTF_KEYUP = 0x0002
VK_CONTROL = 0x11
VK_RETURN = 0x0D
VK_T = 0x54
VK_V = 0x56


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


def _init_win_types():
    """64 位下必须声明 argtypes/restype，否则 GlobalLock 的返回值被截成 32 位 int。"""
    k32.GlobalAlloc.argtypes = [wintypes.UINT, ctypes.c_size_t]
    k32.GlobalAlloc.restype = wintypes.HGLOBAL
    k32.GlobalLock.argtypes = [wintypes.HGLOBAL]
    k32.GlobalLock.restype = ctypes.c_void_p
    k32.GlobalUnlock.argtypes = [wintypes.HGLOBAL]
    u.SetClipboardData.argtypes = [wintypes.UINT, wintypes.HANDLE]
    u.SetClipboardData.restype = wintypes.HANDLE


def set_clipboard(text):
    # CF_UNICODETEXT = 13
    GMEM_MOVEABLE = 0x0002
    data = text.encode("utf-16-le") + b"\x00\x00"
    _init_win_types()
    u.OpenClipboard(0)
    u.EmptyClipboard()
    h = k32.GlobalAlloc(GMEM_MOVEABLE, len(data))
    p = k32.GlobalLock(h)
    ctypes.memmove(p, data, len(data))
    k32.GlobalUnlock(h)
    u.SetClipboardData(13, h)
    u.CloseClipboard()


def type_text(text):
    for ch in text:
        scan = u.VkKeyScanW(ord(ch))
        vk = scan & 0xFF
        shift = (scan >> 8) & 0xFF
        if shift & 1:
            key(0x10)          # VK_SHIFT
        key(vk)
        key(vk, up=True)
        if shift & 1:
            key(0x10, up=True)
        time.sleep(0.012)


def send(text):
    wins = find_window()
    if not wins:
        print("找不到 Minecraft 窗口")
        return 1
    hwnd = wins[0][0]
    if not focus(hwnd):
        print("抢焦点失败")
        return 1
    # 先 Escape 清掉可能残留的聊天栏/暂停菜单，否则 T 只会往已有输入里补字。
    key(0x1B)
    key(0x1B, up=True)
    time.sleep(0.3)
    key(VK_T)
    time.sleep(0.5)
    type_text(text)
    time.sleep(0.35)
    key(VK_RETURN)
    key(VK_RETURN, up=True)
    print("sent:", text)
    return 0


if __name__ == "__main__":
    sys.exit(send(sys.argv[1] if len(sys.argv) > 1 else "/particlex"))
