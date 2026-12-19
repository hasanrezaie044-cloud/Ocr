package ir.atieh.formocr.eval

import ir.atieh.formocr.pipeline.PersianText

/**
 * Evaluation metrics required by the specification, implemented so they can be
 * applied to real OCR output and never to the engine's own output.
 *
 * All functions take a list of (expected, actual) pairs and skip pairs where the
 * expected value is null: a blank cell that the engine also read as blank is not
 * a recognition success, it is the absence of a decision, and counting it would
 * inflate every number.
 */
object Metrics {

    data class Result(
        val n: Int,
        val correct: Int,
        val accuracy: Double
    ) {
        override fun toString(): String =
            "%.1f%% (%d/%d)".format(accuracy * 100.0, correct, n)
    }

    /** Character error rate for free text: (S + D + I) / N. */
    data class CerWer(
        val cer: Double,
        val wer: Double,
        val chars: Int,
        val charErrors: Int,
        val words: Int,
        val wordErrors: Int
    )

    /** Exact-match accuracy over numeric cells, compared as integers. */
    fun numeric(expected: List<Long?>, actual: List<Long?>): Result {
        var n = 0
        var ok = 0
        for (i in expected.indices) {
            val e = expected[i] ?: continue
            n++
            val a = actual.getOrNull(i)
            if (a != null && a == e) ok++
        }
        return Result(n, ok, if (n == 0) 0.0 else ok.toDouble() / n)
    }

    /**
     * Numeric accuracy weighted by *digit* rather than by cell, which exposes
     * the difference between "reads 140 as 140" and "reads 140 as 148".
     */
    fun digitLevel(expected: List<Long?>, actual: List<Long?>): Result {
        var n = 0
        var ok = 0
        for (i in expected.indices) {
            val e = expected[i]?.toString() ?: continue
            val a = actual.getOrNull(i)?.toString() ?: ""
            n += e.length
            ok += e.indices.count { it < a.length && a[it] == e[it] }
        }
        return Result(n, ok, if (n == 0) 0.0 else ok.toDouble() / n)
    }

    /** Exact-match accuracy over text cells after Persian normalisation. */
    fun text(expected: List<String?>, actual: List<String?>): Result {
        var n = 0
        var ok = 0
        for (i in expected.indices) {
            val e = expected[i]?.let { PersianText.normalize(it) } ?: continue
            n++
            val a = actual.getOrNull(i)?.let { PersianText.normalize(it) }
            if (a != null && a == e) ok++
        }
        return Result(n, ok, if (n == 0) 0.0 else ok.toDouble() / n)
    }

    fun dates(expected: List<String?>, actual: List<String?>): Result {
        var n = 0
        var ok = 0
        for (i in expected.indices) {
            val e = expected[i]?.let { PersianText.parseJalaliDate(it) } ?: continue
            n++
            val a = actual.getOrNull(i)?.let { PersianText.parseJalaliDate(it) }
            if (a != null && a == e) ok++
        }
        return Result(n, ok, if (n == 0) 0.0 else ok.toDouble() / n)
    }

    /**
     * Row-level accuracy: a row counts as correct only when *every* non-null
     * expected field is read correctly.  This is the number that matters to the
     * user, because one wrong kilometre value invalidates the row for payroll.
     */
    fun rows(
        expected: List<Map<String, String?>>,
        actual: List<Map<String, String?>>
    ): Result {
        var n = 0
        var ok = 0
        for (i in expected.indices) {
            val e = expected[i]
            n++
            val a = actual.getOrNull(i) ?: continue
            var allOk = true
            for ((k, ev) in e) {
                if (ev == null) continue
                val av = a[k]
                if (av == null || PersianText.normalize(av) != PersianText.normalize(ev)) {
                    allOk = false
                    break
                }
            }
            if (allOk) ok++
        }
        return Result(n, ok, if (n == 0) 0.0 else ok.toDouble() / n)
    }

    /** CER and WER for the free-text fields. */
    fun cerWer(expected: List<String>, actual: List<String>): CerWer {
        var chars = 0
        var charErr = 0
        var words = 0
        var wordErr = 0
        for (i in expected.indices) {
            val e = PersianText.normalize(expected.getOrElse(i) { "" })
            val a = PersianText.normalize(actual.getOrElse(i) { "" })
            chars += e.length
            charErr += levenshtein(e, a)
            val ew = e.split(' ').filter { it.isNotBlank() }
            val aw = a.split(' ').filter { it.isNotBlank() }
            words += ew.size
            wordErr += wordLevenshtein(ew, aw)
        }
        return CerWer(
            cer = if (chars == 0) 0.0 else charErr.toDouble() / chars,
            wer = if (words == 0) 0.0 else wordErr.toDouble() / words,
            chars = chars, charErrors = charErr, words = words, wordErrors = wordErr
        )
    }

    private fun wordLevenshtein(a: List<String>, b: List<String>): Int {
        if (a.isEmpty()) return b.size
        if (b.isEmpty()) return a.size
        var prev = IntArray(b.size + 1) { it }
        for (i in 1..a.size) {
            val cur = IntArray(b.size + 1)
            cur[0] = i
            for (j in 1..b.size) {
                val sub = prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, sub)
            }
            prev = cur
        }
        return prev[b.size]
    }

    private fun levenshtein(a: String, b: String): Int = PersianText.levenshtein(a, b)
}
