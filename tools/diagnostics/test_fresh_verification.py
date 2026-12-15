import json
from pathlib import Path
import unittest
from probe_existing_text_on_digits import canonical_numeric


class FreshVerificationTest(unittest.TestCase):
    def test_numeric_normalization_preserves_zero_and_script_values(self):
        for raw,expected in [('۰','0'),('٠','0'),('00120','120'),('۱۲۰','120'),('١٢٠','120'),(' ۹۲۹ ','929')]:
            self.assertEqual(canonical_numeric(raw),expected)

    def test_rejects_non_numeric_instead_of_stripping_it(self):
        for raw in ['', '80 km','80/0','8.0','-80','۸۰الف']:
            self.assertEqual(canonical_numeric(raw),'')

    def test_frozen_labels_have_three_distinct_sources_and_120_cells(self):
        root=Path(__file__).resolve().parents[2]
        data=json.loads((root/'reports/preprocessing-parity/fresh-labels.json').read_text())
        pages=data['pages'];self.assertEqual(len(pages),3)
        self.assertEqual(len(set(p['source_group'] for p in pages)),3)
        total=0
        for p in pages:
            self.assertEqual(len(p['row_seeds_at_x650']),11)
            for c in ['serial','toll','hours','km']:
                self.assertEqual(len(p[c]),10);total+=len(p[c])
        self.assertEqual(total,120)


if __name__=='__main__':unittest.main()
