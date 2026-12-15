import unittest
import numpy as np
from probe_persian_components import resize_component


class PersianComponentTest(unittest.TestCase):
    def test_empty_map_stays_empty(self):
        out=resize_component(np.zeros((40,100),np.float32))
        self.assertEqual(out.shape,(32,128));self.assertTrue((out==0).all())

    def test_resize_keeps_margin_range_and_input(self):
        ink=np.zeros((40,100),np.float32);ink[10:30,40:55]=200
        original=ink.copy()
        for bbox in [False,True]:
            out=resize_component(ink,bbox)
            self.assertTrue(np.isfinite(out).all())
            self.assertEqual(float(out.max()),1.)
            self.assertGreaterEqual(float(out.min()),0.)
            self.assertTrue((out[:,:14]==0).all());self.assertTrue((out[:,-14:]==0).all())
        np.testing.assert_array_equal(original,ink)

    def test_rejects_invalid_ink(self):
        for value in [float('nan'),float('inf'),float('-inf'),-1]:
            ink=np.zeros((10,20),np.float32);ink[0,0]=value
            with self.assertRaises(ValueError):resize_component(ink)
