"""Reading, validating and splitting a dataset exported by the Android app.

The app writes a zip with ``manifest.json``, ``samples.jsonl`` and one PNG per
sample.  This module is the trainer's half of that contract and it re-runs the
same decisions in Python, because a dataset can also arrive from somewhere else
(an older export, a colleague's phone, the synthetic generator in
``synth_lines.py``) and the trainer must never trust a split it did not verify:

* only verified samples are used;
* transcripts are normalised and validated per category;
* duplicates (same image bytes, or the same transcript from the same document)
  are dropped;
* **train / validation / test are separated by document**, never by sample.

The last rule is the whole point.  Thirty-eight cells cut from one photograph
share a pen, a page and a lamp; splitting them across train and test measures
memorisation and calls it accuracy.
"""
from __future__ import annotations

import hashlib
import io
import json
import os
import zipfile
from dataclasses import dataclass, field

import persian_norm as pn

TARGET_OF = pn.CATEGORY_TARGET


@dataclass
class Sample:
    id: str
    raw_text: str
    canonical: str
    category: str
    group: str
    split: str | None = None
    file: str | None = None
    image: bytes | None = None
    verified: bool = True

    @property
    def target(self) -> str:
        return TARGET_OF.get(self.category, "text")


@dataclass
class Rejected:
    id: str
    reason: str


@dataclass
class Duplicate:
    id: str
    kept: str
    reason: str


@dataclass
class Dataset:
    train: list[Sample] = field(default_factory=list)
    validation: list[Sample] = field(default_factory=list)
    test: list[Sample] = field(default_factory=list)
    rejected: list[Rejected] = field(default_factory=list)
    duplicates: list[Duplicate] = field(default_factory=list)
    manifest: dict = field(default_factory=dict)
    warnings: list[str] = field(default_factory=list)

    def all_rows(self) -> list[Sample]:
        return self.train + self.validation + self.test

    def counts(self) -> dict:
        return {
            "train": len(self.train),
            "validation": len(self.validation),
            "test": len(self.test),
            "rejected": len(self.rejected),
            "duplicates": len(self.duplicates),
            "groups": len({s.group for s in self.all_rows()}),
        }


# --------------------------------------------------------------------- loading


def _read_jsonl(text: str) -> list[dict]:
    """Reads `samples.jsonl` in either of the two shapes that exist in the wild.

    One object per line is what the exporter writes from 1.15.0 on.  1.13.1 wrote
    pretty-printed objects — fifteen lines each — so a strict line reader finds
    nothing but fragments.  A dataset is the user's work; the reader adapts
    instead of refusing it.  `raw_decode` walks a stream of values either way.
    """
    rows: list[dict] = []
    decoder = json.JSONDecoder()
    index = 0
    while index < len(text):
        while index < len(text) and text[index].isspace():
            index += 1
        if index >= len(text):
            break
        value, index = decoder.raw_decode(text, index)
        if isinstance(value, dict):
            rows.append(value)
    return rows


def read_dataset(path: str) -> tuple[dict, list[Sample]]:
    """Reads a zip or an unpacked directory.  Text is normalised on the way in."""
    manifest: dict = {}
    raw: list[dict] = []
    images: dict[str, bytes] = {}

    if os.path.isdir(path):
        mpath = os.path.join(path, "manifest.json")
        jpath = os.path.join(path, "samples.jsonl")
        manifest = json.load(open(mpath, encoding="utf-8")) if os.path.exists(mpath) else {}
        if os.path.exists(jpath):
            raw = _read_jsonl(open(jpath, encoding="utf-8").read())
        for root, _dirs, files in os.walk(os.path.join(path, "samples")):
            for name in files:
                full = os.path.join(root, name)
                rel = os.path.join("samples", os.path.relpath(full, os.path.join(path, "samples")))
                images[rel.replace(os.sep, "/")] = open(full, "rb").read()
    else:
        with zipfile.ZipFile(path) as z:
            names = z.namelist()
            if "manifest.json" in names:
                manifest = json.loads(z.read("manifest.json").decode("utf-8"))
            if "samples.jsonl" in names:
                raw = _read_jsonl(z.read("samples.jsonl").decode("utf-8"))
            for name in names:
                if name.startswith("samples/") and not name.endswith("/"):
                    images[name] = z.read(name)

    samples: list[Sample] = []
    for row in raw:
        file = row.get("file")
        samples.append(
            Sample(
                id=str(row.get("id", len(samples))),
                raw_text=row.get("text") or row.get("raw_text") or "",
                canonical="",
                category=row.get("category", "text"),
                group=str(row.get("group") or row.get("group_id") or "unknown"),
                split=(row.get("split") or None),
                file=file,
                image=images.get(file) if file else None,
                verified=bool(row.get("verified", True)),
            )
        )
    return manifest, samples


