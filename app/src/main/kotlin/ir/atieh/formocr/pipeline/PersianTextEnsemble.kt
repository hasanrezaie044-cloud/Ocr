package ir.atieh.formocr.pipeline

/** Conservative arbitration of the two existing Persian-capable readers. */
internal object PersianTextEnsemble {
    data class Decision(val text: String?, val review: Boolean, val note: String)

    fun choose(paddle: LineReader.Scored?, tesseract: LineReader.Scored?): Decision {
        val p = paddle?.takeIf { it.text.isNotBlank() }
        val t = tesseract?.takeIf { it.text.isNotBlank() }
        if (p == null && t == null) return Decision(null, true, "No text reader returned a candidate")
        if (p != null && t != null && PersianText.normalize(p.text) == PersianText.normalize(t.text)) {
            return Decision(p.text, false, "Paddle/Tesseract normalized agreement")
        }
        // Posteriors are not calibrated across engines. Do not average scores
        // or promote disagreements to confident OCR; preserve candidates for review.
        val chosen = when {
            p != null && (p.confidence == null || p.confidence >= 0.60f) -> p
            t != null && t.confidence != null && t.confidence >= 0.60f -> t
            p != null -> p
            else -> t!!
        }
        return Decision(chosen.text, true,
            "Verify OCR candidates: Paddle=${p?.text ?: "—"}; Tesseract=${t?.text ?: "—"}")
    }
}
