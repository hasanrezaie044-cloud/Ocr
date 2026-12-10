# Experimental PaddleOCR text recognition

The supplied `arabic_PP-OCRv5_mobile_rec_infer.tar` (SHA-256
`a25c1f96cd0cda485b942851b5afb4a95bc4041a56c295bb4439190d53ee0a14`)
contains the official PP-OCRv5 Arabic-script recognition model and its
configuration, including a Persian character set. The original archive was
obtained from the user's Drive and is not checked in. Upstream model and
license information: https://github.com/PaddlePaddle/PaddleOCR .

The app's `paddle_arabic_ppocrv5.onnx` is the recognizer converted from that
archive using paddle2onnx with ONNX opset 11. Its SHA-256 is
`6d406e284ce53d45ca9e333662a8ac8c2e89856eb56daf648384abde0f2a3add`.
`paddle_arabic_ppocrv5_chars.json` contains the ordered character list from
`inference.yml`; CTC blank and space are added at runtime.

The text-cell path uses the converted recognition model with ONNX Runtime,
48x320 aspect-preserving input and Arabic CTC decoding. Tesseract remains a
fallback for failed text recognition and for date/orientation logic; the
existing digit model is unchanged. This is not the complete PaddleOCR document
pipeline. Recognized Paddle text is marked for human review. Do not infer
accuracy from loading a model; handwritten dates, table geometry, Persian text
ordering and device performance require testing on real forms.

Conversion was checked locally on a deterministic random input against Paddle
Inference: both outputs had shape 1x40x749, identical greedy argmax, and
maximum absolute output difference 1.76e-6 (ONNX Runtime 1.19.2, CPU). This is
only an export-parity smoke test, not an Android or OCR accuracy test.

A non-calibration CPU smoke test using synthetically rendered place names
recognized «فولاد» and «بهارستان», but rendered «اصفهان» as «صفهان».
This is not an accuracy evaluation and does not validate handwriting or
phone behavior; it is a reminder that review remains necessary.
