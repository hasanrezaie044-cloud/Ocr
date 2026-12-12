# -*- coding: utf-8 -*-
import sys, os
sys.path.insert(0, str(__import__("pathlib").Path(__file__).resolve().parent))
import screens_a as A, screens_b as B, screens_c as C

OUT = str(__import__("pathlib").Path(__file__).resolve().parents[1] / "previews")
os.makedirs(OUT, exist_ok=True)
SCREENS = [
    ("01-home", A.s01_home, ""), ("02-last-scans-list", A.s02_scans_list, "last scans · list"),
    ("03-last-scans-grid", A.s03_scans_grid, "last scans · grid"),
    ("04-gallery-picker", A.s04_gallery_picker, "photo picker"), ("05-pdf-picker", A.s05_pdf_picker, "SAF"),
    ("06-pdf-pages", A.s06_pdf_pages, "pdf pages"), ("07-crop", A.s07_crop, "crop"),
    ("08-processing", A.s08_processing, "processing"),
    ("09-viewer-data", B.s09_viewer_data, "viewer data"), ("10-viewer-image", B.s10_viewer_image, "viewer image"),
    ("11-viewer-confidence", B.s11_viewer_conf, "viewer confidence"), ("12-viewer-export", B.s12_viewer_export, "viewer export"),
    ("13-cell-labeling", B.s13_labeling, "labeling"), ("14-bbox-editing", B.s14_bbox_edit, "bbox edit"),
    ("15-training-projects", C.s15_training_home, "training"), ("16-detect-cells", C.s16_detect, "detect"),
    ("17-dataset-export", C.s17_export_dataset, "dataset"), ("18-models", C.s18_models, "models"),
    ("19-model-install", C.s19_model_install, "install"), ("20-processing-settings", C.s20_processing_settings, "pipeline"),
    ("21-technical-settings", C.s21_technical_settings, "technical"), ("22-technical-reports", C.s22_reports, "reports"),
    ("23-clear-reports", C.s23_clear_dialog, "confirm"), ("24-states", C.s24_states, "states"),
    ("25-design-system", C.s25_components, "system"), ("26-camera", C.s26_camera, "camera"),
    ("27-dark-home", C.s27_dark_home, "dark home"),
]
bad = []
for name, fn, cap in SCREENS:
    s = fn()
    s.save(os.path.join(OUT, name + ".png"))
    ov = s.overlaps()
    if ov and name != "23-clear-reports":
        bad.append((name, len(ov), ov[0][1][:18]))
    print(name, len(ov))
print("BAD", bad)
