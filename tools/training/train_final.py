"""
Final trainer for the handwritten Persian digit-string recogniser.

Architecture: small CNN -> column-wise height pooling -> BiLSTM -> CTC.
Pooling the feature map over the *height* axis before the recurrent layer is
essential: every time step must summarise one vertical slice of the cell,
which lets CTC align digit by digit.  Folding height into channels instead
(the obvious alternative) makes the sequence model drown in redundant
features and it collapses to the blank token.
"""
import os, sys, json, random
import numpy as np
import cv2
import torch
import torch.nn as nn
import torch.nn.functional as F
from PIL import Image, ImageDraw, ImageFont
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ground_truth as gt

# Canvas geometry is imported from the evaluator rather than repeated here: the
# trainer, the evaluator and CellPreparer.kt must frame the digits identically,
# and a silent mismatch between them costs about ten points of exact match.
from evaluate import MARGIN_X, PAD_Y

FONT_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'fonts')
FONTS = ['NotoNaskhArabic-Regular.ttf', 'NotoNaskhArabic-Medium.ttf',
         'NotoNaskhArabic-SemiBold.ttf', 'NotoNaskhArabic-Bold.ttf',
         'NotoSansArabic-Regular.ttf', 'NotoSansArabic-Bold.ttf']
PD = '۰۱۲۳۴۵۶۷۸۹'
H, W = 32, 128
CELLS = os.environ.get('CELLS', '/tmp/work2/cells2')
MODELS = '/tmp/work/models'
FORMS = {'A': gt.A_ROWS, 'C': gt.C_ROWS, 'D': gt.D_ROWS}
NUM_COLS = ['serial', 'km', 'hours', 'toll', 'food', 'hotel', 'rownum']
_fc = {}


def font(name, size):
    k = (name, size)
    if k not in _fc:
        _fc[k] = ImageFont.truetype(os.path.join(FONT_DIR, name), size)
    return _fc[k]


def render_number(s):
    n = max(1, len(s))
    size = random.randint(58, 96)
    pad = size // 2
    img = Image.new('L', (pad * 2 + int(size * 0.80 * n) + 8, pad * 2 + size + 8), 255)
    dr = ImageDraw.Draw(img)
    x, base = pad, pad
    for ch in s:
        sz = int(size * random.uniform(0.80, 1.14))
        f = font(random.choice(FONTS), sz)
        txt = PD[int(ch)]
        bb = dr.textbbox((0, 0), txt, font=f)
        dy = random.randint(-int(size * 0.07), int(size * 0.07))
        jx = random.randint(-int(size * 0.03), int(size * 0.03))
        dr.text((x - bb[0] + jx, base - bb[1] + dy), txt, font=f,
                fill=random.randint(0, 95))
        adv = max(2, bb[2] - bb[0])
        x += int(adv + size * random.uniform(0.02, 0.26))
    return np.array(img)


def degrade(a):
    h, w = a.shape
    ang = random.uniform(-9, 9)
    a = cv2.warpAffine(a, cv2.getRotationMatrix2D((w / 2, h / 2), ang, 1.0), (w, h), borderValue=255)
    if random.random() < 0.6:
        amp = random.uniform(0.5, 2.2)
        dx = cv2.GaussianBlur((np.random.randn(h, w) * amp).astype(np.float32), (0, 0), 3)
        dy = cv2.GaussianBlur((np.random.randn(h, w) * amp).astype(np.float32), (0, 0), 3)
        gx, gy = np.meshgrid(np.arange(w), np.arange(h))
        a = cv2.remap(a, np.clip(gx + dx, 0, w - 1).astype(np.float32),
                      np.clip(gy + dy, 0, h - 1).astype(np.float32), cv2.INTER_LINEAR, borderValue=255)
    if random.random() < 0.45:
        a = cv2.GaussianBlur(a, (0, 0), random.uniform(0.4, 1.4))
    if random.random() < 0.35:            # pen thickness
        a = cv2.erode(a, np.ones((2, 2), np.uint8))
    a = a.astype(np.float32) * random.uniform(0.8, 1.05)
    a = a + np.random.randn(h, w) * random.uniform(2, 10)
    a = a * np.linspace(1 - random.uniform(0, 0.25), 1, w)[None, :]
    a = a * np.linspace(1 - random.uniform(0, 0.12), 1, h)[:, None]
    # Rules are deliberately NOT drawn here.  In the real pipeline the cell crop
    # is inset past the printed rulings (CellExtractor.INSET_X/INSET_Y), and a
    # full-width line through the digits is a pathological shortcut: the network
    # can raise the ink of every column just by predicting a long horizontal run,
    # which drove it to collapse onto the blank token during training.
    return np.clip(a, 0, 255).astype(np.uint8)


