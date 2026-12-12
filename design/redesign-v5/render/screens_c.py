# -*- coding: utf-8 -*-
"""Training center, models, settings, reports, states, components, camera, dark."""
import sys
sys.path.insert(0, str(__import__("pathlib").Path(__file__).resolve().parent))
sys.path.insert(0, str(__import__("pathlib").Path(__file__).resolve().parent))
from base4 import *          # noqa
from kit import Screen, W, H, S, font, shape
import comp as C


# ---------------------------------------------------- 15 training center
def s15_training_home():
    s = Screen(); c = s.c
    s.status_bar()
    y = topbar(s, "آموزش و داده", "ساخت دادهٔ برچسب‌خورده از فرم‌ها", back=False, actions=[("plus",)]) + 16
    s.card(24, y, W - 48, 178, 26)
    s.gradient_card(24, y, W - 48, 178, 26, "#0E8168", "#053A30", angle=28)
    s.icon("cap", W - 60, y + 54, 28, "#CFEFE4")
    s.text(W - 100, y + 30, "پروژهٔ برچسب‌گذاری تازه", 15.5, "b", "#FFFFFF", max_w=W - 200)
    s.text(W - 100, y + 92, "یک تصویر انتخاب کنید؛ جدول و خانه‌ها خودکار پیدا می‌شوند", 10, "r", "#BFE3D8", max_w=W - 200)
    s.pill(W - 100 - 220, y + 116, 220, 60, "شروع", 11.5, "s", "#0B2A22", c["lime"], ir=20, icon="plus")
    y += 200
    y = section(s, "پروژه‌های من", y, count="۳")
    projs = [("فرم بیمه — آذر ۱۴۰۴", "۲۴ آذر • ۴۵ خانه • ۳۸ برچسب‌خورده", 0.84, "در جریان", c["warn"], c["warn_c"]),
             ("اظهارنامهٔ مالیاتی", "۲۱ آذر • ۲۲۰ خانه • ۲۲۰ برچسب", 1.0, "آمادهٔ صدور", c["ok"], c["ok_c"]),
             ("نمونهٔ کارگزینی", "۱۹ آذر • ۹۰ خانه • ۱۲ برچسب", 0.13, "پیش‌نویس", c["ink3"], c["card2"])]
    for name, meta, pct, lab, fg, bg in projs:
        s.card(24, y, W - 48, 196, 24)
        s.rrect(W - 24 - 18 - 64, y + 22, 64, 64, 20, fill=c["prim_c2"])
        s.icon("table", W - 24 - 18 - 32, y + 54, 24, c["prim"])
        s.text(W - 24 - 18 - 64 - 22, y + 22, name, 13.5, "s", max_w=W - 210)
        s.text(W - 24 - 18 - 64 - 22, y + 72, meta, 10, "r", c["ink2"], max_w=W - 210)
        C.bar(s, W - 24 - 18 - 64 - 22 - 330, y + 106, 330, pct, h=10)
        s.chip(W - 24 - 18 - 64 - 22, y + 128, lab, 9.5, "m", fg, bg, padx=10, pady=4)
        s.icon("chevron_left", 44, y + 100, 18, c["ink3"])
        y += 208
    s.card(24, y, W - 48, 112, 22, sh=False, fill=c["card2"])
    s.icon("info", W - 46, y + 56, 20, c["ink3"])
    s.text(W - 78, y + 22, "چهار مرحلهٔ جدا: ساخت داده، آموزش، ارزیابی، نصب مدل", 10, "r", c["ink2"], max_w=W - 150)
    s.text(W - 78, y + 62, "آموزش روی گوشی انجام نمی‌شود؛ داده به‌صورت بستهٔ استاندارد صادر می‌شود", 9, "r", c["ink3"], max_w=W - 150)
    nav(s, 2)
    return s


