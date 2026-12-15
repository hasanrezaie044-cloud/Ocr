import unittest
import numpy as np
from audit_persian_regions import patch


class RegionAuditTest(unittest.TestCase):
    def test_only_selected_band_changes_and_inputs_survive(self):
        a=np.zeros((32,128),np.float32);b=np.ones_like(a)
        x=patch(a,b,32,64)
        self.assertTrue((x[:,32:64]==1).all())
        self.assertFalse(x[:,:32].any());self.assertFalse(x[:,64:].any())
        self.assertFalse(a.any());self.assertTrue((b==1).all())

    def test_reciprocal_full_patch(self):
        a=np.zeros((32,128));b=np.ones_like(a)
        np.testing.assert_array_equal(patch(a,b,0,128),b)
        np.testing.assert_array_equal(patch(b,a,0,128),a)

    def test_invalid_band_shape_or_nonfinite(self):
        a=np.zeros((32,128))
        for start,end in [(-1,32),(32,32),(64,32),(96,129)]:
            with self.assertRaises(ValueError):patch(a,a,start,end)
        for v in [np.nan,np.inf,-np.inf]:
            b=a.copy();b[0,0]=v
            with self.assertRaises(ValueError):patch(a,b,32,64)
        with self.assertRaises(ValueError):patch(a,np.zeros((1,128)),0,32)
