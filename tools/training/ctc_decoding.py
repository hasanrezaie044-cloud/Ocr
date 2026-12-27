"""Dependency-free CTC greedy and prefix-beam decoders."""
from __future__ import annotations

from math import exp, log


def greedy_decode(logits) -> str:
    """Collapse framewise argmax labels; class zero is the CTC blank."""
    output = []
    previous = -1
    for frame in logits:
        best = max(range(len(frame)), key=frame.__getitem__)
        if best and best != previous:
            output.append(str(best - 1))
        previous = best
    return "".join(output)


def prefix_beam_decode(logits, beam_width: int = 10) -> str:
    """Return the most probable CTC output sequence using prefix beam search."""
    if beam_width <= 0:
        raise ValueError("beam_width must be positive")
    frames = list(logits)
    if not frames:
        return ""
    class_count = len(frames[0])
    if class_count < 2 or any(len(frame) != class_count for frame in frames):
        raise ValueError("logits must have a consistent blank-plus-label class dimension")

    log_probs = [_log_softmax(frame) for frame in frames]
    beams = {(): (0.0, float("-inf"))}
    for frame in log_probs:
        next_beams = {}

        def add(prefix, blank=None, nonblank=None):
            old_blank, old_nonblank = next_beams.get(
                prefix, (float("-inf"), float("-inf"))
            )
            next_beams[prefix] = (
                _logadd(old_blank, blank) if blank is not None else old_blank,
                _logadd(old_nonblank, nonblank) if nonblank is not None else old_nonblank,
            )

        for prefix, (p_blank, p_nonblank) in beams.items():
            total = _logadd(p_blank, p_nonblank)
            add(prefix, blank=total + frame[0])
            for label in range(1, class_count):
                if prefix and prefix[-1] == label:
                    add(prefix, nonblank=p_nonblank + frame[label])
                    add(prefix + (label,), nonblank=p_blank + frame[label])
                else:
                    add(prefix + (label,), nonblank=total + frame[label])

        beams = dict(
            sorted(
                next_beams.items(),
                key=lambda item: _logadd(*item[1]),
                reverse=True,
            )[:beam_width]
        )

    best = max(beams, key=lambda prefix: _logadd(*beams[prefix]))
    return "".join(str(label - 1) for label in best)


def _log_softmax(frame) -> list[float]:
    maximum = max(frame)
    normalizer = maximum + log(sum(exp(value - maximum) for value in frame))
    return [value - normalizer for value in frame]


def _logadd(a: float, b: float) -> float:
    if a == float("-inf"):
        return b
    if b == float("-inf"):
        return a
    maximum = max(a, b)
    return maximum + log(exp(a - maximum) + exp(b - maximum))