# ------------------------------------------------- 16 detection result
def s16_detect():
    s = Screen(); c = s.c
    s.status_bar()
    y = topbar(s, "تشخیص خودکار جدول", "نمونهٔ کارگزینی • تصویر ۳۰۲۴×۴۰۳۲") + 10
    pw_page, ph_page = W - 56, 1010
    bmp = C.page_bitmap(int(pw_page), int(ph_page), seed=21)
    s.card(24, y, W - 48, ph_page + 20, 24, sh=True)
    C.paste_page(s, bmp, 28, y + 10, shadow=False)
    # reproduce the page grid exactly, so the detected cells sit on the real cells
    from PIL import Image
    x0, y0, w, h = 28, y + 10, pw_page, ph_page
    px, py = x0 + w * 0.07, y0 + h * 0.05
    pw, ph = w * 0.86, h * 0.90
    yy0 = py + ph * 0.06
    rows = max(10, int((py + ph - yy0) / (h * 0.035)))
    rowh = (py + ph - yy0) / rows
    cols = 6 if w > 300 else 4
    cwid = pw / cols

    def cell(r, k, pad=3):
        return (px + k * cwid + pad, yy0 + r * rowh + pad, cwid - 2 * pad, rowh - 2 * pad)

    s.d.polygon([(x0, y0), (x0 + w, y0), (x0 + w, y0 + ph_page), (x0, y0 + ph_page)],
                outline="#2B8C7A", width=3)
    for r in range(rows):
        for k in range(cols):
            cx, cy, cw, ch = cell(r, k, pad=2)
            s.rrect(cx, cy, cw, ch, 2, fill=None, outline="#38BFA533", width=2)
    # two suspicious cells and one empty cell, the same colours the viewer uses
    for r, k in [(2, 3), (6, 1)]:
        cx, cy, cw, ch = cell(r, k, pad=2)
        s.rrect(cx, cy, cw, ch, 3, fill="#E3BE5533", outline="#E3BE55", width=4)
    cx, cy, cw, ch = cell(9, 4, pad=2)
    s.rrect(cx, cy, cw, ch, 3, fill=None, outline="#8B9994", width=3)
    s.chip(x0 + w - 10, y + 30, "۲۴ ردیف × ۶ ستون", 10, "m", "#FFFFFF", c["prim"], padx=11, pady=5)

    yy = y + ph_page + 36
    s.card(24, yy, W - 48, 184, 24)
    items = [("۱۴۴", "خانه", c["prim"]), ("۱۳۹", "سالم", c["ok"]), ("۳", "مشکوک", c["warn"]), ("۲", "خالی", c["ink3"])]
    cw2 = (W - 48 - 36) / 4
    for i, (v, lab, col) in enumerate(items):
        x = W - 24 - 18 - cw2 * (i + 1)
        s.text(x + cw2 - 6, yy + 22, v, 17, "b", col)
        s.text(x + cw2 - 6, yy + 70, lab, 9.5, "r", c["ink2"])
    s.d.text((W / 2, yy + 126), shape("تشخیص: جدول‌یاب سطر/ستون • اطمینان ۹۸٪"),
             font=font(9.5), fill=c["ink3"], anchor="mm")
    yy += 204
    s.text(W - 28, yy, "خانه‌های نیازمند بررسی", 12.5, "b")
    yy += 42
    for r, k, conf in [(3, 4, 61), (7, 2, 58), (10, 5, 44)]:
        s.rrect(24, yy, W - 48, 84, 20, fill=c["card"])
        s.d.ellipse([W - 46, yy + 32, W - 26, yy + 52], fill=c["warn"])
        s.d.text((W - 66, yy + 42), shape("ردیف %d • ستون %d" % (r + 1, k + 1)), font=font(11, "m"), fill=c["ink"], anchor="rm")
        s.d.text((44, yy + 42), shape("%d٪" % conf), font=font(10, "m"), fill=c["warn"], anchor="lm")
        s.icon("chevron_left", 96, yy + 42, 16, c["ink3"])
        yy += 94
    yy += 6
    s.rrect(24, yy, W - 48, 84, 20, fill=c["card2"])
    s.icon("info", W - 48, yy + 42, 18, c["ink3"])
    s.text(W - 76, yy + 22, "اگر جدول جابه‌جا شد، «ویرایش کادرها» را بزنید", 9.5, "r", c["ink2"], max_w=W - 150)
    s.pill(28, content_bottom() - 96, W - 56, 92, "شروع برچسب‌گذاری", 15, "s", c["card"], c["prim"], ir=28, icon="pencil")
    return s


# ----------------------------------------------------- 17 dataset export
def s17_export_dataset():
    s = Screen(); c = s.c
    s.status_bar()
    y = topbar(s, "صدور داده‌های آموزشی", "اظهارنامهٔ مالیاتی • ۲۲۰ نمونه") + 12
    s.card(24, y, W - 48, 268, 26)
    s.text(W - 46, y + 22, "ترکیب داده", 13.5, "b")
    splits = [("آموزش", "۱۷۶ نمونه", 0.8, c["prim"]), ("اعتبارسنجی", "۳۳ نمونه", 0.15, c["blue"]),
              ("آزمون", "۱۱ نمونه", 0.05, c["violet"])]
    yy = y + 66
    for name, cnt, pct, col in splits:
        s.d.text((W - 46, yy + 10), shape(name), font=font(11, "m"), fill=c["ink"], anchor="rm")
        C.bar(s, W - 150 - 420, yy, 420, pct, h=12, col=col)
        s.d.text((W - 150 - 420 - 14, yy + 8), shape(cnt), font=font(9.5), fill=c["ink3"], anchor="rm")
        yy += 46
    s.divider(30, yy + 6, W - 60)
    s.text(W - 46, yy + 20, "۸۰/۱۵/۵ با قرعه‌کشی ثابت — هیچ صفحه‌ای در دو مجموعه نیست", 9.5, "r", c["ink2"], max_w=W - 100)
    y += 288
    s.text(W - 28, y, "فایل‌های همراه", 14, "b")
    y += 40
    for name, sub, ic in [("images/ — تصویر هر خانه", "۲۲۰ فایل PNG • ۴ شعاع مختلف", "image"),
                          ("labels.csv — متن و نوع", "ستون‌ها: id, text, type, row, col", "table"),
                          ("meta.json — مشخصات", "نسخهٔ مدل، اندازه، تاریخ، دستگاه", "info")]:
        s.rrect(24, y, W - 48, 108, 20, fill=c["card"])
        s.rrect(W - 44 - 56, y + 26, 56, 56, 18, fill=c["card2"])
        s.icon(ic, W - 44 - 28, y + 54, 22, c["ink2"])
        s.text(W - 44 - 56 - 20, y + 22, name, 11.5, "s", max_w=W - 200)
        s.text(W - 44 - 56 - 20, y + 60, sub, 9.5, "r", c["ink3"], max_w=W - 200)
        s.icon("check", 40, y + 54, 18, c["ok"], sw=2.8)
        y += 120
    y += 8
    s.card(24, y, W - 48, 132, 22, sh=False, fill=c["warn_c"] if not s.dark else c["warn_c"])
    s.icon("alert", W - 46, y + 40, 20, c["warn"])
    s.text(W - 78, y + 20, "این مرحله داده می‌سازد، نه مدل", 11, "m", c["warn"], max_w=W - 150)
    s.text(W - 78, y + 62, "آموزش با tools/training روی رایانه اجرا می‌شود؛ نتیجه به‌صورت ONNX برمی‌گردد", 9, "r", c["ink2"], max_w=W - 150)
    y += 152
    s.pill(28, y, W - 56, 92, "صدور بستهٔ ZIP", 14.5, "s", c["card"], c["prim"], ir=28, icon="download")
    s.pill(28, y + 108, W - 56, 84, "کپی مسیر برای آموزش بیرونی", 12.5, "s", c["ink2"], c["card2"], ir=26, icon="share")
    return s


