# -*- coding: utf-8 -*-
import sys
sys.path.insert(0, str(__import__("pathlib").Path(__file__).resolve().parent))
sys.path.insert(0, str(__import__("pathlib").Path(__file__).resolve().parent))
from base4 import *          # noqa
from kit import Screen, W, H, S, font, shape
import comp as C
from PIL import Image, ImageDraw


# ------------------------------------------------------------------ 01 home
def s01_home():
    s = Screen(); c = s.c
    s.status_bar()
    # header
    s.text(W - 28, 92, "فرم‌خوان آتیه", 21, "b")
    s.text(W - 28, 164, "سلام حسن، امروز ۲۴ آذر", 11.5, "r", c["ink2"])
    s.chip(28 + 168, 108, "آفلاین", 11, "m", c["prim_d"], c["prim_c"], padx=12, pady=7, icon="wifi_off", isize=13)
    # hero
    hy, hh = 252, 372
    s.gradient_card(24, hy, W - 48, hh, 30, "#0E8168", "#053A30", angle=32)
    s.icon("scan", W - 74, hy + 62, 30, "#CFEFE4", sw=1.9)
    s.text(W - 56, hy + 108, "فرم امروز را اسکن کنید", 19, "b", "#FFFFFF", max_w=W - 130)
    s.text(W - 56, hy + 190, "دوربین، گالری یا PDF — بدون رفتن به صفحهٔ واسط", 11.5, "r", "#BFE3D8", max_w=W - 120)
    # three direct actions
    by = hy + hh - 132
    s.pill(W - 56 - 300, by, 300, 84, "دوربین", 14.5, "s", c["card"], c["lime"], icon="camera", ir=26)
    s.pill(W - 56 - 300 - 12 - 250, by, 250, 84, "گالری", 14, "s", c["card"], "#FFFFFF26", icon="image", ir=26)
    s.pill(W - 56 - 300 - 12 - 250 - 12 - 170, by, 170, 84, "PDF", 14, "s", "#EAF6F2", "#FFFFFF1A", icon="pdf", ir=26)

    y = hy + hh + 26
    # resume
    s.card(24, y, W - 48, 128, 24)
    s.rrect(W - 24 - 16 - 72, y + 24, 72, 72, 22, fill=c["warn_c"])
    s.icon("refresh", W - 24 - 16 - 36, y + 60, 24, c["warn"])
    s.text(W - 24 - 20 - 96, y + 24, "ادامهٔ کار نیمه‌تمام", 13.5, "s")
    s.text(W - 24 - 20 - 96, y + 74, "فرم بیمهٔ درمان • ۱۲ خانه مانده", 11, "r", c["ink2"])
    s.icon("chevron_left", 44, y + 64, 18, c["ink3"])
    y += 150
    # stats
    stats = [("۲۸", "فرم ذخیره‌شده", c["prim"]), ("۹۶٪", "میانگین اطمینان", c["ok"]), ("۳", "نیازمند بررسی", c["warn"])]
    cw = (W - 48 - 24) / 3
    for i, (v, lab, col) in enumerate(stats):
        x = W - 24 - cw * (i + 1) - 12 * i
        s.card(x, y, cw, 118, 22, sh=False, fill=c["card"])
        s.text(x + cw - 18, y + 20, v, 18, "b", col)
        s.text(x + cw - 18, y + 66, lab, 10, "r", c["ink2"], max_w=cw - 30)
    y += 142
    # recent
    y = section(s, "آخرین اسکن‌ها", y, action="همه", count="۲۸")
    rows = [(3, "فرم بیمهٔ درمان", "۲۴ آذر • ۱۲:۳۰ • ۱ صفحه • ۳۸ ردیف", [("تأیید شده", c["ok"], c["ok_c"]), ("۹۶٪", c["ink2"], c["card2"])]),
            (7, "اظهارنامهٔ مالیاتی", "۲۱ آذر • ۰۹:۱۲ • ۲ صفحه • ۲۲ ردیف", [("نیازمند بررسی", c["warn"], c["warn_c"]), ("۸۸٪", c["ink2"], c["card2"])]),
            (11, "فرم کارگزینی", "۱۹ آذر • ۱۷:۴۵ • ۱ صفحه • ۳۹ ردیف", [("تأیید شده", c["ok"], c["ok_c"]), ("۹۱٪", c["ink2"], c["card2"])])]
    for seed, t, meta, chips in rows:
        s.card(24, y, W - 48, 184, 24)
        C.scan_page(s, W - 24 - 18 - 96, y + 22, 96, 140, seed=seed, shadow=False)
        s.text(W - 24 - 18 - 96 - 22, y + 24, t, 14, "s", max_w=W - 220)
        s.text(W - 24 - 18 - 96 - 22, y + 80, meta, 10.5, "r", c["ink2"], max_w=W - 220)
        C.chips_row(s, W - 24 - 18 - 96 - 22, y + 130, chips)
        y += 196
    # closing note keeps the scroll honest: content continues past the fold
    y += 4
    s.card(24, y, W - 48, 116, 22, sh=False, fill=c["prim_c2"])
    s.icon("wifi_off", W - 46, y + 58, 22, c["prim"])
    s.text(W - 80, y + 22, "همه‌چیز روی همین گوشی پردازش می‌شود", 11.5, "m", c["prim_d"], max_w=W - 150)
    s.text(W - 80, y + 62, "مدل ارقام v3.2 • ۲ روز پیش به‌روز شد", 10, "r", c["ink2"], max_w=W - 150)
    # shortcuts: the other two destinations a user needs from home
    y += 132
    tw2 = (W - 48 - 14) / 2
    for i, (ic, t, sub) in enumerate([("cap", "آموزش و برچسب‌گذاری", "ساخت داده از فرم"),
                                     ("sliders", "گزارش‌های فنی", "پردازش، مدل، خطا")]):
        x = W - 24 - tw2 - i * (tw2 + 14)
        s.card(x, y, tw2, 168, 22)
        s.rrect(x + tw2 - 18 - 52, y + 18, 52, 52, 17, fill=c["prim_c2"])
        s.icon(ic, x + tw2 - 18 - 26, y + 44, 21, c["prim"])
        s.text(x + tw2 - 18, y + 84, t, 11, "s", max_w=tw2 - 40)
        s.text(x + tw2 - 18, y + 124, sub, 9.5, "r", c["ink2"], max_w=tw2 - 40)
    nav(s, 0)
    return s


