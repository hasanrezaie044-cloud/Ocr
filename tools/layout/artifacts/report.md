# Layout scorer — training report

corpus: /tmp/layout-corpus (300 pages, synthetic)
split: train 210 / val 45 / test 45 pages, by document

| metric | baseline | learned |
|---|---|---|
| row_f1 | 0.582 | 0.591 |
| col_f1 | 0.844 | 0.865 |
| cell_accuracy | 0.293 | 0.300 |
| table_precision | 0.400 | 0.422 |
| row_recall | 0.547 | 0.567 |
| col_recall | 0.831 | 0.843 |

thresholds: cols 0.7, rows 0.7, strategy hybrid
onnx: 7662 bytes, 1682 parameters
elapsed: 64.5s

**What this does not prove:** the corpus is synthetic. These numbers show the scorer learns boundary evidence and beats plain projections on held-out pages; they are not a measurement on photographed forms.
