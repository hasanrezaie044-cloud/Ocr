package ir.atieh.formocr.pipeline

import kotlin.math.*

/** Capture-only geometry. Gallery/manual quad policies are intentionally unchanged. */
internal object CaptureQuadValidation {
    data class Validation(val accepted: Boolean, val ratio: Double, val edgeBalance: Double,
                          val anglesOk: Boolean, val reason: String) {
        fun logLine() = "Corner validation: ratio=%.2f, edge_balance=%.2f, angle_ok=%s, %s (%s)".format(
            java.util.Locale.US,ratio,edgeBalance,if(anglesOk) "yes" else "no",if(accepted) "accepted" else "rejected",reason)
    }
    fun ordered(points: List<Pair<Double,Double>>): DocumentDetector.Quad? {
        if(points.size!=4 || points.any { !it.first.isFinite() || !it.second.isFinite() } || points.distinct().size!=4) return null
        val cx=points.sumOf { it.first }/4; val cy=points.sumOf { it.second }/4
        val ring=points.sortedBy { atan2(it.second-cy,it.first-cx) }
        val start=ring.indices.minByOrNull { ring[it].first+ring[it].second }!!
        return DocumentDetector.Quad(FloatArray(4) { ring[(start+it)%4].first.toFloat() },
            FloatArray(4) { ring[(start+it)%4].second.toFloat() })
    }
    fun lengths(q: DocumentDetector.Quad): DoubleArray {
        fun d(a:Int,b:Int)=hypot((q.x[a]-q.x[b]).toDouble(),(q.y[a]-q.y[b]).toDouble())
        return doubleArrayOf(d(0,1),d(2,3),d(0,3),d(1,2))
    }
    fun ratio(q: DocumentDetector.Quad): Double { val d=lengths(q); return (d[0]+d[1])/(d[2]+d[3]) }
    fun area(q: DocumentDetector.Quad): Double = abs((0..3).sumOf { i ->
        val j=(i+1)%4; q.x[i].toDouble()*q.y[j]-q.x[j].toDouble()*q.y[i] })/2
    fun validate(q: DocumentDetector.Quad, width:Int, height:Int, ml:Boolean=false): Validation {
        if(q.x.size!=4 || q.y.size!=4 || q.x.any { !it.isFinite() } || q.y.any { !it.isFinite() })
            return Validation(false,0.0,0.0,false,"nonfinite/invalid coordinates")
        val d=lengths(q); val ratio=ratio(q)
        val balance=maxOf(d[0]/d[1],d[1]/d[0],d[2]/d[3],d[3]/d[2])
        val angles=(0..3).all { i ->
            val a=(i+3)%4; val b=(i+1)%4
            val ux=(q.x[a]-q.x[i]).toDouble(); val uy=(q.y[a]-q.y[i]).toDouble()
            val vx=(q.x[b]-q.x[i]).toDouble(); val vy=(q.y[b]-q.y[i]).toDouble()
            val denom=hypot(ux,uy)*hypot(vx,vy)
            denom>0 && acos(((ux*vx+uy*vy)/denom).coerceIn(-1.0,1.0))*180/PI in 70.0..110.0
        }
        val ratioOk=if(ml) ratio in .62.. .80 || ratio in 1.25..1.60 else ratio in .55.. .85 || ratio in 1.15..1.80
        val inside=(0..3).all { q.x[it]>=0 && q.y[it]>=0 && q.x[it]<width && q.y[it]<height }
        val convex=ImageOps.isConvexQuad(q.x,q.y)
        val share=area(q)/(width.toDouble()*height)
        val reason=when {
            !inside -> "out of image"; !convex -> "nonconvex"; share !in .08.. .98 -> "area/frame"
            !ratioOk -> "aspect"; !balance.isFinite() || balance>1.25 -> "opposite edges"; !angles -> "angles"; else -> "ok"
        }
        return Validation(reason=="ok",ratio,balance,angles,reason)
    }
}

internal object CaptureGuidance {
    fun message(paperShare: Double, ratio: Double?): String = when {
        paperShare>.90 -> "برگه خیلی نزدیک است — دورتر بگیرید"
        paperShare<.55 -> "برگه کوچک است — نزدیک‌تر بگیرید"
        ratio!=null && (!ratio.isFinite() || minOf(ratio,1/ratio) !in .55.. .90) -> "پس‌زمینه روشن است — کاغذ را روی سطح تیره قرار دهید"
        else -> "آماده است — عکس بگیرید"
    }
}