# ---------------------------------------------------------- 18 models
def s18_models():
    s = Screen(); c = s.c
    s.status_bar()
    y = topbar(s, "مدل‌های OCR", "۳ مدل نصب‌شده • ۲ آماده", back=False, actions=[("plus",), ("refresh",)]) + 14
    s.card(24, y, W - 48, 156, 26)
    s.gradient_card(24, y, W - 48, 156, 26, "#0E8168", "#053A30", angle=26)
    s.text(W - 62, y + 26, "مدل فعال: digits_crnn v3.2", 14.5, "b", "#FFFFFF", max_w=W - 200)
    s.text(W - 62, y + 82, "CRNN + CTC • ۶۵۳ هزار پارامتر • ۲٫۶ مگابایت", 9.5, "r", "#BFE3D8")
    s.chip(W - 62, y + 108, "در حال استفاده", 9, "m", "#0B2A22", c["lime"], padx=10, pady=4)
    y += 178
    y = section(s, "همهٔ مدل‌ها", y, count="۳")
    models = [("digits_crnn.onnx", "v3.2 • ۲٫۶ مگابایت • همراه اپ", "ارقام فارسی", True, c["ok"], c["ok_c"], "فعال"),
              ("paddle_arabic_ppocrv5.onnx", "v1.0 • ۸ مگابایت • همراه اپ", "متن فارسی", False, c["ok"], c["ok_c"], "آماده"),
              ("my-digits-v4.onnx", "وارد‌شده • ۲٫۹ مگابایت • ۲ روز پیش", "ارقام — نسخهٔ من", False, c["warn"], c["warn_c"], "آزمون لازم")]
    for name, meta, kind, active, fg, bg, lab in models:
        s.card(24, y, W - 48, 200, 24)
        s.rrect(W - 24 - 18 - 62, y + 24, 62, 62, 20, fill=c["prim_c2"])
        s.icon("table", W - 24 - 18 - 31, y + 55, 24, c["prim"])
        s.text(W - 24 - 18 - 62 - 22, y + 22, name, 11.5, "r", c["ink"], max_w=W - 200)
        s.text(W - 24 - 18 - 62 - 22, y + 66, meta, 9.5, "r", c["ink2"], max_w=W - 210)
        s.text(W - 24 - 18 - 62 - 22, y + 108, kind, 9.5, "r", c["ink3"], max_w=W - 210)
        s.chip(W - 24 - 18 - 62 - 22, y + 140, lab, 9.5, "m", fg, bg, padx=10, pady=4)
        s.icon("more_vert", 44, y + 100, 18, c["ink3"])
        y += 212
    y += 2
    s.rrect(24, y, W - 48, 96, 22, fill=c["card"], outline=c["prim"], width=3)
    s.icon("plus", W - 52, y + 48, 20, c["prim"])
    s.text(W - 84, y + 22, "نصب مدل ONNX از حافظهٔ گوشی", 11.5, "m", c["prim"], max_w=W - 160)
    s.text(W - 84, y + 60, "بدون نیاز به مدل داخل APK", 9.5, "r", c["ink2"])
    nav(s, 3)
    return s


# ----------------------------------------------------- 19 model install
def s19_model_install():
    s = Screen(); c = s.c
    s.status_bar()
    y = topbar(s, "نصب مدل", "از حافظهٔ گوشی • ۲٫۹ مگابایت") + 8
    steps = [("خواندن فایل از حافظه", "ok", "۲٫۹ مگابایت • دسترسی پایدار"),
             ("بررسی یکپارچگی (SHA-256)", "ok", "a91f…۳c۲e"),
             ("خواندن ساختار ONNX", "ok", "opset 17 • ۱ ورودی"),
             ("ورودی: [1,32,256,1] float32", "ok", "هم‌خوان با CRNN"),
             ("خروجی: [1,68,63] float32", "ok", "۶۳ نویسه • CTC"),
             ("تطبیق با موتور استنتاج", "run", "ONNX Runtime 1.19.2"),
             ("آزمون استنتاج روی نمونه", "wait", "۱۴ نمونه از دستگاه"),
             ("ثبت در پایگاه مدل", "wait", "—")]
    yy = y + 8
    s.card(24, yy, W - 48, 924, 26)
    # The file name is a Latin run: drawn on its own, left-to-right, so the
    # RTL paragraph cannot reorder it.
    s.d.text((W - 50, yy + 34), "my-digits-v4.onnx", font=font(12.5, "m"), fill=c["ink"], anchor="rm")
    s.d.text((50, yy + 34), shape("ONNX • ۲٫۹ مگابایت"), font=font(9.5), fill=c["ink3"], anchor="lm")
    s.divider(30, yy + 62, W - 60)
    for i, (name, st, sub) in enumerate(steps):
        ry = yy + 84 + i * 104
        if st == "ok":
            s.d.ellipse([W - 50 - 34, ry, W - 50, ry + 34], fill=c["ok_c"])
            s.icon("check", W - 67, ry + 17, 16, c["ok"], sw=3)
        elif st == "run":
            s.d.ellipse([W - 56, ry + 4, W - 34, ry + 26], outline=c["prim"], width=4)
            s.d.arc([W - 56, ry + 4, W - 34, ry + 26], -90, 130, fill=c["prim"], width=4)
        else:
            s.d.ellipse([W - 50, ry + 6, W - 38, ry + 18], fill=c["line"])
        s.text(W - 104, ry - 2, name, 11.5, "s" if st != "wait" else "r", c["ink"] if st != "wait" else c["ink3"], max_w=W - 160)
        s.text(W - 104, ry + 38, sub, 9, "r", c["ink3"], max_w=W - 160)
        if i < len(steps) - 1:
            s.divider(30, ry + 86, W - 60)
    yy += 946
    s.card(24, yy, W - 48, 150, 22, sh=False, fill=c["prim_c2"])
    s.icon("info", W - 46, yy + 34, 18, c["prim"])
    s.text(W - 76, yy + 20, "مدل تازه فقط پس از موفقیت «آزمون استنتاج» فعال می‌شود", 9.5, "m", c["prim_d"], max_w=W - 140)
    s.text(W - 76, yy + 58, "اگر آزمون شکست بخورد، مدل قبلی دست‌نخورده می‌ماند", 9, "r", c["ink2"], max_w=W - 140)
    s.d.text((W - 76, yy + 104), shape("۳ از ۸ گام کامل"), font=font(9), fill=c["ink3"], anchor="rm")
    s.pill(28, yy + 176, W - 56, 92, "لغو نصب", 13.5, "s", c["bad"], c["bad_c"], ir=28, icon="x")
    # what the validator actually needs, so a rejected model is explainable
    yy += 292
    s.text(W - 28, yy, "فرمت مورد انتظار", 13, "b")
    yy += 44
    for line in ["ورودی: [1, 32, 256, 1] یا [1, 64, 256, 1] — تک‌کاناله، float32",
                 "خروجی: [1, T, C] با CTC؛ C برابر تعداد نویسه‌های واژگان",
                 "واژگان: chars.json کنار فایل مدل (اختیاری برای CRNN استاندارد)"]:
        s.rrect(24, yy, W - 48, 76, 18, fill=c["card"])
        s.icon("check", W - 48, yy + 38, 16, c["ink3"], sw=2.4)
        s.text(W - 76, yy + 22, line, 9.5, "r", c["ink2"], max_w=W - 140)
        yy += 88
    return s


