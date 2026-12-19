package ir.atieh.formocr.ui

import org.junit.Assert.*
import org.junit.Test

class CameraQualityTest {
    @Test fun defaultIsHighAndAllStoredChoicesRoundTrip() {
        assertEquals(CameraQuality.HIGH,CameraQuality.from(null))
        assertEquals(CameraQuality.HIGH,CameraQuality.from("unknown"))
        CameraQuality.entries.forEach { assertEquals(it,CameraQuality.from(it.name)) }
        assertEquals(3840,CameraQuality.HIGH.width)
        assertEquals(1920,CameraQuality.NORMAL.width)
        assertEquals(1280,CameraQuality.LOW.width)
    }
}
