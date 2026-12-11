# Integration roadmap — Atieh Persian form OCR

Companion to `docs/OPEN_SOURCE_RESEARCH_AUDIT.md`. **No stage below has been started.** Each stage is
written so that it can be refused, reverted, or proven useless *before* it lands on `main`, and so that
its acceptance criteria are numbers, not adjectives.

Working branch for every stage: `arena/759ac913-ocr`, one measured commit per stage, CI green before
the next stage starts. The repository's existing rule applies unchanged: a threshold that is not
backed by a measurement on the real fixtures does not merge.

---

## 0. Rules that apply to every stage

1. **No dependency upgrades during this roadmap** (Gradle, Kotlin, AGP, CameraX, ORT, tesseract): a
   model change measured against a moved toolchain measures nothing.
2. **No change to the frozen constants** `ScanPipeline.TARGET_LONG_EDGE` (2400),
   `CAPTURE_WORKING_WIDTH` (2600), `MAX_WARP_LONG_EDGE` (3200), `LatticeLocator.WORK_WIDTH` (1400).
   F4 (dates at 0/38 below ~150 px cells) is why.
3. **A stage is a commit, not a branch of experiments.** If a stage fails its gate, the commit is
   reverted and the numbers are written into `docs/SCANNER-AUDIT.md` as a measured negative result —
   the same way the four-line quad and `long_rule_extent` were recorded.
4. **New models go behind an interface that already exists** (`PageLocator` sources, `LineReader`) so
   that swapping back is a one-line change and both paths stay compiled and tested.
5. **Every stage records APK bytes, test count and the benchmark table** from
   `RELEASE-VERIFICATION.md` / `eval/SCANNER-BENCHMARK.md` in its commit message.

---

## 1. Dependency graph

```
Stage 0  baseline + labelled corner set  ─┬─> Stage 1  line-pair rule (no model)
                                          ├─> Stage 2  DocQuadNet-256 ONNX
                                          └─> Stage 4  Persian text benchmark
Stage 3  searchable PDF (independent)  ────────────────────────────────────────
Stage 2  ──> Stage 5  dewarp (only if Stage 0 shows curvature error)
Track F2 row-shift (independent of all of the above, highest user-visible value per hour)
```

Stages 1, 3 and F2 can run in any order. Stage 2 must come **after** Stage 0 (otherwise there is no
baseline to beat) and **before** Stage 5 (dewarp degrades a bad quad faster than a good one).

---

## Stage 0 — Baseline and ground truth (no product change)

**Why.** Every figure in the audit about the donors is their own measurement. Atieh has no
corner-error metric at all, so "better page detection" is currently unfalsifiable.

**Work**

1. Extend `tools/bench/prepare_images.py` to emit, next to the PGMs, a `bench/corners.json` with the
   paper polygon (4 points, source pixels) for **8 fixtures** — the 4 scans and 4 photos already in
   `samples/`. The two real captures get hand-labelled corners in a `Gray`-space coordinate system
   (EXIF applied), the scans get the full frame.
2. Add `CornerBenchTest` (JVM) that runs `PageLocator.locate` on each fixture and prints/writes
   `eval/corners.json`: mean corner error / diagonal, IoU vs the labelled paper polygon, chosen source,
   and — the column that matters for F1 — **"is the returned quad the printed table or the paper?"**
   (IoU against a second, inner polygon labelled per photo).
3. Record the first baseline numbers in `docs/SCANNER-AUDIT.md`.

**Acceptance criteria**

* `eval/corners.json` exists in CI output and is committed by the CI bot like the benchmark is.
* The baseline is written down for all 8 fixtures, including the sofa returning the table
  (the known F1 failure) — a baseline that hides a failure is not a baseline.
* 546 tests stay green; APK unchanged.

**Effort (estimate, not measured):** 1 working day, half of it labelling.

**Kill criterion:** if labelling the two photos cannot be done reproducibly (two labelers disagree by
> 1 % of the diagonal), stop and use the *printed frame* as the reference instead and say so.

---

## Stage 1 — The line-pair rule (no model, no new dependency)

**Reuses:** the published algorithm described in MakeACopy's `EdgeSnapCornerRefiner` header
(`LINE_PAIR_DISTANCE = 4`, `LINE_PAIR_FRACTION = 0.5`, `MAX_CORNER_SHIFT_FRACTION = 0.03`), **reimplemented
in Kotlin over `Gray`** — not copied, for the attribution reason in audit §6.