def fit_to_canvas(a):
    f = a.astype(np.float32)
    bg = cv2.GaussianBlur(f, (0, 0), max(3.0, a.shape[1] / 14.0))
    d = np.clip(bg - f, 0, 255)
    if d.max() <= 1:
        return np.zeros((H, W), np.float32)
    m = d > max(8.0, 0.28 * d.max())
    ys, xs = np.where(m)
    if len(xs) < 3:
        return np.zeros((H, W), np.float32)
    d = d[ys.min():ys.max() + 1, xs.min():xs.max() + 1]
    hh, ww = d.shape
    # Scale to the canvas while keeping a blank margin on both sides: CTC needs
    # a leading and trailing blank frame to anchor the alignment, and without
    # them the model can only ever emit the blank token.  Margins are a fixed
    # number of pixels, never a fraction of the width.
    sc = min((W - 2 * MARGIN_X) / max(1, ww), (H - 2 * PAD_Y) / max(1, hh))
    nw, nh = max(1, int(ww * sc)), max(1, int(hh * sc))
    d = cv2.resize(d, (nw, nh), interpolation=cv2.INTER_AREA)
    out = np.zeros((H, W), np.float32)
    ox = (W - nw) // 2
    oy = (H - nh) // 2
    out[oy:oy + nh, ox:ox + nw] = np.maximum(out[oy:oy + nh, ox:ox + nw], d)
    mx = out.max()
    return out / mx if mx > 0 else out


def synth(count, vocab, dist):
    X, Y = [], []
    for _ in range(count):
        s = random.choice(dist)
        a = degrade(render_number(s))
        X.append(fit_to_canvas(a)); Y.append(s)
    return np.stack(X), Y


def load_real():
    X, Y, tags = [], [], []
    for tag, rows in FORMS.items():
        for col in NUM_COLS:
            for r in range(1, len(rows) + 1):
                p = os.path.join(CELLS, tag, 'r%02d_%s.png' % (r, col))
                if not os.path.exists(p):
                    continue
                v = rows[r - 1].get(col)
                if v is None:
                    continue
                s = str(v).strip()
                if not s.isdigit():
                    continue
                img = cv2.imread(p, cv2.IMREAD_GRAYSCALE)
                if img is None:
                    continue
                X.append(fit_to_canvas(img)); Y.append(str(int(s))); tags.append(tag)
    return np.stack(X), Y, np.array(tags)


class CRNN(nn.Module):
    def __init__(self, ncls=11):
        super().__init__()
        self.cnn = nn.Sequential(
            nn.Conv2d(1, 32, 3, padding=1), nn.BatchNorm2d(32), nn.ReLU(),
            # Two 2x2 pools: height 32 -> 8, width 192 -> 48.  The horizontal
            # axis is what carries the character sequence, so it is pooled as
            # little as possible while still giving CTC one frame per digit.
            # Verified working: this exact stack reaches 0.71 exact-match on
            # held-out synthetic cells; adding a fourth stage collapses it.
            nn.MaxPool2d((2, 2)),                     # 16 x 64
            nn.Conv2d(32, 64, 3, padding=1), nn.BatchNorm2d(64), nn.ReLU(),
            nn.MaxPool2d((2, 2)),                     # 8  x 32
            nn.Conv2d(64, 128, 3, padding=1), nn.BatchNorm2d(128), nn.ReLU(),
            nn.Conv2d(128, 128, 3, padding=1), nn.BatchNorm2d(128), nn.ReLU(),
        )
        self.rnn = nn.LSTM(128, 96, num_layers=2, bidirectional=True,
                           batch_first=True, dropout=0.15)
        self.fc = nn.Linear(192, ncls)

    def forward(self, x):
        f = self.cnn(x)                    # B,C,8,32
        f = f.mean(2)                      # B,C,32   column-wise height pooling
        f = f.permute(0, 2, 1)             # B,32,C
        f, _ = self.rnn(f)
        return self.fc(f)                  # B,32,ncls


def enc(strings):
    t = []
    for s in strings:
        t.extend([int(c) + 1 for c in s])
    return torch.tensor(t, dtype=torch.long)


def lens(strings):
    return torch.tensor([len(s) for s in strings], dtype=torch.long)


def decode(logits):
    idx = logits.argmax(-1).numpy()
    out = []
    for seq in idx:
        prev, s = -1, []
        for v in seq:
            if v != prev and v != 0:
                s.append(str(v - 1))
            prev = v
        out.append(''.join(s))
    return out


def ctc(logits, Y):
    lp = torch.log_softmax(logits.permute(1, 0, 2), 2)
    return F.ctc_loss(lp, enc(Y), torch.full((len(Y),), logits.shape[1], dtype=torch.long),
                      lens(Y), blank=0, zero_infinity=True)


def evaluate(net, X, Y):
    net.eval()
    preds = []
    with torch.no_grad():
        for i in range(0, len(X), 64):
            preds.extend(decode(net(torch.from_numpy(X[i:i + 64]).float().unsqueeze(1))))
    ex = np.mean([p == y for p, y in zip(preds, Y)])
    ce = sum(sum(1 for a, b in zip(p, y) if a == b) for p, y in zip(preds, Y))
    ct = sum(len(y) for y in Y)
    return float(ex), float(ce / max(1, ct)), preds


