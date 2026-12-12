# -*- coding: utf-8 -*-
"""Scan viewer (four icon tabs), cell labelling and bounding-box editing."""
import sys
sys.path.insert(0, str(__import__("pathlib").Path(__file__).resolve().parent))
sys.path.insert(0, str(__import__("pathlib").Path(__file__).resolve().parent))
from base4 import *          # noqa
from kit import Screen, W, H, S, font, shape
import comp as C


def viewer_frame(title="فرم بیمهٔ درمان — تکمیلی", sub="صفحهٔ ۱ از ۲ • ۳۸ ردیف", dark=False):
    s = Screen(dark=dark); c = s.c
    s.status_bar()
    glass_button(s, W - 62, 132, "arrow_back_rtl", 40, c["ink"])
    tx = W - 116
    s.text(tx, 96, title, 20, "b", c["ink"], max_w=tx - 26 - 132)
    s.text(tx, 96 + 20 * S * 1.30, sub, 10.5, "r", c["ink2"], max_w=tx - 26 - 132)
    glass_button(s, 64, 132, "more_vert", 40, c["ink"])
    glass_button(s, 196, 132, "share", 40, c["ink"])
    return s


def viewer_nav(s, active):
    """Four icon tabs on the same dark capsule as the main nav."""
    return s.floating_nav(NAV_VIEW, active)


def viewer_nav_old(s, active):
    h, m = 112, 22
    y = H - h - m
    s.shadow(22, y, W - 44, h, 34, alpha=34, dy=10, blur=26)
    s.rrect(22, y, W - 44, h, 34, fill=s.c["card"])
    s.d.rounded_rectangle([22.5, y + 0.5, W - 22.5, y + h - 0.5], radius=34, outline=s.c["stroke"], width=1)
    n = 4
    tw = (W - 44) / n
    for i, (lab, ic) in enumerate(NAV_VIEW):
        cx = W - 22 - tw * (i + 0.5)
        sel = i == active
        if sel:
            s.rrect(cx - 52, y + 10, 104, 52, 20, fill=s.c["prim"])
            s.icon(ic, cx, y + 36, 22, "#FFFFFF")
            s.d.text((cx, y + 82), shape(lab), font=font(10, "s"), fill=s.c["prim"], anchor="mm")
        else:
            s.icon(ic, cx, y + 36, 22, s.c["ink3"])
            s.d.text((cx, y + 82), shape(lab), font=font(10), fill=s.c["ink3"], anchor="mm")
    return y


