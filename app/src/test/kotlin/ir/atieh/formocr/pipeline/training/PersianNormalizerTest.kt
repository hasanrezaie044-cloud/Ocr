package ir.atieh.formocr.pipeline.training

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The normalisation policy, pinned by a fixture that the Python trainer reads
 * too (`app/src/test/resources/normalization_cases.json`).
 *
 * If the Kotlin collector and the Python trainer normalise differently, every
 * transcript is silently half-wrong and no evaluation can notice.  One shared
 * file, two test suites, no way to drift without failing CI.
 */
class PersianNormalizerTest {

    private fun cases(): List<Map<String, String>> {
        val text = javaClass.classLoader!!
            .getResourceAsStream("normalization_cases.json")!!
            .bufferedReader().use { it.readText() }
        val parsed = Json.parse(text) as List<*>
        return parsed.map { row ->
            @Suppress("UNCHECKED_CAST")
            val m = row as Map<String, Any?>
            mapOf(
                "why" to (m["why"] as String),
                "raw" to (m["raw"] as String),
                "expected" to (m["expected"] as String)
            )
        }
    }

    @Test
    fun `shared fixture is honoured`() {
        val all = cases()
        assertTrue("fixture should not be empty", all.size >= 10)
        for (c in all) {
            assertEquals(c["why"], c["expected"], PersianNormalizer.normalize(c["raw"]!!))
        }
    }

    @Test
    fun `normalisation is idempotent`() {
        for (c in cases()) {
            val once = PersianNormalizer.normalize(c["raw"]!!)
            assertEquals(c["why"], once, PersianNormalizer.normalize(once))
        }
    }

    @Test
    fun `digits are canonicalised to Persian for numeric categories`() {
        val check = PersianNormalizer.check("1205", SampleCategory.DIGITS)
        assertTrue(check.ok)
        assertEquals("۱۲۰۵", check.canonical)
    }

    @Test
    fun `a date must have the 4-2-2 shape`() {
        assertTrue(PersianNormalizer.check("۱۴۰۵/۰۷/۱۴", SampleCategory.DATE).ok)
        assertFalse(PersianNormalizer.check("۱۴۰۵/۷/۱۴", SampleCategory.DATE).ok)
        assertFalse(PersianNormalizer.check("۱۴۰۵/۱۳/۰۱", SampleCategory.DATE).ok)
        assertFalse(PersianNormalizer.check("۱۴۰۵/۰۷/۳۲", SampleCategory.DATE).ok)
        assertEquals("۱۴۰۵/۰۷/۱۴", PersianNormalizer.check("1405/07/14", SampleCategory.DATE).canonical)
    }

    @Test
    fun `an empty or letterless sample is rejected`() {
        assertFalse(PersianNormalizer.check("   ", SampleCategory.TEXT).ok)
        assertFalse(PersianNormalizer.check("---", SampleCategory.TEXT).ok)
        assertFalse(PersianNormalizer.check("", SampleCategory.DIGITS).ok)
        assertFalse(PersianNormalizer.check("۱۲ab", SampleCategory.DIGITS).ok)
    }

    @Test
    fun `text samples keep their letters and reject absurd length`() {
        assertTrue(PersianNormalizer.check("فولاد و بالعکس", SampleCategory.TEXT).ok)
        assertFalse(PersianNormalizer.check("ا".repeat(201), SampleCategory.TEXT).ok)
    }

    @Test
    fun `each category names the model it trains`() {
        assertEquals(ModelCategory.TEXT, SampleCategory.TEXT.target)
        assertEquals(ModelCategory.TEXT, SampleCategory.TABLE.target)
        assertEquals(ModelCategory.DIGITS, SampleCategory.DIGITS.target)
        assertEquals(ModelCategory.DIGITS, SampleCategory.DATE.target)
        assertEquals(ModelCategory.DIGITS, SampleCategory.AMOUNT.target)
        assertEquals(ModelCategory.DIGITS, SampleCategory.CODE.target)
    }
}
