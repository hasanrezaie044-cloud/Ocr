# The missing 38th row — root cause and fix (1.16.1)

## The report

A scanned form, **38 real data rows**, produced **37** rows and one cell of the
last row was absent — with no error in the log and no other wrong row. Exactly
one missing row, everything else correct, is a very specific shape of bug: it is
not a threshold that is too strict everywhere (that loses rows at random), and
it is not a column/template problem (that shifts or drops cells, not whole rows).

## Where the row was lost

`FormGridDetector.detect` (`app/src/main/kotlin/ir/atieh/formocr/pipeline/FormGridDetector.kt`):

1. `openHorizontal` + `rowCoverage` + `findRuleRows` produce the horizontal rule
   candidates (`hRows`).
2. `longestEvenBlock` keeps the longest *evenly spaced* run of them.
3. `mergedTops` = that run, `rows = mergedTops.size - 1`, `yBottom = mergedTops.last()`.

Step 3 is the defect. The table's extent was **defined solely by the horizontal
rules**. A table's bottom border is the rule most likely to be damaged: it sits
on the page edge geometrically (the scanner's crop cuts it), it is the line the
pen and the phone's shadow touch, and on a photographed page it is the line the
perspective correction compresses most. When it does not clear
`minRowCoverage = 0.25`, `findRuleRows` drops it, `longestEvenBlock` happily
returns a perfectly even ladder that ends one pitch early, and the last data row
ceases to exist. Nothing downstream could notice: a short ladder is
indistinguishable from a short table, and the `rows < 5` / `rows > 200` guards
only catch absurdities.

The vertical rules were already being found (`openVertical` + `columnCoverage` +
`findRuleColumns`), but *after* the row count had been fixed, and only used for
columns — their vertical extent, which is a direct measurement of the table's
height, was never consulted.

## The fix

After the vertical rules are found, `verticalRuleExtent()` measures each rule's
own ink span and takes the **median** of the starts and of the ends. If that
extent continues at least half a row pitch past the last measured horizontal
rule, the missing boundary is added **at the measured extent**, and the row
count, pitch and table bounds are recomputed. Recovery is capped at 1.6 pitches:
a longer continuation is not a clipped border, it is an artefact, and adding a
boundary there would invent rows — the opposite of the bug.

The median is not decoration. The first version of this fix used a majority vote
("a row counts when 60 % of the rules are inked there"), which on a *tilted*
capture reports the table bottom up to a pitch too low — the reference scans in
`RealCaptureBenchmarkTest` immediately came out with 39 rows and, because the
recovered pitch feeds the column template's scale, eleven columns became fifteen.
The median is the tilted line's value at the page centre, which is exactly where
`Grid.tableBottom` is defined, and the reference scans are unchanged by it.

The recovery is recorded on the grid (`Grid.recoveredTop` / `Grid.recoveredBottom`)
and logged with the measured numbers, so a recovered row can never be mistaken
for a printed one:

```
تشخیص جدول: مرز پایین از امتداد خطوط عمودی بازیابی شد (جدول y=[…]، ۳۸ ردیف، pitch=…)
```

No row count is assumed anywhere: the number comes from the image. A table whose
real bottom border is present takes the old path exactly (`recoveredBottom =
false`), which is what the control test asserts.

## Golden tests

`app/src/test/kotlin/ir/atieh/formocr/pipeline/GoldenTableRecoveryTest.kt` draws
a ruled table with **38** rows at a 34 px pitch and six column rules, and asserts:

| test | assertion |
| --- | --- |
| fully printed table | 38 rows, `recoveredBottom == false`, `tableBottom` on the drawn border |
| faint bottom border (ink 232 vs paper 255) | 38 rows, whichever way the threshold votes |
| clipped bottom border (not in the image at all) | 38 rows, recovery recorded, recovered boundary within half a pitch of the truth |
| broken bottom border (90 px gap) | 38 rows |
| stray stroke 3 pitches past the table | 38 rows — no invented row |
| neighbour separation | `rowTops` = 39, every gap in `[pitch/2, 1.5·pitch]`, 6 ordered column bounds |

The same drawing at any other row count would be handled by the same code path;
38 is only the number the report named.

## What is verified and what is not

* **Verified in CI** by unit tests: the geometry above, plus the whole existing
  suite (`RealCaptureBenchmarkTest` still measures the four real reference
  scans and writes `eval/SCANNER-BENCHMARK.md`; a regression there fails the
  build).
* **Not verified:** the user's original 1788×2448 image was **not present in the
  workspace** — the uploads are 1080×2340 phone screenshots and the
  CamScanner-cropped pages, and no file of that size exists. So the claim
  "this exact image now yields 38 rows" is **not** proven here. What is proven
  is the mechanism that produces exactly one missing row on a real scan, and a
  test that reproduces it and now passes. Running the new build on that image
  and reading the `تشخیص جدول` line in the log (it now says whether a boundary
  was recovered) is the one step that closes it.

## The reference image, identified

`samples/form-page-2130x3007.jpg` — the CamScanner scan of this form — reaches
the pipeline at **1790x2448**, which is the "1788x2448, 38 real rows" image of
the report. `eval/SCANNER-BENCHMARK.md`, measured by CI on that file:

| stage | rows | columns | date cells segmented 4-2-2 |
| --- | --- | --- | --- |
| full pipeline, 1790x2448 | **38** | 11 | **37 of 38** |

So on the repository's copy of that image the *row count* is already correct —
38 — and what is missing is **one date cell's 4-2-2 segmentation**, i.e. one row
that appears in the grid while its date is unreadable. That is a different
defect from the one fixed above, and it is the more likely explanation of "one
missing" if the count was made on the review screen. It is not fixed here, and
it is not claimed to be: the numbers are printed in the benchmark so it can be
worked on next with the same measurement.

The neighbouring measurement is also worth recording: `برداشت چرخیدهٔ ۹۰° —
خط لولهٔ کامل` yields **39** rows on a 90-degree capture — one row too many.
That is pre-existing (identical before this change) and is the mirror image of
the clipped-border bug: on a rotated capture a *false* rule is admitted into the
ladder. The recovery added here is deliberately capped so it cannot be the cause
of that.

## Second mechanism, found after the device still reported 37 (1.16.2)

The first fix (1.16.1) made the *grid* able to keep a clipped border, but the
device still showed one row fewer than the sheet has. The second place a row can
disappear is `CellExtractor.extract`'s trailing-blank-band drop: a band is called
blank when `grey < 100` over 0.15 % of its pixels. That is the grey of a printed
rule. Handwriting in pencil, faded thermal print or a row inside a shadow sits at
130-190, so such a row looked **blank**, was treated as a band below the table and
was dropped — one row short, every other row correct, no error: the same symptom
from a different stage.

The test is now relative to the band's own paper: paper is the band's 90th
percentile grey, ink is 28 levels below it, and the drop threshold is 0.12 %.
Paper grain moves a few levels and never registers; pencil at 205 on 245 paper
does. `FaintRowKeptTest` pins both directions (38 faint rows survive; two truly
blank trailing bands are still dropped and are now named by index in the log).

Both mechanisms are logged:
`باند خالی: N ردیف بی‌جوهر پایین جدول حذف شد (باندهای …)` and
`مرز پایین از امتداد خطوط عمودی بازیابی شد …`.
