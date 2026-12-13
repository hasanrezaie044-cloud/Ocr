package ir.atieh.formocr.pipeline.training

import ir.atieh.formocr.pipeline.PersianText

/** Which recogniser a sample belongs to.  They are trained separately. */
enum class ModelCategory(val key: String, val labelFa: String) {
    TEXT("text", "متن فارسی"),
    DIGITS("digits", "ارقام"),

    /**
     * The table-structure scorer: rows, columns and cell boundaries.
     *
     * Its own category because it answers a different question from the two
     * above — *where* the boxes are, not *what* they say — and because the
     * promotion gate must judge it on layout metrics (boundary F1, cell
     * accuracy, table detection) rather than on character error rate.  A layout
     * model that improves CER is a coincidence; one that improves CER while
     * losing boundaries is a regression.
     */
    LAYOUT("layout", "ساختار جدول");

    companion object {
        fun of(key: String?): ModelCategory? = entries.firstOrNull { it.key == key }
    }
}

/**
 * What a collected sample *is*.
 *
 * The category is not decoration: it decides which of the two models the sample
 * trains and which validation it has to pass.  Keeping dates and amounts in
 * their own categories is what makes "date accuracy" and "amount accuracy"
 * measurable instead of an aggregate CER that hides them.
 */
enum class SampleCategory(val key: String, val labelFa: String, val target: ModelCategory) {
    TEXT("text", "متن فارسی", ModelCategory.TEXT),
    TABLE("table", "خانهٔ جدول", ModelCategory.TEXT),
    DIGITS("digits", "ارقام", ModelCategory.DIGITS),
    DATE("date", "تاریخ", ModelCategory.DIGITS),
    AMOUNT("amount", "مبلغ", ModelCategory.DIGITS),
    CODE("code", "کد / شناسه", ModelCategory.DIGITS),
    TIME("time", "ساعت", ModelCategory.DIGITS),

    /**
     * Anything the four rules above cannot describe: a mixed cell ("۱۲ کیلو"),
     * a plate number, a signature area. Kept explicit so the trainer receives the
     * label the human chose instead of a guess, and so the dataset report can say
     * how much of the corpus is unclassified.
     */
    OTHER("other", "سایر", ModelCategory.TEXT);

    companion object {
        fun of(key: String?): SampleCategory = entries.firstOrNull { it.key == key } ?: TEXT
    }
}

/** One collected, human-verified piece of training data, as the pipeline sees it. */
data class TrainingSample(
    val id: Long,
    /** Ground truth, exactly as the human typed it. */
    val text: String,
    val category: SampleCategory,
    /** Document/session the sample came from; the split keys on this. */
    val groupId: String,
    /** Relative path under filesDir, or null when the crop was not stored. */
    val imagePath: String?,
    val verified: Boolean,
    val createdAt: Long,
    /** SHA-256 of the image bytes, for duplicate detection. */
    val contentHash: String = ""
) {
    val normalized: String get() = PersianNormalizer.normalize(text)
}

/** Result of validating one sample against its category's rules. */
data class SampleCheck(
    val ok: Boolean,
    /** Canonical text to train on (normalised, digits unified). */
    val canonical: String,
    /** Persian explanation when [ok] is false. */
    val problem: String? = null
)