# ------------------------------------------------------------ 02 last scans
def s02_scans_list():
    s = Screen(); c = s.c
    s.status_bar()
    y = topbar(s, "آخرین اسکن‌ها", "۲۸ فرم • ۳ نیازمند بررسی", back=False, actions=[("search",), ("sort",)]) + 18
    y = seg(s, y, ["جدیدترین", "قدیمی‌ترین"], active=0)
    y += 18
    s.icon("list", 44, y + 4, 18, c["prim"])
    s.icon("grid", 96, y + 4, 18, c["ink3"])
    s.chip(W - 28, y - 12, "همه", 10.5, "m", c["prim_d"], c["prim_c"], padx=12, pady=5)
    y += 40
    rows = [
        (3, "فرم بیمهٔ درمان — تکمیلی", "۲۴ آذر ۱۴۰۴ • ۱۲:۳۰", "۱ صفحه • ۳۸ ردیف • ۹۶٪", [("تأیید شده", c["ok"], c["ok_c"]), ("XLSX", c["prim"], c["prim_c"])]),
        (7, "اظهارنامهٔ مالیاتی — دورهٔ دوم", "۲۱ آذر ۱۴۰۴ • ۰۹:۱۲", "۲ صفحه • ۲۲ ردیف • ۸۸٪", [("نیازمند بررسی", c["warn"], c["warn_c"]), ("۱۲ خانه", c["warn"], c["warn_c"])]),
        (11, "فرم اداری ۲ — کارگزینی", "۱۹ آذر ۱۴۰۴ • ۱۷:۴۵", "۱ صفحه • ۳۹ ردیف • ۹۱٪", [("تأیید شده", c["ok"], c["ok_c"]), ("PDF", c["bad"], c["bad_c"])]),
        (5, "فرم پذیرش — نسخهٔ چاپی", "۱۸ آذر ۱۴۰۴ • ۱۱:۰۵", "۱ صفحه • موتور در دسترس نبود", [("خطا", c["bad"], c["bad_c"])]),
        (9, "اظهارنامهٔ گمرکی — صادرات", "۱۷ آذر ۱۴۰۴ • ۰۸:۴۰", "۲ صفحه • ۴۰ ردیف • ۹۳٪", [("تأیید شده", c["ok"], c["ok_c"])]),
        (6, "فرم مرخصی — نیمهٔ دوم", "۱۶ آذر ۱۴۰۴ • ۱۴:۲۲", "۱ صفحه • ۳۷ ردیف • ۸۵٪", [("نیازمند بررسی", c["warn"], c["warn_c"])]),
        (12, "فاکتور خرید — شعبهٔ مرکزی", "۱۵ آذر ۱۴۰۴ • ۱۰:۰۳", "۱ صفحه • ۳۹ ردیف • ۹۷٪", [("تأیید شده", c["ok"], c["ok_c"])]),
    ]
    for seed, t, date, meta, chips in rows:
        s.card(24, y, W - 48, 210, 24)
        C.scan_page(s, W - 24 - 18 - 104, y + 22, 104, 140, seed=seed, shadow=False)
        s.text(W - 24 - 18 - 104 - 24, y + 20, t, 13.5, "s", max_w=W - 250)   # ellipsis-safe
        s.d.text((46, y + 40), shape("⋮"), font=font(17, "b"), fill=c["ink3"], anchor="mm")
        s.text(W - 24 - 18 - 104 - 24, y + 66, date, 10.5, "r", c["ink2"])
        s.text(W - 24 - 18 - 104 - 24, y + 100, meta, 10.5, "r", c["ink2"], max_w=W - 250)
        C.chips_row(s, W - 24 - 18 - 104 - 24, y + 150, chips)
        y += 222
    s.d.text((W / 2, min(y + 14, content_bottom() - 6)), shape("پایان فهرست • ۲۸ مورد"), font=font(10.5), fill=c["ink3"], anchor="mm")
    nav(s, 1)
    return s


