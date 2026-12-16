package ir.atieh.formocr.pipeline
fun main(args:Array<String>) {
 val xs=intArrayOf(44,145,303,480,679,838,937,1036,1375,1634,1853,1935)
 val ys=intArrayOf(368,429,489,550,611,671,731,791,852,911,971,1031,1091,1150,1211,1271,1331,1390,1450,1510,1569,1629,1688,1748,1808,1867,1927,1987,2046,2106,2166,2226,2286,2346,2407,2466,2525,2585,2644)
 val output=args[0]
 for(path in args.drop(1)) {
 val im=javax.imageio.ImageIO.read(java.io.File(path));val g=Gray.of(im.width,im.height)
 for(y in 0 until g.h) for(x in 0 until g.w) g[x,y]=im.raster.getSample(x,y,0)
 val name=java.io.File(path).nameWithoutExtension
 var count=0
 for(row in 0 until 38) {
  val cell=ImageOps.crop(g,xs[9],ys[row]+2,xs[10],ys[row+1]-2)
  val outline=DateSkeleton.outline(cell)
  if(outline!=null) count++
 }
 println("DATE_OUTLINE|$name|$count/38")
 for(trim in intArrayOf(0,2)) for(row in 0 until 38) for(col in 0 until 7) {
 val cell=ImageOps.crop(g,xs[col]+trim,ys[row]+2,xs[col+1]-trim,ys[row+1]-2)
 val stem="$output/$name-$trim-${row+1}-$col"
 java.io.File(stem+".zero").writeText(CellPreparer.isolatedNumericZero(cell).toString())
 val input=CellPreparer.toModelInput(cell)
 java.io.File(stem+".ink").writeText(CellPreparer.hasMeaningfulInk(cell,allowNumericZeroMarks=true).toString())
 if(input!=null) java.io.DataOutputStream(java.io.FileOutputStream(stem+".f32")).use { f -> input.forEach { f.writeFloat(it) } }
 }
 }
}
