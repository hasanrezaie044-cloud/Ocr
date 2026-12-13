#!/usr/bin/env python3
"""Measure, on a real photograph, exactly what DocumentDetector's stages see.

This exists because the two failures that matter most -- "برگه پیدا نشد" and
"تمام تصویر پردازش شد" -- are decided by a handful of numbers, and every one of
them is cheap to measure outside the app:

  * the Otsu split of the working frame and how much of the frame the bright
    class covers (this is what sends `paperExtent`/`extentQuad` home empty);
  * the brightness step across a proposed outline, in the same units as
    `DocumentDetector.hasBrightnessStep` (positive step = the sheet is brighter
    than what surrounds it) against its 0.22 accept bar;
  * the gradient picture at several thresholds, and whether any large
    connected region has a page-like bounding box at each of them.

The Kotlin cannot be run outside CI, so a wrong threshold costs a ten-minute
round trip to discover.  This script reproduces the measurements in Python at
full resolution, which is where the numbers have to be taken: the app works at
a fixed 420 px width, but the *input* is a 2400x1800 sensor frame and a photo
downscaled for a screenshot is not the same evidence.

Usage:

    python3 tools/bench/diagnose_detection.py samples/frame-2400x1800.jpg
    python3 tools/bench/diagnose_detection.py photo.jpg --quad 180,250,660,255,672,830,176,820

`--quad` is TL,TR,BR,BL as x,y pairs in the *source* image's coordinates; it
reports the brightness step that quad would need to pass.  Without it only the
mask measurements run.

Requires Pillow (the same dependency `prepare_images.py` already has).  Nothing
here is imported by the app or by the tests.
"""
import argparse
import sys

try:
    from PIL import Image
except ImportError:  # pragma: no cover
    sys.exit("Pillow is required: python3 -m pip install pillow")

WORK_WIDTH = 420          # DocumentDetector.WORK_WIDTH
MIN_BRIGHTNESS_STEP = 0.22  # DocumentDetector.MIN_BRIGHTNESS_STEP
MIN_AREA_FRACTION = 0.12    # DocumentDetector.MIN_AREA_FRACTION


# --------------------------------------------------------------------- images

def load_gray(path, width=None):
    img = Image.open(path).convert("L")
    src = img.size
    if width and img.width > width:
        img = img.resize((width, round(img.height * width / img.width)), Image.BILINEAR)
    return img, src


def px(img, x, y):
    x = min(max(int(x), 0), img.width - 1)
    y = min(max(int(y), 0), img.height - 1)
    return img.getpixel((x, y))


def box_blur(img, r):
    """Mean filter via an integral image (same window as ImageOps.boxBlur)."""
    w, h = img.size
    d = list(img.tobytes())
    integ = [0] * ((w + 1) * (h + 1))
    for y in range(h):
        row = 0
        for x in range(w):
            row += d[y * w + x]
            integ[(y + 1) * (w + 1) + x + 1] = integ[y * (w + 1) + x + 1] + row
    out = Image.new("L", (w, h))
    o = [0] * (w * h)
    for y in range(h):
        y0 = max(0, y - r)
        y1 = min(h, y + r + 1)
        for x in range(w):
            x0 = max(0, x - r)
            x1 = min(w, x + r + 1)
            s = (integ[y1 * (w + 1) + x1] - integ[y0 * (w + 1) + x1]
                 - integ[y1 * (w + 1) + x0] + integ[y0 * (w + 1) + x0])
            o[y * w + x] = s // ((x1 - x0) * (y1 - y0))
    out.putdata(o)
    return out


def otsu(img):
    hist = [0] * 256
    for v in img.tobytes():
        hist[v] += 1
    total = img.width * img.height
    s = sum(i * hist[i] for i in range(256))
    sum_b = 0.0
    w_b = 0
    best = -1.0
    thr = 128
    for i in range(256):
        w_b += hist[i]
        if w_b == 0:
            continue
        w_f = total - w_b
        if w_f == 0:
            break
        sum_b += i * hist[i]
        m_b = sum_b / w_b
        m_f = (s - sum_b) / w_f
        between = w_b * w_f * (m_b - m_f) ** 2
        if between > best:
            best = between
            thr = i
    return thr