# ------------------------------------------------------------ 03 grid mode
def s03_scans_grid():
    s = Screen(); c = s.c
    s.status_bar()
    y = topbar(s, "آخرین اسکن‌ها", "۲۸ فرم • نمای شبکه‌ای", back=False, actions=[("search",), ("sort",)]) + 18
    y = seg(s, y, ["جدیدترین", "قدیمی‌ترین"], active=0)
    y += 18
    s.icon("list", 44, y + 4, 18, c["ink3"])
    s.icon("grid", 96, y + 4, 18, c["prim"])
    s.chip(W - 28, y - 12, "همه", 10.5, "m", c["prim_d"], c["prim_c"], padx=12, pady=5)
    y += 44
    items = [(3, "بیمهٔ درمان", "۱ صفحه • ۹۶٪", c["ok"], c["ok_c"], "تأیید شده"),
             (7, "اظهارنامه", "۲ صفحه • ۸۸٪", c["warn"], c["warn_c"], "بررسی"),
             (11, "کارگزینی", "۱ صفحه • ۹۱٪", c["ok"], c["ok_c"], "تأیید شده"),
             (5, "پذیرش", "خطا", c["bad"], c["bad_c"], "خطا"),
             (9, "گمرکی", "۲ صفحه • ۹۳٪", c["ok"], c["ok_c"], "تأیید شده"),
             (6, "مرخصی", "۱ صفحه • ۸۵٪", c["warn"], c["warn_c"], "بررسی")]
    tw = (W - 48 - 18) / 2
    for i, (seed, t, meta, fg, bg, lab) in enumerate(items):
        col, row = i % 2, i // 2
        x = W - 24 - tw - col * (tw + 18)
        yy = y + row * 372
        s.card(x, yy, tw, 348, 24)
        C.scan_page(s, x + 18, yy + 18, tw - 36, 214, seed=seed, shadow=False)
        s.text(x + tw - 18, yy + 246, t, 13, "s", max_w=tw - 36)
        s.text(x + tw - 18, yy + 292, meta, 10.5, "r", c["ink2"])
        s.chip(x + tw - 18, yy + 306, lab, 9.5, "m", fg, bg, padx=10, pady=4)
        s.icon("more_vert" if False else "chevron_left", x + 26, yy + 316, 16, c["ink3"])
    nav(s, 1)
    return s


