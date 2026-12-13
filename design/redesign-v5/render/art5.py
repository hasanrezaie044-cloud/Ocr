# -*- coding: utf-8 -*-
"""Contact sheet, single PDF and an HTML index for the v4 previews."""
import os, sys
sys.path.insert(0, str(__import__("pathlib").Path(__file__).resolve().parent))
from kit import font, shape
from PIL import Image, ImageDraw

OUT = str(__import__("pathlib").Path(__file__).resolve().parents[1] / "previews")
files = sorted(f for f in os.listdir(OUT) if f.endswith(".png"))
CAPS = {
 "01-home": ("خانه", "اسکرول عمودی • سه ورودی مستقیم"),
 "02-last-scans-list": ("آخرین اسکن‌ها", "کارت کامل • جست‌وجو • مرتب‌سازی"),
 "03-last-scans-grid": ("آخرین اسکن‌ها", "نمای شبکه‌ای"),
 "04-gallery-picker": ("گالری", "انتخاب‌گر مستقیم — بدون صفحهٔ واسط"),
 "05-pdf-picker": ("PDF", "SAF • انتخاب چندتایی"),
 "06-pdf-pages": ("صفحه‌های PDF", "انتخاب صفحه"),
 "07-crop": ("برش", "چهار گوشه + پرسپکتیو"),
 "08-processing": ("پردازش", "۱۱ مرحله با نام"),
 "09-viewer-data": ("نمایشگر • داده", "جدول با رنگ اطمینان"),
 "10-viewer-image": ("نمایشگر • تصویر", "تم تاریک"),
 "11-viewer-confidence": ("نمایشگر • اطمینان", "به‌تفکیک ستون"),
 "12-viewer-export": ("نمایشگر • خروجی", "XLSX/CSV/PDF"),
 "13-cell-labeling": ("برچسب‌گذاری", "خانه + نوع + متن درست"),
 "14-bbox-editing": ("ویرایش کادر", "جابه‌جایی، ادغام، تقسیم"),
 "15-training-projects": ("آموزش", "پروژه‌ها و پیشرفت"),
 "16-detect-cells": ("تشخیص جدول", "۴۵ خانه"),
 "17-dataset-export": ("صدور داده", "آموزش/اعتبارسنجی/آزمون"),
 "18-models": ("مدل‌ها", "نصب‌شده و فعال"),
 "19-model-install": ("نصب مدل", "۸ گام اعتبارسنجی"),
 "20-processing-settings": ("تنظیمات پردازش", "خودکار + مرحله‌ها"),
 "21-technical-settings": ("تنظیمات فنی", "موتورها و منابع"),
 "22-technical-reports": ("گزارش‌ها", "کپی، اشتراک، پاک‌کردن"),
 "23-clear-reports": ("تأیید پاک‌کردن", "دیالوگ"),
 "24-states": ("حالت‌ها", "بارگذاری/موفق/خطا/خالی"),
 "25-design-system": ("سیستم طراحی", "توکن‌ها و اجزا"),
 "26-camera": ("دوربین", "کادر تشخیص زنده"),
 "27-dark-home": ("تم تاریک", "خانه"),
}

# ---------- contact sheet
cols, tw, th, gap, cap, pad = 5, 340, 736, 24, 56, 36
rows = (len(files) + cols - 1) // cols
HEAD = 210
W = pad * 2 + cols * tw + (cols - 1) * gap
H = HEAD + rows * (th + cap + gap) + pad
sheet = Image.new("RGB", (W, H), "#F4F1EA")
d = ImageDraw.Draw(sheet, "RGBA")
d.text((W - pad, 66), shape("طراحی مجدد رابط — نسخهٔ ۵"), font=font(26, "b"), fill="#0E1B17", anchor="rm")
d.text((W - pad, 122), shape("۲۷ نما • ۳۶۰dp • RTL • پاستل، شیشه، نوار تیره"),
       font=font(13), fill="#54645E", anchor="rm")
