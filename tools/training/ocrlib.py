"""
Small, dependency-light image preparation helpers shared by the training tools.

Everything here is the Python mirror of what the Android pipeline does in
`ImageOps.kt` / `CellPreparer.kt`.  Keeping the two in step is what makes the
evaluation numbers meaningful for the shipped app; the constants are pinned by
unit tests on the Kotlin side.
"""
import cv2
import numpy as np


def imread(path, max_width=None):
    """Read an image as greyscale, optionally downscaling to a working width."""
    img = cv2.imread(path, cv2.IMREAD_GRAYSCALE)
    if img is None:
        raise IOError('cannot read image: %s' % path)
    if max_width and img.shape[1] > max_width:
        f = max_width / float(img.shape[1])
        img = cv2.resize(img, (max_width, max(1, int(round(img.shape[0] * f)))),
                         interpolation=cv2.INTER_AREA)
    return img


def normalize_bg(gray, radius=None):
    """Divide out uneven illumination (shadows, phone flash falloff)."""
    if radius is None:
        radius = max(12, min(gray.shape) // 40)
    k = 2 * radius + 1
    bg = cv2.morphologyEx(gray, cv2.MORPH_CLOSE,
                          cv2.getStructuringElement(cv2.MORPH_RECT, (k, k)))
    bg = cv2.GaussianBlur(bg, (0, 0), radius / 2.0)
    out = cv2.divide(gray.astype(np.float32), bg.astype(np.float32) + 1e-6)
    out = np.clip(out * 255.0, 0, 255).astype(np.uint8)
    return out


def bin_inv(gray, block=31, c=9):
    """Adaptive binarisation expressed as an *ink* mask (255 = ink).

    THRESH_BINARY_INV on the greyscale image marks pixels that are darker than
    their local mean.  Getting this polarity wrong is subtle: the mask still
    looks like a table, but it is the paper that is white, so every later
    morphology step measures the wrong thing.
    """
    return cv2.adaptiveThreshold(gray, 255, cv2.ADAPTIVE_THRESH_GAUSSIAN_C,
                                 cv2.THRESH_BINARY_INV, block, c)


def estimate_skew(bw, max_deg=6.0, step=0.25):
    """
    Estimate residual rotation from a binary *ink* mask.

    The score is the sum of the squared horizontal projection: when the printed
    rules are level, each rule collapses into one or two very tall bins, so the
    squared sum is large.  When they are tilted the same ink is spread over many
    bins and the score falls.  Maximising it finds the angle that levels the
    table.

    A variance score cannot be used here: rotations are not area preserving at
    the border, so variance rises with any rotation and the search runs to the
    end of its range.
    """
    h, w = bw.shape
    f = 900.0 / max(1, w)
    small = cv2.resize(bw, (max(1, int(w * f)), max(1, int(h * f))),
                       interpolation=cv2.INTER_AREA)
    best, best_score = 0.0, -1.0
    a = -max_deg
    while a <= max_deg + 1e-9:
        M = cv2.getRotationMatrix2D((small.shape[1] / 2, small.shape[0] / 2), a, 1.0)
        r = cv2.warpAffine(small, M, (small.shape[1], small.shape[0]),
                           flags=cv2.INTER_NEAREST, borderValue=0)
        prof = r.astype(np.float64).sum(axis=1)
        score = float(np.sum(prof * prof))
        if score > best_score:
            best_score, best = score, a
        a += step
    return best


def rotate(gray, deg):
    h, w = gray.shape
    M = cv2.getRotationMatrix2D((w / 2, h / 2), deg, 1.0)
    return cv2.warpAffine(gray, M, (w, h), flags=cv2.INTER_CUBIC,
                          borderMode=cv2.BORDER_REPLICATE)


def prepare(path, max_width=None, do_skew=True):
    """
    Full preparation used by the grid detector:
    read -> downscale -> flatten illumination -> ink mask -> deskew.
    """
    gray = imread(path, max_width)
    flat = normalize_bg(gray)
    bw = bin_inv(flat)
    if do_skew:
        ang = estimate_skew(bw)
        if abs(ang) >= 0.25:
            flat = rotate(flat, ang)
            bw = bin_inv(flat)
        else:
            ang = 0.0
    else:
        ang = 0.0
    return flat, bw, ang