# -------------------------------------------------- 20 processing settings
def s20_processing_settings():
    s = Screen(); c = s.c
    s.status_bar()
    y = topbar(s, "تنظیمات پردازش", "روی همین دستگاه، بدون شبکه") + 10
    s.card(24, y, W - 48, 224, 26)
    s.gradient_card(24, y, W - 48, 224, 26, "#0E8168", "#053A30", angle=24)
    s.text(W - 60, y + 26, "پردازش خودکار", 16, "b", "#FFFFFF")
    s.text(W - 60, y + 82, "وقتی روشن است، ۱۱ مرحله پشت سر هم اجرا می‌شود", 9.5, "r", "#BFE3D8", max_w=W - 170)
    s.text(W - 60, y + 140, "تنظیمات دستی نادیده گرفته می‌شود", 9, "r", "#9AC9BC")
    # switch on
    s.rrect(W - 60 - 34, y + 96, 0, 0, 0, fill=None)
    sx, sy = W - 46, y + 160
    s.rrect(sx - 104, sy, 104, 56, 28, fill=c["lime"])
    s.d.ellipse([sx - 56 + 6, sy + 6, sx - 6, sy + 50], fill="#0B2A22")
    y += 246
    y = section(s, "مرحله‌ها", y, action="همه روشن", count="۱۱")
    items = [("تشخیص سند و گوشه‌ها", True), ("تصحیح پرسپکتیو", True), ("بهبود تصویر", True),
             ("حذف سایه", True), ("کاهش نویز", True), ("افزایش کنتراست", True),
             ("تشخیص جدول", True), ("سطوح و ستون‌ها", True), ("OCR فارسی", True),
             ("تشخیص ارقام", True), ("پیش‌نمایش نتیجه", True)]
    for name, on in items:
        s.rrect(24, y, W - 48, 84, 18, fill=c["card"])
        s.text(W - 46, y + 22, name, 11.5, "r", c["ink"])
        sw_x = 96
        s.rrect(sw_x - 44, y + 22, 44, 26, 13, fill=c["prim"] if on else c["line"])
        s.d.ellipse([sw_x - 26 if on else sw_x - 42, y + 25, sw_x - 6 if on else sw_x - 22, y + 45], fill="#FFFFFF")
        y += 92
    y += 6
    C.row_item(s, y, "sliders", "اندازهٔ تصویر ورودی", "۲۰۴۸ پیکسل — تعادل کیفیت و حافظه", trailing="value", value="۲۰۴۸")
    y += 112
    C.row_item(s, y, "table", "حداکثر صفحه در حافظه", "برای PDF چند صفحه‌ای", trailing="value", value="۴ صفحه")
    nav(s, 3)
    return s


# ----------------------------------------------------- 21 technical settings
def s21_technical_settings():
    s = Screen(); c = s.c
    s.status_bar()
    y = topbar(s, "تنظیمات فنی", "برای پشتیبانی و عیب‌یابی") + 10
    groups = [
        ("موتورها", [("ONNX Runtime", "1.19.2 • arm64", "table"),
                     ("Tesseract", "5.5.1 • fas", "scan"),
                     ("مدل ارقام", "digits_crnn v3.2", "cap")]),
        ("منابع", [("تعداد رشته‌ها", "۴ • پیشنهاد برای این دستگاه", "sliders"),
                   ("حافظهٔ کش", "۱۲۸ مگابایت", "grid")]),
        ("گزارش‌ها", [("گزارش‌های فنی", "۸ گزارش ذخیره‌شده", "list"),
                      ("گزارش خطای آخر", "۱۹ آذر • ۱۴:۰۲", "alert")]),
    ]
    for title, rows in groups:
        y = section(s, title, y)
        for name, sub, ic in rows:
            s.rrect(24, y, W - 48, 108, 20, fill=c["card"])
            s.rrect(W - 44 - 56, y + 26, 56, 56, 18, fill=c["card2"])
            s.icon(ic, W - 44 - 28, y + 54, 22, c["prim"])
            s.text(W - 44 - 56 - 20, y + 24, name, 11.5, "s", max_w=W - 200)
            s.text(W - 44 - 56 - 20, y + 60, sub, 9.5, "r", c["ink3"], max_w=W - 200)
            s.icon("chevron_left", 44, y + 54, 18, c["ink3"])
            y += 118
        y += 8
    # danger zone
    s.rrect(24, y, W - 48, 116, 22, fill=c["bad_c"])
    s.icon("trash", W - 46, y + 38, 20, c["bad"])
    s.text(W - 78, y + 20, "پاک‌کردن گزارش‌ها و کش", 11.5, "m", c["bad"], max_w=W - 150)
    s.text(W - 78, y + 58, "گزارش‌های فنی، لاگ‌ها و کش مدل پاک می‌شود؛ فرم‌ها باقی می‌مانند", 9, "r", c["ink2"], max_w=W - 150)
    nav(s, 3)
    return s


