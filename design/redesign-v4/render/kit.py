# -*- coding: utf-8 -*-
"""A small drawing kit for rendering Android-style screens with PIL (RTL/Persian)."""
import arabic_reshaper
from bidi.algorithm import get_display
from PIL import Image, ImageDraw, ImageFilter, ImageFont

S = 3.0                      # 1dp = 3px (360dp wide phone)
W, H = 1080, 2340

# ---------------------------------------------------------------- palette
P = dict(
    bg="#F4F1EA", card="#FFFFFF", card2="#FAF8F2", line="#E9E3D7",
    ink="#0E1B17", ink2="#54645E", ink3="#8B9994",
    prim="#0C6F5C", prim_d="#06483C", prim_c="#DDEFE8", prim_c2="#EDF7F2",
    lime="#CFF06B", lime_c="#F1FAD6",
    gold="#D9A93F", warn="#A9741E", warn_c="#FAF0DC",
    ok="#17875A", ok_c="#E2F3E9", bad="#C0453A", bad_c="#FAE9E6",
    blue="#2B6BD6", blue_c="#E7EEFB", violet="#6A57CB", violet_c="#EDE9FB",
    glass="#FFFFFFD9", stroke="#0E1B1712",
)
D = dict(  # dark
    bg="#0E1412", card="#18211F", card2="#1F2A27", line="#2B3835",
    ink="#EDF4F1", ink2="#A9BAB4", ink3="#7F928C",
    prim="#3FC3A8", prim_d="#0E7C6B", prim_c="#123A33", prim_c2="#16302B",
    lime="#D7F87A", lime_c="#2A3413",
    gold="#E3BE55", warn="#E4B25A", warn_c="#332A0F",
    ok="#4ED08A", ok_c="#15352A", bad="#F0806F", bad_c="#3A1D19",
    blue="#7FA8F3", blue_c="#1B2740", violet="#A695F5", violet_c="#241F3D",
    glass="#18211FE8", stroke="#FFFFFF14",
)

FONT_DIR = str(__import__("pathlib").Path(__file__).resolve().parents[3] / "app/src/main/res/font")
FONT_FILES = {"r": "shabnam_regular.ttf", "m": "shabnam_medium.ttf", "s": "shabnam_medium.ttf",
              "b": "shabnam_bold.ttf", "d": "shabnam_bold.ttf"}
FONTS = {}
def font(size_dp, weight="r"):
    """Shabnam throughout: Light/Regular/Medium for UI, Bold ('b') for emphasis.

    'd' is the display face: Shabnam Bold with a hair of extra tracking room, so
    headlines and big stat numbers can be requested without changing call sites.
    """
    if weight == "d":
        weight, size_dp = "b", size_dp * 1.02
    key = (round(size_dp, 1), weight)
    if key not in FONTS:
        FONTS[key] = ImageFont.truetype(f"{FONT_DIR}/{FONT_FILES[weight]}",
                                        int(round(size_dp * S)))
    return FONTS[key]

_reshape = arabic_reshaper.ArabicReshaper(configuration={"delete_harakat": False,
                                                         "support_ligatures": True})
SUBST = {"×": "·", "÷": "/", "→": "·", "←": "·", "—": "·", "–": "·"}
def shape(s):
    if not s:
        return ""
    for a, b in SUBST.items():
        if a in s:
            s = s.replace(a, b)
    return get_display(_reshape.reshape(s), base_dir="R")

