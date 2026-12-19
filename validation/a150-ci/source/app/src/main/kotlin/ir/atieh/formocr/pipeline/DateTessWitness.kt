package ir.atieh.formocr.pipeline

/** Diagnostic text only. Never used to choose digits; no image files or network. */
internal object DateTessWitness {
    /** Bounded raw UTF-16 units avoid injecting whitespace/control characters into logs. */
    fun describe(reason: String, slot: Int, width: Int, height: Int,
                 pixels: ByteArray?, raw: String?): String {
        val hash = pixels?.let {
            java.security.MessageDigest.getInstance("SHA-256").digest(it)
                .joinToString("") { b -> (b.toInt() and 255).toString(16).padStart(2, '0') }
        } ?: "none"
        val units = raw?.take(12)?.map { it.code.toString(16).padStart(4, '0') }
            ?.joinToString(",") ?: "none"
        return "date-tess-abstain reason=$reason slot=$slot input=${width}x$height " +
            "sha256=$hash rawUnits=$units rawLength=${raw?.length ?: 0}"
    }
}
