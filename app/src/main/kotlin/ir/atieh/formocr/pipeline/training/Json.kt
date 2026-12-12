package ir.atieh.formocr.pipeline.training

/**
 * The smallest JSON reader/writer that does the job.
 *
 * `org.json` exists on the device but **not** in the JVM unit-test classpath,
 * and every rule this app's training pipeline depends on — model cards,
 * registry state, dataset manifests, promotion decisions — is pure logic that
 * must be covered by tests.  A 200-line reader is cheaper than a Robolectric
 * dependency and keeps the tested code free of Android.
 *
 * Values are plain Kotlin: `Map<String, Any?>`, `List<Any?>`, `String`,
 * `Double`, `Boolean`, `null`.  That is intentionally boring: the manifests are
 * flat and nobody needs a schema engine.
 */
object Json {

    // ------------------------------------------------------------- building

    fun obj(vararg pairs: Pair<String, Any?>): Map<String, Any?> =
        LinkedHashMap<String, Any?>(pairs.size).apply { pairs.forEach { put(it.first, it.second) } }

    // ------------------------------------------------------------- writing

    /**
     * One line, no whitespace.
     *
     * `samples.jsonl` is a line format: a pretty-printed object spans fifteen
     * lines, so a reader that splits on newlines sees fifteen broken fragments.
     * That is exactly what 1.13.1's exporter wrote, and it is why the reader
     * below accepts both shapes.
     */
    fun writeCompact(value: Any?): String = when (value) {
        null -> "null"
        is String -> quote(value)
        is Boolean -> value.toString()
        is Int, is Long -> value.toString()
        is Float -> trimFloat(value.toDouble())
        is Double -> trimFloat(value)
        is Map<*, *> -> value.entries.joinToString(",", "{", "}") { e ->
            quote(e.key.toString()) + ":" + writeCompact(e.value)
        }
        is Iterable<*> -> value.joinToString(",", "[", "]") { writeCompact(it) }
        else -> quote(value.toString())
    }

    fun write(value: Any?, indent: Int = 0): String {
        val pad = "  ".repeat(indent)
        val inner = "  ".repeat(indent + 1)
        return when (value) {
            null -> "null"
            is String -> quote(value)
            is Boolean -> value.toString()
            is Int -> value.toString()
            is Long -> value.toString()
            is Float -> trimFloat(value.toDouble())
            is Double -> trimFloat(value)
            is Map<*, *> -> {
                if (value.isEmpty()) "{}" else buildString {
                    append("{\n")
                    val entries = value.entries.toList()
                    entries.forEachIndexed { i, e ->
                        append(inner).append(quote(e.key.toString())).append(": ")
                        append(write(e.value, indent + 1))
                        if (i != entries.size - 1) append(',')
                        append('\n')
                    }
                    append(pad).append('}')
                }
            }
            is Iterable<*> -> {
                val items = value.toList()
                if (items.isEmpty()) "[]" else buildString {
                    append("[\n")
                    items.forEachIndexed { i, v ->
                        append(inner).append(write(v, indent + 1))
                        if (i != items.size - 1) append(',')
                        append('\n')
                    }
                    append(pad).append(']')
                }
            }
            is Array<*> -> write(value.toList(), indent)
            else -> quote(value.toString())
        }
    }

    private fun trimFloat(d: Double): String {
        if (d.isNaN() || d.isInfinite()) return "null"
        return if (d == d.toLong().toDouble()) d.toLong().toString()
        else String.format(java.util.Locale.US, "%.6f", d).trimEnd('0').trimEnd('.')
    }