**Why this is first.** It attacks F1 directly: the sofa capture returns the printed table because a
printed rule is a *pair* of opposing gradient peaks 2–6 px apart, while a paper edge is a single step.
The donor measured that without this rule forms snap to their frame line — 56/75 photos with all four
corners within 1 % instead of 64/75 (their numbers, their sets).

**Work**

1. In `CornerRefiner`, when choosing the gradient peak along an edge normal, reject a peak that has an
   opposing peak of ≥ 50 % its strength within 4 px.
2. Feed the existing line fit / intersection with the surviving points; keep every current guard
   (max shift 3 % of the diagonal, convexity, "never worse than the input quad").
3. Add `LinePairTest` with synthetic steps (single step kept, dark-line pair skipped) and the sofa
   fixture as an integration case.

**Acceptance criteria**

* On `real_sofa.pgm` the returned quad's IoU against the **paper** polygon ≥ 0.90 (baseline: it is the
  table, so this is the whole point of the stage).
* On `real_table.pgm` the corner error does not get worse than the Stage-0 baseline.
* All 4 scans still return "no crop"; the screenshot still returns no lattice.
* `eval/SCANNER-BENCHMARK.md` rows unchanged; 0 failures in CI.

**Kill criterion:** if paper IoU on the sofa does not improve, revert and record it — the failure mode
would then be "the sofa's paper edge has no gradient at all", not "we picked the wrong gradient".

**Effort (estimate):** 1–2 days including the test.

---

## Stage 2 — DocQuadNet-256 in ONNX, camera captures only

**Reuses:** `DocQuadRunner` (I/O contract: `[3,256,256]` black letterbox → `[4,64,64]` corner heatmaps +
`[1,64,64]` mask logits), `DocQuadPostprocessor` (5×5 quadratic subpixel, mask→PCA rectangle, penalty
choice), `DocQuadLetterbox`, `QuadPlausibility` — all Apache-2.0, ported to Kotlin.
**Weights:** `docquadnet256_trained_opset17` (13 275 472 B) — as **ONNX**, which is how the donor
shipped it before moving to ncnn; `training/docquad_m3/export_onnx.py` regenerates it from the
training run if the artefact is inconvenient.

**Work**

1. Export/recover the ONNX artefact; verify with the donor's golden statistics (they commit
   `expected_stats_v1.json` and a `DocQuadGoldenTest`) on a deterministic input — a parity check, not an
   accuracy claim.
2. New `PageLocator.Source.DOC_QUAD`: camera captures only (`allowExtent == true`), tried **before**
   `DocumentDetector`, with the existing vetoes kept as a separate filter afterwards.
3. Gallery imports keep the current ladder; scans never reach the model.
4. `DocQuadTest` with a frozen expected quad (like `LatticeLocatorTest` does today) plus the eight
   bench fixtures.

**Acceptance criteria**

* Stage-0 corner metric improves on **≥ 5 of 6** photos, and is not worse on any scan (scans must not
  reach the model at all — asserted by source).
* F1 does not regress: sofa paper IoU ≥ the Stage-1 value.
* `eval/SCANNER-BENCHMARK.md`: every row at or above today's values (اسکن ۱ 38/11/38/38 100 %).
* Digits: 87.8 % exact stays 87.8 % exact (this stage must not touch the OCR input; a change here means
  the quad changed the rectified cell size — investigate, do not accept).
* APK: ≤ +14 MB; report the exact bytes. If > +14 MB, quantise to int8 **and re-run the corner metric** —
  do not ship a smaller model on faith.
* Latency: still-image pipeline ≤ +20 %; the preview path untouched (asserted).
* Tests: all existing 546 green + the new ones; CI green.

**Kill criterion:** if the corner metric improves on photos but the benchmark rows move, or if the
model's own failures (self-intersection, out-of-bounds) exceed 5 % of fixtures, revert. A better
average with a new failure mode is a regression under this project's rules.

**Effort (estimate):** 4–6 days (port ~2 000 lines of Java to Kotlin over `Gray` — 1 113 of
postprocessor, 616 of refiner, the rest letterbox/score — plus the export and the golden test).

**Risk carried:** the model was trained on UVDoc/SmartDoc/CORD/DTD (audit §6). Licence text and
attribution must be added to the repo's own notices **in this same commit** — including the DTD caveat
the donor itself flags.

---

## Stage 3 — Searchable Persian PDF

**Reuses:** `GlyphlessFont` (Type0/Identity-H, empty glyph pair, `ADVANCE = 1000`, ToUnicode) and
`PdfTextLayer` semantics (one run per OCR line, scaled to the line box, RTL in visual order), ported to
Kotlin; `PdfWriter` if `PdfDocument` cannot carry an invisible text layer.

