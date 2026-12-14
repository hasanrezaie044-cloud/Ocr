# Training dataset splits

The offline reader (`tools/training/dataset.py`) validates and deduplicates rows,
filters the selected model target, and recomputes splits instead of trusting
old manifest labels (which may put every row in training).

- Targets: **70% Train / 15% Validation / 15% Test**, by usable sample count.
- Fixed seed: **20260714**. Largest documents are assigned first, with seeded
  SHA-256 ordering for equal sizes. Input row order does not affect assignment.
- Every document belongs to exactly one split. Percentages are approximate when
  document sizes differ; exact percentages must never justify leaking one
  photograph across splits. A dataset needs at least three independent documents.
- At least **20 usable, unique, target-specific samples** are required. Below that,
  preflight asks the user to add samples via the Lab. The trainer's existing
  minimum of 30 training rows also remains in effect.
- Inspection and training log `Train: X, Val: Y, Test: Z`. Counts and actionable
  preflight failures are included in the dataset report artifact.

Only Train builds the charset and receives optimization. Validation selects the
checkpoint. Test is evaluated only after the selected checkpoint is loaded;
there is no Validation-to-Test fallback in the model card, gate or report.
`gate_check.py` requires `evaluation.json` with a non-empty Test evaluation and
reapplies the unchanged promotion rules to those Test metrics before accepting
the saved decision. A missing/empty Test set cannot publish a model.

The gate still requires **30 held-out test samples**, acceptable CER and any
required baseline improvement/non-regression. With roughly 15% reserved for Test,
plan for about **200 usable samples**, spread across independent documents;
uneven document sizes may require more. Twenty total samples is only the minimum
to build a split, not permission to publish.

Run the fast regression tests:

```sh
python -m pytest tools/training -m 'not slow' -q
```
