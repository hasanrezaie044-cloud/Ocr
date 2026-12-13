# -*- coding: utf-8 -*-
"""Render every v4 preview into the repository and build the review artefacts."""
import sys, os
sys.path.insert(0, str(__import__("pathlib").Path(__file__).resolve().parent))
import screens_a as A, screens_b as B, screens_c as C
from PIL import Image, ImageDraw, ImageFont
sys.path.insert(0, str(__import__("pathlib").Path(__file__).resolve().parent))
from kit import shape, font as kfont

OUT = str(__import__("pathlib").Path(__file__).resolve().parents[1] / "previews")
os.makedirs(OUT, exist_ok=True)

SCREENS = [
    ("01-home", A.s01_home, "خانه — اسکرول عمودی، سه ورودی مستقیم"),
    ("02-last-scans-list", A.s02_scans_list, "آخرین اسکن‌ها — فهرست"),
    ("03-last-scans-grid", A.s03_scans_grid, "آخرین اسکن‌ها — شبکه"),
    ("04-gallery-picker", A.s04_gallery_picker, "ورود از گالری — انتخاب‌گر مستقیم"),
    ("05-pdf-picker", A.s05_pdf_picker, "ورود PDF — SAF"),
    ("06-pdf-pages", A.s06_pdf_pages, "انتخاب صفحه‌های PDF"),
    ("07-crop", A.s07_crop, "برش و تصحیح پرسپکتیو"),
    ("08-processing", A.s08_processing, "پردازش خودکار — ۱۱ مرحله"),
    ("09-viewer-data", B.s09_viewer_data, "نمایشگر — تب داده"),
    ("10-viewer-image", B.s10_viewer_image, "نمایشگر — تب تصویر"),
    ("11-viewer-confidence", B.s11_viewer_conf, "نمایشگر — تب اطمینان"),
    ("12-viewer-export", B.s12_viewer_export, "نمایشگر — تب خروجی"),
    ("13-cell-labeling", B.s13_labeling, "برچسب‌گذاری خانه"),
    ("14-bbox-editing", B.s14_bbox_edit, "ویرایش کادرها"),
    ("15-training-projects", C.s15_training_home, "پروژه‌های آموزشی"),
    ("16-detect-cells", C.s16_detect, "تشخیص خودکار جدول و خانه‌ها"),
    ("17-dataset-export", C.s17_export_dataset, "صدور دادهٔ آموزشی"),
    ("18-models", C.s18_models, "مدیریت مدل‌ها"),
    ("19-model-install", C.s19_model_install, "نصب مدل ONNX"),
    ("20-processing-settings", C.s20_processing_settings, "تنظیمات پردازش"),
    ("21-technical-settings", C.s21_technical_settings, "تنظیمات فنی"),
    ("22-technical-reports", C.s22_reports, "گزارش‌های فنی"),
    ("23-clear-reports", C.s23_clear_dialog, "تأیید پاک‌کردن گزارش‌ها"),
    ("24-states", C.s24_states, "حالت‌های بارگذاری/موفقیت/خطا/خالی"),
    ("25-design-system", C.s25_components, "سیستم طراحی v4"),
    ("26-camera", C.s26_camera, "دوربین"),
    ("27-dark-home", C.s27_dark_home, "تم تاریک — خانه"),
]

made, bad = [], []
for name, fn, cap in SCREENS:
    s = fn()
    path = os.path.join(OUT, name + ".png")
    s.save(path)
    ov = s.overlaps()
    if ov and name != "23-clear-reports":     # a modal legitimately sits over text
        bad.append((name, ov[:2]))
    made.append((path, cap))
print("rendered", len(made), "screens; collisions:", bad)
