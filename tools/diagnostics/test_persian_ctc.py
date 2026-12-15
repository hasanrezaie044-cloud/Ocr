import itertools
import unittest
import numpy as np
from audit_persian_ctc import log_probs, sequence_logp, greedy_spans


class CtcAuditTest(unittest.TestCase):
    def test_forward_matches_exhaustive_paths_including_repeats(self):
        rng=np.random.default_rng(42)
        # Only blank, zero and one have mass; enumerate all 3^4 paths.
        p=rng.uniform(.1,1,(4,3));p/=p.sum(axis=1,keepdims=True)
        lp=np.full((4,11),-np.inf);lp[:,:3]=np.log(p)
        sums={}
        for path in itertools.product(range(3),repeat=4):
            text=''.join(str(c-1) for i,c in enumerate(path) if c and (i==0 or c!=path[i-1]))
            mass=np.prod([p[i,c] for i,c in enumerate(path)])
            sums[text]=sums.get(text,0)+mass
        for text,mass in sums.items():
            self.assertAlmostEqual(np.exp(sequence_logp(lp,text)),mass,places=12)
        self.assertEqual(sequence_logp(lp,'1111'),-np.inf)

    def test_spans_keep_blank_separated_repeat(self):
        logits=np.full((5,11),-10.);logits[np.arange(5),[2,2,0,2,0]]=10
        spans=greedy_spans(log_probs(logits))
        self.assertEqual([s['label'] for s in spans],['1','blank','1','blank'])
        self.assertEqual(spans[0]['end_exclusive'],2)

    def test_invalid_logits_and_text(self):
        for value in (np.nan,np.inf,-np.inf):
            a=np.zeros((2,11));a[0,0]=value
            with self.assertRaises(ValueError):log_probs(a)
        with self.assertRaises(ValueError):log_probs(np.zeros((2,10)))
        with self.assertRaises(ValueError):sequence_logp(np.zeros((2,11)),'x')
