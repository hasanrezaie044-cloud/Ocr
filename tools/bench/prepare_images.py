#!/usr/bin/env python3
"""Prepare the scanner benchmark inputs from the repository's own samples.

The unit tests run on a plain JVM, which — under the Android Gradle plugin —
has no `javax.imageio` and no `BitmapFactory`.  Rather than commit multi-megabyte
decoded copies of images that are *already* in `samples/`, this script converts
the two that matter into PGM (P5, 8-bit grayscale), a format the test can parse
with twenty lines of Kotlin and no dependency at all.

  * the reference: a CamScanner scan of this form, at the 1700 px working width
    the gallery path uses;
  * the photograph: the real phone photograph in `samples/`, at its native
    width (it is only 1848 px wide, and the whole point of the scanner work is
    what happens to a real capture).

It also writes `corners.json`: the **paper** polygon of each fixture, so the
tests can measure where the page locator lands instead of agreeing with it.
Two of those polygons are hand labels (the corners of the white sheet, read off
the 2992^2 photograph and the 825x1030 sofa capture at 2x zoom, verified by
drawing the quad back onto the image); the scans are already cropped pages, so
their polygon is the frame itself and the expected answer is *no crop*.

Run by CI before `./gradlew test`; also runnable by hand:

    python3 tools/bench/prepare_images.py
"""
import glob
import json
import os
import sys

try:
    from PIL import Image
except ImportError:  # pragma: no cover
    sys.exit("Pillow is required: python3 -m pip install pillow")

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SAMPLES = os.path.join(ROOT, "samples")
OUT = os.path.join(ROOT, "app", "src", "test", "resources", "bench")


def jpegs():
    return sorted(glob.glob(os.path.join(SAMPLES, "*.jpg")))


def find(needle, exclude=()):
    hits = [p for p in jpegs()
            if needle in os.path.basename(p)
            and not any(x.lower() in os.path.basename(p).lower() for x in exclude)]
    return max(hits, key=os.path.getsize) if hits else None


# Levels subtracted from `capture-cloth-2400x1800.jpg` for `cloth-dark.pgm`.
# The failing captures measured a mean of 102 and 47 % of pixels below 100; the
# untouched fixture measures 139.9 and 31.3 %, and subtracting 38 gives 102.1
# and 46.5 % with the standard deviation unchanged (51.6 against the device's
# 50), so the only thing this fixture changes is brightness.
DARK_SHIFT = 38


def rotated_quad(points, src_h):
    """The quad of a label, expressed in a 90°-clockwise-rotated frame."""
    moved = [[float(x), float(y)] for x, y in points]
    turn = [[round(src_h - 1 - y, 1), round(x, 1)] for x, y in moved]
    # source TL -> new TR, TR -> BR, BR -> BL, BL -> TL
    return [turn[3], turn[0], turn[1], turn[2]]


def save_gray(img, width, dest):
    """Write an already-decoded `L` image, optionally resized, as PGM."""
    if width and img.width > width:
        img = img.resize((width, round(img.height * width / img.width)), Image.LANCZOS)
    img.save(dest)
    print(f"{os.path.basename(dest)}: {img.width}x{img.height}")
    return img.width, img.height, 1.0


def save_rgb(path_src, width, dest):
    """Write a frame as PPM (P6): the colour path needs the chroma, not just luma."""
    img = Image.open(path_src).convert("RGB")
    if width and img.width > width:
        img = img.resize((width, round(img.height * width / img.width)), Image.LANCZOS)
    with open(dest, "wb") as f:
        f.write(f"P6\n{img.width} {img.height}\n255\n".encode("ascii"))
        f.write(img.tobytes())
    print(f"{os.path.basename(dest)}: {img.width}x{img.height} (colour) from {os.path.basename(path_src)}")
    return img.width, img.height


def save(path_src, width, dest, slug=None):
    img = Image.open(path_src)
    if width and img.width > width:
        img = img.resize((width, round(img.height * width / img.width)), Image.LANCZOS)
    img.convert("L").save(dest)  # PGM (P5) for a single-channel image
    print(f"{os.path.basename(dest)}: {img.width}x{img.height} from {os.path.basename(path_src)}")
    return img.width, img.height, (img.width / Image.open(path_src).width)


