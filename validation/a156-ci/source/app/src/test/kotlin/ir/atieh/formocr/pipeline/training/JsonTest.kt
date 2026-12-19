package ir.atieh.formocr.pipeline.training

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tiny JSON reader/writer that carries every training artefact. */
class JsonTest {

    @Test
    fun `objects, arrays, numbers and booleans round trip`() {
        val value = Json.obj(
            "schema" to 2,
            "name" to "مدل متن",
            "ratio" to 0.125,
            "ok" to true,
            "none" to null,
            "list" to listOf(1, 2, 3),
            "nested" to Json.obj("a" to "b\"c")
        )
        val back = Json.parse(Json.write(value)) as Map<*, *>
        assertEquals(2L.toDouble(), (back["schema"] as Number).toDouble(), 0.0)
        assertEquals("مدل متن", back["name"])
        assertEquals(0.125, (back["ratio"] as Number).toDouble(), 1e-9)
        assertEquals(true, back["ok"])
        assertNull(back["none"])
        assertEquals(3, (back["list"] as List<*>).size)
        assertEquals("b\"c", (back["nested"] as Map<*, *>)["a"])
    }

    @Test
    fun `persian text is written unescaped and read back intact`() {
        val text = "اصفهان، فولاد؛ ۱۴۰۵/۰۷/۱۴ — «آزمون»"
        val json = Json.write(Json.obj("t" to text))
        assertTrue(json.contains("اصفهان"))
        assertEquals(text, (Json.parse(json) as Map<*, *>)["t"])
    }

    @Test
    fun `escapes are honoured in both directions`() {
        val s = "line1\nline2\ttab\\slash"
        val back = Json.parse(Json.write(Json.obj("s" to s))) as Map<*, *>
        assertEquals(s, back["s"])
        assertEquals("é", (Json.parse("""{"s":"\u00e9"}""") as Map<*, *>)["s"])
    }

    @Test
    fun `accessors are total and never throw`() {
        val o = Json.parseObjectOrEmpty("""{"a":"x","b":3,"c":true,"d":[1],"e":{"f":1}}""")
        assertEquals("x", o.str("a"))
        assertEquals(3, o.int("b"))
        assertEquals(true, o.bool("c"))
        assertEquals(1, o.list("d").size)
        assertEquals(1, o.obj("e").int("f"))
        // absent keys and wrong types are simply absent
        assertNull(o.str("zzz"))
        assertNull(o.int("a"))
        assertEquals(0, o.list("a").size)
        assertEquals(0, Json.parseObjectOrEmpty("nonsense").size)
    }

    @Test
    fun `malformed input is an error, not silently empty`() {
        var threw = false
        try {
            Json.parse("""{"a":1""")
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }
}
