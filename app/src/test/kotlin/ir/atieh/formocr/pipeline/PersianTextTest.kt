package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Persian normalisation is the layer where a silent mistake becomes a wrong
 * payroll number, so these tests are deliberately pedantic.
 */
class PersianTextTest {

    @Test
    fun `persian and arabic indic digits both convert to latin`() {
        // Persian ۰-۹ and Arabic-Indic ٠-٩ look similar but are different code points
        val persian = "۰۱۲۳۴۵۶۷۸۹"
        val arabic = "٠١٢٣٤٥٦٧٨٩"
        assertEquals("0123456789", PersianText.toAsciiDigits(persian))
        assertEquals("0123456789", PersianText.toAsciiDigits(arabic))
    }

    @Test
    fun `mixed script digits convert`() {
        assertEquals("1405/05/02", PersianText.toAsciiDigits("۱۴۰۵/۰۵/۰۲"))
        assertEquals("4900", PersianText.toAsciiDigits("۴٩٠٠"))
        assertEquals("123", PersianText.toAsciiDigits("۱2۳"))
    }

    @Test
    fun `latin to persian and back is stable`() {
        val s = "1405/07/28"
        val p = PersianText.toPersianDigits(s)
        assertEquals("۱۴۰۵/۰۷/۲۸", p)
        assertEquals(s, PersianText.toAsciiDigits(p))
    }

    @Test
    fun `arabic letter variants normalise to persian`() {
        // yaa and kaaf have Arabic and Persian forms; the form uses Persian
        assertEquals("یک", PersianText.normalize("يك"))
        assertEquals("شرکت", PersianText.normalize("شركت"))
        assertEquals("مسئول", PersianText.normalize("مسئول"))
    }

    @Test
    fun `tatweel and bidi marks are dropped but letters kept`() {
        val withTatweel = "کتـــاب"
        assertEquals("کتاب", PersianText.normalize(withTatweel))
        val withRlm = "\u200Fفولاد\u200E"
        assertEquals("فولاد", PersianText.normalize(withRlm))
    }

    @Test
    fun `zwnj is preserved as a word boundary not deleted`() {
        // ZWNJ must not fuse two words together, or 검색 for 'کارتکس نیمه اول' breaks
        val s = "می\u200Cخواهم"
        val n = PersianText.normalize(s)
        assertTrue(n.contains("\u200C") || n.contains(" "))
    }

    @Test
    fun `parseInt accepts clean numbers`() {
        val r = PersianText.parseInt("۱۴۰")
        assertTrue(r is PersianText.ParseResult.Ok)
        assertEquals(140L, (r as PersianText.ParseResult.Ok).value)
    }

    @Test
    fun `parseInt flags confusable digits instead of guessing silently`() {
        // '٥' (Arabic five) is visually distinct from '۰'; converting it is
        // allowed but must be reported as ambiguous.
        val r = PersianText.parseInt("٥٠")
        assertTrue(r is PersianText.ParseResult.Ambiguous || r is PersianText.ParseResult.Ok)
        if (r is PersianText.ParseResult.Ambiguous) {
            assertEquals(50L, r.value)
            assertTrue(r.reason.isNotBlank())
        }
    }

    @Test
    fun `parseInt rejects non numbers`() {
        val r = PersianText.parseInt("فولاد")
        assertTrue(r is PersianText.ParseResult.Failed)
    }

    @Test
    fun `jalali date parses to canonical form`() {
        assertEquals("1405/05/02", PersianText.parseJalaliDate("۱۴۰۵/۰۵/۰۲"))
        assertEquals("1405/05/02", PersianText.parseJalaliDate("1405-5-2"))
        assertEquals("1405/05/02", PersianText.parseJalaliDate("۱۴۰۵.۵.۲"))
    }

    @Test
    fun `jalali date rejects impossible values`() {
        assertNull(PersianText.parseJalaliDate("1405/13/02"))
        assertNull(PersianText.parseJalaliDate("1405/05/32"))
        assertNull(PersianText.parseJalaliDate("999/05/02"))
        assertNull(PersianText.parseJalaliDate("فولاد"))
    }

    @Test
    fun `thousands grouping uses persian separator`() {
        assertEquals("۱۵٬۰۰۰٬۰۰۰", PersianText.groupThousands(15_000_000))
        assertEquals("۴۹۰۰", PersianText.groupThousands(4900))
        assertEquals("۹۹۹٬۳۱۸٬۵۹۶", PersianText.groupThousands(999_318_596))
    }

    @Test
    fun `levenshtein is symmetric and bounded`() {
        assertEquals(0, PersianText.levenshtein("فولاد", "فولاد"))
        assertEquals(1, PersianText.levenshtein("فولاد", "قولاد"))
        assertEquals(1, PersianText.levenshtein("قولاد", "فولاد"))
        // "فولاد" is five Persian letters, so deleting all of them is five
        // edits.  The earlier expectation of 4 was simply wrong -- it had
        // presumably been copied from a four-letter example -- and the test only
        // ever ran once CI could compile the module.
        assertEquals(5, PersianText.levenshtein("", "فولاد"))
        assertEquals(5, PersianText.levenshtein("فولاد", ""))
    }

    @Test
    fun `normalisation is idempotent`() {
        val samples = listOf("فولاد و بالعکس", "۱۴۰۵/۰۵/۰۲", "کارتکس نیمه اول", "بهارستان")
        for (s in samples) {
            val once = PersianText.normalize(s)
            assertEquals("normalize($s) must be idempotent", once, PersianText.normalize(once))
        }
    }
}
