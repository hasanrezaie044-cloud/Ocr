# -*- coding: utf-8 -*-
"""Reusable UI components for the preview renders."""
import random, math
from PIL import Image, ImageDraw, ImageFilter
from kit import Screen, W, H, S, P, D, font, shape

def stack(s, x, y, items, gap=1.28):
    """Draw lines top-down right-aligned at x. items: (text,size,weight,color,optional max_w)"""
    for it in items:
        t, size, weight, color = it[0], it[1], it[2], it[3]
        mw = it[4] if len(it) > 4 else None
        h = s.text(x, y, t, size, weight, color, max_w=mw, line=gap)
        y += int(size * S * gap)
    return y

def section(s, title, y, action=None, color=None, count=None):
    """Editorial section header: display face + optional count chip + link."""
    c = s.c
    s.text(W - 32, y, title, 16, "b", c["ink"])          # 'b' >= 16dp -> Tanha
    tw = font(16 * 1.10, "d").getlength(shape(title))
    if count:
        s.d.text((W - 32 - tw - 14, y + 26), shape(count), font=font(11, "m"),
                 fill=c["ink3"], anchor="rm")
    if action:
        s.d.text((34, y + 26), shape(action), font=font(12, "m"),
                 fill=color or c["prim"], anchor="lm")
    return y + int(16 * S * 1.95)

def doc_thumb(s, x, y, w, h, seed=0, tint=None, rows=None, cols=5, radius=8, dense=False):
    """A fake scanned form page: teal header band, title lines, ruled table."""
    c = s.c
    rnd = random.Random(seed)
    paper = tint or ("#FFFDF7" if not s.dark else "#EFEBE3")
    s.rrect(x, y, w, h, radius, fill=paper, outline=("#E4DDD0" if not s.dark else "#3A4744"))
    px, py = x + w * 0.09, y + h * 0.07
    pw, ph = w * 0.82, h * 0.86
    hb = ph * 0.055
    s.rrect(px, py, pw, hb, hb * 0.35, fill="#B9C6C1" if s.dark else "#1F6F62")
    s.rrect(px + pw * 0.30, py + hb * 1.9, pw * 0.40, ph * 0.016, 1.5, fill="#65736F")
    yy = py + hb + ph * 0.055
    for i in range(2):
        ww = pw * (0.75 if i == 0 else 0.45)
        s.rrect(px, yy, ww, ph * 0.010, 1.5, fill="#A8B3AF")
        yy += ph * 0.030
    yy += ph * 0.028
    rowsh = (py + ph - yy)
    n = rows or (9 if h < 160 else 20)
    rowh = rowsh / n
    cols = cols if h >= 160 else 4
    cw = pw / cols
    lw = max(1, int(w * 0.006))
    for r in range(n + 1):
        s.d.line([px, yy + r * rowh, px + pw, yy + r * rowh], fill="#7D8B86", width=lw)
    for k in range(cols + 1):
        s.d.line([px + k * cw, yy, px + k * cw, py + ph], fill="#7D8B86", width=lw)
    for r in range(n):
        for k in range(cols):
            if rnd.random() < (0.5 if not dense else 0.3):
                bw = cw * rnd.uniform(0.25, 0.6)
                bh = rowh * 0.3
                s.rrect(px + k * cw + cw * 0.5 - bw / 2, yy + rowh * 0.5 - bh / 2 + r * rowh,
                        bw, bh, 1.2, fill="#4E5B57")
    return (x, y, w, h)

def sheet_shadow(s, x, y, w, h, r=10):
    s.shadow(x, y, w, h, r, alpha=45, dy=8, blur=16)

def icon_btn(s, cx, cy, name, d=48, bg=None, fg=None, outline=False):
    c = s.c
    s.rrect(cx - d / 2, cy - d / 2, d, d, d / 2,
            fill=bg if bg else c["card"],
            outline=(c["line"] if outline and not s.dark else None))
    s.icon(name, cx, cy, d * 0.44, fg or c["ink"])

