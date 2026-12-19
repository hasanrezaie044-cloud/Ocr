package ir.atieh.formocr.pipeline

/**
 * Runs each OCR engine once, on a picture this file generates, and reports what
 * came back.
 *
 * Why this exists: the diagnostics screen could previously report "model files
 * present" and "engine ready" while the engine was in fact unable to run.  The
 * user's own screenshot showed exactly that -- the digit model size and the
 * traineddata size both ticked green while every date and every place name on
 * the form came back empty, because `libtesseract.so` had not loaded.  A file
 * being on disk says nothing about whether the code that reads it works.
 *
 * So this does not inspect files.  It renders a known glyph into a buffer and
 * asks the engine to read it back.  A green line here means recognition really
 * ran on this device, in this process, with the libraries actually loaded.
 */
object SelfTest {

    data class Line(val name: String, val ok: Boolean, val detail: String)

    /**
     * @param engine a freshly constructed engine (which installs the traineddata)
     */
    fun run(engine: OcrEngine): List<Line> {
        val lines = ArrayList<Line>()

        // ---- digit network ------------------------------------------------
        //
        // The CRNN was trained on cells from this form, so a synthetic glyph is
        // not in distribution.  That is deliberate: the question here is
        // "does the graph load and produce output", not "is it accurate", and
        // asserting an exact answer would turn a diagnostic into a brittle test.
        lines.add(
            try {
                val r = engine.selfTestDigit()
                if (r == null) {
                    Line("شبکهٔ ارقام", false, "مدل بارگذاری نشده یا خروجی نداشت")
                } else {
                    Line("شبکهٔ ارقام", true, "خواند «$r» از تصویر آزمایشی")
                }
            } catch (t: Throwable) {
                Line("شبکهٔ ارقام", false, "${t.javaClass.simpleName}: ${t.message ?: ""}")
            }
        )

        // ---- Persian text -------------------------------------------------
        lines.add(
            try {
                val r = engine.selfTestText()
                when {
                    r == null -> Line("موتور متن فارسی", false, "موتور ساخته نشد")
                    r.isBlank() -> Line(
                        "موتور متن فارسی", false,
                        "اجرا شد ولی هیچ متنی نشناخت (ممکن است تصویر آزمایشی خوانا نباشد)"
                    )
                    else -> Line("موتور متن فارسی", true, "شناخت «$r»")
                }
            } catch (t: Throwable) {
                // UnsatisfiedLinkError lands here when the native library is
                // missing, which is the exact failure this test exists to catch.
                Line("موتور متن فارسی", false, "${t.javaClass.simpleName}: ${t.message ?: ""}")
            }
        )
        return lines
    }
}