class Screen:
    def __init__(self, dark=False, bg=None):
        self.c = dict(D if dark else P)
        self.dark = dark
        self.img = Image.new("RGB", (W, H), bg or self.c["bg"])
        self.d = ImageDraw.Draw(self.img, "RGBA")
        self._texts = []
        self._hook()

    def _hook(self):
        """Record every text bbox so the overlap audit can run afterwards."""
        draw, orig = self.d, self.d.text
        rec = self._texts
        def spy(xy, txt, *a, **k):
            try:
                bb = draw.textbbox(xy, txt, font=k.get("font"), anchor=k.get("anchor"))
                rec.append((bb, txt))
            except Exception:
                pass
            return orig(xy, txt, *a, **k)
        draw.text = spy

    def overlaps(self, min_area=160):
        """Text-on-text collisions (same screen). Used by the render audit."""
        out = []
        ts = []
        for (b0, b1, b2, b3), t in self._texts:
            sh = (b3 - b1)   * 0.10          # layout box -> roughly the ink box
            ts.append(((b0 + 2, b1 + sh, b2 - 2, b3 - sh), t))
        for i in range(len(ts)):
            (a0, a1, a2, a3), ta = ts[i]
            for j in range(i + 1, len(ts)):
                (b0, b1, b2, b3), tb = ts[j]
                ox = min(a2, b2) - max(a0, b0)
                oy = min(a3, b3) - max(a1, b1)
                if ox > 4 and oy > 4 and ox * oy > min_area:
                    out.append((round(ox * oy), ta[:24], tb[:24]))
        return sorted(out, reverse=True)

    # ---------------------------------------------------------- primitives
    def rrect(self, x, y, w, h, r, fill=None, outline=None, width=1):
        self.d.rounded_rectangle([x, y, x + w, y + h], radius=r, fill=fill,
                                 outline=outline, width=width)

    def shadow(self, x, y, w, h, r, alpha=14, dy=9, blur=20):
        ov = Image.new("RGBA", (W, H), (0, 0, 0, 0))
        od = ImageDraw.Draw(ov)
        od.rounded_rectangle([x, y + dy, x + w, y + h + dy], radius=r, fill=(20, 30, 28, alpha))
        ov = ov.filter(ImageFilter.GaussianBlur(blur))
        self.img.paste(ov, (0, 0), ov)
        self.d = ImageDraw.Draw(self.img, "RGBA")
        self._hook()

    def card(self, x, y, w, h, r=28, fill=None, outline=None, sh=True):
        fill = fill or self.c["card"]
        outline = outline if outline is not None else self.c["stroke"]
        if sh:
            self.shadow(x, y, w, h, r)
        self.rrect(x, y, w, h, r, fill=fill)
        if outline:
            self.d.rounded_rectangle([x + .5, y + .5, x + w - .5, y + h - .5],
                                     radius=r, outline=outline, width=1)

    # ---------------------------------------------------------------- text
    def text(self, x, y, s, size=15, weight="r", color=None, align="right",
             max_w=None, line=1.36):
        """Draw RTL text. (x, y) is the top-right corner of the line box; each
        line is `size*line` px tall and right-aligned at x. Returns box height.

        Wrapping happens on the LOGICAL string; each line is shaped on its own.
        (Shaping first and then splitting on spaces flips the word order of the
        fragments, which is what used to mangle multi-line Persian.)
        """
        color = color or self.c["ink"]
        f = font(size, weight)
        lh = size * S * line
        raw = s.split("\n") if "\n" in s else [s]
        lines = []
        if max_w is None:
            lines = raw
        else:
            for chunk in raw:
                cur = ""
                for wd in chunk.split(" "):
                    cand = (cur + " " + wd).strip()
                    if not cur or f.getlength(shape(cand)) <= max_w:
                        cur = cand
                    else:
                        lines.append(cur); cur = wd
                lines.append(cur)
        for i, ln in enumerate(lines):
            self.d.text((x, y + lh * i + lh / 2), shape(ln), font=f, fill=color, anchor="rm")
        return lh * len(lines)

    def text_h(self, size, line=1.55):
        return int(size * S * line)

    def center_text(self, cx, cy, s, size=15, weight="r", color=None):
        self.d.text((cx, cy), shape(s), font=font(size, weight),
                    fill=color or self.c["ink"], anchor="mm")

    # --------------------------------------------------------------- chips
    def chip(self, x, y, label, size=12, weight="m", fg=None, bg=None,
             padx=13, pady=7, r=None, outline=None, icon=None, isize=None):
        f = font(size, weight)
        tw = f.getlength(shape(label))
        isz = (isize or size * 1.18) * S if icon else 0
        gap = 5 * S if icon else 0
        w = tw + 2 * padx * S + isz + gap
        h = (size * 1.16 + 2 * pady) * S
        h = max(h, isz + 10 * S) if icon else h
        r = min(18 * S, h * 0.42) if r is None else r
        col = fg or self.c["prim"]
        self.rrect(x - w, y, w, h, r, fill=bg or self.c["prim_c"], outline=outline)
        cy = y + h / 2
        tx = x - padx * S
        if icon:
            self.icon(icon, x - w + padx * S + isz / 2, cy, isz / S * 0.92, col, sw=2.4)
            tx = x - w + padx * S + isz + gap + tw
        self.d.text((tx, cy), shape(label), font=f, fill=col, anchor="rm")
        return w, h

    def pill(self, x, y, w, h, label, size=15, weight="s", fg=None, bg=None, outline=None,
             icon=None, ir=None):
        r = ir if ir is not None else min(h / 2, 26 * S)
        self.rrect(x, y, w, h, r, fill=bg or self.c["prim"], outline=outline)
        col = fg or "#FFFFFF"
        f = font(size, weight)
        txt = shape(label)
        if not icon:
            self.d.text((x + w / 2, y + h / 2 - 1), txt, font=f, fill=col, anchor="mm")
            return
        isz = size * 1.25 * S
        gap = 7 * S
        tw = f.getlength(txt)
        group = tw + gap + isz
        right = x + w / 2 + group / 2          # RTL: the icon leads on the right
        cy = y + h / 2
        self.icon(icon, right - isz / 2, cy, isz / S * 0.92, col, sw=2.4)
        self.d.text((right - isz - gap, cy - 1), txt, font=f, fill=col, anchor="rm")

    # ---------------------------------------------------------------- icons
    def icon(self, name, cx, cy, s=24, color=None, sw=2.1):
        c = color or self.c["ink2"]
        u = s * S / 24.0            # one icon unit
        lw = max(2, int(sw * u))
        d = self.d
        def L(x1, y1, x2, y2, w=lw, col=None):
            d.line([cx + x1 * u, cy + y1 * u, cx + x2 * u, cy + y2 * u],
                   fill=col or c, width=w, joint="curve")
        def C(x, y, r, fill=None, outline=None, w=lw):
            d.ellipse([cx + (x - r) * u, cy + (y - r) * u, cx + (x + r) * u, cy + (y + r) * u],
                      fill=fill, outline=outline, width=w)
        def R(x1, y1, x2, y2, r=2, fill=None, outline=None, w=lw):
            d.rounded_rectangle([cx + x1 * u, cy + y1 * u, cx + x2 * u, cy + y2 * u],
                                radius=r * u, fill=fill, outline=outline, width=w)
        def A(x1, y1, x2, y2, a1, a2, w=lw, col=None):
            d.arc([cx + x1 * u, cy + y1 * u, cx + x2 * u, cy + y2 * u], a1, a2,
                  fill=col or c, width=w)
        if name == "camera":
            R(-9, -6, 9, 8, 2.6, outline=c, w=lw); C(0, 1, 3.4, outline=c, w=lw)
            L(-4.6, -6, -3.2, -8.6); L(4.6, -6, 3.2, -8.6)
        elif name == "image":
            R(-9, -7.5, 9, 7.5, 2.4, outline=c, w=lw)
            L(-9, 3.2, -3.4, -2.4); L(-3.4, -2.4, 1.4, 2.6); L(1.4, 2.6, 4.4, -0.6); L(4.4, -0.6, 9, 4.2)
            C(4.2, -3.4, 1.5, outline=c, w=max(2, lw - 1))
        elif name == "pdf":
            L(-6, -9, 2, -9); L(2, -9, 6.5, -4.5); L(6.5, -4.5, 6.5, 9); L(6.5, 9, -6, 9); L(-6, 9, -6, -9)
            L(2, -9, 2, -4.5); L(2, -4.5, 6.5, -4.5)
            self.d.text((cx, cy + 4.6 * u), shape("PDF"), font=font(7.3, "b"), fill=c, anchor="mm")
        elif name == "scan":
            R(-8, -9, 8, 9, 2.2, outline=c, w=lw)
            L(-4.5, -3.4, 4.5, -3.4); L(-4.5, 0.2, 4.5, 0.2); L(-4.5, 3.8, 2.2, 3.8)
        elif name == "home":
            L(-9, -1.4, 0, -9.4); L(0, -9.4, 9, -1.4); L(-6.6, -2.2, -6.6, 8.6)
            L(6.6, -2.2, 6.6, 8.6); L(-6.6, 8.6, 6.6, 8.6)
        elif name == "clock":
            C(0, 0, 8.6, outline=c, w=lw); L(0, -4.6, 0, 0.4, w=lw); L(0, 0.4, 3.8, 2.6, w=lw)
        elif name == "bell":
            A(-7.4, -9.4, 7.4, 5.4, 180, 360, w=lw)
            L(-7.4, -2, -8.6, 5.4); L(7.4, -2, 8.6, 5.4); L(-8.6, 5.4, 8.6, 5.4)
            L(0, -9.4, 0, -11.2, w=lw)
            A(-3.2, 3.4, 3.2, 9.8, 0, 180, w=lw)
        elif name == "user":
            C(0, -4.6, 4.2, outline=c, w=lw); A(-7.6, 2.2, 7.6, 17.4, 180, 360, w=lw)
        elif name == "gear":
            C(0, 0, 3.2, outline=c, w=lw)
            import math
            for i in range(8):
                a = i * math.pi / 4
                x1, y1 = 5.6 * math.cos(a), 5.6 * math.sin(a)
                x2, y2 = 8.6 * math.cos(a), 8.6 * math.sin(a)
                L(x1, y1, x2, y2, w=int(lw * 1.7))
            C(0, 0, 6.2, outline=c, w=lw)
        elif name == "wrench":
            A(-9, -9, 6, 6, 20, 200, w=lw); A(-9, -9, 6, 6, 200, 340, w=lw)
            L(-1.2, -1.2, 8.4, 8.4, w=int(lw * 1.5))
        elif name == "cap":   # graduation
            L(-9.6, -2.6, 0, -7.4); L(0, -7.4, 9.6, -2.6); L(9.6, -2.6, 0, 2.2); L(0, 2.2, -9.6, -2.6)
            L(-6.4, -0.4, -6.4, 5.4); L(6.4, -0.4, 6.4, 5.4)
            L(-6.4, 5.4, 6.4, 5.4); L(9.2, -1.6, 9.2, 5.6)
        elif name == "table":
            R(-9, -7, 9, 7, 2.2, outline=c, w=lw)
            L(-9, -1, 9, -1); L(-3.4, -7, -3.4, 7); L(3.4, -7, 3.4, 7)
        elif name == "tag":
            A(-8.6, -8.6, 8.6, 8.6, 180, 270, w=lw)
            L(-8.6, 0, 0, -8.6); L(-8.6, 0, -8.6, 8.6); L(-8.6, 8.6, 0, 8.6)
            C(-4.4, -4.4, 1.4, outline=c, w=max(2, lw - 1))
        elif name == "share":
            C(6.6, -6.2, 2.6, outline=c, w=lw); C(-6.6, 0, 2.6, outline=c, w=lw)
            C(6.6, 6.2, 2.6, outline=c, w=lw)
            L(-4.2, -1.2, 4.2, -5); L(-4.2, 1.2, 4.2, 5)
        elif name == "download":
            L(0, -8.6, 0, 3.4); L(-4.4, -0.8, 0, 3.8); L(4.4, -0.8, 0, 3.8)
            L(-8.4, 6.4, 8.4, 6.4)
        elif name == "search":
            C(-1.6, -1.6, 6.4, outline=c, w=lw); L(3.2, 3.2, 8.6, 8.6, w=int(lw * 1.2))
        elif name == "chevron_right":
            L(-3.4, -6, 2.6, 0); L(2.6, 0, -3.4, 6)
        elif name == "chevron_left":
            L(3.4, -6, -2.6, 0); L(-2.6, 0, 3.4, 6)
        elif name == "chevron_down":
            L(-6, -2.6, 0, 3.4); L(0, 3.4, 6, -2.6)
        elif name == "eye":
            A(-9, -7, 9, 7, 0, 360, w=lw); C(0, 0, 3.2, outline=c, w=lw)
        elif name == "check":
            L(-6.4, 0.6, -1.6, 5.4); L(-1.6, 5.4, 6.8, -4.6)
        elif name == "check_circle":
            C(0, 0, 9, outline=c, w=lw); L(-4.6, 0.2, -1.2, 3.6); L(-1.2, 3.6, 4.8, -3)
        elif name == "alert":
            L(0, -8.4, 9, 8); L(9, 8, -9, 8); L(-9, 8, 0, -8.4)
            L(0, -3.2, 0, 2.2, w=int(lw * 1.2)); C(0, 5.4, 0.9, fill=c)
        elif name == "trash":
            L(-7.4, -5.6, 7.4, -5.6); L(-3.4, -5.6, -3.4, -8.2); L(-3.4, -8.2, 3.4, -8.2)
            L(3.4, -8.2, 3.4, -5.6); L(-5.4, -5.6, -4.4, 8.6); L(4.4, 8.6, 5.4, -5.6)
            L(-4.4, 8.6, 4.4, 8.6)
        elif name == "pencil":
            L(-7.6, 7.6, -5.4, 2.2); L(-5.4, 2.2, 4.4, -7.8); L(4.4, -7.8, 7.8, -4.4)
            L(7.8, -4.4, -2.2, 5.4); L(-2.2, 5.4, -7.6, 7.6)
        elif name == "plus":
            L(0, -7.6, 0, 7.6, w=int(lw * 1.2)); L(-7.6, 0, 7.6, 0, w=int(lw * 1.2))
        elif name == "x":
            L(-6.6, -6.6, 6.6, 6.6); L(6.6, -6.6, -6.6, 6.6)
        elif name == "copy":
            R(-8, -8, 3, 3, 2, outline=c, w=lw); R(-3, -3, 8, 8, 2, outline=c, w=lw)
        elif name == "refresh":
            A(-9, -9, 9, 9, 40, 330, w=lw); L(6.2, -7.4, 9.2, -3.4); L(9.2, -3.4, 4.6, -2.4)
        elif name == "grid":
            R(-8.4, -8.4, -1.4, -1.4, 1.8, outline=c, w=lw); R(1.4, -8.4, 8.4, -1.4, 1.8, outline=c, w=lw)
            R(-8.4, 1.4, -1.4, 8.4, 1.8, outline=c, w=lw); R(1.4, 1.4, 8.4, 8.4, 1.8, outline=c, w=lw)
        elif name == "list":
            for yy in (-6.4, 0, 6.4):
                C(-7, yy, 1.5, fill=c); L(-3, yy, 8.4, yy)
        elif name == "sort":
            L(-6.6, -6.4, 6.6, -6.4); L(-4, -1.2, 4, -1.2); L(-1.4, 4, 1.4, 4)
        elif name == "flip":
            L(0, -8.6, 0, 8.6, w=lw)
            A(-8.6, -6, -0.6, 6, 90, 270, w=lw); A(0.6, -6, 8.6, 6, 270, 450, w=lw)
        elif name == "crop":
            L(-6.6, -9, -6.6, 5.4); L(-6.6, 5.4, 8, 5.4); L(6.2, -6.4, 6.2, 8.2); L(-9, -6.4, 6.2, -6.4)
        elif name == "wifi_off":
            A(-9, -8, 9, 4, 200, 340, w=lw); A(-5.4, -4, 5.4, 4, 200, 340, w=lw)
            C(0, 6.4, 1.4, fill=c); L(-8.6, 8.6, 8.6, -8.6)
        elif name == "info":
            C(0, 0, 8.6, outline=c, w=lw); L(0, -1.4, 0, 5.4, w=int(lw * 1.2))
            C(0, -5.2, 1.0, fill=c)
        elif name == "arrow_back_rtl":
            # RTL back: the arrow sits on the right and points right.
            L(-7.6, 0, 6.4, 0); L(6.4, 0, 0.4, -6); L(6.4, 0, 0.4, 6)
        elif name == "more_vert":
            for yy in (-6.4, 0, 6.4):
                C(0, yy, 1.7, fill=c)
        elif name == "arrow_back":
            L(7.6, 0, -6.4, 0); L(-6.4, 0, -0.4, -6); L(-6.4, 0, -0.4, 6)
        elif name == "sliders":
            L(-8.4, -5.4, 8.4, -5.4); L(-8.4, 0.6, 8.4, 0.6); L(-8.4, 6.6, 8.4, 6.6)
            C(-3.2, -5.4, 2.1, fill=self.c["card"], outline=c, w=lw)
            C(3.4, 0.6, 2.1, fill=self.c["card"], outline=c, w=lw)
            C(-1.2, 6.6, 2.1, fill=self.c["card"], outline=c, w=lw)

    # ------------------------------------------------------------- blocks
    def status_bar(self, time="۱۰:۰۸", dark_icons=None):
        c = dark_icons or self.c["ink"]
        self.d.text((52, 34), shape(time), font=font(13.5, "m"), fill=c, anchor="la")
        # battery (right-most)
        self.rrect(W - 34 - 32, 38, 32, 16, 5, outline=c, width=3)
        self.rrect(W - 30 - 26, 42, 22, 8, 2, fill=c)
        self.rrect(W - 34 - 34, 43, 3, 6, 1, fill=c)
        # wifi
        wx, wy = W - 96, 56
        for k, r in enumerate((26, 17, 8)):
            self.d.arc([wx - r, wy - r, wx + r, wy + r], 215, 325, fill=c, width=4)
        self.d.ellipse([wx - 3, wy - 4, wx + 3, wy + 2], fill=c)
        # signal bars
        for i in range(4):
            hgt = 7 + i * 4.5
            self.rrect(W - 176 + i * 11, 52 - hgt, 7, hgt, 2, fill=c)

    def appbar(self, title, sub=None, back=False, actions=(), title_size=21):
        y = 96
        self.d.text((W - 32, y), shape(title), font=font(title_size, "b"), fill=self.c["ink"], anchor="ra")
        if sub:
            self.d.text((W - 32, y + title_size * S * 1.32), shape(sub), font=font(13),
                        fill=self.c["ink2"], anchor="ra")
        if back:
            self.icon("arrow_back", 56, y + 12, 22, self.c["ink"])
        for i, name in enumerate(actions):
            self.icon(name, W - 300 + i * 0, 0, 0, self.c["ink"]) if False else None
        x = W - 32 - (0)
        return y

    def action_row(self, names, y, start_x=None, gap=54, color=None):
        """Draw action icons from the right edge leftwards."""
        x = start_x if start_x is not None else W - 40
        for n in names:
            self.icon(n, x, y, 22, color or self.c["ink"])
            x -= gap

    def floating_nav(self, items, active=0, h=100, m=26):
        """Floating pill nav shared by the app bar screens and the viewer."""
        x, w = 22, W - 44
        y = H - h - m
        self.shadow(x, y, w, h, 34, alpha=34, dy=10, blur=26)
        self.rrect(x, y, w, h, 34, fill=self.c["card"])
        self.d.rounded_rectangle([x + .5, y + .5, x + w - .5, y + h - .5], radius=34,
                                 outline=self.c["stroke"], width=1)
        n = len(items)
        tw = w / n
        for i, (label, ic) in enumerate(items):
            cx = x + w - tw * (i + 0.5)
            sel = i == active
            if sel:
                self.rrect(cx - 50, y + 12, 100, 52, 20, fill=self.c["prim"])
                self.icon(ic, cx, y + 38, 22, "#FFFFFF")
                self.d.text((cx, y + 84), shape(label), font=font(10.5, "s"),
                            fill=self.c["prim"], anchor="mm")
            else:
                self.icon(ic, cx, y + 38, 22, self.c["ink3"])
                self.d.text((cx, y + 84), shape(label), font=font(10.5), fill=self.c["ink3"],
                            anchor="mm")
        return y

    def bottom_nav(self, active=0, items=(("خانه", "home"), ("اسکن‌ها", "clock"),
                                         ("اعلان‌ها", "bell"), ("حساب", "user"))):
        return self.floating_nav(items, active)

    def save(self, path):
        self.img.save(path, "PNG")
        return path