    private fun quote(s: String): String = buildString(s.length + 2) {
        append('"')
        for (c in s) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append(String.format(java.util.Locale.US, "\\u%04x", c.code))
                else append(c)
            }
        }
        append('"')
    }

    // ------------------------------------------------------------- parsing

    /** Parses [text]; throws [IllegalArgumentException] on malformed input. */
    fun parse(text: String): Any? {
        val p = P(text)
        val v = p.value()
        p.skipWs()
        require(p.i == text.length) { "trailing data at ${p.i}" }
        return v
    }

    /**
     * Parses every JSON value in [text], ignoring whitespace between them.
     *
     * This is the reader for `samples.jsonl`, and it accepts both the compact
     * one-object-per-line shape the exporter writes now and the pretty-printed
     * shape 1.13.1 wrote (one object across many lines). Files produced by an
     * older install must keep working: a dataset is the user's work.
     */
    fun parseMany(text: String): List<Any?> {
        val p = P(text)
        val out = ArrayList<Any?>()
        while (true) {
            p.skipWs()
            if (p.i >= text.length) break
            out += p.value()
        }
        return out
    }

    /** Parses and returns the top-level object, or an empty map on failure. */
    fun parseObjectOrEmpty(text: String): Map<String, Any?> =
        runCatching { parse(text) as? Map<String, Any?> ?: emptyMap() }.getOrElse { emptyMap() }

    private class P(val s: String) {
        var i = 0

        fun skipWs() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun value(): Any? {
            skipWs()
            require(i < s.length) { "unexpected end" }
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c.isDigit()) num() else error("unexpected '$c' at $i")
            }
        }

        private fun lit(word: String, v: Any?): Any? {
            require(s.startsWith(word, i)) { "bad literal at $i" }
            i += word.length
            return v
        }

        private fun obj(): Map<String, Any?> {
            i++ // {
            val out = LinkedHashMap<String, Any?>()
            skipWs()
            if (i < s.length && s[i] == '}') { i++; return out }
            while (true) {
                skipWs()
                val k = str()
                skipWs()
                require(i < s.length && s[i] == ':') { "expected ':' at $i" }
                i++
                out[k] = value()
                skipWs()
                require(i < s.length) { "unterminated object" }
                when (s[i]) {
                    ',' -> i++
                    '}' -> { i++; return out }
                    else -> error("expected ',' or '}' at $i")
                }
            }
        }

        private fun arr(): List<Any?> {
            i++ // [
            val out = ArrayList<Any?>()
            skipWs()
            if (i < s.length && s[i] == ']') { i++; return out }
            while (true) {
                out += value()
                skipWs()
                require(i < s.length) { "unterminated array" }
                when (s[i]) {
                    ',' -> i++
                    ']' -> { i++; return out }
                    else -> error("expected ',' or ']' at $i")
                }
            }
        }

        private fun str(): String {
            require(i < s.length && s[i] == '"') { "expected string at $i" }
            i++
            val sb = StringBuilder()
            while (true) {
                require(i < s.length) { "unterminated string" }
                val c = s[i]
                when {
                    c == '"' -> { i++; return sb.toString() }
                    c == '\\' -> {
                        i++
                        require(i < s.length) { "bad escape" }
                        when (val e = s[i]) {
                            '"', '\\', '/' -> sb.append(e)
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'u' -> {
                                require(i + 4 < s.length) { "bad \\u" }
                                sb.append(s.substring(i + 1, i + 5).toInt(16).toChar())
                                i += 4
                            }
                            else -> error("bad escape \\$e")
                        }
                        i++
                    }
                    else -> { sb.append(c); i++ }
                }
            }
        }

        private fun num(): Double {
            val start = i
            if (i < s.length && s[i] == '-') i++
            while (i < s.length && (s[i].isDigit() || s[i] == '.' || s[i] == 'e' || s[i] == 'E' || s[i] == '+' || s[i] == '-')) i++
            return s.substring(start, i).toDouble()
        }
    }

}

// --------------------------------------------------------------- accessors
//
// Top-level rather than members of [Json]: a member extension would have to be
// imported from the object at every call site, and the whole point of these is
// that reading a manifest stays readable.

fun Map<*, *>.str(key: String): String? = this[key] as? String
fun Map<*, *>.num(key: String): Double? = (this[key] as? Number)?.toDouble()
fun Map<*, *>.int(key: String): Int? = (this[key] as? Number)?.toInt()
fun Map<*, *>.long(key: String): Long? = (this[key] as? Number)?.toLong()
fun Map<*, *>.bool(key: String): Boolean? = this[key] as? Boolean
fun Map<*, *>.list(key: String): List<Any?> = (this[key] as? List<Any?>) ?: emptyList()
fun Map<*, *>.obj(key: String): Map<*, *> = (this[key] as? Map<*, *>) ?: emptyMap<String, Any?>()
