import unittest
import numpy as np
from probe_stable_cell_geometry import consensus_quad


class StableGeometryTest(unittest.TestCase):
    def test_equal_weight_no_mutation(self):
        a=np.float32([[0,0],[10,0],[10,10],[0,10]])
        b=a+np.float32([2,4]);copy=a.copy()
        result=consensus_quad(a,b)
        np.testing.assert_array_equal(result,a+np.float32([1,2]))
        np.testing.assert_array_equal(copy,a)

    def test_identical_quads_preserved(self):
        q=np.float32([[1,2],[20,3],[19,25],[0,24]])
        np.testing.assert_array_equal(consensus_quad(q,q),q)

    def test_nonfinite_or_degenerate_rejected(self):
        q=np.float32([[0,0],[10,0],[10,10],[0,10]])
        for value in [float('nan'),float('inf'),float('-inf')]:
            bad=q.copy();bad[0,0]=value
            with self.assertRaises(ValueError):consensus_quad(q,bad)
        with self.assertRaises(ValueError):consensus_quad(np.zeros((4,2)),np.zeros((4,2)))


if __name__=='__main__':unittest.main()
