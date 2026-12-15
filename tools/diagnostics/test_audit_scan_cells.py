import unittest
import numpy as np
from audit_scan_cells import kotlin_input, decode


class AuditProbeTest(unittest.TestCase):
    def test_uniform_cell_is_empty(self):
        for value in (0, 128, 255):
            self.assertIsNone(kotlin_input(np.full((40, 100), value, np.uint8)))

    def test_tensor_is_finite_centered_and_normalized(self):
        cell = np.full((40, 100), 255, np.uint8)
        cell[10:30, 47:53] = 0
        tensor = kotlin_input(cell)
        self.assertEqual((32, 128), tensor.shape)
        self.assertTrue(np.isfinite(tensor).all())
        self.assertEqual(1., float(tensor.max()))
        self.assertTrue((tensor[:, :14] == 0).all())
        self.assertTrue((tensor[:, -14:] == 0).all())

    def test_ctc_collapses_only_adjacent_repeats_and_skips_blank(self):
        logits = np.full((6, 11), -5., np.float32)
        for t, index in enumerate([10, 10, 0, 10, 1, 1]):
            logits[t, index] = 5
        self.assertEqual('990', decode(logits))


if __name__ == '__main__':
    unittest.main()