def seg_tabs(s, y, items, active=0, h=84, pad=24, icons=True):
    """Segmented pill tab bar. items: list of (label, icon)."""
    c = s.c
    w = W - 2 * pad
    s.rrect(pad, y, w, h, h / 2, fill=c["card2"] if not s.dark else c["card"],
            outline=None if s.dark else c["line"])
    n = len(items)
    tw = w / n
    for i, (label, ic) in enumerate(items):
        x = pad + w - tw * (i + 1)
        if i == active:
            s.rrect(x + 6, y + 6, tw - 12, h - 12, (h - 12) / 2, fill=c["card"] if not s.dark else c["prim_c"])
            if not s.dark:
                s.shadow(x + 6, y + 6, tw - 12, h - 12, (h - 12) / 2, alpha=26, dy=3, blur=6)
        cx = x + tw / 2
        col = c["prim"] if i == active else c["ink3"]
        if icons:
            s.icon(ic, cx, y + h * 0.34, 19, col)
            s.d.text((cx, y + h * 0.75), shape(label), font=font(10.5, "s" if i == active else "r"),
                     fill=col, anchor="mm")
        else:
            s.d.text((cx, y + h / 2), shape(label), font=font(12.5, "s" if i == active else "r"),
                     fill=col, anchor="mm")

def snackbar(s, y, text, kind="ok", icon="check_circle"):
    c = s.c
    bg = {"ok": "#123B2C", "bad": "#3A1614", "info": "#12303A"}[kind]
    s.shadow(28, y, W - 56, 92, 26, alpha=60, dy=8, blur=18)
    s.rrect(28, y, W - 56, 92, 26, fill=bg)
    s.icon(icon, W - 78, y + 46, 22, "#8FE3C8" if kind == "ok" else "#F4A9A0")
    s.text(W - 112, y + 46 - 12.5 * S * 0.6, text, 13, "m", "#EAF6F2", max_w=W - 220)

def dialog(s, title, body, actions, y=700, h=None, danger=False, icon=None, icon_tone=None):
    c = s.c
    ov = Image.new("RGBA", (W, H), (5, 12, 10, 130))
    s.img.paste(Image.alpha_composite(s.img.convert("RGBA"), ov).convert("RGB"), (0, 0))
    s.d = ImageDraw.Draw(s.img, "RGBA")
    w = W - 140
    x = 70
    hh = h or 420
    s.shadow(x, y, w, hh, 28, alpha=70, dy=14, blur=26)
    s.rrect(x, y, w, hh, 28, fill=c["card"])
    ty = y + 34
    if icon:
        tone = icon_tone or ("bad" if danger else "prim")
        s.rrect(x + w - 36 - 84, y + 30, 84, 84, 26, fill=c[tone + "_c"])
        s.icon(icon, x + w - 36 - 42, y + 72, 30, c[tone] if tone + "_c" != c["prim_c"] else c["prim"], sw=2.2)
        ty = y + 30 + 84 + 26
    s.text(x + w - 36, ty, title, 17.5, "b", c["ink"])
    bh = s.text(x + w - 36, ty + 17.5 * S * 1.35, body, 13.5, "r", c["ink2"], max_w=w - 72)
    ay = y + hh - 84
    n = len(actions)
    bw = (w - 72 - (n - 1) * 16) / n
    for i, spec in enumerate(actions):
        lab, kind = spec[0], spec[1]
        ic = spec[2] if len(spec) > 2 else None
        bx = x + w - 36 - bw - i * (bw + 16)
        if kind == "primary":
            s.pill(bx, ay, bw, 56, lab, 14, "s", "#FFFFFF", c["prim"], icon=ic, ir=22)
        elif kind == "danger":
            s.pill(bx, ay, bw, 56, lab, 14, "s", "#FFFFFF", c["bad"], icon=ic, ir=22)
        else:
            s.pill(bx, ay, bw, 56, lab, 14, "s", c["ink2"], c["card2"],
                   outline=c["line"], icon=ic, ir=22)
    return y + hh

def progress_ring(s, cx, cy, r, pct, col=None, track=None, sw=9):
    c = s.c
    s.d.ellipse([cx - r, cy - r, cx + r, cy + r], outline=track or (c["line"] if not s.dark else "#2B3835"), width=sw)
    s.d.arc([cx - r, cy - r, cx + r, cy + r], -90, -90 + 360 * pct, fill=col or c["prim"], width=sw)

