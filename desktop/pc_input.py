# -*- coding: utf-8 -*-
"""Ocean 电脑端 · 鼠标/键盘「电脑使用」执行器（Windows，无第三方依赖）。

给电脑端 Agent / 云端中继提供：移动、点击、双击、右键、拖动、滚动、输入、组合键、等待、状态查询。
每个动作会返回：光标位置/PID、前台窗口标题、画面是否变化（前后截图哈希），供 Agent 做闭环验证。
"""
import ctypes
import ctypes.wintypes as wt
import hashlib
import io
import os
import time

user32 = ctypes.windll.user32
kernel32 = ctypes.windll.kernel32

_DPI_DONE = False
VK = {
    "enter": 0x0D, "return": 0x0D, "esc": 0x1B, "escape": 0x1B, "tab": 0x09, "space": 0x20,
    "backspace": 0x08, "delete": 0x2E, "del": 0x2E, "insert": 0x2D, "ins": 0x2D,
    "up": 0x26, "down": 0x28, "left": 0x25, "right": 0x27,
    "home": 0x24, "end": 0x23, "pageup": 0x21, "pagedown": 0x22,
    "ctrl": 0x11, "control": 0x11, "alt": 0x12, "shift": 0x10, "win": 0x5B, "windows": 0x5B,
    "capslock": 0x14, "numlock": 0x90, "prtsc": 0x2C, "printscreen": 0x2C,
    "comma": 0xBC, "period": 0xBE, "dot": 0xBE, "minus": 0xBD, "slash": 0xBF,
    "semicolon": 0xBA, "equal": 0xBB, "backtick": 0xC0, "backslash": 0xDC,
    "bracketleft": 0xDB, "bracketright": 0xDD, "quote": 0xDE,
    "f1": 0x70, "f2": 0x71, "f3": 0x72, "f4": 0x73, "f5": 0x74, "f6": 0x75,
    "f7": 0x76, "f8": 0x77, "f9": 0x78, "f10": 0x79, "f11": 0x7A, "f12": 0x7B,
}
EXTENDED = {0x26, 0x28, 0x25, 0x27, 0x2E, 0x2D, 0x24, 0x23, 0x21, 0x22, 0x2C, 0x5B}
MOUSE = {"left": (0x0002, 0x0004), "right": (0x0008, 0x0010), "middle": (0x0020, 0x0040)}
KEYEVENTF_KEYUP = 0x0002
KEYEVENTF_EXTENDEDKEY = 0x0001
MOUSEEVENTF_WHEEL = 0x0800
CF_UNICODETEXT = 13
GMEM_MOVEABLE = 0x0002


def _dpi_aware():
    global _DPI_DONE
    if _DPI_DONE:
        return
    _DPI_DONE = True
    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(2)
    except Exception:
        try:
            user32.SetProcessDPIAware()
        except Exception:
            pass


def _screen_size():
    return int(user32.GetSystemMetrics(0)), int(user32.GetSystemMetrics(1))


def _window_title():
    try:
        hwnd = user32.GetForegroundWindow()
        n = user32.GetWindowTextLengthW(hwnd)
        buf = ctypes.create_unicode_buffer(n + 2)
        user32.GetWindowTextW(hwnd, buf, n + 2)
        return buf.value or ""
    except Exception:
        return ""


def _cursor():
    pt = wt.POINT()
    user32.GetCursorPos(ctypes.byref(pt))
    return int(pt.x), int(pt.y)


def _grab_hash():
    """返回全屏截图哈希（失败返回空串，不阻断动作）。"""
    try:
        from PIL import ImageGrab
        img = ImageGrab.grab(all_screens=True)
        buf = io.BytesIO()
        img.convert("RGB").resize((192, 108)).save(buf, "PNG")
        return hashlib.md5(buf.getvalue()).hexdigest(), img.size
    except Exception:
        return "", (0, 0)


