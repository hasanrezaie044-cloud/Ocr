"""A small CRNN (CNN + BiLSTM + CTC) for Persian text lines and digit strings.

Why this architecture, and why it is trainable at all
-----------------------------------------------------
The recognition problem on this form is one line of handwriting per cell: a few
dozen glyphs, no layout, a known alphabet.  A CRNN with a CTC head is the
smallest model that reads such a line without needing character segmentation —
it learns the alignment itself — and it fits in a couple of megabytes, which is
what a phone can load next to PaddleOCR without a memory problem.

The alternative considered was fine-tuning PaddleOCR's PP-OCRv5 Arabic
recognition head.  That model is genuinely trainable upstream, but its training
recipe needs a few hundred thousand lines to move the weights, and its ONNX
export is tied to Paddle's own export path.  A 2 MB CRNN trained on *this* form's
handwriting — the data the phone can actually collect — is the honest choice; the
conclusion is written up in `docs/TRAINING.md` rather than hidden here.

Two shapes, one model
---------------------
``text``   : 48 x 320, full Persian charset (letters, digits, punctuation, ZWNJ)
``digits`` : 32 x 128, ten Persian digits only  (dates, amounts, codes, serials)
Keeping them separate is a product requirement: improving digit reading must not
degrade text reading, and vice versa.
"""
from __future__ import annotations

import torch
import torch.nn as nn
import torch.nn.functional as F

TARGET_SHAPES = {
    "text": (48, 320),
    "digits": (32, 128),
}

DIGIT_CHARSET = "۰۱۲۳۴۵۶۷۸۹"


class TextCRNN(nn.Module):
    def __init__(self, n_classes: int, hidden: int = 128, width: int = 320, height: int = 48):
        super().__init__()
        self.height = height
        self.width = width
        self.cnn = nn.Sequential(
            nn.Conv2d(1, 32, 3, padding=1), nn.BatchNorm2d(32), nn.ReLU(inplace=True),
            nn.MaxPool2d((2, 2)),
            nn.Conv2d(32, 64, 3, padding=1), nn.BatchNorm2d(64), nn.ReLU(inplace=True),
            nn.MaxPool2d((2, 2)),
            nn.Conv2d(64, 128, 3, padding=1), nn.BatchNorm2d(128), nn.ReLU(inplace=True),
            nn.MaxPool2d((2, 1)),                      # height only: keep time resolution
            nn.Conv2d(128, 192, 3, padding=1), nn.BatchNorm2d(192), nn.ReLU(inplace=True),
            nn.MaxPool2d((2, 1)),
            nn.Conv2d(192, 256, 3, padding=1), nn.BatchNorm2d(256), nn.ReLU(inplace=True),
        )
        self.rnn = nn.LSTM(256, hidden, num_layers=2, bidirectional=True, batch_first=True,
                           dropout=0.1)
        self.head = nn.Linear(hidden * 2, n_classes)
        self.time_steps = max(1, width // 4)

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        """x: [B, 1, H, W] ink in [0,1] -> logits [B, T, C]."""
        f = self.cnn(x)
        # Fold the remaining height into the channel axis: every time step must
        # summarise one vertical slice, which is what CTC aligns against.
        b, c, h, w = f.shape
        f = f.mean(dim=2)                                # [B, C, W]
        f = f.permute(0, 2, 1)                           # [B, W, C]
        out, _ = self.rnn(f)
        return self.head(out)

    def input_lengths(self, batch: int, device: torch.device) -> torch.Tensor:
        return torch.full((batch,), self.time_steps, dtype=torch.long, device=device)


def build_charset(texts: list[str], target: str) -> list[str]:
    """Index 0 is the CTC blank; the rest is sorted so the file is reproducible."""
    if target == "digits":
        chars = list(DIGIT_CHARSET)
    else:
        alphabet = set()
        for t in texts:
            alphabet.update(t)
        alphabet.discard("\u200c")  # ZWNJ is context, not a glyph in this model
        chars = sorted(alphabet)
        # Persian digits are always part of the alphabet: dates and amounts occur
        # inside text cells ("کارتکس نیمه اول ۱۴۰۵/۰۷").
        for d in DIGIT_CHARSET:
            if d not in chars:
                chars.append(d)
    return ["<blank>"] + chars


def encode(text: str, charset: list[str]) -> list[int]:
    index = {c: i for i, c in enumerate(charset)}
    out = []
    for ch in text:
        if ch in index:
            out.append(index[ch])
        elif ch == "\u200c":
            continue
        else:
            out.append(index.get(" ", 1))
    return out


def decode(logits: torch.Tensor, charset: list[str]) -> str:
    """Greedy CTC decode of one [T, C] logit matrix."""
    best = logits.argmax(dim=-1).tolist()
    out = []
    prev = -1
    for idx in best:
        if idx != prev and idx != 0:
            if 0 <= idx < len(charset):
                out.append(charset[idx])
        prev = idx
    return "".join(out)


def save_checkpoint(path: str, model: TextCRNN, charset: list[str], meta: dict) -> None:
    torch.save(
        {
            "state_dict": model.state_dict(),
            "charset": charset,
            "height": model.height,
            "width": model.width,
            "meta": meta,
        },
        path,
    )


def load_checkpoint(path: str) -> tuple[TextCRNN, list[str], dict]:
    blob = torch.load(path, map_location="cpu", weights_only=False)
    charset = blob["charset"]
    model = TextCRNN(
        n_classes=len(charset),
        width=blob.get("width", 320),
        height=blob.get("height", 48),
    )
    model.load_state_dict(blob["state_dict"])
    model.eval()
    return model, charset, blob.get("meta", {})


def export_onnx(model: TextCRNN, path: str) -> None:
    """Exports [1,1,H,W] -> [1,T,C]; the same interface the app already loads."""
    model.eval()
    dummy = torch.zeros(1, 1, model.height, model.width)
    kwargs = dict(
        input_names=["input"],
        output_names=["logits"],
        dynamic_axes={"input": {0: "batch"}, "logits": {0: "batch"}},
        opset_version=17,
    )
    # Torch 2.6+ routes through the dynamo exporter, which needs `onnxscript`;
    # the legacy exporter is the fallback for environments where it is absent.
    try:
        torch.onnx.export(model, dummy, path, dynamo=False, **kwargs)
    except TypeError:
        torch.onnx.export(model, dummy, path, **kwargs)
