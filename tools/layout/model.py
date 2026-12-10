"""The boundary scorer: a tiny MLP over `features.FEATURES`.

Why a network at all, and why this one:

* a logistic regression over the eight features measured 0.465 row F1 against
  0.562 for plain projection peaks — it learned nothing the raw profile did not
  already say.  The boundary evidence is *interactive* (a rule is dark **and**
  continuous **and** contrasted with its neighbours), and a linear model cannot
  express "and".
* so: one hidden layer pair, 8 → 24 → 24 → 1, ~660 parameters.  Small enough to
  train on a laptop in a minute, small enough to ship in tens of kilobytes, and
  small enough that it cannot memorise a page.
* it is a *scorer*, not a detector.  The geometric pipeline still finds the
  table; the scorer ranks candidate positions and proposes boundaries when the
  grid is incomplete.  If the model is absent, wrong or refuses, the geometry
  stands.

Training is plain numpy with Adam — no framework, no GPU — so the run is
reproducible from the corpus seed alone.  Export is a five-node ONNX graph
(MatMul/Add/Relu ×2, Sigmoid), which is what the phone loads.
"""
from __future__ import annotations

import json

import numpy as np

from features import FEATURES

DEFAULT_THRESHOLD = 0.5
MIN_GAP_FRAC = 0.004
HIDDEN = 24


class BoundaryModel:
    def __init__(self, w1=None, b1=None, w2=None, b2=None, w3=None, b3=None,
                 mean=None, std=None, threshold: float = DEFAULT_THRESHOLD):
        d = len(FEATURES)
        rng = np.random.default_rng(20261210)
        self.w1 = rng.normal(0, np.sqrt(2.0 / d), (d, HIDDEN)) if w1 is None else np.asarray(w1, float)
        self.b1 = np.zeros(HIDDEN) if b1 is None else np.asarray(b1, float)
        self.w2 = rng.normal(0, np.sqrt(2.0 / HIDDEN), (HIDDEN, HIDDEN)) if w2 is None else np.asarray(w2, float)
        self.b2 = np.zeros(HIDDEN) if b2 is None else np.asarray(b2, float)
        self.w3 = rng.normal(0, np.sqrt(2.0 / HIDDEN), (HIDDEN, 1)) if w3 is None else np.asarray(w3, float)
        self.b3 = np.zeros(1) if b3 is None else np.asarray(b3, float)
        self.mean = np.zeros(d) if mean is None else np.asarray(mean, float)
        self.std = np.ones(d) if std is None else np.asarray(std, float)
        self.threshold = float(threshold)

    # ------------------------------------------------------------------ maths
    def _forward(self, Z):
        a1 = np.maximum(0.0, Z @ self.w1 + self.b1)
        a2 = np.maximum(0.0, a1 @ self.w2 + self.b2)
        logit = (a2 @ self.w3 + self.b3).ravel()
        return a1, a2, logit

    def _standardise(self, X):
        return (X - self.mean) / np.where(self.std < 1e-6, 1.0, self.std)

    def proba(self, X: np.ndarray) -> np.ndarray:
        _, _, logit = self._forward(self._standardise(X))
        return 1.0 / (1.0 + np.exp(-np.clip(logit, -30, 30)))

    def fit(self, X: np.ndarray, y: np.ndarray, epochs: int = 60, lr: float = 3e-3,
            batch: int = 4096, l2: float = 1e-4, seed: int = 20261210) -> dict:
        self.mean = X.mean(axis=0)
        self.std = X.std(axis=0)
        Z = self._standardise(X)
        y = y.astype(np.float64)
        n, d = Z.shape
        pos = max(1.0, y.sum())
        neg = max(1.0, n - y.sum())
        sw = np.where(y > 0.5, n / (2.0 * pos), n / (2.0 * neg))
        params = [self.w1, self.b1, self.w2, self.b2, self.w3, self.b3]
        m = [np.zeros_like(p) for p in params]
        v = [np.zeros_like(p) for p in params]
        beta1, beta2, eps = 0.9, 0.999, 1e-8
        step = 0
        rng = np.random.default_rng(seed)
        history = []
        for epoch in range(epochs):
            order = rng.permutation(n)
            epoch_loss = 0.0
            for start in range(0, n, batch):
                idx = order[start:start + batch]
                Zb, yb, sb = Z[idx], y[idx], sw[idx]
                a1, a2, logit = self._forward(Zb)
                p = 1.0 / (1.0 + np.exp(-np.clip(logit, -30, 30)))
                loss = -np.mean(sb * (yb * np.log(p + 1e-9) + (1 - yb) * np.log(1 - p + 1e-9)))
                epoch_loss += loss * len(idx) / n
                dz = ((p - yb) * sb / len(idx))[:, None]
                gw3 = a2.T @ dz + l2 * self.w3
                gb3 = dz.sum(axis=0)
                d2 = (dz @ self.w3.T) * (a2 > 0)
                gw2 = a1.T @ d2 + l2 * self.w2
                gb2 = d2.sum(axis=0)
                d1 = (d2 @ self.w2.T) * (a1 > 0)
                gw1 = Zb.T @ d1 + l2 * self.w1
                gb1 = d1.sum(axis=0)
                grads = [gw1, gb1, gw2, gb2, gw3, gb3]
                step += 1
                for i, (p_, g_) in enumerate(zip(params, grads)):
                    m[i] = beta1 * m[i] + (1 - beta1) * g_
                    v[i] = beta2 * v[i] + (1 - beta2) * (g_ * g_)
                    mh = m[i] / (1 - beta1 ** step)
                    vh = v[i] / (1 - beta2 ** step)
                    p_ -= lr * mh / (np.sqrt(vh) + eps)
            if epoch % 5 == 0 or epoch == epochs - 1:
                history.append((epoch, float(epoch_loss)))
        return {"history": history, "params": sum(p.size for p in params)}

    # -------------------------------------------------------------- decoding
    def boundaries(self, X: np.ndarray, threshold: float | None = None,
                   min_gap_frac: float = MIN_GAP_FRAC) -> list[int]:
        p = self.proba(X)
        tau = self.threshold if threshold is None else threshold
        n = p.size
        gap = max(1, int(round(n * min_gap_frac)))
        order = np.argsort(-p)
        picked: list[int] = []
        for i in order:
            if p[i] < tau:
                break
            if all(abs(int(i) - j) >= gap for j in picked):
                picked.append(int(i))
        return sorted(picked)

    # --------------------------------------------------------------- persist
    def to_json(self) -> dict:
        def r(a):
            return np.round(np.asarray(a, dtype=float), 6).tolist()
        return {
            "schema": 2,
            "features": list(FEATURES),
            "w1": r(self.w1), "b1": r(self.b1),
            "w2": r(self.w2), "b2": r(self.b2),
            "w3": r(self.w3), "b3": r(self.b3),
            "mean": r(self.mean), "std": r(self.std),
            "threshold": self.threshold,
        }

    @classmethod
    def from_json(cls, obj: dict) -> "BoundaryModel":
        return cls(
            w1=np.array(obj["w1"]), b1=np.array(obj["b1"]),
            w2=np.array(obj["w2"]), b2=np.array(obj["b2"]),
            w3=np.array(obj["w3"]), b3=np.array(obj["b3"]),
            mean=np.array(obj["mean"]), std=np.array(obj["std"]),
            threshold=obj.get("threshold", DEFAULT_THRESHOLD),
        )

    def save(self, path: str) -> None:
        with open(path, "w", encoding="utf-8") as f:
            json.dump(self.to_json(), f, ensure_ascii=False)

    @classmethod
    def load(cls, path: str) -> "BoundaryModel":
        with open(path, encoding="utf-8") as f:
            return cls.from_json(json.load(f))


