import unittest
import numpy as np
from audit_persian_strokes import topology


class StrokeAuditTest(unittest.TestCase):
    def test_known_components_and_threshold(self):
        a=np.zeros((32,128),np.float32);a[2:5,4:6]=.5;a[9,10]=1
        r=topology(a,.5)
        self.assertEqual(r['pixels'],7);self.assertEqual(r['components'],2)
        self.assertEqual(r['parts'][0],dict(area=6,bbox=[4,2,6,5]))
        self.assertEqual(topology(a,.8)['pixels'],1)

    def test_band_coordinates_remain_global_and_no_mutation(self):
        a=np.zeros((32,128),np.float32);a[1,40]=1
        before=a.copy();r=topology(a,.2,32,64)
        self.assertEqual(r['parts'][0]['bbox'],[40,1,41,2])
        np.testing.assert_array_equal(a,before)
        self.assertEqual(topology(a,.2,64,96)['components'],0)

    def test_invalid_values(self):
        for v in (np.nan,np.inf,-np.inf):
            a=np.zeros((32,128));a[0,0]=v
            with self.assertRaises(ValueError):topology(a,.5)
        with self.assertRaises(ValueError):topology(np.zeros((32,128)),0)