# ------------------------------------------------------ 22 technical reports
def s22_reports():
    s = Screen(); c = s.c
    s.status_bar()
    y = topbar(s, "گزارش‌های فنی", "۸ گزارش • ۱٫۲ مگابایت جمع", actions=[("share",), ("copy",), ("trash",)]) + 10
    s.rrect(24, y, W - 48, 88, 24, fill=c["card"])
    s.icon("search", W - 50, y + 44, 20, c["ink3"])
    s.text(W - 84, y + 26, "جست‌وجو در گزارش‌ها", 11.5, "r", c["ink3"])
    y += 106
    s.chip(W - 28, y, "همه", 10, "s", "#FFFFFF", c["prim"], padx=12, pady=5)
    x = W - 28 - 74
    for lab in ["پردازش", "مدل", "خطا"]:
        w, h = s.chip(x, y, lab, 10, "m", c["ink2"], c["card2"], padx=11, pady=5)
        x -= w + 8
    y += 62
    reports = [("پردازش صفحهٔ ۱ — ۴٫۲ ثانیه", "۲۴ آذر ۱۲:۳۰ • ۱۱ مرحله • موفق", c["ok"], c["ok_c"], "scan"),
               ("نصب مدل my-digits-v4", "۲۳ آذر ۰۹:۱۱ • آزمون استنتاج ناموفق", c["bad"], c["bad_c"], "alert"),
               ("پردازش PDF سه‌صفحه‌ای", "۲۲ آذر ۱۶:۴۵ • موفق • ۱۴٫۸ ثانیه", c["ok"], c["ok_c"], "pdf"),
               ("گزارش اطمینان — فرم بیمه", "۲۲ آذر ۱۱:۰۲ • ۹ خانهٔ احتمالی", c["warn"], c["warn_c"], "table"),
               ("خطای حافظه در تصویر ۱۲ مگاپیکسل", "۱۹ آذر ۱۴:۰۲ • بازیابی شد", c["warn"], c["warn_c"], "alert")]
    for name, meta, fg, bg, ic in reports:
        s.card(24, y, W - 48, 164, 22)
        s.rrect(W - 24 - 16 - 56, y + 22, 56, 56, 18, fill=bg)
        s.icon(ic, W - 24 - 16 - 28, y + 50, 22, fg)
        s.text(W - 24 - 16 - 56 - 20, y + 22, name, 11.5, "s", max_w=W - 210)
        s.text(W - 24 - 16 - 56 - 20, y + 62, meta, 9.5, "r", c["ink2"], max_w=W - 210)
        s.chip(W - 24 - 16 - 56 - 20, y + 104, "مشاهده", 9, "m", c["prim_d"], c["prim_c"], padx=9, pady=4)
        s.icon("more_vert", 44, y + 82, 18, c["ink3"])
        y += 176
    nav(s, 3)
    return s


# ------------------------------------------------------ 23 clear reports dialog
def s23_clear_dialog():
    s = s22_reports()
    c = s.c
    # scrim
    s.rrect(0, 0, W, H, 0, fill="#0E1412B8")
    dy, dh = 760, 520
    s.shadow(60, dy, W - 120, dh, 32, alpha=60, dy=14, blur=30)
    s.rrect(60, dy, W - 120, dh, 32, fill=c["card"])
    s.rrect(W / 2 - 44, dy + 40, 88, 88, 28, fill=c["bad_c"])
    s.icon("trash", W / 2, dy + 84, 34, c["bad"])
    s.text(W / 2 + 18, dy + 158, "پاک‌کردن همهٔ گزارش‌ها؟", 15, "b", c["ink"], max_w=W - 260)
    s.d.text((W / 2, dy + 244), shape("۸ گزارش پاک می‌شود. فرم‌ها، مدل‌ها و تنظیمات"), font=font(10.5), fill=c["ink2"], anchor="mm")
    s.d.text((W / 2, dy + 282), shape("دست‌نخورده می‌مانند و بازگشتی وجود ندارد."), font=font(10.5), fill=c["ink2"], anchor="mm")
    s.pill(96, dy + 340, W - 192, 88, "بله، پاک کن", 13.5, "s", "#FFFFFF", c["bad"], ir=26, icon="trash")
    s.pill(96, dy + 440, W - 192, 0, "", 1, "r", c["card"])
    s.d.text((W / 2, dy + 470), shape("انصراف"), font=font(12, "s"), fill=c["prim"], anchor="mm")
    return s


