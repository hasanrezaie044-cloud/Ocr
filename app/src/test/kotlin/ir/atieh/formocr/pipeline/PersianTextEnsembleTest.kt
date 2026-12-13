package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class PersianTextEnsembleTest {
    @Test fun lowConfidencePaddleDoesNotSuppressTesseract() {
        val d = PersianTextEnsemble.choose(LineReader.Scored("باك", .31f), LineReader.Scored("اصفهان", .91f))
        assertEquals("اصفهان", d.text)
        assertTrue(d.review)
        assertTrue(d.note.contains("باك"))
    }
    @Test fun agreementUsesPersianNormalization() {
        val d = PersianTextEnsemble.choose(LineReader.Scored("باك", .4f), LineReader.Scored("باک", .8f))
        assertFalse(d.review)
        assertNotNull(d.text)
    }
    @Test fun weakCandidateRemainsVisibleButUncertain() {
        val d = PersianTextEnsemble.choose(LineReader.Scored("باك", .2f), null)
        assertEquals("باك", d.text)
        assertTrue(d.review)
    }
    @Test fun emptyReadersDoNotInventWords() {
        assertNull(PersianTextEnsemble.choose(null, null).text)
    }
}