def _mlp_nodes(model: BoundaryModel, prefix: str, out: str):
    """Standardisation folded into layer 1, then two Relu layers."""
    import numpy as np
    from onnx import helper, numpy_helper

    scale = 1.0 / np.where(model.std < 1e-6, 1.0, model.std)
    w1 = (model.w1 * scale[:, None]).astype(np.float32)
    b1 = (model.b1 - (model.mean * scale) @ model.w1).astype(np.float32)
    inits = [
        numpy_helper.from_array(w1, f"{prefix}_W1"),
        numpy_helper.from_array(b1, f"{prefix}_B1"),
        numpy_helper.from_array(model.w2.astype(np.float32), f"{prefix}_W2"),
        numpy_helper.from_array(model.b2.astype(np.float32), f"{prefix}_B2"),
        numpy_helper.from_array(model.w3.astype(np.float32), f"{prefix}_W3"),
        numpy_helper.from_array(model.b3.astype(np.float32), f"{prefix}_B3"),
    ]
    nodes = [
        helper.make_node("MatMul", ["features", f"{prefix}_W1"], [f"{prefix}_p1"]),
        helper.make_node("Add", [f"{prefix}_p1", f"{prefix}_B1"], [f"{prefix}_h1"]),
        helper.make_node("Relu", [f"{prefix}_h1"], [f"{prefix}_a1"]),
        helper.make_node("MatMul", [f"{prefix}_a1", f"{prefix}_W2"], [f"{prefix}_p2"]),
        helper.make_node("Add", [f"{prefix}_p2", f"{prefix}_B2"], [f"{prefix}_h2"]),
        helper.make_node("Relu", [f"{prefix}_h2"], [f"{prefix}_a2"]),
        helper.make_node("MatMul", [f"{prefix}_a2", f"{prefix}_W3"], [f"{prefix}_p3"]),
        helper.make_node("Add", [f"{prefix}_p3", f"{prefix}_B3"], [f"{prefix}_logit"]),
        helper.make_node("Sigmoid", [f"{prefix}_logit"], [out]),
    ]
    return nodes, inits