# ------------------------------------------------------- 04 gallery picker
def s04_gallery_picker():
    s = Screen(); c = s.c
    # dimmed backdrop standing in for the app behind the system picker
    s.gradient_card(0, 0, W, H, 0, "#0E1412", "#0E1412")
    s.text(W - 28, 130, "فرم‌خوان آتیه", 19, "b", "#5C6B66")
    y = 300
    sh = 2040
    s.shadow(0, y, W, sh, 34, alpha=40, dy=-8, blur=26)
    s.rrect(0, y, W, sh + 40, 34, fill=c["card"])
    s.rrect(W / 2 - 40, y + 14, 80, 9, 5, fill=c["line"])
    s.text(W - 28, y + 46, "انتخاب تصویر", 17, "b")
    s.icon("x", 44, y + 56, 20, c["ink2"])
    s.text(W - 28, y + 118, "مستقیماً از انتخاب‌گر عکس اندروید — بدون صفحهٔ واسط", 11, "r", c["ink2"])
    # albums
    yy = y + 176
    x = W - 28
    for lab, act in [("همه", True), ("دوربین", False), ("دانلودها", False), ("گالری فرم‌ها", False)]:
        w, h = s.chip(x, yy, lab, 10.5, "s" if act else "m", "#FFFFFF" if act else c["ink2"],
                      c["prim"] if act else c["card2"], padx=12, pady=6)
        x -= w + 10
    # photo grid 3 x 5
    gy = yy + 78
    tw = (W - 56 - 12) / 3
    picks = [3, 7, 11, 5, 9, 6, 12, 4, 8, 2, 6, 10]
    for i in range(12):
        col, row = i % 3, i // 3
        x = W - 28 - tw - col * (tw + 6)
        yy2 = gy + row * (tw + 6)
        C.scan_page(s, x, yy2, tw, tw, seed=picks[i], shadow=False, header=False)
        if i in (1, 4):
            n = 1 if i == 1 else 2
            s.rrect(x, yy2, tw, tw, 6, fill="#0E1B1799")
            s.d.ellipse([x + 8, yy2 + 8, x + 8 + 40, yy2 + 8 + 40], fill=c["prim"])
            s.d.text((x + 28, yy2 + 28), shape("۱۲۳۴"[n - 1]), font=font(11, "b"), fill="#FFFFFF", anchor="mm")
    # bottom bar
    bb = y + sh - 150
    s.rrect(0, bb - 24, W, 174, 0, fill=c["card"])
    s.divider(28, bb - 24, W - 68)
    s.pill(28, bb + 18, 300, 84, "افزودن ۲ تصویر", 13.5, "s", c["card"], c["prim"], ir=26, icon="check")
    s.text(W - 28, bb + 28, "انتخاب چندتایی", 12.5, "s")
    s.text(W - 28, bb + 66, "هر تصویر یک صفحه از فرم می‌شود", 10.5, "r", c["ink2"])
    return s