# ---------------------------------------------------------- 09 viewer data
def s09_viewer_data():
    s = viewer_frame(); c = s.c
    y = 210
    # table toolbar
    s.rrect(24, y, W - 48, 74, 22, fill=c["card"])
    s.icon("table", W - 46, y + 37, 19, c["prim"])
    s.d.text((W - 74, y + 37), shape("۱۱ ستون • ۳۸ ردیف"), font=font(10.5, "m"), fill=c["ink"], anchor="rm")
    s.chip(230, y + 16, "افقی بکشید", 9, "m", c["ink3"], c["card2"], padx=9, pady=4)
    y += 92
    # table
    s.card(24, y, W - 48, content_bottom() - y - 116, 32)
    x0, x1 = 24 + 16, W - 24 - 16
    cols = ["ردیف", "نام", "مقصد", "مبدأ", "ساعت", "تعداد", "مبلغ"]
    wid = [58, 150, 128, 112, 82, 70, 122]
    tot = sum(wid)
    scale = (x1 - x0) / tot
    widths = [w * scale for w in wid]
    hy = y + 20
    s.rrect(x0, hy, x1 - x0, 62, 14, fill=c["prim_c2"])
    cx = x1
    for lab, w in zip(cols, widths):
        s.d.text((cx - w / 2, hy + 31), shape(lab), font=font(9.5, "s"), fill=c["prim_d"], anchor="mm")
        cx -= w
    yy = hy + 74
    import random
    rnd = random.Random(4)
    data = [("۱", "علی رضایی", "تهران", "اصفهان", "۰۸:۱۵", "۱۲", "۲٬۴۵۰٬۰۰۰"),
            ("۲", "مریم احمدی", "قم", "تهران", "۰۹:۴۰", "۸", "۱٬۲۰۰٬۰۰۰"),
            ("۳", "حسن کریمی", "کاشان", "شیراز", "۱۱:۰۵", "۱۴", "۳٬۱۰۰٬۰۰۰"),
            ("۴", "زهرا موسوی", "یزد", "قم", "۱۲:۳۰", "۹", "۱٬۸۷۵٬۰۰۰"),
            ("۵", "رضا نوری", "تبریز", "مشهد", "۱۴:۱۰", "۱۶", "۴٬۰۲۰٬۰۰۰"),
            ("۶", "سارا فتحی", "کرج", "رشت", "۱۵:۵۵", "۱۱", "۲٬۳۳۰٬۰۰۰"),
            ("۷", "امیر صادقی", "اهواز", "کرمان", "۱۷:۲۰", "۷", "۹۸۰٬۰۰۰")]
    card_bottom = y + (content_bottom() - y - 116)
    i = 0
    names = ["علی رضایی", "مریم احمدی", "حسن کریمی", "زهرا موسوی", "رضا نوری", "سارا فتحی",
             "امیر صادقی", "نگار شریفی", "بهرام کاظمی", "لیلا رستمی", "سعید مرادی", "آرزو اکبری"]
    cities = ["تهران", "قم", "کاشان", "یزد", "تبریز", "کرج", "اهواز", "رشت", "ساری", "بندرعباس"]
    _fa = str.maketrans("0123456789", "۰۱۲۳۴۵۶۷۸۹")
    while True:
        rh = 132
        if yy + rh > card_bottom - 16:
            break
        row = ("%d" % (i + 1), names[i % len(names)], rnd.choice(cities), rnd.choice(cities),
               "%02d:%02d" % (8 + i % 9, (i * 17) % 60), "%d" % (7 + (i * 3) % 14),
               "٬".join([str(1 + (i * 7) % 9), "%03d" % ((i * 137) % 1000), "%03d" % ((i * 91) % 1000)]))
        row = tuple(v.translate(_fa) for v in row)
        if i % 2 == 1:
            s.rrect(x0, yy - 6, x1 - x0, rh, 16, fill=c["card2"])
        cx = x1
        for j, (val, w) in enumerate(zip(row, widths)):
            conf = "ok" if rnd.random() > 0.22 else "warn"
            if conf == "warn":
                tw = font(10.5, "r").getlength(shape(val)) + 26
                s.rrect(cx - w / 2 - tw / 2, yy + 12, tw, 68, 16, fill=c["warn_c"])
            s.d.text((cx - w / 2, yy + 46), shape(val),
                     font=font(10 if j else 10, "m" if j == 0 else "r"),
                     fill=c["ink"] if conf == "ok" else c["warn"], anchor="mm")
            cx -= w
        s.divider(x0, yy + rh - 8, x1 - x0)
        yy += rh
        i += 1
    # row focus
    s.rrect(x0 - 4, hy + 74 + 132 * 2 - 6, x1 - x0 + 8, 132, 16, outline=c["prim"], width=4)
    # beyond the visible window: a count, not a dead white area
    strip_y = content_bottom() - 104
    s.rrect(24, strip_y, W - 48, 96, 30, fill=c["prim_c2"])
    s.icon("chevron_down", W - 50, strip_y + 48, 20, c["prim"])
    s.chip(230, strip_y + 20, "۹ خانهٔ احتمالی", 9.5, "m", c["warn"], c["warn_c"], padx=10, pady=4)
    s.text(W - 84, strip_y + 22, "۳۱ ردیف دیگر — پایین بکشید", 11, "m", c["prim_d"], max_w=W - 300)
    viewer_nav(s, 0)
    return s


