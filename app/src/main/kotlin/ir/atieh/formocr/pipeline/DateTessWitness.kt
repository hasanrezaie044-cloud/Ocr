package ir.atieh.formocr.pipeline

/** Diagnostic text only. Never used to choose digits; no image files or network. */
internal object DateTessWitness {
    /** Bounded raw UTF-16 units avoid injecting whitespace/control characters into logs. */
    fun describe(reason: String, slot: Int, width: Int, height: Int,
                 pixels: ByteArray?, raw: String?): String {
        val hash = pixels?.let(::pixelHash) ?: "none"
        val units = raw?.take(12)?.map { it.code.toString(16).padStart(4, '0') }
            ?.joinToString(",") ?: "none"
        return "date-tess-abstain reason=$reason slot=$slot input=${width}x$height " +
            "sha256=$hash rawUnits=$units rawLength=${raw?.length ?: 0}"
    }

    private fun pixelHash(pixels: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(pixels)
            .joinToString("") { b -> (b.toInt() and 255).toString(16).padStart(2, '0') }

    /** Exact received cell bytes, not JPEG bytes or reconstructed coordinates. */
    fun describeCell(row: Int, cell: Gray): String =
        "date-cell row=$row input=${cell.w}x${cell.h} sha256=${pixelHash(cell.data)}"

    /** Exposes the observed witness before the existing trust table filters it. */
    fun glyphEvidence(primary: Char?, confidence: Float, observed: Char?, alternate: Char?, alternateConfidence: Float): String {
        fun digit(c: Char?) = c?.takeIf { it in '0'..'9' }?.toString() ?: "-"
        return "{primary=${digit(primary)}@$confidence observedTess=${digit(observed)} alternate=${digit(alternate)}@$alternateConfidence}"
    }

}