def bar(s, x, y, w, pct, h=10, col=None, track=None):
    c = s.c
    s.rrect(x, y, w, h, h / 2, fill=track or (c["line"] if not s.dark else "#2B3835"))
    if pct > 0:
        s.rrect(x + w - max(h, w * pct), y, max(h, w * pct), h, h / 2, fill=col or c["prim"])

def switch(s, x, y, on=True, accent=None):
    c = s.c
    w, h = 104, 58
    s.rrect(x - w, y, w, h, h / 2, fill=(accent or c["prim"]) if on else (c["line"] if not s.dark else "#33413E"))
    kx = x - h / 2 - 4 if on else x - w + h / 2 + 4
    s.d.ellipse([kx - h / 2 + 5, y + 5, kx + h / 2 - 5, y + h - 5], fill="#FFFFFF")

def row_item(s, y, icon, title, sub=None, trailing="chevron", value=None,
             icon_bg=None, icon_fg=None, h=None, danger=False, accent=None):
    c = s.c
    h = h or (112 if sub else 92)
    if icon:
        s.rrect(W - 32 - 68, y + (h - 68) / 2, 68, 68, 21, fill=icon_bg or c["prim_c2"])
        s.icon(icon, W - 32 - 34, y + h / 2, 26, icon_fg or c["prim"])
    tx = W - 32 - (92 if icon else 0)
    ty = y + (h - (46 if sub else 24)) / 2
    s.text(tx, ty, title, 14.5, "s", c["bad"] if danger else (accent or c["ink"]))
    if sub:
        s.text(tx, ty + 14.5 * S * 1.45, sub, 12, "r", c["ink2"], max_w=W - 200)
    if trailing == "chevron":
        s.icon("chevron_left", 48, y + h / 2, 18, c["ink3"])
    elif trailing == "value" and value:
        s.text(60, y + h / 2 - 13 * S * 0.62, value, 12.5, "m", c["ink2"])
    return y + h


def chips_row(s, x_right, y, items, gap=10):
    """items: list of (label, fg, bg). Laid out right-to-left from x_right."""
    x = x_right
    for label, fg, bg in items:
        w, h = s.chip(x, y, label, 11, "m", fg, bg, padx=12, pady=6)
        x -= w + gap
    return x

def field(s, x, y, w, h=92, label=None, value=None, placeholder=None, icon=None, focus=False):
    c = s.c
    s.rrect(x, y, w, h, 18, fill=c["card"] if not s.dark else c["card2"],
            outline=c["prim"] if focus else (c["line"] if not s.dark else "#33413E"), width=3 if focus else 2)
    if label:
        s.text(x + w - 22, y + 10, label, 10.5, "r", c["ink3"])
        s.text(x + w - 22, y + 44, value or "", 13.5, "r", c["ink"] if value else c["ink3"])
    else:
        s.text(x + w - 22, y + (h - 13.5 * S * 1.36) / 2, value or placeholder or "", 13.5,
               "r", c["ink"] if value else c["ink3"])
    if icon:
        s.icon(icon, x + 40, y + h / 2, 20, c["ink3"])

def slider(s, x, y, w, val=0.6, label=None, value=None, accents=None):
    c = s.c
    ty = y + 44
    s.rrect(x, ty - 7, w, 14, 7, fill=c["line"] if not s.dark else "#33413E")
    s.rrect(x + w * (1 - val), ty - 7, w * val, 14, 7, fill=c["prim"])
    s.d.ellipse([x + w * (1 - val) - 16, ty - 16, x + w * (1 - val) + 16, ty + 16], fill="#FFFFFF",
                outline=c["prim"], width=4)
    if label:
        s.text(x + w, y, label, 12.5, "m", c["ink2"])
    if value:
        s.text(x, y, value, 12, "r", c["ink3"], align="left")

def checkbox(s, cx, cy, on=True, r=17):
    c = s.c
    if on:
        s.d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=c["prim"])
        s.icon("check", cx, cy, 20, "#FFFFFF")
    else:
        s.d.ellipse([cx - r, cy - r, cx + r, cy + r], outline=c["ink3"], width=3)

def toggle_row(s, x_right, y, label, sub=None, on=True, gap=0):
    c = s.c
    s.text(x_right, y, label, 14, "s")
    if sub:
        s.text(x_right, y + 14 * S * 1.5, sub, 11.5, "r", c["ink2"], max_w=W - 260)
    switch(s, 48 + 104, y + (0 if sub else -6), on)
    return y + (132 if sub else 92)