# ---------------------------------------------------------- 05 pdf picker
def s05_pdf_picker():
    s = Screen(); c = s.c
    s.gradient_card(0, 0, W, H, 0, "#0E1412", "#0E1412")
    y = 300
    sh = 2040
    s.shadow(0, y, W, sh, 34, alpha=40, dy=-8, blur=26)
    s.rrect(0, y, W, sh + 40, 34, fill=c["card"])
    s.rrect(W / 2 - 40, y + 14, 80, 9, 5, fill=c["line"])
    s.text(W - 28, y + 46, "باز کردن فایل PDF", 17, "b")
    s.icon("x", 44, y + 56, 20, c["ink2"])
    s.text(W - 28, y + 118, "Storage Access Framework • چند فایل مجاز است", 11, "r", c["ink2"])
    yy = y + 176
    s.rrect(28, yy, W - 56, 84, 24, fill=c["card2"])
    s.icon("search", 74, yy + 42, 20, c["ink3"])
    s.text(W - 70, yy + 20, "جست‌وجوی فایل", 12, "r", c["ink3"])
    files = [("اظهارنامهٔ مالیاتی ۱۴۰۴.pdf", "۲٫۴ مگابایت • ۲۱ آذر", "۵ صفحه", 1),
             ("فرم بیمهٔ درمان — اسکن.pdf", "۱٫۱ مگابایت • ۲۰ آذر", "۲ صفحه", 2),
             ("گزارش کارکرد آذر.pdf", "۸۷۶ کیلوبایت • ۱۸ آذر", "۱ صفحه", 0),
             ("کارگزینی — نسخهٔ نهایی.pdf", "۳٫۲ مگابایت • ۱۵ آذر", "۱۲ صفحه", 0)]
    yy += 108
    for name, size, pages, sel in files:
        s.rrect(24, yy, W - 48, 176, 24, fill=c["card"], outline=c["prim"] if sel else c["line"], width=3 if sel else 2)
        s.rrect(W - 24 - 18 - 76, yy + 24, 76, 96, 20, fill=c["bad_c"])
        s.icon("pdf", W - 24 - 56, yy + 72, 30, c["bad"])
        s.text(W - 24 - 18 - 76 - 22, yy + 22, name, 13, "s", max_w=W - 200)
        s.text(W - 24 - 18 - 76 - 22, yy + 74, size, 10.5, "r", c["ink2"])
        s.chip(W - 24 - 18 - 76 - 22, yy + 110, pages, 10, "m", c["prim_d"], c["prim_c"], padx=10, pady=4)
        if sel:
            s.d.ellipse([40, yy + 66, 40 + 48, yy + 66 + 48], fill=c["prim"])
            s.d.text((64, yy + 90), shape("۱۲۳۴"[sel - 1]), font=font(13, "b"), fill="#FFFFFF", anchor="mm")
        yy += 192
    bb = y + sh - 150
    s.rrect(0, bb - 24, W, 174, 0, fill=c["card"])
    s.divider(28, bb - 24, W - 68)
    s.pill(28, bb + 18, 330, 84, "باز کردن ۲ فایل", 13.5, "s", c["card"], c["prim"], ir=26, icon="check")
    s.text(W - 28, bb + 28, "PDF چند صفحه‌ای", 12.5, "s")
    s.text(W - 28, bb + 66, "صفحه‌ها را در گام بعد انتخاب می‌کنید", 10.5, "r", c["ink2"])
    return s