# --------------------------------------------------------- 10 viewer image
def s10_viewer_image():
    s = Screen(dark=True); c = s.c
    s.status_bar(dark_icons="#FFFFFF")
    tx = W - 96
    s.text(tx, 96, "تصویر صفحه", 15.5, "b", "#FFFFFF", max_w=tx - 150)
    s.text(tx, 96 + 15.5 * S * 1.4, "صفحهٔ ۱ از ۲ • بزرگ‌نمایی ۱۲۰٪", 10.5, "r", "#A9BAB4")
    s.icon("arrow_back_rtl", W - 52, 116, 22, "#FFFFFF")
    s.icon("more_vert", 44, 116, 21, "#FFFFFF")
    s.icon("search", 100, 116, 21, "#FFFFFF")
    y = 200
    s.rrect(W - 24 - 254, y, 254, 64, 20, fill="#1A201F")
    for i, lab in enumerate(["اصلی", "پردازش‌شده"]):
        cx = W - 24 - 63 - i * 128
        if i == 1:
            s.rrect(cx - 60, y + 8, 120, 48, 16, fill=c["prim"])
            s.d.text((cx, y + 32), shape(lab), font=font(10, "s"), fill="#04231C", anchor="mm")
        else:
            s.d.text((cx, y + 32), shape(lab), font=font(10), fill="#A9BAB4", anchor="mm")
    py, ph = 300, 1450
    bmp = C.page_bitmap(int(W - 120), int(ph), seed=7)
    C.paste_page(s, bmp, 60, py)
    # zoom HUD
    s.rrect(W / 2 - 130, H - 320, 260, 66, 22, fill="#1A201F")
    s.icon("search", W / 2 + 96, H - 287, 18, c["prim"])
    s.d.text((W / 2 + 10, H - 287), shape("۱۲۰٪"), font=font(10.5, "m"), fill="#C6D6D1", anchor="mm")
    s.icon("refresh", W / 2 - 96, H - 287, 18, "#A9BAB4")
    # tabs
    h, m = 112, 22
    yy = H - h - m
    s.shadow(22, yy, W - 44, h, 34, alpha=40, dy=10, blur=26)
    s.rrect(22, yy, W - 44, h, 34, fill="#18211F")
    tw = (W - 44) / 4
    for i, (lab, ic) in enumerate(NAV_VIEW):
        cx = W - 22 - tw * (i + 0.5)
        if i == 1:
            s.rrect(cx - 52, yy + 10, 104, 52, 20, fill="#D7F87A")
            s.icon(ic, cx, yy + 36, 22, "#0B2A22")
            s.d.text((cx, yy + 82), shape(lab), font=font(10, "s"), fill="#D7F87A", anchor="mm")
        else:
            s.icon(ic, cx, yy + 36, 22, "#7F928C")
            s.d.text((cx, yy + 82), shape(lab), font=font(10), fill="#7F928C", anchor="mm")
    return s


# ---------------------------------------------------- 11 viewer confidence
def s11_viewer_conf():
    s = viewer_frame(); c = s.c
    y = 206
    s.card(24, y, W - 48, 196, 24)
    s.icon("check_circle", W - 52, y + 62, 30, c["ok"])
    s.text(W - 96, y + 34, "۹۶٪ اطمینان کلی", 18, "b", c["ink"])
    s.text(W - 96, y + 100, "۴۱۷ خانه خوانده شد • ۹ خانه نیازمند بازبینی", 10.5, "r", c["ink2"], max_w=W - 150)
    C.bar(s, W - 96 - 300, y + 140, 300, 0.96, h=12, col=c["ok"])
    s.d.text((W - 96 - 300 - 14, y + 146), shape("۹۶"), font=font(9, "s"), fill=c["ink3"], anchor="rm")
    y += 216
    # legend
    for lab, fg, bg in [("مطمئن", c["ok"], c["ok_c"]), ("اصلاح‌شده", c["blue"], c["blue_c"]),
                        ("احتمالی", c["warn"], c["warn_c"]), ("خالی", c["ink3"], c["card2"])]:
        pass
    x = W - 24
    for lab, fg, bg in [("مطمئن", c["ok"], c["ok_c"]), ("اصلاح‌شده", c["blue"], c["blue_c"]),
                        ("احتمالی", c["warn"], c["warn_c"]), ("خالی", c["ink3"], c["card2"])]:
        w, h = s.chip(x, y, lab, 10, "m", fg, bg, padx=11, pady=5)
        x -= w + 8
    y += 54
    # per-column bars
    s.card(24, y, W - 48, 1080, 26)
    cols = [("شماره ردیف", 0.99, "۱۳۸/۱۳۸"), ("نام و نام خانوادگی", 0.93, "۱۲۸/۱۳۸"),
            ("مقصد", 0.88, "۱۲۱/۱۳۸"), ("مبدأ", 0.91, "۱۲۵/۱۳۸"), ("ساعت ورود", 0.97, "۱۳۴/۱۳۸"),
            ("تعداد", 0.94, "۱۳۰/۱۳۸"), ("مبلغ", 0.86, "۱۱۹/۱۳۸")]
    yy = y + 26
    for name, pct, detail in cols:
        col = c["ok"] if pct >= 0.92 else (c["warn"] if pct >= 0.85 else c["bad"])
        s.text(W - 48, yy, name, 12, "s")
        s.d.text((48, yy + 18), shape(detail), font=font(10), fill=c["ink3"], anchor="rm")
        C.bar(s, W - 48 - 460, yy + 22, 460, pct, h=12, col=col)
        s.d.text((W - 48 - 460 - 14, yy + 28), shape("%d٪" % round(pct * 100)), font=font(9.5, "m"), fill=c["ink2"], anchor="rm")
        yy += 128
        s.divider(30, yy - 34, W - 60)
    viewer_nav(s, 2)
    return s


