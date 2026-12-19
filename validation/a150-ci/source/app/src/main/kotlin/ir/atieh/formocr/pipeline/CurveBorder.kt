package ir.atieh.formocr.pipeline

import kotlin.math.*

/** Evidence-based bowed-boundary approximation, not lens calibration or full interior/book dewarping. */
internal object CurveBorder {
    data class P(val x:Double,val y:Double) {
        operator fun plus(p:P)=P(x+p.x,y+p.y)
        operator fun minus(p:P)=P(x-p.x,y-p.y)
        operator fun times(s:Double)=P(x*s,y*s)
    }
    data class Boundary(val corners:List<P>,val midpoints:List<P>,val deviation:Double) { val curved get()=deviation>.03 }
    private fun distance(a:P,b:P)=hypot(a.x-b.x,a.y-b.y)
    private fun line(a:P,b:P,t:Double)=a*(1-t)+b*t

    /** Five actual boundary samples per side. Require coherent bow, not one spurious midpoint. */
    fun fromSamples(corners:List<P>,samples:List<List<P>>):Boundary {
        require(corners.size==4 && samples.size==4 && samples.all { it.size==5 })
        var deviation=0.0
        val mids=(0..3).map { side ->
            val a=corners[side]; val b=corners[(side+1)%4]; val length=distance(a,b)
            val straight=line(a,b,.5); val delta=samples[side][2]-straight
            val dev=distance(samples[side][2],straight)/length.coerceAtLeast(1.0)
            val coherent=length>0 && (1..3).all { j ->
                val t=j/4.0
                distance(samples[side][j],line(a,b,t)+delta*(4*t*(1-t))) < length*.012
            }
            if(coherent && dev>.03 && dev<.07) { deviation=max(deviation,dev); samples[side][2] } else straight
        }
        return Boundary(corners,mids,deviation)
    }

    fun detect(gray:Gray,q:DocumentDetector.Quad):Boundary {
        val corners=(0..3).map { P(q.x[it].toDouble(),q.y[it].toDouble()) }
        fun pixel(p:P):Int? {
            val x=p.x.roundToInt(); val y=p.y.roundToInt()
            return if(x in 0 until gray.w && y in 0 until gray.h) gray[x,y] else null
        }
        val samples=(0..3).map { side ->
            val a=corners[side]; val b=corners[(side+1)%4]; val len=distance(a,b)
            val inward=P(-(b.y-a.y)/len,(b.x-a.x)/len)
            (0..4).map { j ->
                val center=line(a,b,j/4.0)
                if(j==0 || j==4) center else {
                    // Search real image gradients, never infer curvature from straight interpolation.
                    val radius=(len*.065).roundToInt().coerceAtMost(160)
                    val step=max(1,(len/720).roundToInt())
                    var best=center; var score=12.0
                    for(offset in -radius..radius step step) {
                        val p=center+inward*offset.toDouble()
                        val inner=pixel(p+inward*(step*2.0)) ?: continue
                        val outer=pixel(p-inward*(step*2.0)) ?: continue
                        val contrast=inner-outer-abs(offset)*.08
                        if(contrast>score) { score=contrast; best=p }
                    }
                    best
                }
            }
        }
        return fromSamples(corners,samples)
    }

    /** Coons patch using quadratic boundary curves: exactly four corners plus four midpoints. */
    fun map(b:Boundary,u:Double,v:Double):P {
        val c=b.corners
        fun curve(side:Int,t:Double):P {
            val a=c[side]; val z=c[(side+1)%4]
            return line(a,z,t)+(b.midpoints[side]-line(a,z,.5))*(4*t*(1-t))
        }
        val bilinear=c[0]*((1-u)*(1-v))+c[1]*(u*(1-v))+c[2]*(u*v)+c[3]*((1-u)*v)
        return curve(0,u)*(1-v)+curve(2,1-u)*v+curve(3,1-v)*(1-u)+curve(1,v)*u-bilinear
    }
    fun rectify(gray:Gray,b:Boundary,w:Int,h:Int):Gray? {
        if(!b.curved) return null
        // Reject any folded patch before allocating or changing image data.
        for(y in 0..10) for(x in 0..10) {
            val u=x/10.0; val v=y/10.0; val p=map(b,u,v)
            val dx=map(b,u+.001,v)-p; val dy=map(b,u,v+.001)-p
            if(!p.x.isFinite() || !p.y.isFinite() || dx.x*dy.y-dx.y*dy.x<=0) return null
        }
        val out=Gray.of(w,h)
        val c=b.corners
        val delta=(0..3).map { side -> b.midpoints[side]-line(c[side],c[(side+1)%4],.5) }
        val us=DoubleArray(w) { it.toDouble()/(w-1) }
        val bends=DoubleArray(w) { 4*us[it]*(1-us[it]) }
        // Allocation-free inner loop: millions of temporary P objects would stall a phone's GC.
        for(y in 0 until h) {
            val v=y.toDouble()/(h-1); val bendV=4*v*(1-v)
            for(x in 0 until w) {
                val u=us[x]; val uv=u*v
                val px=c[0].x+u*(c[1].x-c[0].x)+v*(c[3].x-c[0].x)+uv*(c[2].x-c[1].x-c[3].x+c[0].x)+
                    bends[x]*((1-v)*delta[0].x+v*delta[2].x)+bendV*((1-u)*delta[3].x+u*delta[1].x)
                val py=c[0].y+u*(c[1].y-c[0].y)+v*(c[3].y-c[0].y)+uv*(c[2].y-c[1].y-c[3].y+c[0].y)+
                    bends[x]*((1-v)*delta[0].y+v*delta[2].y)+bendV*((1-u)*delta[3].y+u*delta[1].y)
                if(px<0 || py<0 || px>=gray.w-1 || py>=gray.h-1) continue
                val ix=px.toInt(); val iy=py.toInt(); val fx=px-ix; val fy=py-iy
                out[x,y]=((gray[ix,iy]*(1-fx)+gray[ix+1,iy]*fx)*(1-fy)+
                    (gray[ix,iy+1]*(1-fx)+gray[ix+1,iy+1]*fx)*fy).roundToInt()
            }
        }
        return out
    }
}
