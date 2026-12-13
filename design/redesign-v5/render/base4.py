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


def glass_button(s, cx, cy, name, size=46, fg=None, bg=None, r=None, sw=2.0):
    """Frosted circular icon button: the trendier stand-in for a plain icon."""
    c = s.c
    d = size * S
    s.rrect(cx - d / 2, cy - d / 2, d, d, r if r is not None else d / 2,
            fill=bg or ("#FFFFFF" if not s.dark else "#FFFFFF12"))
    s.rrect(cx - d / 2 + .5, cy - d / 2 + .5, d - 1, d - 1, r if r is not None else d / 2,
            fill=None, outline=c["stroke"])
    s.icon(name, cx, cy, size * 0.46, fg or c["ink"], sw=sw)


def topbar(s, title, sub=None, back=True, actions=(), y=100, title_size=24):
    """Big editorial title, glass actions on the left, back chevron on the right."""
    c = s.c
    tx = W - 116 if back else W - 26
    s.text(tx, y, title, title_size, "b", c["ink"], max_w=tx - 26 - 132 * len(actions))
    if back:
        glass_button(s, W - 62, y + 32, "arrow_back_rtl", 40, c["ink"])
    x = 64
    for a in actions:
        name = a[0] if isinstance(a, tuple) else a
        glass_button(s, x, y + 32, name, 40, c["ink"])
        x += 132
    if sub:
        sy = y + title_size * S * 1.30
        s.text(tx, sy, sub, 11.5, "r", c["ink2"], max_w=tx - 26)
        return int(sy + 11.5 * S * 1.55 + 16)
    return int(y + title_size * S * 1.30)


def nav(s, active=0, items=None, y=None):
    items = items or NAV_MAIN
    h, m = 104, 24
    yy = y if y is not None else H - h - m
    return s.floating_nav(items, active, h=h, m=m)


def bento(s, x, y, w, h, tint="mint", r=30, label=None, value=None, sub=None,
          icon=None, ink=None):
    """Pastel tile: no shadow, one flat colour, one big number."""
    c = s.c
    s.rrect(x, y, w, h, r, fill=c.get(tint, tint))
    if icon:
        s.icon(icon, x + w - 34, y + 34, 21, ink or c["ink"], sw=2.0)
    if value is not None:
        s.text(x + w - 22, y + 10, value, 23, "b", ink or c["ink"], max_w=w - 40)
    if label:
        s.text(x + w - 22, y + h - (56 if sub else 42), label, 10.5, "m",
               ink or c["ink2"], max_w=w - 40)
    if sub:
        s.text(x + w - 22, y + h - 30, sub, 9, "r", ink or c["ink3"], max_w=w - 40)


def stat_row(s, y, items, h=132, gap=12):
    """Three pastel stat tiles in a row (RTL order)."""
    n = len(items)
    w = (W - 48 - gap * (n - 1)) / n
    for i, (value, label, tint) in enumerate(items):
        x = W - 24 - w - i * (w + gap)
        bento(s, x, y, w, h, tint, value=value, label=label)
    return y + h


def ring(s, cx, cy, r, pct, color=None, track=None, width=16, label=None, size=20):
    """Gradient-ish progress ring with the percentage in the middle."""
    c = s.c
    s.d.arc([cx - r, cy - r, cx + r, cy + r], 0, 360, fill=track or c["line"], width=width)
    s.d.arc([cx - r, cy - r, cx + r, cy + r], -90, -90 + 360 * pct,
            fill=color or c["prim"], width=width)
    if label:
        s.center_text(cx, cy, label, size, "b", c["ink"])


def content_bottom():
    """First y that is hidden behind the floating nav — content must stop before it."""
    return H - 104 - 24 - 18


def hint_scroll(s, y):
    s.d.text((W / 2, y), shape("⌄"), font=font(15), fill=s.c["ink3"], anchor="mm")


def section(s, title, y, action=None, count=None):
    """Section header: 16 dp bold, a soft count chip, and a pill-shaped action."""
    c = s.c
    s.text(W - 28, y, title, 16.5, "b", c["ink"])
    tw = font(16.5, "b").getlength(shape(title))
    if count:
        s.chip(W - 22 - tw - 10, y - 2, count, 10, "m", c["ink2"], c["card2"], padx=9, pady=4)
    if action:
        s.chip(160, y - 2, action, 10.5, "m", c["prim"], c["prim_c2"], padx=14, pady=5)
    return y + int(16.5 * S * 1.75)


def seg(s, y, labels, active=0, h=78, pad=8, x0=24, w=None):
    c = s.c
    w = w or W - 48
    s.rrect(x0, y, w, h, h / 2, fill=c["card2"])
    n = len(labels)
    tw = (w - 2 * pad) / n
    for i, lab in enumerate(labels):
        cx = x0 + w - pad - tw * (i + 0.5)
        if i == active:
            s.shadow(cx - tw / 2 + 4, y + pad, tw - 8, h - 2 * pad, (h - 2 * pad) / 2, alpha=16, dy=4, blur=10)
            s.rrect(cx - tw / 2 + 4, y + pad, tw - 8, h - 2 * pad, (h - 2 * pad) / 2, fill=c["card"])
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
