"""Research reference: exact rational Otsu; earliest threshold wins exact ties.
Avoid native IPP/non-IPP floating-point tie differences. Not production integration.
"""
import numpy as np


def inverse_otsu(image):
    assert image.dtype == np.uint8 and image.ndim == 2 and image.size
    histogram = np.bincount(image.ravel(), minlength=256)
    total = int(image.size)
    weighted_sum = sum(i * int(n) for i, n in enumerate(histogram))
    count_low = sum_low = best_numerator = threshold = 0
    best_denominator = 1
    for t, count in enumerate(histogram):
        count_low += int(count)
        sum_low += t * int(count)
        count_high = total - count_low
        if not count_low or not count_high:
            continue
        numerator = (sum_low * total - weighted_sum * count_low) ** 2
        denominator = count_low * count_high
        if numerator * best_denominator > best_numerator * denominator:
            best_numerator, best_denominator, threshold = numerator, denominator, t
    return threshold, np.where(image <= threshold, 255, 0).astype(np.uint8)