def sheet_top(s, title, sub=None, drag=True):
    c = s.c
    s.rrect(0, 0, W, 2300, 44, fill=c["card"])
    if drag:
        s.rrect(W / 2 - 50, 26, 100, 10, 5, fill=c["ink3"])
    s.text(W - 40, 62, title, 18, "b")
    if sub:
        s.text(W - 40, 62 + 18 * S * 1.5, sub, 12, "r", c["ink2"], max_w=W - 80)
    return 62 + (18 * S * 1.5 * (2 if sub else 1)) + 20

def toast_success(s, y=None, text="ذخیره شد"):
    c = s.c
    y = y if y is not None else H - 300
    s.shadow(60, y, W - 120, 96, 28, alpha=55, dy=10, blur=20)
    s.rrect(60, y, W - 120, 96, 28, fill="#123B2C")
    s.icon("check_circle", W - 110, y + 48, 24, "#8FE3C8")
    s.text(W - 146, y + 48 - 13 * S * 0.7, text, 13, "m", "#EAF6F2")

def scan_page(s, x, y, w, h, seed=1, radius=4, paper=None, rot=0.0, shadow=True, header=True):
    """A convincing scanned page: paper, header block, ruled grid, handwriting blobs."""
    import random, math
    c = s.c
    rnd = random.Random(seed)
    if shadow:
        s.shadow(x, y, w, h, radius, alpha=40, dy=10, blur=18)
    paper = paper or "#FFFEFA"
    s.rrect(x, y, w, h, radius, fill=paper, outline="#E8E2D6")
    px, py = x + w * 0.07, y + h * 0.05
    pw, ph = w * 0.86, h * 0.90
    if header:
        s.rrect(px + pw * 0.3, py, pw * 0.4, max(2, ph * 0.012), 1, fill="#1E2B27")
        s.rrect(px + pw * 0.18, py + ph * 0.028, pw * 0.64, max(2, ph * 0.008), 1, fill="#4A5754")
        yy = py + ph * 0.06
    else:
        yy = py
    rows = max(10, int((py + ph - yy) / (h * 0.035)))
    rowh = (py + ph - yy) / rows
    cols = 6 if w > 300 else 4
    cwid = pw / cols
    lw = max(1, int(w * 0.0035))
    for r in range(rows + 1):
        s.d.line([px, yy + r * rowh, px + pw, yy + r * rowh], fill="#6B7975", width=lw)
    for k in range(cols + 1):
        s.d.line([px + k * cwid, yy, px + k * cwid, py + ph], fill="#6B7975", width=lw)
    for r in range(rows):
        for k in range(cols):
            if rnd.random() < 0.55:
                bw = cwid * rnd.uniform(0.3, 0.66)
                bh = rowh * 0.36
                s.rrect(px + k * cwid + cwid / 2 - bw / 2, yy + rowh * 0.5 - bh / 2 + r * rowh,
                        bw, bh, 1.2, fill="#2E3A36")
    return (x, y, w, h)

def list_row_card(s, y, seed, title, meta, chips, h=232, thumb=(150, 190), pad=20):
    c = s.c
    s.card(24, y, W - 48, h, 24)
    tw, th = thumb
    C = s
    scan_page(s, W - 24 - pad - tw, y + (h - th) / 2, tw, th, seed=seed, shadow=True)
    s.text(W - 24 - pad - tw - 24, y + 20, title, 14.5, "s")
    s.text(W - 24 - pad - tw - 24, y + 76, meta, 11, "r", c["ink2"], max_w=W - 260 - tw)
    chips_row(s, W - 24 - pad - tw - 24, y + h - 78, chips)
    return y + h

def page_bitmap(w, h, seed=1, bg="#FFFEFA"):
    t = Screen(False, bg=bg)
    scan_page(t, 0, 0, w, h, seed=seed, radius=0, shadow=False, paper=bg)
    return t.img.convert("RGBA")