# The corners of the **paper** in the two real captures, in *source* pixels,
# ordered TL, TR, BR, BL.  Hand labels: the sheet's own boundary read off a
# 2x-zoom grid and confirmed by drawing the quad back onto the photograph
# (`docs/img/paper-corners-*.jpg`).  They are not the table's printed frame --
# that sits inside this quad by the sheet's margin, and telling the two apart
# is the whole point of the measurement.
PAPER_LABELS = {
    "real-2992-table.jpg": [(121, 535), (2973, 513), (2989, 2514), (137, 2537)],
    "frame-sofa-825.png": [(188, 197), (631, 195), (633, 764), (191, 766)],
}

# The same capture, but the corners of the form's **printed table** inside it.
#
# `capture-cloth-2400x1800.jpg` is the page the app itself stored for a capture it
# could not locate: the sheet lying on a patterned carpet and a table mat, at the
# 2400x1800 the camera delivered, recovered from the searchable PDF the app
# exported for that record (`/DCTDecode` stream, byte-identical to the stored
# page -- the export embeds it untouched).  The raw camera frame was never sent,
# so this processed page is the closest available fixture, and it is enough for
# the question it has to answer: can the ladder find this scene at all?
#
# What the user saw on that record, in order: «برگه پیدا نشد», then a data table
# whose cells came from a narrow strip in the middle of the page and a highlight
# box two printed rows below the row it was asked about.  If the locator finds the
# table here, the ladder can do the scene and the device failure is something the
# capture path feeds it; if it does not, this fixture reproduces the report.
TABLE_LABELS = {
    "capture-cloth-2400x1800.jpg": {
        # the sheet's own edges (blue in docs/img/table-cloth-quads.jpg)
        "paper": [(573, 412), (1820, 395), (1815, 1392), (575, 1400)],
        # the printed table's frame (red in the same image)
        "table": [(636, 498), (1812, 480), (1810, 1356), (630, 1374)],
    },
}


# Pages that are already a whole sheet, contributed from the device side.
#
# `form-page-2130x3007.jpg` is the 2026-12-10 report's own sheet: CamScanner's
# export of the same form the app read as `32 ردیف x 15 ستون، خطوط=۰، ۰ تاریخ`
# on a capture where the sheet was never located.  A clean page of this form is
# what the grid detector claims to handle, so measuring *this* file separates two
# questions the device log could not: does the detector read this sheet at all
# (if not, the fit is the defect), or does it read it only when the page arrives
# as a scan and not as a camera capture (if so, the capture path is the defect).
# 2130x3007 is the native size of the export; 41 horizontal rules at a 62 px
# pitch and 12 vertical rules, counted by hand on projections, so the truth is
# 38 rows x 11 columns.
DEVICE_PAGES = (
    "form-page-2130x3007.jpg",
)


REFERENCE_SCANS = (
    "CamScanner ۲۰۲۶-۱۲-۰۸ ۲۲.۴۷.jpg",
    "CamScanner ۲۰۲۶-۱۱-۱۲ ۲۳.۳۰.jpg",
    "SnapScanner 13-11-2026 18_51_5.jpg",
    "SnapScanner 13-11-2026 14_58_6.jpg",
)


