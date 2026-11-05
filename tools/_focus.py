"""把 Minecraft 窗口真正切到前台。

为什么需要：desktop_control 的 focus 抢不到焦点（Windows 拒绝 SetForegroundWindow）。
唯一可靠路径是 AttachThreadInput 把当前线程挂到前台线程上，再 SetForegroundWindow。
而且 MC 默认 pauseOnLossFocus=true —— 窗口一失焦就弹 Game Menu，所有截图都只能看到菜单。
"""
import ctypes, sys, time
from ctypes import wintypes

user32 = ctypes.WinDLL("user32", use_last_error=True)
kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)


def find():
    out = []
    @ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
    def cb(hwnd, lp):
        n = user32.GetWindowTextLengthW(hwnd)
        if n:
            b = ctypes.create_unicode_buffer(n + 1)
            user32.GetWindowTextW(hwnd, b, n + 1)
            if "Minecraft" in b.value and user32.IsWindowVisible(hwnd):
                out.append((hwnd, b.value))
        return True
    user32.EnumWindows(cb, 0)
    return out


def focus(hwnd):
    fg = user32.GetForegroundWindow()
    cur = kernel32.GetCurrentThreadId()
    fg_tid = user32.GetWindowThreadProcessId(fg, None) if fg else 0
    attached = False
    if fg_tid and fg_tid != cur:
        attached = bool(user32.AttachThreadInput(cur, fg_tid, True))
    user32.ShowWindow(hwnd, 9)          # SW_RESTORE
    user32.BringWindowToTop(hwnd)
    ok = user32.SetForegroundWindow(hwnd)
    user32.SetFocus(hwnd)
    if attached:
        user32.AttachThreadInput(cur, fg_tid, False)
    time.sleep(0.35)
    return bool(ok), user32.GetForegroundWindow() == hwnd


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    ws = find()
    if not ws:
        print("找不到 Minecraft 窗口")
        sys.exit(1)
    hwnd, title = ws[0]
    ok, now = focus(hwnd)
    print(f"{title}  hwnd={hwnd}")
    print(f"SetForegroundWindow={ok}  现在在前台={now}")