def paste_page(s, bmp, x, y, rotate=0.0, shadow=True):
    im = bmp.rotate(rotate, expand=True, resample=Image.BICUBIC, fillcolor=(0, 0, 0, 0)) if rotate else bmp
    if shadow:
        a = im.split()[3].filter(ImageFilter.GaussianBlur(18))
        sh = Image.new("RGBA", im.size, (10, 18, 16, 90))
        s.img.paste(sh, (int(x) + 8, int(y) + 14), a)
    s.img.paste(im, (int(x), int(y)), im)
    s.d = ImageDraw.Draw(s.img, "RGBA")
    return im.size

def _lerp(a, b, t):
    return (a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t)

def quad_page(s, quad, rows=20, cols=6, seed=1, paper="#FFFEFA", ink="#39463F",
              line="#7A8883", header=True, cells=0.55, radius=0, shadow=True, border=None):
    """Draw a page whose corners are the 4 points of `quad` (TL, TR, BR, BL)."""
    import random
    rnd = random.Random(seed)
    tl, tr, br, bl = quad
    def P(u, v):
        return _lerp(_lerp(tl, tr, u), _lerp(bl, br, u), v)
    poly = [tl, tr, br, bl]
    if shadow:
        ov = Image.new("RGBA", (W, H), (0, 0, 0, 0))
        od = ImageDraw.Draw(ov)
        od.polygon([(p[0] + 6, p[1] + 14) for p in poly], fill=(8, 16, 14, 110))
        ov = ov.filter(ImageFilter.GaussianBlur(22))
        s.img.paste(ov, (0, 0), ov)
        s.d = ImageDraw.Draw(s.img, "RGBA")
    s.d.polygon(poly, fill=paper)
    if border:
        s.d.line(poly + [tl], fill=border, width=3)
    u0, u1 = 0.06, 0.94
    v0, v1 = 0.05, 0.94
    if header:
        s.d.polygon([P(0.34, v0), P(0.66, v0), P(0.66, v0 + 0.012), P(0.34, v0 + 0.012)], fill=ink)
        for k, (a, b_, dv) in enumerate([(0.22, 0.78, 0.030), (0.3, 0.7, 0.042)]):
            s.d.polygon([P(a, v0 + dv), P(b_, v0 + dv), P(b_, v0 + dv + 0.004),
                         P(a, v0 + dv + 0.004)], fill="#8B9793")
        v0 += 0.06
    gw = (u1 - u0) / cols
    gh = (v1 - v0) / rows
    for r in range(rows + 1):
        v = v0 + r * gh
        s.d.line([P(u0, v), P(u1, v)], fill=line, width=2)
    for k in range(cols + 1):
        u = u0 + k * gw
        s.d.line([P(u, v0), P(u, v1)], fill=line, width=2)
    for r in range(rows):
        for k in range(cols):
            if rnd.random() < cells:
                bw = gw * rnd.uniform(0.25, 0.55)
                bh = gh * 0.34
                cu = u0 + k * gw + gw / 2
                cv = v0 + r * gh + gh / 2
                s.d.polygon([P(cu - bw / 2, cv - bh / 2), P(cu + bw / 2, cv - bh / 2),
                             P(cu + bw / 2, cv + bh / 2), P(cu - bw / 2, cv + bh / 2)], fill=ink)
    return poly

def cell_poly(quad, rows, cols, r, k, inset=0.16, header=True):
    """Polygon of the (r,k) cell of a quad_page, slightly inset."""
    tl, tr, br, bl = quad
    def P(u, v):
        return _lerp(_lerp(tl, tr, u), _lerp(bl, br, u), v)
    u0, u1 = 0.06, 0.94
    v0, v1 = 0.05, 0.94
    if header:
        v0 += 0.06
    gw = (u1 - u0) / cols
    gh = (v1 - v0) / rows
    ua, ub = u0 + k * gw + gw * inset, u0 + (k + 1) * gw - gw * inset
    va, vb = v0 + r * gh + gh * inset, v0 + (r + 1) * gh - gh * inset
    return [P(ua, va), P(ub, va), P(ub, vb), P(ua, vb)]

def draw_boxes(s, quad, rows, cols, color="#38BFA5", width=2, skip=()):
    for r in range(rows):
        for k in range(cols):
            if (r, k) in skip:
                continue
            s.d.polygon(cell_poly(quad, rows, cols, r, k), outline=color, width=width)
