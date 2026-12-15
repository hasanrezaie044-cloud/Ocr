import unittest
import numpy as np
from audit_persian_tensors import blend,tensor_metrics


class TensorAuditTest(unittest.TestCase):
    def test_blend_endpoints_no_mutation(self):
        a=np.zeros((32,128),np.float32);b=np.ones_like(a)
        np.testing.assert_array_equal(blend(a,b,0),a)
        np.testing.assert_array_equal(blend(a,b,1),b)
        np.testing.assert_array_equal(blend(a,b,.25),np.full_like(a,.25))
        self.assertFalse(a.any());self.assertTrue((b==1).all())
        with self.assertRaises(ValueError):blend(a,b,1.1)

    def test_bbox_centroid_and_empty(self):
        a=np.zeros((32,128),np.float32);a[3,5]=1
        m=tensor_metrics(a,a)
        self.assertEqual(m['baseline']['bbox_positive'],[5,3,6,4])
        self.assertEqual(m['baseline']['centroid_x'],5)
        self.assertEqual(m['mean_abs_delta'],0)
        self.assertIsNone(tensor_metrics(a*0,a*0)['baseline']['centroid_x'])

    def test_invalid_tensor(self):
        for value in (np.nan,np.inf,-np.inf):
            a=np.zeros((32,128),np.float32);a[0,0]=value
            with self.assertRaises(ValueError):tensor_metrics(a,a)
        with self.assertRaises(ValueError):tensor_metrics(np.zeros((1,1)),np.zeros((1,1)))
