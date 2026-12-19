package ir.atieh.formocr.pipeline

import kotlin.math.*

/** RGB Sobel energy, directional nonmaximum suppression, then connected hysteresis. */
internal object ColorEdges {
    fun detect(argb: IntArray, w: Int, h: Int, low: Double = 60.0, high: Double = 140.0): Gray {
        require(argb.size == w*h && low > 0 && high >= low)
        val magnitude=DoubleArray(w*h); val direction=IntArray(w*h)
        fun channel(x: Int,y: Int,shift: Int) = (argb[y*w+x] shr shift) and 255
        for(y in 1 until h-1) for(x in 1 until w-1) {
            var energy=0.0; var strongest=-1.0; var angle=0.0
            for(shift in intArrayOf(16,8,0)) {
                val gx = -channel(x-1,y-1,shift)+channel(x+1,y-1,shift)-2*channel(x-1,y,shift)+2*channel(x+1,y,shift)-channel(x-1,y+1,shift)+channel(x+1,y+1,shift)
                val gy = -channel(x-1,y-1,shift)-2*channel(x,y-1,shift)-channel(x+1,y-1,shift)+channel(x-1,y+1,shift)+2*channel(x,y+1,shift)+channel(x+1,y+1,shift)
                val e=gx.toDouble()*gx+gy.toDouble()*gy
                energy+=e
                if(e>strongest) { strongest=e; angle=atan2(gy.toDouble(),gx.toDouble())*180/PI }
            }
            val a=(angle+180)%180
            direction[y*w+x]=when { a<22.5 || a>=157.5 -> 1; a<67.5 -> w+1; a<112.5 -> w; else -> w-1 }
            magnitude[y*w+x]=sqrt(energy)
        }
        val weak=BooleanArray(w*h); val out=Gray.of(w,h,0); val queue=IntArray(w*h); var head=0; var tail=0
        for(y in 1 until h-1) for(x in 1 until w-1) {
            val i=y*w+x; val m=magnitude[i]; val d=direction[i]
            if(m<low || m<magnitude[i-d] || m<magnitude[i+d]) continue
            weak[i]=true
            if(m>=high) { out.data[i]=255.toByte(); queue[tail++]=i }
        }
        while(head<tail) {
            val i=queue[head++]; val x=i%w; val y=i/w
            for(dy in -1..1) for(dx in -1..1) {
                val nx=x+dx; val ny=y+dy
                if(nx !in 1 until w-1 || ny !in 1 until h-1) continue
                val j=ny*w+nx
                if(weak[j] && out.data[j].toInt()==0) { out.data[j]=255.toByte(); queue[tail++]=j }
            }
        }
        return out
    }
}
