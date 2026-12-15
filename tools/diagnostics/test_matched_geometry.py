import unittest
import cv2
import numpy as np
from probe_matched_geometry import crop_quad, extract
from extract_cells import warp_fixed


class MatchedGeometryTest(unittest.TestCase):
    def test_reference_crop_exactly_matches_previous_helper(self):
        image=np.arange(100*200,dtype=np.uint8).reshape(100,200)
        top=(.02,10.0);bottom=(.03,60.0)
        actual=extract(image,crop_quad(top,bottom,30,110),(56,130))
        expected=warp_fixed(image,top,bottom,30,110,56,130)
        np.testing.assert_array_equal(actual,expected)

    def test_projected_quad_roundtrip_is_in_original_frame(self):
        q=crop_quad((.02,10.0),(.03,60.0),30,110)
        matrix=np.array([[1.02,.03,-10],[.01,.99,-20],[.0001,.0002,1]],np.float64)
        mapped=cv2.perspectiveTransform(q[None],matrix)
        recovered=cv2.perspectiveTransform(mapped,np.linalg.inv(matrix))[0]
        np.testing.assert_allclose(recovered,q,atol=1e-4)


if __name__=='__main__': unittest.main()
