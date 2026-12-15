import unittest
import numpy as np
from probe_local_intersections import fit_rule, intersection, local_quad
from probe_matched_geometry import crop_quad


class LocalIntersectionTest(unittest.TestCase):
    def test_intersection_satisfies_both_lines(self):
        h=(.03,20);v=(.01,30)
        x,y=intersection(h,v)
        self.assertAlmostEqual(y,h[0]*x+h[1])
        self.assertAlmostEqual(x,v[0]*y+v[1])
        with self.assertRaises(ValueError):intersection((1,0),(1,0))
        with self.assertRaises(ValueError):intersection((float('nan'),0),v)

    def test_missing_rule_rejected(self):
        self.assertIsNone(fit_rule(np.zeros((80,120),np.uint8),(0,20),10,110,True))

    def test_fit_center_of_thick_rule(self):
        mask=np.zeros((80,120),np.uint8);mask[19:22,:]=255
        slope,intercept=fit_rule(mask,(0,20),10,110,True)
        self.assertAlmostEqual(slope,0,places=5)
        self.assertAlmostEqual(intercept,20,places=5)

    def test_fallback_preserves_previous_crop(self):
        res={'bounds':[20,100],'bw':np.zeros((100,140),np.uint8)}
        band=(20,60,(0,20),(0,60))
        q,accepted=local_quad(res,band,0)
        self.assertFalse(accepted)
        np.testing.assert_array_equal(q,crop_quad(band[2],band[3],20,100))


if __name__=='__main__':unittest.main()