# ------------------------------------------------------------------ validation


def validate(samples: list[Sample]) -> tuple[list[Sample], list[Rejected], list[Duplicate]]:
    kept: list[Sample] = []
    rejected: list[Rejected] = []
    duplicates: list[Duplicate] = []
    by_image: dict[str, str] = {}
    by_text: dict[tuple[str, str, str], str] = {}

    for s in sorted(samples, key=lambda x: x.id):
        if not s.verified:
            rejected.append(Rejected(s.id, "unverified"))
            continue
        if not s.image:
            rejected.append(Rejected(s.id, "missing image bytes"))
            continue
        ok, canonical, problem = pn.check(s.raw_text, s.category)
        if not ok:
            rejected.append(Rejected(s.id, problem or "invalid"))
            continue
        s.canonical = canonical
        digest = hashlib.sha256(s.image).hexdigest()
        if digest in by_image:
            duplicates.append(Duplicate(s.id, by_image[digest], "same image bytes"))
            continue
        by_image[digest] = s.id
        key = (s.group, s.category, canonical)
        if key in by_text:
            duplicates.append(Duplicate(s.id, by_text[key], "same transcript in the same document"))
            continue
        by_text[key] = s.id
        kept.append(s)
    return kept, rejected, duplicates


# ---------------------------------------------------------------------- split


def _order_key(group: str, seed: int) -> str:
    return hashlib.sha256(f"{seed}:{group}".encode("utf-8")).hexdigest()


def assign_splits(
    samples: list[Sample],
    validation_share: float = 0.15,
    test_share: float = 0.15,
    seed: int = 20260714,
) -> list[str]:
    """Assigns every sample of a document to one split. Returns warnings."""
    if not (0 < validation_share < 1 and 0 < test_share < 1 and validation_share + test_share < 1):
        raise ValueError("train, validation and test shares must all be positive")
    counts: dict[str, int] = {}
    for sample in samples:
        counts[sample.group] = counts.get(sample.group, 0) + 1
    # Largest documents first, seeded hash tie-breaks: stable across input order
    # and Python versions. Aim at SAMPLE ratios rather than document ratios.
    groups = sorted(counts, key=lambda g: (-counts[g], _order_key(g, seed)))
    warnings: list[str] = []
    assignment: dict[str, str] = {}
    sizes = {"train": 0, "validation": 0, "test": 0}
    shares = {"train": 1 - validation_share - test_share,
              "validation": validation_share, "test": test_share}
    if len(groups) >= 3:
        for index, group in enumerate(groups):
            empty = [side for side in sizes if sizes[side] == 0]
            # Reserve a whole document for each split; never leak cells from
            # the same photographed form just to hit an exact percentage.
            eligible = empty if len(groups) - index == len(empty) else list(sizes)
            side = max(eligible, key=lambda side: len(samples) * shares[side] - sizes[side])
            assignment[group] = side
            sizes[side] += counts[group]
        warnings.append("70/15/15 sample targets are approximate when whole documents differ in size")
    else:
        warnings.append("fewer than three documents: add samples from at least three independent documents via the Lab; no safe test split")
    for sample in samples:
        sample.split = assignment.get(sample.group, "train")
    return warnings


def _splits_leak(samples: list[Sample]) -> list[str]:
    sides: dict[str, set[str]] = {}
    for s in samples:
        sides.setdefault(s.group, set()).add(s.split or "train")
    return [g for g, where in sides.items() if len(where) > 1]


