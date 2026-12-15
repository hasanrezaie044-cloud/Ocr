import unittest
import numpy as np
from probe_script_routing import script_route
from probe_exact_paddle_digits import decode, CHARS


class ScriptRoutingTest(unittest.TestCase):
    def test_clear_latin_evidence_routes_without_labels(self):
        samples=[(1,'1234',.99),(2,'5678',.99),(3,'9012',.99)]
        self.assertEqual(script_route(samples)['route'],'text')
        self.assertEqual(script_route(list(reversed(samples)))['route'],'text')

    def test_weak_mixed_and_late_evidence_fall_back(self):
        for samples in [[(1,'12',.99)],[(1,'1234',.5),(2,'5678',.5),(3,'9012',.5)],[(4,'1234',.99),(5,'5678',.99),(6,'9012',.99)],[(1,'1234',.99),(2,'5678',.99),(3,'۹۰۱۲',.99)]]:
            self.assertEqual(script_route(samples)['route'],'digits')

    def test_nonfinite_confidence_is_not_evidence(self):
        for value in [float('nan'),float('inf'),float('-inf')]:
            self.assertEqual(script_route([(1,'1234',value),(2,'5678',value),(3,'9012',value)])['route'],'digits')

    def test_non_numeric_strings_do_not_count_as_script_evidence(self):
        self.assertEqual(script_route([(1,'1234x',.99),(2,'5678|',.99),(3,'9012',.99)])['route'],'digits')

    def test_numeric_ctc_repeats_and_blank(self):
        index=CHARS.index('1')
        frames=np.zeros((4,len(CHARS)),np.float32)
        for t,k in enumerate([index,index,0,index]):frames[t,k]=1
        raw,confidence=decode(frames)
        self.assertEqual(raw,'11');self.assertEqual(confidence,1)

    def test_empty_ctc_is_not_invented_zero(self):
        raw,confidence=decode(np.zeros((0,len(CHARS)),np.float32))
        self.assertEqual(raw,'');self.assertEqual(confidence,0)


if __name__=='__main__':unittest.main()