# ----------------------------------------------------------- 06 pdf pages
def s06_pdf_pages():
    s = Screen(); c = s.c
    s.status_bar()
    y = topbar(s, "انتخاب صفحه‌ها", "اظهارنامهٔ مالیاتی ۱۴۰۴.pdf • ۵ صفحه") + 14
    s.card(24, y, W - 48, 96, 22, sh=False, fill=c["prim_c2"])
    s.icon("info", W - 46, y + 48, 20, c["prim"])
    s.text(W - 76, y + 26, "۳ صفحه انتخاب شده — صفحهٔ ۲ خالی است", 11.5, "m", c["prim_d"], max_w=W - 140)
    y += 116
    s.text(W - 28, y, "همه", 11.5, "s", c["prim"])
    s.text(W - 100, y, "هیچ", 11.5, "s", c["ink2"])
    y += 34
    tw = (W - 48 - 24) / 3
    for i in range(5):
        col, row = i % 3, i // 3
        x = W - 24 - tw - col * (tw + 12)
        yy = y + row * (tw * 1.36 + 24)
        C.scan_page(s, x, yy, tw, tw * 1.28, seed=(i * 3 + 1), shadow=False)
        on = i in (0, 2, 3)
        s.rrect(x, yy, tw, tw * 1.28, 6, fill=None if on else "#F4F1EA99")
        s.d.text((x + tw / 2, yy + tw * 1.28 + 26), shape("صفحهٔ %d" % (i + 1)), font=font(10.5), fill=c["ink2"], anchor="mm")
        if on:
            s.d.ellipse([x + tw - 46, yy + 8, x + tw - 8, yy + 46], fill=c["prim"])
            s.icon("check", x + tw - 27, yy + 27, 18, "#FFFFFF", sw=3)
        elif i == 1:
            s.chip(x + tw - 10, yy + tw * 1.28 - 40, "خالی", 9, "m", c["ink3"], c["card2"], padx=9, pady=3)
    y += (tw * 1.36 + 24) * 2 + 6
    s.card(24, y, W - 48, 150, 22, sh=False, fill=c["card"])
    s.text(W - 46, y + 20, "صفحه‌های انتخاب‌شده", 12, "s")
    s.text(W - 46, y + 62, "۱، ۳ و ۴ • ترتیب پردازش از راست به چپ", 10.5, "r", c["ink2"], max_w=W - 120)
    s.chip(W - 46, y + 92, "۳ صفحه", 10, "m", c["prim_d"], c["prim_c"], padx=10, pady=4)
    s.pill(28, content_bottom() - 96, W - 56, 92, "پردازش ۳ صفحه", 15, "s", c["card"], c["prim"], ir=28, icon="scan")
    return s


# ----------------------------------------------------------------- 07 crop
def s07_crop():
    s = Screen(dark=True); c = s.c
    s.status_bar(dark_icons="#FFFFFF")
    s.icon("arrow_back", 52, 140, 22, "#FFFFFF")
    s.text(W - 28, 118, "بررسی و برش", 17, "b", "#FFFFFF")
    s.text(W - 28, 176, "لبه‌ها را تنظیم کنید؛ تشخیص خودکار ۴ گوشه یافت", 10.5, "r", "#A9BAB4", max_w=W - 90)
    # page
    px, py, pw, ph = 96, 300, W - 192, 1180
    C.paste_page(s, C.page_bitmap(int(pw), int(ph), seed=7), px, py, rotate=-1.4)
    # corner handles + edges
    quad = [(px + 6, py + 10), (px + pw - 4, py + 2), (px + pw - 10, py + ph - 6), (px + 4, py + ph - 14)]
    s.d.polygon(quad, outline=c["prim"])
    for i, (x, y) in enumerate(quad):
        s.d.ellipse([x - 20, y - 20, x + 20, y + 20], fill=c["prim"])
        s.d.ellipse([x - 8, y - 8, x + 8, y + 8], fill="#FFFFFF")
        s.d.text((x, y - 40), shape("۱۲۳۴"[i]), font=font(10, "b"), fill=c["prim"], anchor="mm")
    # live pill
    s.rrect(W / 2 - 150, py + ph + 26, 300, 62, 24, fill="#123A33")
    s.icon("check_circle", W / 2 + 108, py + ph + 57, 18, c["ok"])
    s.d.text((W / 2 + 8, py + ph + 57), shape("کادر تشخیص داده شد"), font=font(11, "m"), fill="#DDF3EC", anchor="mm")
    # bottom bar
    by = H - 250
    s.rrect(0, by - 24, W, 274, 0, fill="#101715")
    tools = [("چرخش", "refresh"), ("تصحیح خودکار", "crop"), ("گالری", "image")]
    x = W - 40
    for lab, ic in tools:
        s.rrect(x - 132, by + 10, 132, 88, 22, fill="#1A201F")
        s.icon(ic, x - 66, by + 38, 22, c["prim"])
        s.d.text((x - 66, by + 76), shape(lab), font=font(9.5), fill="#C6D6D1", anchor="mm")
        x -= 144
    s.pill(24, by + 116, W - 48, 92, "پردازش این صفحه", 15, "s", c["lime"], "#0B2A22", ir=28, icon="check")
    return s


