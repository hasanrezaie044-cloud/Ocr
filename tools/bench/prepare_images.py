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

Run by CI before `./gradlew test`; also runnable by hand:

    python3 tools/bench/prepare_images.py
"""
import glob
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


def save(path_src, width, dest, slug=None):
    img = Image.open(path_src)
    if width and img.width > width:
        img = img.resize((width, round(img.height * width / img.width)), Image.LANCZOS)
    img.convert("L").save(dest)  # PGM (P5) for a single-channel image
    print(f"{os.path.basename(dest)}: {img.width}x{img.height} from {os.path.basename(path_src)}")


REFERENCE_SCANS = (
    "CamScanner ۲۰۲۶-۱۲-۰۸ ۲۲.۴۷.jpg",
    "CamScanner ۲۰۲۶-۱۱-۱۲ ۲۳.۳۰.jpg",
    "SnapScanner 13-11-2026 18_51_5.jpg",
    "SnapScanner 13-11-2026 14_58_6.jpg",
)


def main():
    os.makedirs(OUT, exist_ok=True)
    # Every scan of this form that the repository ships.  One reference is an
    # anecdote; four are a benchmark, and they come from two different
    # competing apps, so the numbers are not one product's preprocessing.
    for i, name in enumerate(REFERENCE_SCANS):
        path = os.path.join(SAMPLES, name)
        if not os.path.exists(path):
            print(f"missing reference scan: {name}")
            continue
        save(path, 1700, os.path.join(OUT, f"scan{i}.pgm"))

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
        save(path, width, os.path.join(OUT, dest))

    photo = find("۲۳۳۵۴۷")
    if not photo:
        candidates = [p for p in jpegs()
                      if not any(x.lower() in os.path.basename(p).lower()
                                 for x in ("CamScanner", "SnapScanner", "Screenshot"))]
        photo = max(candidates, key=os.path.getsize) if candidates else None
    if not photo:
        sys.exit("no camera photograph in samples/")
    save(photo, 0, os.path.join(OUT, "photo_capture.pgm"))


if __name__ == "__main__":
    main()
