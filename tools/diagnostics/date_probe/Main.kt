package ir.atieh.formocr.pipeline
fun main(args:Array<String>) {
 val rec=DigitRecognizer();val tess=TextEngine()
 for(path in args) {
 val im=javax.imageio.ImageIO.read(java.io.File(path));val g=Gray.of(im.width,im.height)
 for(y in 0 until g.h) for(x in 0 until g.w) g[x,y]=im.raster.getSample(x,y,0)
 val grid=FormGridDetector().detect(g) ?: continue
 val dateCol=grid.columns.indexOfFirst { it.kind==ColumnKind.DATE };if(dateCol<0) continue
 val xs=grid.columnBounds;val ys=grid.rowTops
 println("GRID|${java.io.File(path).name}|${xs.joinToString()}|${ys.joinToString()}")
 for(row in 0 until grid.rows) {
 val cell=ImageOps.crop(g,xs[dateCol],ys[row]+2,xs[dateCol+1],ys[row+1]-2)
 val out=DateSkeleton.decode(cell,rec,tess)
 val fallback=if(out==null) WholeCellDateFallback.read(cell) { crop -> CellPreparer.toModelInput(crop)?.let { rec.recognize(it)?.text } } else null
 println("DATE|${java.io.File(path).name}|${row+1}|${out?.canonical ?: fallback?.canonical ?: ""}|${out?.trace ?: "fallback ${fallback?.attempts}"}|${DateSkeleton.diagnose(cell)}")
 }
 }
 Bridge.writer.close();Bridge.process.waitFor()
}