# ----------------------------------------------------------- 08 processing
def s08_processing():
    s = Screen(); c = s.c
    s.status_bar()
    s.text(W - 28, 96, "در حال پردازش", 20, "b")
    s.text(W - 28, 184, "فرم بیمهٔ درمان • صفحهٔ ۱ از ۱", 11.5, "r", c["ink2"])
    s.icon("x", 48, 122, 20, c["ink2"])
    # ring
    cxp, cyp, r = W / 2, 420, 122
    s.d.ellipse([cxp - r, cyp - r, cxp + r, cyp + r], fill=None, outline=c["line"], width=22)
    s.d.arc([cxp - r, cyp - r, cxp + r, cyp + r], -90, -90 + 360 * 0.64, fill=c["prim"], width=22)
    s.center_text(cxp, cyp - 28, "۶۴٪", 30, "b", c["ink"])
    s.d.text((cxp, cyp + 34), shape("۹ مرحله از ۱۱"), font=font(11.5), fill=c["ink2"], anchor="mm")
    s.d.text((cxp, cyp + 74), shape("≈ ۴ ثانیه"), font=font(10.5), fill=c["ink3"], anchor="mm")
    # stages
    y = 600
    stages = [("تشخیص سند", "done"), ("تصحیح پرسپکتیو", "done"), ("بهبود تصویر", "done"),
              ("حذف سایه", "done"), ("کاهش نویز", "done"), ("افزایش کنتراست", "done"),
              ("تشخیص جدول", "run"), ("سطوح و ستون‌ها", "run"), ("OCR فارسی", "wait"),
              ("تشخیص ارقام", "wait"), ("پیش‌نمایش نتیجه", "wait")]
    s.card(24, y, W - 48, 74, 22, sh=False, fill=c["card"])
    s.icon("info", W - 46, y + 37, 18, c["prim"])
    s.text(W - 74, y + 20, "پردازش خودکار روشن است — تنظیمات دستی نادیده گرفته می‌شود", 10.5, "m", c["prim_d"], max_w=W - 130)
    y += 92
    s.card(24, y, W - 48, 1188, 26)
    yy = y + 18
    for i, (name, st) in enumerate(stages):
        col = c["ok"] if st == "done" else (c["prim"] if st == "run" else c["ink3"])
        if st == "done":
            s.d.ellipse([W - 46 - 38, yy + 14, W - 46, yy + 52], fill=c["ok_c"])
            s.icon("check", W - 65, yy + 33, 17, c["ok"], sw=3)
        elif st == "run":
            s.d.ellipse([W - 54, yy + 22, W - 30, yy + 46], fill=None, outline=c["prim"], width=4)
            s.d.arc([W - 54, yy + 22, W - 30, yy + 46], -90, 120, fill=c["prim"], width=4)
        else:
            s.d.ellipse([W - 48, yy + 26, W - 36, yy + 38], fill=c["line"])
        s.text(W - 104, yy + 12, name, 12.5, "s" if st != "wait" else "r", c["ink"] if st != "wait" else c["ink3"])
        if st == "run":
            s.chip(W - 104 - font(12.5, "s").getlength(shape(name)) - 14, yy + 14, "در حال اجرا", 9, "m", c["prim_d"], c["prim_c"], padx=9, pady=3)
        yy += 107
        if i < len(stages) - 1:
            s.divider(28, yy - 18, W - 56)
    s.pill(28, content_bottom() - 92, W - 56, 88, "لغو پردازش", 14, "s", c["bad"], c["bad_c"], ir=26, icon="x")
    return s