def _verify(before_hash, before_size, action, extra=""):
    time.sleep(0.22)
    after_hash, size = _grab_hash()
    changed = "(未知)" if (not before_hash or not after_hash) else ("有" if before_hash != after_hash else "无")
    title = _window_title()
    cx, cy = _cursor()
    w, h = size if size != (0, 0) else _screen_size()
    msg = "%s%s；光标=(%d,%d)；屏幕=%dx%d；前台窗口=「%s」；画面变化=%s" % (
        action, ("；" + extra) if extra else "", cx, cy, w, h, title or "未知", changed)
    return msg


def _set_clipboard(text):
    data = (str(text) + "\0").encode("utf-16-le")
    kernel32.GlobalAlloc.restype = ctypes.c_void_p
    kernel32.GlobalLock.restype = ctypes.c_void_p
    kernel32.GlobalLock.argtypes = [ctypes.c_void_p]
    kernel32.GlobalUnlock.argtypes = [ctypes.c_void_p]
    user32.SetClipboardData.argtypes = [wt.UINT, ctypes.c_void_p]
    user32.SetClipboardData.restype = ctypes.c_void_p
    for _ in range(8):
        if user32.OpenClipboard(None):
            break
        time.sleep(0.05)
    else:
        raise RuntimeError("打开剪贴板失败")
    try:
        user32.EmptyClipboard()
        h = kernel32.GlobalAlloc(GMEM_MOVEABLE, len(data))
        p = kernel32.GlobalLock(h)
        ctypes.memmove(p, data, len(data))
        kernel32.GlobalUnlock(h)
        user32.SetClipboardData(CF_UNICODETEXT, h)
    finally:
        user32.CloseClipboard()


def _key_down(vk):
    user32.keybd_event(vk, 0, KEYEVENTF_EXTENDEDKEY if vk in EXTENDED else 0, 0)


def _key_up(vk):
    user32.keybd_event(vk, 0, (KEYEVENTF_EXTENDEDKEY if vk in EXTENDED else 0) | KEYEVENTF_KEYUP, 0)


def _parse_key(tok):
    t = str(tok).strip().lower()
    if t in VK:
        return VK[t]
    if len(t) == 1:
        c = t.upper()
        if "A" <= c <= "Z" or "0" <= c <= "9":
            return ord(c)
    raise ValueError("不认识的按键：%s" % tok)


def _clamp_xy(x, y):
    w, h = _screen_size()
    x = max(0, min(int(x), w - 1))
    y = max(0, min(int(y), h - 1))
    return x, y


def _move(x, y):
    x, y = _clamp_xy(x, y)
    user32.SetCursorPos(x, y)
    time.sleep(0.04)
    return x, y


# ------------------------------------------------------------------ 执行器
def ex_pc_state(args=None):
    h, size = _grab_hash()
    cx, cy = _cursor()
    w, hh = _screen_size()
    title = _window_title()
    return "屏幕=%dx%d；光标=(%d,%d)；前台窗口=「%s」；画面哈希=%s" % (
        w, hh, cx, cy, title or "未知", h[:8] if h else "未知")


def ex_mouse_move(args):
    x = int(args.get("x", 0))
    y = int(args.get("y", 0))
    nx, ny = _move(x, y)
    return "鼠标已移动到 (%d,%d)；前台窗口=「%s」" % (nx, ny, _window_title() or "未知")


def ex_mouse_click(args):
    _dpi_aware()
    cx, cy = _cursor()
    x = int(args.get("x", cx))
    y = int(args.get("y", cy))
    button = str(args.get("button") or "left").lower()
    if button not in MOUSE:
        raise ValueError("button 只能是 left / right / middle")
    count = max(1, min(3, int(args.get("count") or 1)))
    before, bsize = _grab_hash()
    nx, ny = _move(x, y)
    down, up = MOUSE[button]
    for i in range(count):
        user32.mouse_event(down, 0, 0, 0, 0)
        time.sleep(0.035)
        user32.mouse_event(up, 0, 0, 0, 0)
        if i + 1 < count:
            time.sleep(0.085)
    label = {"left": "单击" if count == 1 else ("双击" if count == 2 else "三击"),
             "right": "右键点击", "middle": "中键点击"}[button]
    return _verify(before, bsize, "已在 (%d,%d) %s" % (nx, ny, label))


