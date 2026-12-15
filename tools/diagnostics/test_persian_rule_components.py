import unittest
import numpy as np
from probe_persian_rule_components import tall_mask,intervene


class RuleComponentTest(unittest.TestCase):
    def test_fixed_rule_is_separate_from_digit(self):
        a=np.zeros((32,128),np.float32);a[1:31,34:38]=1;a[10:20,55:63]=1
        mask=tall_mask(a,a)
        self.assertEqual(int(mask.sum()),120)
        x=intervene(a,a,mask,'erase_candidate')
        self.assertEqual(float(x.sum()),80)
        self.assertEqual(float(a.sum()),200)
        self.assertTrue((x[:,55:63]==a[:,55:63]).all())

    def test_union_and_reciprocal_swaps(self):
        a=np.zeros((32,128),np.float32);b=a.copy()
        a[1:31,34:38]=.5;b[1:31,34:39]=1;b[10:20,60:65]=1
        mask=tall_mask(a,b)
        self.assertEqual(int(mask.sum()),150)
        inside=intervene(a,b,mask,'baseline_inside')
        outside=intervene(a,b,mask,'baseline_outside')
        np.testing.assert_array_equal(inside[mask],a[mask])
        np.testing.assert_array_equal(inside[~mask],b[~mask])
        np.testing.assert_array_equal(outside[mask],b[mask])
        np.testing.assert_array_equal(outside[~mask],a[~mask])

    def test_center_tall_stroke_not_selected_and_bad_inputs(self):
        a=np.zeros((32,128));a[:,60:63]=1
        self.assertFalse(tall_mask(a,a).any())
        for v in (np.nan,np.inf,-np.inf):
            b=a.copy();b[0,0]=v
            with self.assertRaises(ValueError):tall_mask(a,b)
        with self.assertRaises(ValueError):intervene(a,a,a>0,'unknown')
