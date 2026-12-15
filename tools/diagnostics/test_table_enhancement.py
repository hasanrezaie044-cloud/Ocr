import unittest
import numpy as np
from probe_table_rectification import enhance_ink


class EnhancementTest(unittest.TestCase):
    def test_preserves_shape_type_and_does_not_mutate_input(self):
        page=np.full((60,100),210,np.uint8)
        page[20:40,30:33]=70
        original=page.copy()
        outputs=enhance_ink(page)
        np.testing.assert_array_equal(page,original)
        self.assertEqual(len(outputs),3)
        for result in outputs.values():
            self.assertEqual(result.shape,page.shape)
            self.assertEqual(result.dtype,np.uint8)
        self.assertLess(int(outputs['warp_contrast'][25,31]),int(page[25,31]))
        self.assertGreater(int(outputs['warp_contrast'][5,5]),int(page[5,5]))

    def test_uniform_white_and_black_are_preserved(self):
        for fill in [0,255]:
            page=np.full((30,50),fill,np.uint8)
            for result in enhance_ink(page).values():
                np.testing.assert_array_equal(result,page)

    def test_rejects_color_input(self):
        with self.assertRaises(ValueError):
            enhance_ink(np.zeros((20,30,3),np.uint8))