d.text((pad, 122), "Atieh Form OCR — redesign v5", font=font(11), fill="#8B9994", anchor="lm")
d.line([pad, HEAD - 34, W - pad, HEAD - 34], fill="#0E1B1718", width=2)
for i, f in enumerate(files):
    key = f[:-4]
    col, row = i % cols, i // cols
    x = W - pad - tw - col * (tw + gap)
    y = HEAD + row * (th + cap + gap)
    im = Image.open(os.path.join(OUT, f)).convert("RGB").resize((tw, th), Image.LANCZOS)
    d.rounded_rectangle([x - 1, y - 1, x + tw + 1, y + th + 1], radius=18, fill="#FFFFFF")
    mask = Image.new("L", (tw, th), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, tw - 1, th - 1], radius=17, fill=255)
    sheet.paste(im, (x, y), mask)
    d.rounded_rectangle([x, y, x + tw, y + th], radius=17, outline="#0E1B1714", width=1)
    t, s2 = CAPS.get(key, (key, ""))
    d.text((x + tw, y + th + 12), shape(t), font=font(12, "b"), fill="#0E1B17", anchor="ra")
    d.text((x + tw, y + th + 34), shape(s2), font=font(9), fill="#8B9994", anchor="ra")
sheet.save(str(__import__("pathlib").Path(__file__).resolve().parents[1] / "contact-sheet.jpg"), "JPEG", quality=90)

# ---------- pdf
pages = []
for f in files:
    im = Image.open(os.path.join(OUT, f)).convert("RGB")
    canvas = Image.new("RGB", (im.width, im.height + 140), "#F4F1EA")
    canvas.paste(im, (0, 0))
    dd = ImageDraw.Draw(canvas)
    t, s2 = CAPS.get(f[:-4], (f, ""))
    dd.text((canvas.width // 2, canvas.height - 78), shape(t), font=font(15, "b"), fill="#0E1B17", anchor="mm")
    dd.text((canvas.width // 2, canvas.height - 40), shape(s2), font=font(10), fill="#54645E", anchor="mm")
    pages.append(canvas)
pages[0].save(str(__import__("pathlib").Path(__file__).resolve().parents[1] / "ui-redesign-v5.pdf"), save_all=True,
              append_images=pages[1:], resolution=120)

# ---------- html
rows_html = []
for f in files:
    t, s2 = CAPS.get(f[:-4], (f, ""))
    rows_html.append(f'''  <figure><img src="previews/{f}" loading="lazy" alt="{t}">
  <figcaption><b>{t}</b><span>{s2}</span><code>{f[:-4]}</code></figcaption></figure>''')
html = f'''<!doctype html>
<html lang="fa" dir="rtl"><meta charset="utf-8">
<title>طراحی مجدد رابط — نسخهٔ ۴</title>
<style>
 body{{margin:0;background:#F4F1EA;color:#0E1B17;font-family:system-ui,"Segoe UI",Tahoma,sans-serif}}
 header{{padding:40px 32px 8px}} h1{{margin:0 0 6px;font-size:26px}} p{{margin:0;color:#54645E;font-size:14px}}
 .grid{{display:grid;grid-template-columns:repeat(auto-fill,minmax(240px,1fr));gap:22px;padding:24px 32px 60px}}
 figure{{margin:0;background:#fff;border-radius:18px;padding:10px;box-shadow:0 6px 20px #0e1b1714}}
 img{{width:100%;border-radius:12px;display:block}}
 figcaption{{padding:10px 4px 2px;display:flex;flex-direction:column;gap:2px;font-size:12px}}
 figcaption span{{color:#8B9994}} code{{color:#0B2A22;background:#EDF7F2;border-radius:6px;padding:1px 6px;font-size:11px;width:max-content}}
</style>
<header><h1>طراحی مجدد رابط کاربری — نسخهٔ ۵</h1>
<p>۲۷ نما، ۳۶۰dp، راست‌به‌چپ، فونت Shabnam، کارت‌های پاستلی و شیشه‌ای، نوار پیمایش تیره — فاز ۱ (فقط طراحی)</p></header>
<div class="grid">
{chr(10).join(rows_html)}
</div></html>'''
open(str(__import__("pathlib").Path(__file__).resolve().parents[1] / "index.html"), "w", encoding="utf-8").write(html)
print("sheet", sheet.size, "pdf pages", len(pages), "html", len(html))
