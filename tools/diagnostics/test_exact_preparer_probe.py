import unittest
import numpy as np
from exact_preparer_probe import remove_crop_rules


class CropRuleAblationTest(unittest.TestCase):
    def test_white_image_unchanged(self):
        source = np.full((40, 80), 255, np.uint8)
        cleaned, count = remove_crop_rules(source)
        np.testing.assert_array_equal(source, cleaned)
        self.assertEqual(count, 0)

    def test_long_border_removed_and_interior_preserved(self):
        source = np.full((40, 80), 255, np.uint8)
        source[1, :] = 0
        source[10:30, 35:40] = 0
        original = source.copy()
        cleaned, count = remove_crop_rules(source)
        np.testing.assert_array_equal(original, source)
        self.assertEqual(count, 80)
        self.assertTrue((cleaned[1] == 255).all())
        np.testing.assert_array_equal(cleaned[10:30,35:40], source[10:30,35:40])

    def test_short_zero_mark_preserved(self):
        source = np.full((40, 80), 255, np.uint8)
        source[32:35, 65:68] = 0
        cleaned, count = remove_crop_rules(source)
        np.testing.assert_array_equal(source, cleaned)
        self.assertEqual(count, 0)


if __name__ == '__main__': unittest.main()