# ---------------------------------------------------------- 24 states
def s24_states():
    s = Screen(); c = s.c
    s.status_bar()
    y = topbar(s, "حالت‌های رابط", "بارگذاری، موفقیت، خطا، خالی", back=False) + 16

    def tile(y, h, title, sub):
        s.card(24, y, W - 48, h, 26)
        s.text(W - 46, y + 20, title, 13, "b", c["ink"])
        s.text(W - 46, y + 68, sub, 9.5, "r", c["ink2"], max_w=W - 100)
        return y + 104

    # loading: named stage + real percentage, never a bare spinner
    s0 = y
    y = tile(y, 300, "بارگذاری", "مرحله‌ها با نام و درصد؛ نه چرخ‌فلک بی‌توضیح")
    cxp, cyp, r = W / 2, y + 96, 62
    s.d.arc([cxp - r, cyp - r, cxp + r, cyp + r], -90, 40, fill=c["prim"], width=14)
    s.d.arc([cxp - r, cyp - r, cxp + r, cyp + r], 44, 250, fill=c["line"], width=14)
    s.d.text((cxp, cyp), shape("۶۴٪"), font=font(15, "b"), fill=c["ink"], anchor="mm")
    s.d.text((W / 2, y + 176), shape("شناسایی جدول • گام ۷ از ۱۱"), font=font(9.5), fill=c["ink2"], anchor="mm")
    C.bar(s, 64, y + 200, W - 128, 0.64, h=12)
    y = s0 + 322

    # success
    s0 = y
    y = tile(y, 344, "موفقیت", "نتیجهٔ قابل اعتماد با شمار واقعی و اقدام بعدی")
    s.d.ellipse([W / 2 - 44, y + 4, W / 2 + 44, y + 92], fill=c["ok_c"])
    s.icon("check", W / 2, y + 48, 40, c["ok"], sw=3.4)
    s.d.text((W / 2, y + 120), shape("۴۱۷ خانه خوانده شد • ۹ خانه نیازمند بازبینی"), font=font(10), fill=c["ink2"], anchor="mm")
    s.pill(W / 2 - 130, y + 148, 260, 76, "بازبینی نتیجه", 12, "s", c["card"], c["prim"], ir=24)
    y = s0 + 360

    # error
    s0 = y
    y = tile(y, 372, "خطا", "علت، راه‌حل و امکان تلاش دوباره")
    s.d.ellipse([W / 2 - 44, y + 2, W / 2 + 44, y + 90], fill=c["bad_c"])
    s.icon("alert", W / 2, y + 46, 38, c["bad"])
    s.d.text((W / 2, y + 118), shape("مدل ارقام بارگذاری نشد (فایل ناقص)"), font=font(10, "m"), fill=c["bad"], anchor="mm")
    s.d.text((W / 2, y + 154), shape("مدل را دوباره نصب کنید یا به مدل همراه اپ برگردید"), font=font(9), fill=c["ink2"], anchor="mm")
    s.pill(W / 2 - 150, y + 178, 300, 76, "تلاش دوباره", 12, "s", "#FFFFFF", c["bad"], ir=24, icon="refresh")
    y = s0 + 388

    # empty
    y = tile(y, 396, "خالی", "آموزش کاربر به‌جای صفحهٔ سفید")
    s.rrect(W / 2 - 56, y - 4, 112, 112, 34, fill=c["prim_c2"])
    s.icon("scan", W / 2, y + 52, 44, c["prim"])
    s.d.text((W / 2, y + 138), shape("هنوز اسکنی ندارید"), font=font(13, "b"), fill=c["ink"], anchor="mm")
    s.d.text((W / 2, y + 174), shape("دوربین یا گالری — هر دو از همین صفحه"), font=font(9.5), fill=c["ink2"], anchor="mm")
    s.pill(W / 2 - 130, y + 200, 260, 76, "شروع اسکن", 12, "s", c["card"], c["prim"], ir=24, icon="camera")
    y += 420
    # feedback rules: the same vocabulary everywhere, so a state never surprises
    s.card(24, y, W - 48, 156, 30, sh=False, fill=c["prim_c2"])
    s.text(W - 46, y + 20, "قاعدهٔ بازخورد", 11.5, "m", c["prim_d"])
    lines = ["هر اقدام پاسخ دارد: نوار پایین (۳ ثانیه) یا دیالوگ، هرگز هیچ.",
             "خطا همیشه علت + یک اقدام؛ موفقیت همیشه یک عدد واقعی.",
             "هیچ درصدی بدون کار واقعی حرکت نمی‌کند."]
    yy = y + 56
    for t in lines:
        s.icon("check", W - 48, yy + 12, 14, c["prim"], sw=2.6)
        s.text(W - 74, yy, t, 9.5, "r", c["ink2"], max_w=W - 140)
        yy += 34
    return s


