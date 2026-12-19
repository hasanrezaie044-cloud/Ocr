package ir.atieh.formocr.ui

import org.junit.Assert.*
import org.junit.Test

class EngineFrameFooterPolicyTest {
    @Test fun zeroOrConsumedInsetsStillReserveSpaceBelowActions() {
        assertEquals(80f,EngineFrameFooterPolicy.extraBottomDp(0f),.001f)
    }
    @Test fun threeButtonAndGestureInsetsTopUpRatherThanDoubleReserve() {
        for (reported in listOf(0f,16f,24f,48f,64f,80f,96f)) {
            val extra=EngineFrameFooterPolicy.extraBottomDp(reported)
            assertTrue(extra>=0f)
            assertEquals(maxOf(80f,reported),reported+extra,.001f)
        }
    }
    @Test fun invalidInsetsUseConservativeFallback() {
        for (reported in listOf(-1f,Float.NaN,Float.POSITIVE_INFINITY)) {
            assertEquals(80f,EngineFrameFooterPolicy.extraBottomDp(reported),.001f)
        }
    }
}