/**
 * The one place that decides what a Persian training transcript looks like.
 *
 * Two models and two languages (Persian and Python) have to agree on this, so
 * the policy is written down once, mirrored in `tools/training/persian_norm.py`
 * and pinned by the shared fixture `tools/training/normalization_cases.json`,
 * which both test suites read.  A divergence between them silently poisons
 * every training run, so it is tested rather than trusted.
 *
 * Policy
 * ------
 *  * **Unicode NFC** first, so a character typed on a phone and the same
 *    character from a desktop keyboard compare equal.
 *  * **Yeh and Kaf are unified** to the Persian forms (`ی`, `ک`).  Arabic
 *    `ي`/`كى` and Persian `ی`/`ک` are the same letter to a reader and a different
 *    token to a model; leaving both in doubles the alphabet for no information.
 *  * **Arabic-Indic digits ٠-٩ become Persian ۰-۹**.  Latin digits are left
 *    alone: this form carries Latin digits in serials and codes, and folding
 *    them into Persian digits would hide a real distinction the reader makes.
 *  * **Tatweel (`ـ`) is removed** — it is a stretching device, not a letter.
 *  * **Bidi control characters are removed**, because they are invisible and
 *    make two identical-looking transcripts differ.
 *  * **Half-spaces (ZWNJ) are preserved.**  They are orthographic in Persian
 *    (`میرود` is a different word from `میرود`); deleting them would train the
 *    model to produce the wrong word.
 *  * **Punctuation is preserved** (`،`, `؛`, `.`, `/`, `-`, parentheses); only
 *    whitespace is squeezed — runs of spaces collapse to one space, and the
 *    string is trimmed.
 *
 * Numeric categories additionally canonicalise to Persian digits and are
 * validated for length and shape, because the digit model has a fixed ten-slot
 * alphabet and a Latin `5` in its transcript would be an untrainable class.
 */
object PersianNormalizer {

    private const val ZWNJ = '\u200C'
    private const val TATWEEL = '\u0640'

    private val BIDI = setOf('\u200E', '\u200F', '\u202A', '\u202B', '\u202C', '\u202D', '\u202E',
        '\u2066', '\u2067', '\u2068', '\u2069', '\u061C')

    private const val PERSIAN_DIGITS = "۰۱۲۳۴۵۶۷۸۹"
    private const val LATIN_DIGITS = "0123456789"