# ------------------------------------------------------- 25 components
def s25_components():
    s = Screen(); c = s.c
    s.status_bar()
    s.text(W - 26, 96, "سیستم طراحی v5", 25, "b")
    s.text(W - 26, 176, "توکن‌ها، اجزا، مقیاس‌ها", 11.5, "r", c["ink2"])

    def label(y, t):
        s.text(W - 26, y, t, 11, "b", c["ink3"])
        return y + 40

    # ---- type scale
    y = label(232, "تایپوگرافی — Shabnam") + 34
    for lab, size, weight in [("نمایش", 26, "b"), ("تیتر", 20, "b"),
                              ("تیتر کوچک", 15.5, "b"), ("متن", 12.5, "r"), ("برچسب", 10.5, "m")]:
        # top-aligned anchor keeps the cap height inside its own row
        s.d.text((W - 26, y), shape("فرم‌خوان آتیه"), font=font(size, weight),
                 fill=c["ink"], anchor="ra")
        s.d.text((28, y + size * S * 0.55), shape("%d · %s" % (size, lab)), font=font(9), fill=c["ink3"], anchor="lm")
        y += int(size * S * 1.12) + 16

    # ---- palette
    y = label(y + 26, "پالت")
    sw = [("#0B5D4C", "جنگل"), ("#D9FF6B", "لیمویی"), ("#0A1613", "مرکب"), ("#F6F3EC", "کاغذ"),
          ("#DFF3E9", "نعنایی"), ("#FFE3CD", "هلویی"), ("#E8E3FC", "یاسی"), ("#FBEFC9", "کره‌ای")]
    cw = (W - 52 - 36) / 4
    for i, (hexv, name) in enumerate(sw):
        col, row = i % 4, i // 4
        x = W - 26 - cw - col * (cw + 12)
        yy = y + row * 118
        s.rrect(x, yy, cw, 66, 20, fill=hexv, outline=c["stroke"])
        s.text(x + cw, yy + 74, name, 8.5, "r", c["ink3"], max_w=cw)
    y += 236

    # ---- buttons, chips, segmented control
    y = label(y, "دکمه و چیپ") + 12
    s.pill(W - 26 - 292, y, 292, 116, "دکمهٔ اصلی", 14, "s", "#0A1613", c["lime"], icon="check")
    s.pill(W - 26 - 292 - 14 - 220, y, 220, 116, "ثانویه", 13, "s", c["prim"], c["prim_c2"])
    y += 132
    x = W - 26
    for lab, fg, bg in (("تأیید شده", c["ok"], c["ok_c"]), ("نیازمند بررسی", c["warn"], c["warn_c"]),
                        ("خطا", c["bad"], c["bad_c"])):
        w, h = s.chip(x, y, lab, 10, "m", fg, bg, padx=12, pady=6)
        x -= w + 8
    y += 58
    seg(s, y, ["جدیدترین", "قدیمی‌ترین"], active=0, h=84)
    y += 104

    # ---- input field and a switch row
    s.rrect(24, y, W - 48, 104, 30, fill=c["card"], outline=c["stroke"])
    s.icon("search", W - 50, y + 52, 20, c["ink3"])
    s.text(W - 84, y + 30, "جست‌وجو در اسکن‌ها", 11.5, "r", c["ink3"])
    s.rrect(24, y + 116, W - 48, 100, 30, fill=c["card"], outline=c["stroke"])
    s.text(W - 48, y + 140, "پردازش خودکار", 11.5, "s")
    sx = 96
    s.rrect(sx - 56, y + 148, 56, 34, 17, fill=c["prim"])
    s.d.ellipse([sx - 30, y + 152, sx - 4, y + 178], fill="#FFFFFF")
    y += 240

    # ---- stat tiles + ring
    tw3 = (W - 48 - 24) / 3
    for i, (v, lab, tt) in enumerate((("۲۸", "فرم", "mint"), ("۹۶٪", "اطمینان", "butter"), ("۳", "بررسی", "peach"))):
        x = W - 24 - tw3 - i * (tw3 + 12)
        bento(s, x, y, tw3, 132, tt, value=v, label=lab)
    y += 156

    # ---- radius, then the nav preview
    for i, (r_, lab) in enumerate([(18, "چیپ"), (28, "کارت کوچک"), (34, "کارت"), (56, "قرص")]):
        x = W - 26 - 96 - i * 106
        s.rrect(x, y, 96, 96, r_, fill=c["card"], outline=c["stroke"])
        s.d.text((x + 48, y + 48), shape(lab), font=font(8), fill=c["ink3"], anchor="mm")
    y += 118
    s.rrect(24, y, W - 48, 112, 56, fill=c["ink_deep"] if not s.dark else "#1E2A26")
    s.d.text((44, y + 40), shape("نوار پیمایش"), font=font(10.5, "m"), fill="#DCE7E3", anchor="lm")
    s.rrect(W - 56 - 168, y + 26, 168, 60, 30, fill=c["lime"])
    s.icon("home", W - 56 - 168 + 34, y + 56, 19, "#0A1613")
    s.d.text((W - 56 - 168 + 148, y + 56), shape("خانه"), font=font(10.5, "b"), fill="#0A1613", anchor="rm")
    y += 136
    s.rrect(24, y, W - 48, 84, 26, fill=c["mint"])
    s.text(W - 48, y + 18, "شبکهٔ ۸dp · حداقل لمس ۴۸dp · حاشیهٔ صفحه ۲۴dp", 9.5, "r", c["ink2"], max_w=W - 100)
    return s


# --------------------------------------------------------- 26 camera
def s26_camera():
    s = Screen(dark=True); c = s.c
    # viewfinder stand-in
    s.gradient_card(0, 0, W, H, 0, "#2A3230", "#0B0E0D", angle=90)
    s.status_bar(dark_icons="#FFFFFF")
    s.icon("x", 52, 132, 22, "#FFFFFF")
    s.text(W - 40, 92, "دوربین", 16, "b", "#FFFFFF")
    s.text(W - 40, 150, "بدون ارسال تصویر — کاملاً آفلاین", 9.5, "r", "#A9BAB4")
    # offline pill on the left, clear of the title block
    s.chip(168, 108, "آفلاین", 10, "m", "#D7F87A", "#2A3413", padx=10, pady=5, icon="wifi_off", isize=12)
    # page detection frame with the form sitting inside it
    px, py, pw, ph = 90, 400, W - 180, 1180
    from PIL import Image, ImageDraw as _ID
    iw, ih = int(pw - 24), int(ph - 24)
    # page_bitmap returns a full-screen canvas; keep only the page itself
    bmp = C.page_bitmap(iw, ih, seed=31).crop((0, 0, iw, ih))
    shot = Image.blend(bmp.convert("RGB"), Image.new("RGB", (iw, ih), "#2A3230"), 0.45)
    mask = Image.new("L", (iw, ih), 0)
    _ID.Draw(mask).rounded_rectangle([0, 0, iw - 1, ih - 1], radius=10, fill=255)
    s.img.paste(shot, (int(px + 12), int(py + 12)), mask)
    s.d = ImageDraw.Draw(s.img, "RGBA")
    s.rrect(px, py, pw, ph, 24, fill=None, outline="#4ED08A", width=5)
    for cx, cy in [(px, py), (px + pw, py), (px, py + ph), (px + pw, py + ph)]:
        s.d.ellipse([cx - 14, cy - 14, cx + 14, cy + 14], fill="#4ED08A")
    s.chip(px + pw - 14, py + 24, "فرم داخل کادر", 10, "m", "#0B2A22", "#4ED08A", padx=11, pady=5)
    # live state pill: icon right, text left of it, both inside the pill
    pill_w = 420
    s.rrect(W / 2 - pill_w / 2, py + ph + 26, pill_w, 68, 22, fill="#1A201FE6")
    s.icon("check_circle", W / 2 + pill_w / 2 - 34, py + ph + 60, 20, "#4ED08A")
    s.d.text((W / 2 + pill_w / 2 - 58, py + ph + 60), shape("سند شناسایی شد — آمادهٔ عکس"),
             font=font(10), fill="#DFF6EC", anchor="rm")
    # capture mode: single shot, continuous, or fully automatic
    mx = W / 2 + 170
    for lab, on in [("تک‌عکس", True), ("پیوسته", False), ("خودکار", False)]:
        w, h = s.chip(mx, py + ph + 128, lab, 10.5, "s" if on else "m",
                      "#0B2A22" if on else "#DFF6EC", "#4ED08A" if on else "#1A201F", padx=13, pady=6)
        mx -= w + 10
    s.icon("info", mx - 6, py + ph + 150, 16, "#6E8079")
    # controls
    by = H - 316
    s.d.ellipse([W / 2 - 82, by, W / 2 + 82, by + 164], fill="#FFFFFF")
    s.d.ellipse([W / 2 - 64, by + 18, W / 2 + 64, by + 146], fill=c["lime"])
    s.icon("camera", W / 2, by + 82, 36, "#0B2A22")
    s.rrect(72, by + 26, 108, 108, 32, fill="#1A201F")
    s.icon("image", 126, by + 80, 28, "#FFFFFF")
    s.rrect(W - 72 - 108, by + 26, 108, 108, 32, fill="#1A201F")
    s.icon("refresh", W - 126, by + 80, 28, "#FFFFFF")
    s.d.text((126, by + 162), shape("گالری"), font=font(9.5), fill="#A9BAB4", anchor="mm")
    s.d.text((W - 126, by + 162), shape("چرخش"), font=font(9.5), fill="#A9BAB4", anchor="mm")
    return s