# ------------------------------------------------------------------ extras
def gradient_card(self, x, y, w, h, r, c1, c2, angle=35):
    import math
    gw, gh = int(w), int(h)
    grad = Image.new("RGB", (gw, gh))
    c1 = tuple(int(c1[i:i+2], 16) for i in (1, 3, 5))
    c2 = tuple(int(c2[i:i+2], 16) for i in (1, 3, 5))
    px = grad.load()
    ca, sa = math.cos(math.radians(angle)), math.sin(math.radians(angle))
    denom = abs(ca) * gw + abs(sa) * gh
    for yy in range(gh):
        for xx in range(gw):
            t = (xx * ca + yy * sa) / denom
            t = min(1.0, max(0.0, t))
            px[xx, yy] = (int(c1[0] + (c2[0] - c1[0]) * t),
                          int(c1[1] + (c2[1] - c1[1]) * t),
                          int(c1[2] + (c2[2] - c1[2]) * t))
    mask = Image.new("L", (gw, gh), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, gw - 1, gh - 1], radius=r, fill=255)
    self.img.paste(grad, (int(x), int(y)), mask)
    self.d = ImageDraw.Draw(self.img, "RGBA")
    self._hook()

def divider(self, x, y, w, color=None):
    self.d.line([x, y, x + w, y], fill=color or self.c["line"], width=2)

Screen.gradient_card = gradient_card
Screen.divider = divider
