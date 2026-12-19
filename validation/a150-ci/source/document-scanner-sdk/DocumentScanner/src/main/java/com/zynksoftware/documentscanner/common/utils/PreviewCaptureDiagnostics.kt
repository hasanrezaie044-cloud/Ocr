package com.zynksoftware.documentscanner.common.utils

/** Diagnostics only: does not alter detector acceptance, camera binding or auto-shutter timing. */
object PreviewCaptureDiagnostics {
    data class Sample(val points:List<Pair<Float,Float>>,val width:Int,val height:Int,val rotation:Int,val timeMs:Long)
    @Volatile private var latest:Sample?=null
    @Volatile private var captured:Sample?=null
    fun record(sample:Sample) { latest=sample }
    fun freeze(nowMs:Long) { captured=latest?.takeIf { nowMs-it.timeMs in 0..2000 }; latest=null }
    @Synchronized fun consume():Sample? { val result=captured; captured=null; return result }
    fun guidance(share:Double,ratio:Double):String = when {
        share>.90 -> "برگه خیلی نزدیک است — دورتر بگیرید"
        share<.55 -> "برگه کوچک است — نزدیک‌تر بگیرید"
        minOf(ratio,1/ratio) !in .55.. .90 -> "پس‌زمینه روشن است — کاغذ را روی سطح تیره قرار دهید"
        else -> "آماده است — عکس بگیرید"
    }
}
