import unittest
from audit_persian_regressions import edit_kind, index_rows


class RegressionAuditTest(unittest.TestCase):
    def test_exact_single_edits(self):
        self.assertEqual(edit_kind('2658', '12658'), 'single_insertion')
        self.assertEqual(edit_kind('2472', '24272'), 'single_insertion')
        self.assertEqual(edit_kind('80', '0'), 'single_deletion')
        self.assertEqual(edit_kind('80', '00'), 'substitution')
        self.assertEqual(edit_kind('2558', '3558'), 'substitution')
        self.assertEqual(edit_kind('80', '80'), 'equal')
        self.assertEqual(edit_kind('80', '123'), 'other')

    def test_duplicate_keys_rejected(self):
        row=dict(page='A',row='1',column='km',dx='0',dy='0',variant='runtime',confidence='0.5')
        with self.assertRaises(AssertionError):
            index_rows([row,row])

    def test_nonfinite_confidence_rejected(self):
        for value in ('nan','inf','-inf'):
            row=dict(page='A',row='1',column='km',dx='0',dy='0',variant='runtime',confidence=value)
            with self.assertRaises(AssertionError):
                index_rows([row])