# -------------------------------------------------------- 12 viewer export
def s12_viewer_export():
    s = viewer_frame(); c = s.c
    y = 208
    s.text(W - 28, y, "خروجی همین صفحه", 15.5, "b")
    s.text(W - 28, y + 44, "هر سه قالب از همین داده ساخته می‌شود", 10.5, "r", c["ink2"])
    y += 96
    opts = [("XLSX", "اکسل با سرستون و اعداد فارسی", "table", c["prim"], c["prim_c"]),
            ("CSV", "متن ساده برای هر ابزار", "list", c["blue"], c["blue_c"]),
            ("PDF", "چاپ‌شدنی، با تصویر صفحه", "pdf", c["bad"], c["bad_c"])]
    for name, sub, ic, fg, bg in opts:
        s.card(24, y, W - 48, 148, 24)
        s.rrect(W - 24 - 18 - 68, y + 40, 68, 68, 22, fill=bg)
        s.icon(ic, W - 24 - 18 - 34, y + 74, 26, fg)
        s.text(W - 24 - 18 - 68 - 22, y + 30, name, 14.5, "b", c["ink"])
        s.text(W - 24 - 18 - 68 - 22, y + 84, sub, 10.5, "r", c["ink2"], max_w=W - 230)
        s.icon("chevron_left", 44, y + 74, 18, c["ink3"])
        y += 162
    # page range
    s.card(24, y, W - 48, 180, 24)
    s.text(W - 46, y + 22, "دامنهٔ خروجی", 12.5, "s")
    xc = W - 46
    for lab, act in [("هر دو صفحه", True), ("همین صفحه", False), ("صفحه‌های انتخابی", False)]:
        w, h = s.chip(xc, y + 60, lab, 10, "m", "#FFFFFF" if act else c["ink2"],
                      c["prim"] if act else c["card2"], padx=12, pady=5)
        xc -= w + 8
    s.text(W - 46, y + 122, "۹ خانهٔ احتمالی با رنگ کهربایی علامت‌گذاری می‌شوند", 10, "r", c["ink2"], max_w=W - 90)
    y += 200
    s.pill(28, y, W - 56, 96, "ساخت فایل XLSX", 15, "s", c["card"], c["prim"], ir=28, icon="download")
    # recent exports
    y += 120
    y = section(s, "خروجی‌های اخیر", y)
    for name, meta, ic in [("form-bime-1404-12-24.xlsx", "۲۴ آذر • ۱۸۴ کیلوبایت", "table"),
                           ("form-bime-1404-12-24.pdf", "۲۴ آذر • ۱٫۲ مگابایت", "pdf")]:
        s.rrect(24, y, W - 48, 96, 20, fill=c["card"])
        s.icon(ic, W - 46, y + 48, 20, c["ink3"])
        s.text(W - 76, y + 26, name, 11, "r", c["ink"], max_w=W - 150)
        s.text(W - 76, y + 62, meta, 9.5, "r", c["ink3"])
        s.icon("share", 44, y + 48, 18, c["prim"])
        y += 112
    viewer_nav(s, 3)
    return s