def main():
    os.makedirs(OUT, exist_ok=True)
    fixtures = []
    # Every scan of this form that the repository ships.  One reference is an
    # anecdote; four are a benchmark, and they come from two different
    # competing apps, so the numbers are not one product's preprocessing.
    for i, name in enumerate(REFERENCE_SCANS):
        path = os.path.join(SAMPLES, name)
        if not os.path.exists(path):
            print(f"missing reference scan: {name}")
            continue
        w, h, _ = save(path, 1700, os.path.join(OUT, f"scan{i}.pgm"))
        fixtures.append({
            "file": f"scan{i}.pgm", "w": w, "h": h, "source": name,
            "expect": "no-crop", "paper": [[0, 0], [w, 0], [w, h], [0, h]],
        })

    # The two captures that «برگه پیدا نشد» was reported on.  The first is a
    # 2992x2992 photograph of the form on a wooden floor; the second is the
    # review screen's rendering of the 2400x1800 capture of the same form on a
    # white sofa (the raw frame was never available, so the fixture is the
    # rendering, with the status badge's strip cut off).
    for name, width, dest in (
        ("real-2992-table.jpg", 1100, "real_table.pgm"),
        ("frame-sofa-825.png", 700, "real_sofa.pgm"),
    ):
        path = os.path.join(SAMPLES, name)
        if not os.path.exists(path):
            print(f"missing capture: {name}")
            continue
        w, h, k = save(path, width, os.path.join(OUT, dest))
        label = PAPER_LABELS.get(name)
        if label:
            fixtures.append({
                "file": dest, "w": w, "h": h, "source": name,
                "expect": "crop",
                "paper": [[round(x * k, 1), round(y * k, 1)] for x, y in label],
            })

    # The capture the app could not locate, at its native size: downscaling it
    # would answer a different question than the one the device asked.
    for name, labels in TABLE_LABELS.items():
        path = os.path.join(SAMPLES, name)
        if not os.path.exists(path):
            print(f"missing capture: {name}")
            continue
        slug = os.path.splitext(name)[0]
        w, h, k = save(path, 0, os.path.join(OUT, f"{slug}.pgm"))
        fixtures.append({
            "file": f"{slug}.pgm", "w": w, "h": h, "source": name,
            "expect": "table",
            "paper": [[round(x * k, 1), round(y * k, 1)] for x, y in labels["paper"]],
            "table": [[round(x * k, 1), round(y * k, 1)] for x, y in labels["table"]],
        })

    # ---- the same capture, degraded the way the device measured it --------
    #
    # Two derived fixtures, both from `capture-cloth-2400x1800.jpg`, which the
    # locator does find (LATTICE, table coverage 0.999).  Each changes exactly
    # one thing that the 2026-12-10/11 device reports measured, so the question
    # "is this what breaks the ladder?" has an answer instead of a theory:
    #
    #   * `cloth-dark` — the frame dimmed by 38 levels.  The failing captures
    #     measured `روشنایی=۱۰۲ انحراف=۵۰ تیره=۴۷٫۳٪`; this fixture measures
    #     102.1 / 51.6 / 46.5 %, i.e. the same picture at the brightness the
    #     phone actually recorded.  Composition, geometry and labels unchanged.
    #   * `cloth-rot90` — the frame a quarter turn clockwise.  The still the
    #     pipeline received was rotated 90° (`عکس: … چرخش=90° پردازش=1950x2600`)
    #     while the page the app stored is landscape; if the lattice rung only
    #     looks for horizontal rules, that difference alone decides the report.
    #
    # Neither is asserted: `expect: "measure"` records the numbers and claims
    # nothing until the measurement says which of the two matters.
    cloth = os.path.join(SAMPLES, "capture-cloth-2400x1800.jpg")
    if os.path.exists(cloth):
        src = Image.open(cloth).convert("L")
        dim = src.point(lambda v: max(0, min(255, v - DARK_SHIFT)))
        w, h, _ = save_gray(dim, 0, os.path.join(OUT, "cloth-dark.pgm"))
        fixtures.append({
            "file": "cloth-dark.pgm", "w": w, "h": h,
            "source": "capture-cloth-2400x1800.jpg - %d levels" % DARK_SHIFT,
            "expect": "measure",
            "paper": [[round(x, 1), round(y, 1)] for x, y in TABLE_LABELS["capture-cloth-2400x1800.jpg"]["paper"]],
            "table": [[round(x, 1), round(y, 1)] for x, y in TABLE_LABELS["capture-cloth-2400x1800.jpg"]["table"]],
        })
        rot = src.transpose(Image.ROTATE_270)   # 90° clockwise, exact
        w2, h2, _ = save_gray(rot, 0, os.path.join(OUT, "cloth-rot90.pgm"))
        fixtures.append({
            "file": "cloth-rot90.pgm", "w": w2, "h": h2,
            "source": "capture-cloth-2400x1800.jpg rotated 90° cw",
            # Was `measure` while the ladder failed on it (run 48841275034:
            # NONE, with the device report's exact message).  Now that the
            # ladder retries a quarter turn, the table must be found here too,
            # so the same coverage assertions apply as on the upright capture.
            "expect": "table",
            # a point (x, y) of the source lands at (h - 1 - y, x) of the
            # rotated frame, so the source's TL becomes the new TR, and the
            # quad's TL becomes the source's BL.
            "paper": rotated_quad(TABLE_LABELS["capture-cloth-2400x1800.jpg"]["paper"], src.height),
            "table": rotated_quad(TABLE_LABELS["capture-cloth-2400x1800.jpg"]["table"], src.height),
        })

    # Pages contributed from the device side, at native size: resizing would
    # answer a different question than the one the report asked.
    for name in DEVICE_PAGES:
        path = os.path.join(SAMPLES, name)
        if not os.path.exists(path):
            print(f"missing device page: {name}")
            continue
        slug = os.path.splitext(name)[0]
        w, h, _ = save(path, 0, os.path.join(OUT, f"{slug}.pgm"))
        fixtures.append({
            "file": f"{slug}.pgm", "w": w, "h": h, "source": name,
            "expect": "no-crop", "paper": [[0, 0], [w, 0], [w, h], [0, h]],
        })

    photo = find("۲۳۳۵۴۷")
    if not photo:
        candidates = [p for p in jpegs()
                      if not any(x.lower() in os.path.basename(p).lower()
                                 for x in ("CamScanner", "SnapScanner", "Screenshot"))]
        photo = max(candidates, key=os.path.getsize) if candidates else None
    if not photo:
        sys.exit("no camera photograph in samples/")
    w, h, _ = save(photo, 0, os.path.join(OUT, "photo_capture.pgm"))
    # The app's own processing screenshot: the form is cut off by the frame and
    # the page runs off it, so the correct answer is not to crop to a table.
    fixtures.append({
        "file": "photo_capture.pgm", "w": w, "h": h,
        "source": os.path.basename(photo), "expect": "no-crop",
        "paper": [[0, 0], [w, 0], [w, h], [0, h]],
    })

    # The live-scene frames: three stills from a screen recording of the camera
    # pointed at this form on a carpet, in a metal holder, and on a white floor.
    # They exist because the page here is white *on a white background*, which is
    # the case the grey cascade is weakest at; the colour path needs chroma, so
    # these are written as PPM rather than PGM.
    # The rectified page the app itself produced from a camera capture, taken
    # from the review screen: the sheet's outline was not found and the *table's*
    # printed border was used as the page (PageLocator.Source.LATTICE). Its
    # export carried 37 rows and 11 columns with every date empty, so this file
    # measures what the lattice crop costs downstream.
    for path in sorted(glob.glob(os.path.join(SAMPLES, "live-capture-*.jpg"))):
        slug = os.path.splitext(os.path.basename(path))[0]
        save(path, 0, os.path.join(OUT, f"{slug}.pgm"))

    for path in sorted(glob.glob(os.path.join(SAMPLES, "live-scene-*.jpg"))):
        slug = os.path.splitext(os.path.basename(path))[0]
        save_rgb(path, 0, os.path.join(OUT, f"{slug}.ppm"))

    with open(os.path.join(OUT, "corners.json"), "w", encoding="utf-8") as f:
        json.dump({
            "generated_by": "tools/bench/prepare_images.py",
            "note": ("paper polygon per fixture, TL,TR,BR,BL, in that fixture's own "
                     "pixels; 'crop' means the sheet is in the frame and must be "
                     "found, 'no-crop' means the fixture is already a page, 'table' "
                     "means the sheet's edge cannot be used and the printed table "
                     "must be found instead -- those rows also carry the table's "
                     "own polygon"),
            "fixtures": fixtures,
        }, f, ensure_ascii=False, indent=2)
    print(f"corners.json: {len(fixtures)} fixtures")


if __name__ == "__main__":
    main()