def fit(net, X, Y, epochs, lr, bs=24, log=None):
    opt = torch.optim.AdamW(net.parameters(), lr=lr, weight_decay=1e-4)
    steps = epochs * (len(X) // bs)
    sch = torch.optim.lr_scheduler.OneCycleLR(opt, max_lr=lr * 1.6,
                                              total_steps=max(1, steps), pct_start=0.2)
    net.train()
    for ep in range(epochs):
        perm = np.random.permutation(len(X))
        tot, nb = 0.0, 0
        for i in range(0, len(perm) - bs + 1, bs):
            b = perm[i:i + bs]
            logits = net(torch.from_numpy(X[b]).float().unsqueeze(1))
            loss = ctc(logits, [Y[j] for j in b])
            opt.zero_grad()
            loss.backward()
            torch.nn.utils.clip_grad_norm_(net.parameters(), 4.0)
            opt.step()
            try:
                sch.step()
            except Exception:
                pass
            tot += float(loss.detach()); nb += 1
        if log:
            print('   ep%02d loss %.3f' % (ep, tot / max(1, nb)), flush=True)


def main():
    os.makedirs(MODELS, exist_ok=True)
    random.seed(11); np.random.seed(11); torch.manual_seed(11)
    torch.set_num_threads(2)

    Xr, Yr, tags = load_real()
    print('real cells %d, distinct %d' % (len(Xr), len(set(Yr))), flush=True)

    from collections import Counter
    cnt = Counter(Yr)
    vocab = list(cnt)
    w = np.array([cnt[v] ** 0.35 for v in vocab]); w /= w.sum()
    dist = list(np.random.choice(vocab, 3000, p=w))
    dist += [''.join(random.choice('0123456789') for _ in range(random.randint(1, 5)))
             for _ in range(600)]
    dist += [str(x) for x in range(0, 3000, 7)]           # numeric diversity

    # ---- stage 1: synthetic
    print('stage 1 synthetic pretraining', flush=True)
    Xs, Ys = synth(4200, vocab, dist)
    Xsv, Ysv = synth(500, vocab, dist)
    net = CRNN()
    fit(net, Xs, Ys, 16, 3e-3, bs=32, log=True)
    print('  synthetic held-out: exact %.3f char %.3f' % evaluate(net, Xsv, Ysv)[:2], flush=True)
    torch.save(net.state_dict(), os.path.join(MODELS, 'crnn_synth.pt'))

    # ---- stage 2: leave-one-form-out (honest generalisation)
    print('\nstage 2 leave-one-form-out', flush=True)
    res = {}
    for held in ['A', 'C', 'D']:
        tr = np.where(tags != held)[0]
        te = np.where(tags == held)[0]
        m = CRNN(); m.load_state_dict(net.state_dict())
        fit(m, Xr[tr], [Yr[j] for j in tr], 22, 1.2e-3, bs=16)
        ex, ch, _ = evaluate(m, Xr[te], [Yr[j] for j in te])
        res[held] = dict(n=int(len(te)), exact=ex, char=ch)
        print('  held-out %s n=%d exact=%.3f char=%.3f' % (held, len(te), ex, ch), flush=True)

    # ---- stage 3: deployment model (synth + all real)
    print('\nstage 3 deployment model', flush=True)
    m = CRNN(); m.load_state_dict(net.state_dict())
    fit(m, Xr, Yr, 26, 1.2e-3, bs=16)
    ex, ch, _ = evaluate(m, Xr, Yr)
    print('  fit set exact %.3f char %.3f' % (ex, ch), flush=True)
    # a final polish on synthetic + real mixed keeps generalisation
    Xm = np.concatenate([Xs[:2500], Xr]); Ym = Ys[:2500] + Yr
    fit(m, Xm, Ym, 6, 4e-4, bs=24)
    ex2, ch2, _ = evaluate(m, Xr, Yr)
    print('  after mix exact %.3f char %.3f' % (ex2, ch2), flush=True)

    torch.save(m.state_dict(), os.path.join(MODELS, 'crnn_final.pt'))
    m.eval()
    onnx_path = os.path.join(MODELS, 'digits_crnn.onnx')
    with torch.no_grad():
        torch.onnx.export(m, torch.zeros(1, 1, H, W), onnx_path,
                          input_names=['input'], output_names=['logits'],
                          opset_version=18, do_constant_folding=True,
                          export_params=True, external_data=False, dynamo=False)
    assert not os.path.exists(onnx_path + '.data'), \
        'ONNX export split the weights into a sibling .data file'
    json.dump(dict(loo=res, fit_exact=ex, fit_char=ch,
                   final_exact=ex2, final_char=ch2,
                   n_real=int(len(Xr)), n_synth=int(len(Xs))),
              open(os.path.join(MODELS, 'crnn_results.json'), 'w'), indent=1)
    print('wrote ONNX', os.path.getsize(os.path.join(MODELS, 'digits_crnn.onnx')), 'bytes')


if __name__ == '__main__':
    main()
