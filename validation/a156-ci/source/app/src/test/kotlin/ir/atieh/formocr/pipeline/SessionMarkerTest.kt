package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SessionMarkerTest {
    @get:Rule val dir = TemporaryFolder()
    @Test fun flagsInterruptedForegroundButNotCleanBackgroundExit() {
        val file = java.io.File(dir.root,"active")
        assertFalse(SessionMarker(file).begin())
        assertTrue(SessionMarker(file).begin())
        SessionMarker(file).end()
        assertFalse(SessionMarker(file).begin())
    }
}
