"""给 Minecraft 窗口发按键（SendInput 扫描码，不经输入法）。

为什么不用剪贴板/逐字符：GLFW 的聊天栏会吞掉 Ctrl+V，而中文输入法会把字母吞成拼音。
这里只用功能键（Esc / Enter / F3 等），不涉及文本输入，所以扫描码就够了。
"""
import ctypes, sys, time
from ctypes import wintypes

user32 = ctypes.WinDLL("user32", use_last_error=True)

EXTRA = 0x0001
SCAN = 0x0008
UP = 0x0002

VK = {"esc": 0x1B, "enter": 0x0D, "space": 0x20, "tab": 0x09,
      "f1": 0x70, "f3": 0x72, "f5": 0x74, "e": 0x45, "t": 0x54}


class KEYBDINPUT(ctypes.Structure):
    _fields_ = [("wVk", wintypes.WORD), ("wScan", wintypes.WORD),
                ("dwFlags", wintypes.DWORD), ("time", wintypes.DWORD),
                ("dwExtraInfo", ctypes.POINTER(ctypes.c_ulong))]


class INPUT(ctypes.Structure):
    class _U(ctypes.Union):
        _fields_ = [("ki", KEYBDINPUT), ("pad", ctypes.c_byte * 32)]
    _anonymous_ = ("u",)
    _fields_ = [("type", wintypes.DWORD), ("u", _U)]


def tap(vk, scan=None):
    si = INPUT(type=1)
    si.ki = KEYBDINPUT(vk, scan or user32.MapVirtualKeyW(vk, 0), 0, 0, None)
    user32.SendInput(1, ctypes.byref(si), ctypes.sizeof(INPUT))
    time.sleep(0.03)
    si = INPUT(type=1)
    si.ki = KEYBDINPUT(vk, scan or user32.MapVirtualKeyW(vk, 0), UP, 0, None)
    user32.SendInput(1, ctypes.byref(si), ctypes.sizeof(INPUT))
    time.sleep(0.03)


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    for name in sys.argv[1:]:
        key = name.lower()
        if key not in VK:
            print(f"未知按键: {name}")
            continue
        tap(VK[key])
        print(f"按下 {name}")
