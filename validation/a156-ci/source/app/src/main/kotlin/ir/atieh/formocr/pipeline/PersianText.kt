package ir.atieh.formocr.pipeline

/**
 * Persian text normalisation for the work-form OCR pipeline.
 *
 * Design rule: **normalisation never destroys the source text.**  Every helper
 * here takes a string and returns a new one; the original OCR output is kept in
 * [FieldValue.raw] so a reviewer can always see what the engine actually read.
 *
 * The functions are deliberately dependency-free (no android.*) so they are
 * unit-testable on the JVM.
 */
object PersianText {

    const val ZWNJ = '\u200C'          // نیمفاصله
    const val ZWJ = '\u200D'
    const val RLM = '\u200F'           // right-to-left mark
    const val LRM = '\u200E'
    const val TATWEEL = '\u0640'       // کشیده

    /** Persian digits ۰۱۲۳۴۵۶۷۸۹ */
    private const val PERSIAN_DIGITS = "۰۱۲۳۴۵۶۷۸۹"
    /** Arabic-Indic digits ٠١٢٣٤٥٦٧٨٩ */
    private const val ARABIC_DIGITS = "٠١٢٣٤٥٦٧٨٩"
    /** Extended Arabic-Indic (Persian) digits used by some engines */
    private const val EXT_ARABIC_DIGITS = "۰۱۲۳۴۵۶۷۸۹"

    /**
     * Character-level folding that must happen *after* digit conversion so that
     * the result is stable regardless of how many times it is applied.
     */
    private val CHAR_MAP: Map<Char, Char> = buildMap {
        // Arabic -> Persian letter variants
        put('\u064A', '\u06CC')   // ي  -> ی
        put('\u0649', '\u06CC')   // ى  -> ی
        put('\u0643', '\u06A9')   // ك  -> ک
        put('\u0629', '\u0647')   // ة  -> ه
        put('\u06C0', '\u0647')   // ۀ  -> ه
        put('\u06D5', '\u0647')   // ە  -> ه
        // presentation forms that occasionally leak out of OCR engines
        put('\uFB8E', '\u06A9')   // ﮎ
        put('\uFB8F', '\u06A9')   // ﮏ
        put('\uFB90', '\u06A9')   // ﮐ
        put('\uFB91', '\u06A9')   // ﮑ
        put('\uFBFC', '\u06CC')   // ﯼ
        put('\uFBFD', '\u06CC')   // ﯽ
        put('\uFBFC', '\u06CC')
        put('\uFEEF', '\u0647')
        put('\uFEF0', '\u0647')
    }

    /** Persian digit for an ASCII digit char, or null. */
    fun toPersianDigit(c: Char): Char? = when (c) {
        in '0'..'9' -> PERSIAN_DIGITS[c - '0']
        in '\u0660'..'\u0669' -> PERSIAN_DIGITS[c - '\u0660']   // Arabic-Indic
        in '\u06F0'..'\u06F9' -> PERSIAN_DIGITS[c - '\u06F0']   // already Persian
        else -> null
    }

    /** ASCII digit for any Persian/Arabic digit char, or null. */
    fun toAsciiDigit(c: Char): Char? = when (c) {
        in '0'..'9' -> c
        in '\u0660'..'\u0669' -> ('0' + (c - '\u0660'))
        in '\u06F0'..'\u06F9' -> ('0' + (c - '\u06F0'))
        else -> null
    }

    /** True if the char is a Persian, Arabic-Indic or ASCII digit. */
    fun isDigit(c: Char): Boolean = toAsciiDigit(c) != null

    /** Convert every digit in [s] to Persian digits. */
    fun toPersianDigits(s: String): String = buildString(s.length) {
        for (c in s) append(toPersianDigit(c) ?: c)
    }

    /** Convert every digit in [s] to ASCII digits. */
    fun toAsciiDigits(s: String): String = buildString(s.length) {
        for (c in s) append(toAsciiDigit(c) ?: c)
    }

    /** Convert Persian/Arabic digits in [s] to Latin '[0-9]'. */
    fun digitsToLatin(s: String): String = toAsciiDigits(s)