def build(
    samples: list[Sample],
    target: str | None = None,
    validation_share: float = 0.15,
    test_share: float = 0.15,
    seed: int = 20260714,
    respect_manifest_split: bool = False,
) -> Dataset:
    kept, rejected, duplicates = validate(samples)
    if target is not None:
        out_of_target = [s for s in kept if s.target != target]
        kept = [s for s in kept if s.target == target]
        for s in out_of_target:
            rejected.append(Rejected(s.id, f"belongs to the {s.target} model"))
    warnings: list[str] = []

    if not respect_manifest_split and _splits_leak(kept):
        warnings.append("manifest split leaked across documents: recomputed by document")
    have_splits = respect_manifest_split and all(s.split in ("train", "validation", "test") for s in kept) and kept
    if have_splits:
        leaking = _splits_leak(kept)
        incomplete = {s.split for s in kept} != {"train", "validation", "test"}
        if leaking:
            warnings.append(
                "manifest split leaked across documents (%d): recomputed by document" % len(leaking)
            )
        if incomplete:
            warnings.append("manifest has an empty split: recomputed by document")
        if leaking or incomplete:
            warnings += assign_splits(kept, validation_share, test_share, seed)
    else:
        warnings += assign_splits(kept, validation_share, test_share, seed)

    ds = Dataset(
        train=[s for s in kept if s.split == "train"],
        validation=[s for s in kept if s.split == "validation"],
        test=[s for s in kept if s.split == "test"],
        rejected=rejected,
        duplicates=duplicates,
        warnings=warnings,
    )
    assert not _splits_leak(ds.all_rows()), "document leaked across splits"
    return ds


def training_problems(ds: Dataset) -> list[str]:
    """Fail preflight, never repair a small dataset by leaking a document."""
    problems = []
    if len(ds.all_rows()) < 20:
        problems.append("dataset too small for a test split - please add more samples via the Lab "
                        "(need at least 20 usable, unique samples for this target)")
    if ds.counts()["groups"] < 3:
        problems.append("need at least three independent documents for Train / Val / Test - "
                        "please collect more documents via the Lab")
    if not ds.train or not ds.validation or not ds.test:
        problems.append("Train / Val / Test must all be non-empty; add more independent documents via the Lab")
    return problems


def split_counts(ds: Dataset) -> str:
    return f"Train: {len(ds.train)}, Val: {len(ds.validation)}, Test: {len(ds.test)}"


def summary(ds: Dataset) -> str:
    c = ds.counts()
    return (f"train={c['train']} validation={c['validation']} test={c['test']} "
            f"groups={c['groups']} duplicates={c['duplicates']} rejected={c['rejected']}")


# ------------------------------------------------------------------------- CLI


def main(argv: list[str] | None = None) -> int:
    import argparse

    ap = argparse.ArgumentParser(description="Inspect an exported formocr dataset")
    ap.add_argument("dataset", help="zip exported by the app, or an output dir of synth_lines.py")
    ap.add_argument("--target", choices=["text", "digits"], default=None)
    ap.add_argument("--json", default=None, help="write the split summary here")
    args = ap.parse_args(argv)

    manifest, samples = read_dataset(args.dataset)
    ds = build(samples, target=args.target)
    print("dataset:", args.dataset)
    print("rows read:", len(samples), "|", summary(ds))
    print(split_counts(ds))
    problems = training_problems(ds)
    for problem in problems:
        print(("::error::" if os.environ.get("GITHUB_ACTIONS") else "REFUSED: ") + problem)
    if manifest:
        print("manifest target:", manifest.get("target"), "app:", manifest.get("app_version"))
    for w in ds.warnings:
        print("warning:", w)
    if ds.rejected:
        print("rejected (first 5):", [(r.id, r.reason) for r in ds.rejected[:5]])
    if args.json:
        with open(args.json, "w", encoding="utf-8") as f:
            json.dump(
                {"counts": ds.counts(), "warnings": ds.warnings, "problems": problems,
                 "rejected": [{"id": r.id, "reason": r.reason} for r in ds.rejected]},
                f, ensure_ascii=False, indent=2,
            )
    return 1 if problems else 0


if __name__ == "__main__":
    raise SystemExit(main())
