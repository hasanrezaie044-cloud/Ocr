import unittest
import numpy as np
from probe_preprocessing_parity import gaussian_ink, training_function


class PreprocessingParityTest(unittest.TestCase):
    def test_gaussian_uniform_has_no_ink(self):
        for value in [0,128,255]:
            ink=gaussian_ink(np.full((40,100),value,np.uint8))
            self.assertLess(float(ink.max()),.001)

    def test_training_function_is_finite_and_keeps_canvas_margin(self):
        fit=training_function()
        image=np.full((40,100),255,np.uint8);image[10:30,45:50]=0
        original=image.copy();tensor=fit(image)
        np.testing.assert_array_equal(image,original)
        self.assertEqual(tensor.shape,(32,128))
        self.assertTrue(np.isfinite(tensor).all())
        self.assertGreater(float(tensor.max()),0)
        self.assertLessEqual(float(tensor.max()),1)
        self.assertTrue((tensor[:,:14]==0).all())
        self.assertTrue((tensor[:,-14:]==0).all())

    def test_training_uniform_returns_zero_tensor(self):
        fit=training_function()
        for value in [0,128,255]:
            self.assertTrue((fit(np.full((40,100),value,np.uint8))==0).all())


if __name__=='__main__':unittest.main()