# ------------------------------------------------------- 13 cell labelling
def s13_labeling():
    s = Screen(); c = s.c
    s.status_bar()
    s.text(W - 96, 92, "برچسب‌گذاری خانه", 16, "b", max_w=W - 260)
    s.text(W - 96, 92 + 16 * S * 1.4, "ردیف ۳ • ستون «مبلغ» • نمونهٔ ۰۱۲۴۷", 10.5, "r", c["ink2"])
    s.icon("arrow_back_rtl", W - 52, 112, 22, c["ink"])
    s.icon("check", 44, 112, 22, c["prim"], sw=2.6)
    # image with boxes
    py, ph = 200, 900
    bmp = C.page_bitmap(int(W - 72), int(ph), seed=12)
    C.paste_page(s, bmp, 36, py)
    quad = [(36, py), (W - 36, py), (W - 36, py + ph), (36, py + ph)]
    C.draw_boxes(s, quad, rows=9, cols=5, color="#3FC3A8", width=2)
    # selected cell
    sx, sy, sw, sh = W - 36 - 190, py + 300, 190, 96
    s.rrect(sx, sy, sw, sh, 6, fill="#CFF06B55", outline=c["lime"], width=5)
    s.chip(sx + sw, sy - 44, "۱۲۵۰", 9.5, "b", "#0B2A22", c["lime"], padx=10, pady=4)
    # toolbar over image
    s.rrect(36, py + ph - 116, W - 72, 100, 24, fill="#0E1B17E6")
    for i, (lab, ic) in enumerate([("جابه‌جایی", "flip"), ("اندازه", "crop"), ("افزودن", "plus"),
                                   ("حذف", "trash"), ("بزرگ‌نمایی", "search")]):
        cx = W - 36 - 84 - i * 178
        s.icon(ic, cx, py + ph - 82, 20, "#EAF6F2")
        s.d.text((cx, py + ph - 42), shape(lab), font=font(8.5), fill="#A9BAB4", anchor="mm")
    # sheet
    sy2 = 1160
    sheet(s, sy2)
    yy = sy2 + 70
    s.text(W - 28, yy, "چه چیزی در این خانه است؟", 14, "b")
    yy += 52
    types = [("متن فارسی", "tag"), ("متن انگلیسی", "tag"), ("عدد", "table"), ("ارقام فارسی", "table"),
             ("ارقام عربی", "table"), ("ارقام انگلیسی", "table"), ("تاریخ", "clock"), ("ساعت", "clock"),
             ("مبلغ", "tag"), ("شناسه/کد", "tag"), ("سایر", "more_vert")]
    x = W - 28
    row_y = yy
    for lab, ic in types:
        sel = lab == "مبلغ"
        w, h = s.chip(x, row_y, lab, 10.5, "s" if sel else "m",
                      "#FFFFFF" if sel else c["ink2"], c["prim"] if sel else c["card2"], padx=11, pady=6)
        if (x - w) < 28:
            row_y += 78
            x = W - 28
            w, h = s.chip(x, row_y, lab, 10.5, "s" if sel else "m",
                          "#FFFFFF" if sel else c["ink2"], c["prim"] if sel else c["card2"], padx=11, pady=6)
        x -= w + 8
    row_y += 86
    # ground truth field
    C.field(s, 28, row_y, W - 56, 104, label="مقدار درست (Ground truth)", value="۱۲۵۰", focus=True)
    s.icon("pencil", 62, row_y + 66, 18, c["ink3"])
    row_y += 118
    s.text(W - 28, row_y, "۱۲۵۰ ← «۱۲۵۰» با ارقام فارسی؛ ممیز و جداکننده پاک شد", 9.5, "r", c["ink3"], max_w=W - 60)
    row_y += 44
    s.pill(28, row_y, 430, 92, "ذخیره و خانهٔ بعد", 13.5, "s", c["card"], c["prim"], ir=26, icon="check")
    s.pill(W - 28 - 230, row_y, 230, 92, "رد کردن", 13, "s", c["ink2"], c["card2"], ir=26)
    row_y += 118
    # session progress + jump controls: the workspace has to show how far it is
    s.rrect(28, row_y, W - 56, 148, 22, fill=c["card2"])
    s.text(W - 50, row_y + 16, "پیشرفت این نشست", 11.5, "s")
    s.d.text((50, row_y + 24), shape("۱۸ از ۴۵"), font=font(10.5, "m"), fill=c["ink2"], anchor="lm")
    C.bar(s, 50, row_y + 66, W - 100, 18 / 45, h=12)
    s.d.text((W / 2, row_y + 112), shape("۱۸ خانه برچسب دارد • ۱۴ خانه با اطمینان پایین"),
             font=font(9.5), fill=c["ink3"], anchor="mm")
    # how to edit a box by hand
    row_y += 168
    s.rrect(28, row_y, W - 56, 92, 20, fill=c["card"], outline=c["line"])
    s.icon("info", W - 54, row_y + 46, 18, c["prim"])
    s.text(W - 84, row_y + 22, "برای تغییر کادر، گوشهٔ آن را بکشید؛ برای ادغام، خانهٔ کنار را نگه دارید", 9.5, "r", c["ink2"], max_w=W - 170)
    return s