**Why.** User-visible and accuracy-neutral: the form's recognised values become selectable/searchable in
the exported PDF. No model, no new dependency, no APK cost worth naming (a few hundred bytes of font).

**Work**

1. Port the glyphless font + invisible layer; draw it with `render mode 3` under the existing image.
2. Positions come from the cell boxes `TableGeometry` already produces — no new OCR.
3. Test: extract text back with a tiny parser in the test (the donor asserts the PDF's own byte
   structure; Atieh can assert the page content stream contains the right `Tj` runs with the right
   coordinates) + a golden hex for one short cell.

**Acceptance criteria**

* The exported PDF opens, still shows the form image, and its text layer yields the recognised cell
  values in the right order when extracted (asserted in the test, not eyeballed).
* Persian text round-trips after `PersianText.normalize` (i.e. what is drawn is what the pipeline
  decided, not a re-shaped variant).
* APK +0 (font is generated in code, no asset).
* All existing export tests green.

**Effort (estimate):** 2–3 days.

---

## Stage 4 — Measure Persian text before touching it

**Reuses:** nothing. This stage produces a number, and the number decides whether any engine change
happens at all.

**Work**

1. Build a labelled set of **≥ 200 text cells** from `samples/` (the «مبدا/مقصد»/place columns):
   cell image + normalised ground truth, committed as small PNGs + JSON (the repository's rule about
   derived fixtures applies — they can be regenerated, not checked in as megabytes).
2. A JVM test that runs the three available paths behind `LineReader`: PP-OCRv5 (shipped), Tesseract
   `fas` (shipped), and — if the weights can be fetched in a sandbox with HuggingFace access —
   ketab-ocr through ONNX Runtime. Report CER, WER and exact-match.
3. Report the vocabulary-snap effect separately (the `TextReader` snap that the code records as
   132/284 → 234/284 in an experiment) so the engine and the snap are not credited to each other.

**Acceptance criteria**

* A CER/WER figure exists in `docs/ACCURACY.md` for each engine, with the fixture count and the
  labelling rule. That alone closes F3.
* Any engine swap requires: ≥ 200 cells, ketab-ocr better by ≥ 3 absolute CER points, every cell of
  the losing engine still readable by the winner, and a one-line revert.
* No swap if the difference is inside the noise of the set (report the interval; do not publish a
  point estimate alone).

**Kill criterion:** the whole stage can end with "the shipped PP-OCRv5 is the best we can measure" —
that is a success, not a failure.

**Effort (estimate):** 2–3 days, most of it labelling.

---

## Stage 5 — Dewarp, only if Stage 0 says so (optional)

**Candidate:** `uvdoc-onnx` weights (214 KB, MIT) through the ORT already in the APK.

**Entry condition:** Stage 0's labelled corners show a *curvature* residual (the best straight-line quad
leaves > 1 % of the diagonal of error in the middle of the page) on at least one fixture. Without that
number this stage does not start.

**Acceptance criteria:** better cell-size consistency (spread of cell heights) and no drop in the digit
metric; +214 KB APK; ≤ +150 ms. Otherwise revert.

**Effort (estimate):** 2 days if the entry condition holds.

---

## Track F2 — Row shift, independent of all of the above

Not an open-source question, and the highest user-visible value per hour in this list. Sequence it
before Stage 2 if Stage 0 shows the row shift is present on the *current* quads: a model that changes
the quad will change the symptom and make the bug unmeasurable.

Acceptance: `FormGridDetector`'s row count and each rule's pixel position on the six labelled photos
match the ground truth within 1 px at the median, and the number of *shifted* rows (a row whose cells
come from two printed rows) is zero on the labelled set.

---

## Delivery summary (what to expect, and what is only an estimate)

| stage | product change visible to the user | APK Δ | risk | confidence in the estimate |
|---|---|---|---|---|
| 0 | none | 0 | low | high |
| 1 | the sofa capture keeps the whole paper, not just the table | 0 | low | medium — depends on there *being* a paper-edge gradient |
| 2 | page box found on cluttered backgrounds / bad light | +13.3 MB (or ~3.5 MB int8) | medium (licence, model domain) | medium |
| 3 | searchable PDF | +0 | low | high |
| 4 | a defensible answer to "which Persian engine" | 0 | low | high (the number may say "no change") |
| 5 | flatter pages on curved photos | +0.2 MB | low | low — entry condition may never be met |

Everything in the "APK Δ" column is a **measured file size** for the model plus an **estimate** for the
packaged delta; the latency, memory and accuracy effects of stages 1, 2 and 5 are **unmeasured** until
their stage's acceptance run. That is the point of the gates: no stage lands on a claim.
