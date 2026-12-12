# -*- coding: utf-8 -*-
"""Shared helpers for the v4 redesign renders (Persian RTL, 360dp @3x)."""
import sys
sys.path.insert(0, str(__import__("pathlib").Path(__file__).resolve().parent))
from kit import Screen, W, H, S, P, D, font, shape
import comp as C
from PIL import Image, ImageDraw

OUT = str(__import__("pathlib").Path(__file__).resolve().parents[1] / "previews")

NAV_MAIN = (("خانه", "home"), ("اسکن‌ها", "scan"), ("آموزش", "cap"), ("تنظیمات", "gear"))
NAV_VIEW = (("داده", "table"), ("تصویر", "image"), ("اطمینان", "check_circle"), ("خروجی", "share"))


def topbar(s, title, sub=None, back=True, actions=(), y=104, title_size=19):
    """iOS/Material bar, mirrored for RTL: back on the right, actions on the left.

    Every control is on a 56x56 dp pitch, so the touch target is above the 48 dp
    floor even though the glyph is 21 dp.
    """
    c = s.c
    tx = W - 96 if back else W - 28
    s.text(tx, y, title, title_size, "b", c["ink"], max_w=tx - 28 - 56 * len(actions))
    if back:
        s.icon("arrow_back_rtl", W - 52, y + 20, 22, c["ink"])
    x = 44
    for a in actions:
        name = a[0] if isinstance(a, tuple) else a
        s.icon(name, x, y + 20, 21, c["ink"])
        x += 56
    if sub:
        sy = y + title_size * S * 1.42
        s.text(tx, sy, sub, 11.5, "r", c["ink2"], max_w=tx - 28)
        return int(sy + 11.5 * S * 1.42 + 14)
    return int(y + title_size * S * 1.42)


def nav(s, active=0, items=None, y=None):
    items = items or NAV_MAIN
    h, m = 104, 24
    yy = y if y is not None else H - h - m
    return s.floating_nav(items, active, h=h, m=m)


def content_bottom():
    """First y that is hidden behind the floating nav — content must stop before it."""
    return H - 104 - 24 - 18


def hint_scroll(s, y):
    s.d.text((W / 2, y), shape("⌄"), font=font(15), fill=s.c["ink3"], anchor="mm")


def section(s, title, y, action=None, count=None):
    c = s.c
    s.text(W - 28, y, title, 15.5, "b", c["ink"])
    tw = font(15.5 * 1.02, "b").getlength(shape(title))
    if count:
        s.d.text((W - 28 - tw - 12, y + 24), shape(count), font=font(10.5, "m"), fill=c["ink3"], anchor="rm")
    if action:
        s.d.text((28, y + 24), shape(action), font=font(11.5, "s"), fill=c["prim"], anchor="lm")
    return y + int(15.5 * S * 1.9)


def seg(s, y, labels, active=0, h=78, pad=8, x0=24, w=None):
    c = s.c
    w = w or W - 48
    s.rrect(x0, y, w, h, 24, fill=c["card2"] if not s.dark else c["card2"])
    n = len(labels)
    tw = (w - 2 * pad) / n
    for i, lab in enumerate(labels):
        cx = x0 + w - pad - tw * (i + 0.5)
        if i == active:
            s.rrect(cx - tw / 2 + 4, y + pad, tw - 8, h - 2 * pad, 18, fill=c["card"])
            s.d.text((cx, y + h / 2), shape(lab), font=font(12, "s"), fill=c["ink"], anchor="mm")
        else:
            s.d.text((cx, y + h / 2), shape(lab), font=font(12, "r"), fill=c["ink3"], anchor="mm")
    return y + h


def sheet(s, y, title=None, sub=None, h=None):
    c = s.c
    s.shadow(0, y, W, (h or H - y), 34, alpha=40, dy=-6, blur=24)
    s.rrect(0, y, W, (h or H - y) + 40, 34, fill=c["card"])
    s.rrect(W / 2 - 40, y + 14, 80, 9, 5, fill=c["line"] if not s.dark else "#33413E")
    if title:
        s.text(W - 28, y + 44, title, 16, "b")
    if sub:
        s.text(W - 28, y + 44 + 16 * S * 1.35, sub, 11.5, "r", c["ink2"], max_w=W - 56)
    return y + 60