    /** The normalisation policy.  Idempotent: `normalize(normalize(x)) == normalize(x)`. */
    fun normalize(raw: String): String {
        if (raw.isEmpty()) return raw
        var s = java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFC)
        val sb = StringBuilder(s.length)
        for (c in s) {
            when {
                // Arabic Yeh / Alef Maksura -> Persian Yeh
                c == '\u064A' || c == '\u0649' -> sb.append('\u06CC')
                // Arabic Kaf -> Persian Kaf
                c == '\u0643' -> sb.append('\u06A9')
                // Arabic-Indic digits -> Persian digits
                c in '\u0660'..'\u0669' -> sb.append(PERSIAN_DIGITS[c - '\u0660'])
                // Extended Arabic-Indic (Persian) digits stay as they are
                c == TATWEEL || c == '\u200D' -> Unit
                c in BIDI -> Unit
                // C0/C1 controls and line breaks become a space (collapsed next)
                c == '\n' || c == '\r' || c == '\t' -> sb.append(' ')
                c < ' ' -> Unit
                else -> sb.append(c)
            }
        }
        // Collapse whitespace runs, keep ZWNJ untouched.
        val out = StringBuilder(sb.length)
        var lastSpace = false
        for (c in sb) {
            val space = c == ' ' || c == '\u00A0'
            if (space) {
                if (!lastSpace) out.append(' ')
            } else {
                out.append(c)
            }
            lastSpace = space
        }
        return out.toString().trim()
    }

    /** Persian digits -> Latin, for parsing only (never stored). */
    fun toLatinDigits(s: String): String = buildString(s.length) {
        for (c in s) {
            val idx = PERSIAN_DIGITS.indexOf(c)
            if (idx >= 0) append(LATIN_DIGITS[idx]) else append(c)
        }
    }

    /** Latin digits -> Persian, the canonical form for numeric transcripts. */
    fun toPersianDigits(s: String): String = PersianText.toPersianDigits(s)

    private fun canonicalNumeric(text: String): String = toPersianDigits(toLatinDigits(text))

    /**
     * Validates [raw] for [category] and returns the transcript to train on.
     *
     * "Invalid" is not the same as "empty": an unlabelled sample is rejected
     * here, before it can inflate the dataset count.
     */
    fun check(raw: String, category: SampleCategory): SampleCheck {
        val n = normalize(raw)
        if (n.isEmpty()) return SampleCheck(false, n, "متن خالی است")
        return when (category) {
            SampleCategory.DIGITS, SampleCategory.AMOUNT -> {
                val canonical = canonicalNumeric(n)
                when {
                    canonical.length > 18 -> SampleCheck(false, canonical, "بیش از ۱۸ رقم")
                    canonical.any { it !in PERSIAN_DIGITS } ->
                        SampleCheck(false, canonical, "برای ارقام فقط رقم مجاز است")
                    else -> SampleCheck(true, canonical)
                }
            }
            SampleCategory.TIME -> {
                val canonical = canonicalNumeric(n).replace('.', ':').replace('٫', ':')
                val parts = canonical.split(':')
                val h = parts.getOrNull(0)?.let { toLatinDigits(it).toIntOrNull() }
                val m = parts.getOrNull(1)?.let { toLatinDigits(it).toIntOrNull() }
                when {
                    parts.size != 2 || parts[0].length != 2 || parts[1].length != 2 ->
                        SampleCheck(false, canonical, "قالب ساعت باید ۲:۲ باشد (مثلاً ۰۸:۳۰)")
                    h == null || h !in 0..23 -> SampleCheck(false, canonical, "ساعت بیرون از ۰ تا ۲۳")
                    m == null || m !in 0..59 -> SampleCheck(false, canonical, "دقیقه بیرون از ۰ تا ۵۹")
                    else -> SampleCheck(true, canonical)
                }
            }
            SampleCategory.OTHER -> {
                val canonical = n
                when {
                    canonical.length > 200 -> SampleCheck(false, canonical, "بیش از ۲۰۰ نویسه")
                    else -> SampleCheck(true, canonical)
                }
            }
            SampleCategory.DATE -> {
                val canonical = canonicalNumeric(n).replace('-', '/').replace('.', '/')
                val parts = canonical.split('/')
                val shape = parts.size == 3 && parts[0].length == 4 &&
                    parts[1].length == 2 && parts[2].length == 2
                val m = parts.getOrNull(1)?.let { toLatinDigits(it).toIntOrNull() }
                val d = parts.getOrNull(2)?.let { toLatinDigits(it).toIntOrNull() }
                when {
                    !shape -> SampleCheck(false, canonical, "قالب تاریخ باید ۴-۲-۲ باشد (مثلاً ۱۴۰۵/۰۷/۱۴)")
                    m == null || m !in 1..12 -> SampleCheck(false, canonical, "ماه بیرون از ۱ تا ۱۲")
                    d == null || d !in 1..31 -> SampleCheck(false, canonical, "روز بیرون از ۱ تا ۳۱")
                    else -> SampleCheck(true, canonical)
                }
            }
            SampleCategory.CODE -> {
                val canonical = toPersianDigits(n)
                when {
                    canonical.length > 32 -> SampleCheck(false, canonical, "بیش از ۳۲ نویسه")
                    canonical.any { it !in PERSIAN_DIGITS && !it.isLetter() && it != '-' && it != '/' } ->
                        SampleCheck(false, canonical, "کد فقط رقم، حرف، خط تیره و اسلش دارد")
                    else -> SampleCheck(true, canonical)
                }
            }
            SampleCategory.TEXT, SampleCategory.TABLE -> {
                val canonical = n
                when {
                    canonical.length > 200 -> SampleCheck(false, canonical, "بیش از ۲۰۰ نویسه")
                    canonical.count { it.isLetter() } < 1 ->
                        SampleCheck(false, canonical, "دست‌کم یک حرف لازم است")
                    else -> SampleCheck(true, canonical)
                }
            }
        }
    }

    /** True when [s] contains at least one Persian/Arabic letter. */
    fun hasPersianLetter(s: String): Boolean = s.any { it.code in 0x0600..0x06FF && it.isLetter() }
}