# ------------------------------------------------------ 14 bbox editing
def s14_bbox_edit():
    s = Screen(dark=True); c = s.c
    s.status_bar(dark_icons="#FFFFFF")
    s.text(W - 96, 92, "ویرایش کادرها", 16, "b", "#FFFFFF", max_w=W - 300)
    s.text(W - 96, 92 + 16 * S * 1.4, "خانهٔ ۱۸ از ۴۵ • ردیف ۳ ستون ۲", 10.5, "r", "#A9BAB4")
    s.icon("arrow_back_rtl", W - 52, 112, 22, "#FFFFFF")
    s.icon("check", 44, 112, 22, c["lime"], sw=2.6)
    # tools rail (right, vertical)
    ty = 210
    s.rrect(W - 96, ty, 72, 560, 24, fill="#1A201F")
    for i, ic in enumerate(["flip", "crop", "plus", "trash", "table", "search"]):
        cx, cy = W - 60, ty + 50 + i * 92
        if i == 1:
            s.rrect(cx - 30, cy - 30, 60, 60, 18, fill=c["prim"])
            s.icon(ic, cx, cy, 20, "#04231C")
        else:
            s.icon(ic, cx, cy, 20, "#C6D6D1")
    # page
    py, ph = 210, 1180
    bmp = C.page_bitmap(int(W - 240), int(ph), seed=15)
    C.paste_page(s, bmp, 60, py)
    quad = [(60, py), (60 + W - 240, py), (60 + W - 240, py + ph), (60, py + ph)]
    C.draw_boxes(s, quad, rows=7, cols=4, color="#3FC3A8", width=2)
    # active cell with handles
    ax, ay, aw, ah = 60 + 40, py + 420, 300, 150
    s.rrect(ax, ay, aw, ah, 4, fill="#D7F87A22", outline=c["lime"], width=5)
    for hx, hy in [(ax, ay), (ax + aw, ay), (ax, ay + ah), (ax + aw, ay + ah)]:
        s.d.ellipse([hx - 22, hy - 22, hx + 22, hy + 22], fill=c["lime"])
        s.d.ellipse([hx - 8, hy - 8, hx + 8, hy + 8], fill="#0B2A22")
    s.chip(ax + aw, ay - 52, "۵۲۴ × ۱۳۸", 9, "m", "#0B2A22", c["lime"], padx=10, pady=4)
    # merge hint
    s.chip(ax + aw - 8, ay + ah + 22, "برای ادغام، خانهٔ کنار را نگه دارید", 8.5, "r", "#C6D6D1", "#1A201F", padx=10, pady=4)
    # bottom tool row
    by = py + ph + 30
    s.rrect(24, by, W - 48, 120, 26, fill="#1A201F")
    labels = [("خانهٔ قبل", "chevron_right"), ("خانهٔ بعد", "chevron_left"), ("تقسیم", "table"), ("ادغام", "grid")]
    for i, (lab, ic) in enumerate(labels):
        cx = W - 24 - (W - 48) / 8 - i * (W - 48) / 4
        s.icon(ic, cx, by + 40, 20, "#C6D6D1")
        s.d.text((cx, by + 84), shape(lab), font=font(9), fill="#8FA29C", anchor="mm")
    s.rrect(24, by + 140, W - 48, 8, 4, fill="#2B3835")
    s.rrect(24, by + 140, (W - 48) * 0.4, 8, 4, fill=c["prim"])
    s.d.text((W - 28, by + 176), shape("۴۰٪ کادرها بررسی شد"), font=font(9.5), fill="#8FA29C", anchor="rm")
    return s