def dilate(mask, w, h, k):
    r = max(1, k // 2)
    out = list(mask)
    for y in range(h):
        for x in range(w):
            if mask[y * w + x]:
                continue
            hit = False
            for dy in range(-r, r + 1):
                yy = y + dy
                if yy < 0 or yy >= h:
                    continue
                base = yy * w
                for dx in range(-r, r + 1):
                    xx = x + dx
                    if 0 <= xx < w and mask[base + xx]:
                        hit = True
                        break
                if hit:
                    break
            if hit:
                out[y * w + x] = 1
    return out


def erode(mask, w, h, k):
    r = max(1, k // 2)
    out = list(mask)
    for y in range(h):
        for x in range(w):
            if not mask[y * w + x]:
                continue
            for dy in range(-r, r + 1):
                yy = y + dy
                if yy < 0 or yy >= h:
                    out[y * w + x] = 0
                    break
                base = yy * w
                bad = False
                for dx in range(-r, r + 1):
                    xx = x + dx
                    if xx < 0 or xx >= w or not mask[base + xx]:
                        bad = True
                        break
                if bad:
                    out[y * w + x] = 0
                    break
    return out


def close_mask(mask, w, h, k):
    return erode(dilate(mask, w, h, k), w, h, k)


def largest_regions(mask, w, h, min_area):
    """8-connected components, largest first: (area, minX, minY, maxX, maxY)."""
    seen = [False] * (w * h)
    out = []
    for start in range(w * h):
        if not mask[start] or seen[start]:
            continue
        seen[start] = True
        stack = [start]
        area = 0
        min_x, min_y, max_x, max_y = w, h, -1, -1
        while stack:
            i = stack.pop()
            area += 1
            y, x = divmod(i, w)
            if x < min_x:
                min_x = x
            if x > max_x:
                max_x = x
            if y < min_y:
                min_y = y
            if y > max_y:
                max_y = y
            for dy in (-1, 0, 1):
                yy = y + dy
                if yy < 0 or yy >= h:
                    continue
                for dx in (-1, 0, 1):
                    xx = x + dx
                    if xx < 0 or xx >= w:
                        continue
                    j = yy * w + xx
                    if mask[j] and not seen[j]:
                        seen[j] = True
                        stack.append(j)
        if area >= min_area:
            out.append((area, min_x, min_y, max_x, max_y))
    out.sort(reverse=True)
    return out


# ------------------------------------------------------------------ measuring

def brightness_step(img, quad):
    """Mean inside minus outside, as a share of the inside level.

    Measured on the working frame, exactly like PageLocator.brightnessStep:
    along each side, 25 samples, 3..7 px inside and outside, the outside
    direction being (dy, -dx) for a quad ordered TL,TR,BR,BL on screen.
    """
    w, h = img.size
    in_sum = in_n = 0.0
    out_sum = out_n = 0.0
    for e in range(4):
        a = quad[e]
        b = quad[(e + 1) % 4]
        dx = b[0] - a[0]
        dy = b[1] - a[1]
        length = max(1e-6, (dx * dx + dy * dy) ** 0.5)
        nx = dy / length
        ny = -dx / length
        for k in range(25):
            t = k / 24.0
            x = a[0] + (b[0] - a[0]) * t
            y = a[1] + (b[1] - a[1]) * t
            for d in range(3, 8):
                in_sum += px(img, x - nx * d, y - ny * d)
                in_n += 1
                out_sum += px(img, x + nx * d, y + ny * d)
                out_n += 1
    if in_n < 160 or out_n < 160:
        return None
    inner = in_sum / in_n
    if inner < 1.0:
        return None
    return (inner - out_sum / out_n) / inner


def report(path, quad=None):
    img_full, src = load_gray(path)
    work, _ = load_gray(path, WORK_WIDTH)
    print(f"source {src[0]}x{src[1]}  ->  work {work.width}x{work.height} (WORK_WIDTH={WORK_WIDTH})")
    grad = box_blur(work, 3)
    raw = work.tobytes()
    print(f"mean {sum(raw) / len(raw):.1f}")

    # ---- stage 1: bright class ------------------------------------------
    t = otsu(work)
    w, h = work.size
    bright = [1 if v > t else 0 for v in work.tobytes()]
    frac = sum(bright) / (w * h)
    print(f"\nOTSU of the working frame = {t}   bright class = {frac * 100:.1f} % of frame")
    if t < 90:
        print("  -> brightMask() returns null (threshold floor 90)")
    closed = close_mask(bright, w, h, 7)
    regions = largest_regions(closed, w, h, int(w * h * MIN_AREA_FRACTION))
    print(f"  bright regions >= {MIN_AREA_FRACTION * 100:.0f} %: {len(regions)}")
    for area, x0, y0, x1, y1 in regions[:3]:
        bw, bh = x1 - x0 + 1, y1 - y0 + 1
        print(f"    area={area:7d} bbox=({x0},{y0})-({x1},{y1}) {bw}x{bh} "
              f"fill={area / (bw * bh):.2f} bbox-of-frame={bw * bh / (w * h) * 100:.0f}%")

    # ---- stage 2: gradient ----------------------------------------------
    sm = box_blur(work, 1)
    wd = sm.size[0]
    ht = sm.size[1]
    d = list(sm.tobytes())
    mag = [0.0] * (wd * ht)
    peak = 0.0
    for y in range(1, ht - 1):
        for x in range(1, wd - 1):
            i = y * wd + x
            gx = (d[i - wd + 1] + 2 * d[i + 1] + d[i + wd + 1]) - \
                 (d[i - wd - 1] + 2 * d[i - 1] + d[i + wd - 1])
            gy = (d[i + wd - 1] + 2 * d[i + wd] + d[i + wd + 1]) - \
                 (d[i - wd - 1] + 2 * d[i - wd] + d[i - wd + 1])
            m = (gx * gx + gy * gy) ** 0.5
            mag[i] = m
            if m > peak:
                peak = m
    print(f"\ngradient peak = {peak:.0f}")
    hist = [0] * 256
    for m in mag:
        hist[min(int(m), 255)] += 1
    total = wd * ht
    s = sum(i * hist[i] for i in range(256))
    sum_b = 0.0
    w_b = 0
    best = -1.0
    otsu_t = 128
    for i in range(256):
        w_b += hist[i]
        if w_b == 0:
            continue
        w_f = total - w_b
        if w_f == 0:
            break
        sum_b += i * hist[i]
        m_b = sum_b / w_b
        m_f = (s - sum_b) / w_f
        between = w_b * w_f * (m_b - m_f) ** 2
        if between > best:
            best = between
            otsu_t = i
    print(f"  Otsu on magnitude = {otsu_t}, floor 0.12*peak = {0.12 * peak:.0f}"
          f"  -> edgeMask cuts at {max(otsu_t, 0.12 * peak):.0f}")
    for share in (0.12, 0.20, 0.30, 0.40, 0.50):
        cut = share * peak
        mask = [1 if m > cut else 0 for m in mag]
        f = sum(mask) / (wd * ht)
        big = largest_regions(mask, wd, ht, int(wd * ht * MIN_AREA_FRACTION))
        page_like = [r for r in big
                     if 0.35 <= (r[3] - r[1] + 1) / max(1, (r[4] - r[2] + 1)) <= 2.9]
        print(f"  cut={cut:6.0f} ({share * 100:2.0f}% of peak): mask={f * 100:5.1f}% "
              f"big regions={len(big):2d} page-shaped={len(page_like):2d}")

    # ---- the proposed outline -------------------------------------------
    if quad:
        k = work.width / src[0]
        scaled = [(x * k, y * k) for x, y in quad]
        step = brightness_step(work, scaled)
        area = 0.0
        for i in range(4):
            j = (i + 1) % 4
            area += scaled[i][0] * scaled[j][1] - scaled[j][0] * scaled[i][1]
        area = abs(area) / 2.0
        print(f"\nproposed quad -> {area / (w * h) * 100:.1f} % of the frame")
        if step is None:
            print("  brightness step: not measurable (too little inside or outside)")
        else:
            verdict = "PASS" if step >= MIN_BRIGHTNESS_STEP else "REJECTED"
            print(f"  brightness step = {step:+.3f} (bar {MIN_BRIGHTNESS_STEP:+.2f})  -> {verdict}")
            if step < 0:
                print("  negative: the sheet is DARKER than its surroundings --"
                      " every brightness test in the pipeline is blind to this frame")


def parse_quad(text):
    parts = [p for p in text.replace(" ", "").split(",") if p]
    if len(parts) != 8:
        sys.exit("--quad needs 8 numbers: x1,y1,x2,y2,x3,y3,x4,y4")
    v = [float(p) for p in parts]
    return [(v[i], v[i + 1]) for i in range(0, 8, 2)]


def main(argv):
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("image")
    ap.add_argument("--quad", default=None,
                    help="TL,TR,BR,BL as x,y pairs in source coordinates")
    args = ap.parse_args(argv)
    report(args.image, parse_quad(args.quad) if args.quad else None)


if __name__ == "__main__":
    main(sys.argv[1:])