# ------------------------------------------------------- 27 dark home
def s27_dark_home():
    s = Screen(dark=True); c = s.c
    s.status_bar(dark_icons="#FFFFFF")
    s.text(W - 28, 92, "فرم‌خوان آتیه", 21, "b", "#EDF4F1")
    s.text(W - 28, 164, "سلام حسن، امروز ۲۴ آذر", 11.5, "r", "#A9BAB4")
    s.chip(196, 108, "آفلاین", 11, "m", "#D7F87A", "#2A3413", padx=12, pady=7, icon="wifi_off", isize=13)
    hy, hh = 252, 372
    s.gradient_card(24, hy, W - 48, hh, 30, "#0E8168", "#04281F", angle=32)
    s.icon("scan", W - 74, hy + 62, 30, "#CFEFE4", sw=1.9)
    s.text(W - 56, hy + 108, "فرم امروز را اسکن کنید", 19, "b", "#FFFFFF", max_w=W - 130)
    s.text(W - 56, hy + 190, "دوربین، گالری یا PDF — بدون صفحهٔ واسط", 11.5, "r", "#BFE3D8", max_w=W - 120)
    by = hy + hh - 132
    s.pill(W - 56 - 300, by, 300, 84, "دوربین", 14.5, "s", "#0B2A22", "#D7F87A", icon="camera", ir=26)
    s.pill(W - 56 - 300 - 12 - 250, by, 250, 84, "گالری", 14, "s", "#EAF6F2", "#FFFFFF1F", icon="image", ir=26)
    s.pill(W - 56 - 300 - 12 - 250 - 12 - 170, by, 170, 84, "PDF", 14, "s", "#EAF6F2", "#FFFFFF14", icon="pdf", ir=26)
    y = hy + hh + 26
    s.card(24, y, W - 48, 128, 24, fill="#18211F")
    s.rrect(W - 40 - 72, y + 24, 72, 72, 22, fill="#332A0F")
    s.icon("refresh", W - 76, y + 60, 24, "#E4B25A")
    s.text(W - 132, y + 24, "ادامهٔ کار نیمه‌تمام", 13.5, "s", "#EDF4F1")
    s.text(W - 132, y + 74, "فرم بیمهٔ درمان • ۱۲ خانه مانده", 11, "r", "#A9BAB4")
    y += 152
    stats = [("۲۸", "فرم ذخیره‌شده", "#3FC3A8"), ("۹۶٪", "میانگین اطمینان", "#4ED08A"), ("۳", "نیازمند بررسی", "#E4B25A")]
    cw = (W - 48 - 24) / 3
    for i, (v, lab, col) in enumerate(stats):
        x = W - 24 - cw * (i + 1) - 12 * i
        s.card(x, y, cw, 118, 22, sh=False, fill="#18211F")
        s.text(x + cw - 18, y + 20, v, 18, "b", col)
        s.text(x + cw - 18, y + 66, lab, 10, "r", "#A9BAB4", max_w=cw - 30)
    y += 142
    y = section(s, "آخرین اسکن‌ها", y, action="همه", count="۲۸")
    rows = [(3, "فرم بیمهٔ درمان", "۲۴ آذر • ۱۲:۳۰ • ۱ صفحه • ۳۸ ردیف", [("تأیید شده", "#4ED08A", "#15352A"), ("۹۶٪", "#A9BAB4", "#1F2A27")]),
            (7, "اظهارنامهٔ مالیاتی", "۲۱ آذر • ۰۹:۱۲ • ۲ صفحه • ۲۲ ردیف", [("نیازمند بررسی", "#E4B25A", "#332A0F"), ("۸۸٪", "#A9BAB4", "#1F2A27")])]
    for seed, t, meta, chips in rows:
        s.card(24, y, W - 48, 184, 24, fill="#18211F")
        C.scan_page(s, W - 24 - 18 - 96, y + 22, 96, 140, seed=seed, shadow=False, paper="#E9E4DA")
        s.text(W - 24 - 18 - 96 - 22, y + 24, t, 14, "s", "#EDF4F1", max_w=W - 220)
        s.text(W - 24 - 18 - 96 - 22, y + 80, meta, 10.5, "r", "#A9BAB4", max_w=W - 220)
        C.chips_row(s, W - 24 - 18 - 96 - 22, y + 130, chips)
        y += 196
    s.floating_nav(NAV_MAIN, 0, h=104, m=24)
    return s