def export_dual_onnx(col: BoundaryModel, row: BoundaryModel, path: str) -> dict:
    """Both heads in one file: `features[1,8]` -> `scores[1,2]`.

    One graph instead of two because the app loads it once, on one thread, and
    a second session costs more to keep resident than the second head costs to
    compute.  `scores[0]` is the column head's probability, `scores[1]` the row
    head's; the caller feeds a position's eight features and reads the entry for
    the axis it is scanning.
    """
    import onnx
    from onnx import TensorProto, helper

    d = len(FEATURES)
    c_nodes, c_inits = _mlp_nodes(col, "col", "col_prob")
    r_nodes, r_inits = _mlp_nodes(row, "row", "row_prob")
    concat = helper.make_node("Concat", ["col_prob", "row_prob"], ["scores"], axis=1)
    X = helper.make_tensor_value_info("features", TensorProto.FLOAT, [1, d])
    Y = helper.make_tensor_value_info("scores", TensorProto.FLOAT, [1, 2])
    graph = helper.make_graph(c_nodes + r_nodes + [concat], "layout_boundary_scorer",
                              [X], [Y], c_inits + r_inits)
    m = helper.make_model(graph, producer_name="atieh-formocr-layout",
                          opset_imports=[helper.make_opsetid("", 13)])
    m.ir_version = 8
    onnx.checker.check_model(m)
    onnx.save(m, path)
    params = int(col.w1.size + col.b1.size + col.w2.size + col.b2.size + col.w3.size + col.b3.size
                 + row.w1.size + row.b1.size + row.w2.size + row.b2.size + row.w3.size + row.b3.size)
    return {"input": [1, d], "output": [1, 2], "bytes": len(m.SerializeToString()), "params": params}


def export_onnx(model: BoundaryModel, path: str) -> dict:
    """Write the scorer as a five-node graph.

    Input  `[1, 8]` — raw features (standardisation folded into the first layer,
    so the phone carries no mean/std).
    Output `[1, 1]` — boundary probability.
    """
    import onnx
    from onnx import TensorProto, helper, numpy_helper

    d = len(FEATURES)
    scale = 1.0 / np.where(model.std < 1e-6, 1.0, model.std)
    w1 = (model.w1 * scale[:, None]).astype(np.float32)
    b1 = (model.b1 - (model.mean * scale) @ model.w1).astype(np.float32)

    X = helper.make_tensor_value_info("features", TensorProto.FLOAT, [1, d])
    Y = helper.make_tensor_value_info("probability", TensorProto.FLOAT, [1, 1])
    inits = [
        numpy_helper.from_array(w1, "W1"), numpy_helper.from_array(b1, "B1"),
        numpy_helper.from_array(model.w2.astype(np.float32), "W2"),
        numpy_helper.from_array(model.b2.astype(np.float32), "B2"),
        numpy_helper.from_array(model.w3.astype(np.float32), "W3"),
        numpy_helper.from_array(model.b3.astype(np.float32), "B3"),
    ]
    nodes = [
        helper.make_node("MatMul", ["features", "W1"], ["h1_pre"]),
        helper.make_node("Add", ["h1_pre", "B1"], ["h1"]),
        helper.make_node("Relu", ["h1"], ["a1"]),
        helper.make_node("MatMul", ["a1", "W2"], ["h2_pre"]),
        helper.make_node("Add", ["h2_pre", "B2"], ["h2"]),
        helper.make_node("Relu", ["h2"], ["a2"]),
        helper.make_node("MatMul", ["a2", "W3"], ["h3_pre"]),
        helper.make_node("Add", ["h3_pre", "B3"], ["logit"]),
        helper.make_node("Sigmoid", ["logit"], ["probability"]),
    ]
    graph = helper.make_graph(nodes, "layout_boundary_scorer", [X], [Y], inits)
    m = helper.make_model(graph, producer_name="atieh-formocr-layout",
                          opset_imports=[helper.make_opsetid("", 13)])
    m.ir_version = 8
    onnx.checker.check_model(m)
    onnx.save(m, path)
    return {"input": [1, d], "output": [1, 1], "bytes": len(m.SerializeToString()),
            "params": int(w1.size + b1.size + model.w2.size + model.b2.size
                          + model.w3.size + model.b3.size)}
