package ir.atieh.formocr.pipeline
import kotlin.math.*
/** Geometry-only recovery for strict printed-template KM cells.
 * Never emits or infers a digit. Limits look-ahead to 10% of cell width /
 * 18% of row height (max 16px), rejects rules and large/multiple components,
 * and requires the mark to touch the measured right boundary and align with
 * nearby interior number ink. Returns the original boundary on ambiguity.
 * Exposed-cohort host evidence is not a guarantee on unseen captures.
 */
internal object KmCropGuard {
 fun right(page:Gray,x0:Int,x1:Int,top:Int,bot:Int):Int {
  val h=bot-top;val w=x1-x0
  if(h<16 || w<20 || top<0 || bot>page.h || x0<0 || x1>=page.w) return x1
  val reach=min((h*0.18f).roundToInt(),(w*0.10f).roundToInt()).coerceIn(2,16)
  val end=min(page.w,x1+reach);val local=ImageOps.crop(page,x0,top,end,bot)
  val ink=CellPreparer.stripBorderRules(CellPreparer.inkMap(local),local.w,local.h)
  val peak=ink.maxOrNull() ?: return x1
  val mask=Gray.of(local.w,local.h,0)
  for(y in 0 until local.h) for(x in 0 until local.w) if(ink[y*local.w+x]>=max(18f,peak*0.30f)) mask[x,y]=255
  val regions=Components.labelled(mask,3)
  // Establish the position and height of actual interior number ink, not rules.
  val body=regions.filter { it.maxX<w && it.maxX>w*0.45f && it.maxY-it.minY+1 in max(5,h/8)..(h*0.65f).roundToInt() && it.maxX-it.minX+1>=3 && it.minY>h*0.12f && it.maxY<h*0.88f }
  val anchor=body.maxByOrNull { it.maxX } ?: return x1
  val glyphH=anchor.maxY-anchor.minY+1
  if(w-1-anchor.maxX>max(3,glyphH)) return x1
  val outside=regions.filter { it.maxX>=w && it.maxY>h*0.12f && it.minY<h*0.88f }
  if(outside.size!=1) return x1
  val dot=outside.single();val dw=dot.maxX-dot.minX+1;val dh=dot.maxY-dot.minY+1
  if(dot.maxX>=local.w-1 || dot.minX<anchor.maxX || dot.maxY>=h*0.88f || dot.minY<=h*0.12f) return x1
  if(dw !in 2..max(3,glyphH/2) || dh !in 2..max(3,glyphH/2) || dw>2*dh || dh>2*dw) return x1
  if(dot.minX-anchor.maxX>glyphH || abs((dot.minY+dot.maxY)-(anchor.minY+anchor.maxY))>glyphH) return x1
  if(dot.minX>w) return x1
  return min(end,x0+dot.maxX+3)
 }
}