    /**
     * Canonical Persian form: Persian digits, Persian letter variants, collapsed
     * whitespace, no tatweel, no bidi control characters.
     *
     * This is the form used for *comparison and display*; the raw engine output
     * is always preserved separately.
     */
    fun normalize(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) {
            when {
                c == ZWNJ -> sb.append(ZWNJ)                 // keep نیمفاصله
                c == ZWJ || c == RLM || c == LRM -> {}        // drop bidi marks
                c == TATWEEL -> {}                           // drop کشیده
                c == '\u00A0' -> sb.append(' ')              // nbsp -> space
                c.isWhitespace() -> sb.append(' ')
                else -> sb.append(CHAR_MAP[c] ?: c)
            }
        }
        // normalise digits last so CHAR_MAP can't interfere
        var out = toPersianDigits(sb.toString())
        // collapse runs of spaces but preserve a single leading/trailing space
        out = out.replace(Regex(" {2,}"), " ")
        return out.trim()
    }

    /** Remove all whitespace (useful for comparing date/plate strings). */
    fun squash(s: String): String = s.filterNot { it.isWhitespace() }

    /**
     * Persian keyboard layout characters that OCR engines mix up with digits.
     * Only applied when [digitsOnly] parsing fails, never silently.
     */
    private val CONFUSABLES: Map<Char, Char> = mapOf(
        '\u0661' to '\u06F1', // ١ -> ۱
        '\u0665' to '\u06F5', // ٥ -> ۵
        '\u06F4' to '\u06F4', // ۴ -> ۴
        'O' to '\u06F0', 'o' to '\u06F0', 'D' to '\u06F0',
        'I' to '\u06F1', 'l' to '\u06F1', '|' to '\u06F1',
        'S' to '\u06F5', 's' to '\u06F5',
        'B' to '\u06F8', 'b' to '\u06F6',
        'A' to '\u06F4', 'V' to '\u06F7', 'v' to '\u06F7',
        'g' to '\u06F9', 'q' to '\u06F9', '?' to '\u06F2',
    )

    /**
     * Try to read [s] as a non-negative integer.
     *
     * Returns [ParseResult] which distinguishes:
     *  - [ParseResult.Ok]       unambiguous
     *  - [ParseResult.Ambiguous] parseable only after applying confusable
     *                            substitutions (the caller must flag it)
     *  - [ParseResult.Failed]
     */
    fun parseInt(s: String): ParseResult {
        val t = squash(s)
        if (t.isEmpty()) return ParseResult.Failed("empty")
        // strict: only digits, optional thousands separators
        val strict = t.replace(",", "").replace("\u066C", "")
        if (strict.isNotEmpty() && strict.all { isDigit(it) }) {
            val v = toAsciiDigits(strict).toLongOrNull()
            return if (v != null) ParseResult.Ok(v) else ParseResult.Failed("overflow")
        }
        // lenient: apply confusables and retry
        val soft = buildString {
            for (c in strict) {
                val d = toAsciiDigit(c)
                if (d != null) append(c) else CONFUSABLES[c]?.let { append(it) }
            }
        }
        if (soft.isNotEmpty() && soft.length == strict.length && soft.all { isDigit(it) }) {
            val v = toAsciiDigits(soft).toLongOrNull()
            if (v != null) return ParseResult.Ambiguous(v)
        }
        return ParseResult.Failed("not a number: '$s'")
    }

    /** Group thousands with the Persian separator ٬, e.g. ۱۵٬۰۰۰٬۰۰۰. */
    fun groupThousands(v: Long): String {
        val s = v.toString()
        val neg = s.startsWith("-")
        val body = if (neg) s.substring(1) else s
        // Four-digit values are printed ungrouped on the form itself (the km
        // total is ۴۹۰۰, not ۴٬۹۰۰), so grouping only starts at five digits.
        if (body.length <= 4) {
            return (if (neg) "-" else "") + toPersianDigits(body)
        }
        val sb = StringBuilder()
        for ((i, c) in body.withIndex()) {
            if (i > 0 && (body.length - i) % 3 == 0) sb.append('٬')
            sb.append(c)
        }
        // The separator is the Persian thousands mark, so the digits have to be
        // Persian too.  Mixing them ("15٬000٬000") is neither a valid ASCII
        // number nor a valid Persian one, and it is what the workbook and the
        // review screen would show.
        return (if (neg) "-" else "") + toPersianDigits(sb.toString())
    }

    sealed class ParseResult {
        abstract val reason: String
        data class Ok(val value: Long) : ParseResult() {
            override val reason: String get() = ""
        }
        data class Ambiguous(val value: Long) : ParseResult() {
            override val reason: String
                get() = "read after mapping look-alike characters (e.g. ٥→۵); verify"
        }
        data class Failed(override val reason: String) : ParseResult()
    }

    /**
     * Parse a Persian date written as ۱۴۰۵/۰۵/۰۲ in any of the common
     * separators ("/", "-", ".", "\") into an ISO-ish canonical string
     * "1405/05/02" using Latin digits.  Returns null when the field is not a
     * complete Jalali date so the caller can mark it unreadable instead of
     * inventing values.
     */
    fun parseJalaliDate(s: String): String? {
        val t = squash(toAsciiDigits(s))
            .replace('-', '/').replace('.', '/').replace('\\', '/')
            .replace("\u066B", "/")
        val parts = t.split('/').filter { it.isNotEmpty() }
        if (parts.size != 3) return null
        if (parts.any { p -> p.any { it !in '0'..'9' } }) return null
        val y = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val d = parts[2].toIntOrNull() ?: return null
        // Jalali calendar sanity: 13xx / 14xx, month 1..12, day 1..31
        if (y !in 1300..1500) return null
        if (m !in 1..12) return null
        if (d !in 1..31) return null
        return "%04d/%02d/%02d".format(y, m, d)
    }

    /** Normalise a value for comparison: Persian, squeezed, Persian digits. */
    fun comparisonKey(s: String): String =
        normalize(s).replace(" ", "").replace(ZWNJ.toString(), "")

    /**
     * Levenshtein edit distance over code points.
     * Used by the evaluation harness (CER / WER).
     */
    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            val ca = a[i - 1]
            for (j in 1..b.length) {
                val cost = if (ca == b[j - 1]) 0 else 1
                cur[j] = minOf(
                    cur[j - 1] + 1,           // insertion
                    prev[j] + 1,              // deletion
                    prev[j - 1] + cost        // substitution
                )
            }
            System.arraycopy(cur, 0, prev, 0, cur.size)
        }
        return prev[b.length]
    }

    /**
     * Visual tokens used by the digit-pair disambiguation step.  Persian
     * handwriting confuses these pairs far more often than anything else.
     */
    val CONFUSABLE_DIGIT_PAIRS: List<Pair<Char, Char>> = listOf(
        '\u06F1' to '\u06F2',   // ۱ ۲
        '\u06F2' to '\u06F3',   // ۲ ۳
        '\u06F3' to '\u06F4',   // ۳ ۴
        '\u06F4' to '\u06F5',   // ۴ ۵
        '\u06F6' to '\u06F7',   // ۶ ۷
        '\u06F8' to '\u06F9',   // ۸ ۹
        '\u06F0' to '\u06F5',   // ۰ ۵
        '\u06F5' to '\u06F1',   // ۵ ۱
    )
}