def ex_mouse_drag(args):
    _dpi_aware()
    x1 = int(args.get("x1", 0)); y1 = int(args.get("y1", 0))
    x2 = int(args.get("x2", 0)); y2 = int(args.get("y2", 0))
    dur = max(0.15, min(3.0, float(args.get("duration") or 0.45)))
    button = str(args.get("button") or "left").lower()
    if button not in MOUSE:
        raise ValueError("button 只能是 left / right / middle")
    before, bsize = _grab_hash()
    _move(x1, y1)
    down, up = MOUSE[button]
    user32.mouse_event(down, 0, 0, 0, 0)
    time.sleep(0.08)
    steps = max(8, int(dur * 45))
    for i in range(1, steps + 1):
        t = i / float(steps)
        _move(x1 + (x2 - x1) * t, y1 + (y2 - y1) * t)
        time.sleep(dur / steps)
    user32.mouse_event(up, 0, 0, 0, 0)
    return _verify(before, bsize, "已从 (%d,%d) 拖到 (%d,%d)" % (x1, y1, x2, y2))


def ex_mouse_scroll(args):
    _dpi_aware()
    if "x" in args and "y" in args:
        _move(int(args["x"]), int(args["y"]))
    amount = int(args.get("amount") or 0)
    if amount == 0:
        raise ValueError("amount 不能为 0（正数向上、负数向下）")
    amount = max(-20, min(20, amount))
    before, bsize = _grab_hash()
    for _ in range(abs(amount)):
        user32.mouse_event(MOUSEEVENTF_WHEEL, 0, 0, 120 if amount > 0 else -120, 0)
        time.sleep(0.05)
    return _verify(before, bsize, "已滚动 %d 格（%s）" % (abs(amount), "向上" if amount > 0 else "向下"))


def ex_key_type(args):
    _dpi_aware()
    text = str(args.get("text") or "")
    if not text:
        raise ValueError("text 为空")
    if len(text) > 2000:
        raise ValueError("一次最多输入 2000 字")
    before, bsize = _grab_hash()
    _set_clipboard(text)
    time.sleep(0.08)
    _key_down(0x11); time.sleep(0.03)
    _key_down(0x56); time.sleep(0.04)
    _key_up(0x56); _key_up(0x11)
    return _verify(before, bsize, "已输入 %d 字（剪贴板粘贴）" % len(text))


def ex_key_press(args):
    _dpi_aware()
    keys = args.get("keys")
    if isinstance(keys, (list, tuple)):
        toks = [str(k) for k in keys]
    else:
        toks = [t for t in str(keys or "").replace(" ", "").split("+") if t]
    if not toks:
        raise ValueError("keys 为空，例如 \"ctrl+s\" 或 [\"alt\",\"f4\"]")
    vks = [_parse_key(t) for t in toks]
    before, bsize = _grab_hash()
    for vk in vks:
        _key_down(vk); time.sleep(0.03)
    for vk in reversed(vks):
        _key_up(vk); time.sleep(0.025)
    return _verify(before, bsize, "已按键：%s" % "+".join(toks))


def ex_wait(args):
    ms = max(50, min(10000, int(args.get("ms") or 500)))
    time.sleep(ms / 1000.0)
    return "已等待 %d ms；前台窗口=「%s」" % (ms, _window_title() or "未知")


INPUT_EXECUTORS = {
    "pc_state": ex_pc_state,
    "mouse_move": ex_mouse_move,
    "mouse_click": ex_mouse_click,
    "mouse_drag": ex_mouse_drag,
    "mouse_scroll": ex_mouse_scroll,
    "key_type": ex_key_type,
    "key_press": ex_key_press,
    "wait": ex_wait,
}

if __name__ == "__main__":
    # 自检：只移动鼠标并读状态（不点击），安全
    _dpi_aware()
    print(ex_pc_state())
    old = _cursor()
    print(ex_mouse_move({"x": old[0] + 1, "y": old[1]}))
    print(ex_mouse_move({"x": old[0], "y": old[1]}))
    print("selftest ok")
