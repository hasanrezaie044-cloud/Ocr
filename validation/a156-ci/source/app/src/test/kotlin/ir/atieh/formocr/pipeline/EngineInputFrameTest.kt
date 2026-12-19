package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class EngineInputFrameTest {
    @Test fun `manual frame stays within source and never enlarges`() {
        for (zoom in listOf(1f,2f,4f)) for (x in listOf(-1f,.5f,2f)) {
            val frame=EngineInputFrame.manual(1994,2877,2200,3100,zoom,x,1f)!!
            assertTrue(frame.validFor(Gray.of(1994,2877)))
            assertTrue(frame.outputWidth <= frame.right-frame.left)
            assertTrue(frame.outputHeight <= frame.bottom-frame.top)
        }
    }
    @Test fun `invalid and nonfinite requests are rejected`() {
        assertNull(EngineInputFrame.manual(1000,1500,0,2000,1f,.5f,.5f))
        assertNull(EngineInputFrame.manual(1000,1500,1000,2000,Float.NaN,.5f,.5f))
        assertNull(EngineInputFrame.manual(1000,1500,1000,2000,1f,Float.POSITIVE_INFINITY,.5f))
        assertNull(EngineInputFrame.manual(1000,1500,3200,3200,1f,.5f,.5f))
    }
    @Test fun `changed source size is not silently rescaled`() {
        val frame=EngineInputFrame.manual(1000,1500,1000,1500,1f,.5f,.5f)!!
        assertFalse(frame.validFor(Gray.of(900,1400)))
    }
    @Test fun `render uses selected pixels without altering input`() {
        val page=Gray.of(800,1200)
        for (y in 0 until page.h) for (x in 0 until page.w) page[x,y]=(x+y)%256
        val original=page.data.copyOf()
        val plan=EngineInputFrame.manual(800,1200,800,1200,1f,.5f,.5f)!!
        val result=plan.render(page)
        assertArrayEquals(original,result.data)
        assertArrayEquals(original,page.data)
    }
}
