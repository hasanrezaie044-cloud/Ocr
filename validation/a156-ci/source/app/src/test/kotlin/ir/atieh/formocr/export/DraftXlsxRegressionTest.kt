package ir.atieh.formocr.export

import ir.atieh.formocr.data.Cell
import ir.atieh.formocr.data.Record
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class DraftXlsxRegressionTest {
    private fun sheet(date:Cell):org.w3c.dom.Document {
        val row=Cell(recordId=1,rowIndex=1,columnKey="rownum",rawText="99",normalizedText="99",confidence=.99f,uncertain=false)
        val out=ByteArrayOutputStream()
        Exporter.writeXlsx(Record(id=1,capturedAt=0,rowCount=1),listOf(row,date),out)
        val xml=ZipInputStream(out.toByteArray().inputStream()).use { zip ->
            var found:ByteArray?=null
            while(true) {
                val entry=zip.nextEntry ?: break
                if(entry.name=="xl/worksheets/sheet1.xml") found=zip.readBytes()
                zip.closeEntry()
            }
            requireNotNull(found)
        }
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.inputStream())
    }
    private fun value(doc:org.w3c.dom.Document,ref:String):String {
        val cells=doc.getElementsByTagName("c")
        for(i in 0 until cells.length) {
            val cell=cells.item(i) as org.w3c.dom.Element
            if(cell.getAttribute("r")==ref) return cell.getElementsByTagName("t").item(0)?.textContent ?: ""
        }
        error("missing XLSX cell $ref")
    }
    private fun date()=Cell(recordId=1,rowIndex=1,columnKey="date",rawText="1405/08/02",normalizedText="1405/08/02",confidence=.99f,uncertain=false)
    @Test fun draftWorkbookRetainsValueButLabelsDraftAndUsesPhysicalRowIndex() {
        val doc=sheet(date())
        assertEquals("1",value(doc,"A2"))
        assertEquals("1405/08/02",value(doc,"B2"))
        assertTrue(value(doc,"A1").contains("DRAFT_NOT_ACCEPTED"))
        assertEquals("نیاز به بازبینی",value(doc,"C2"))
    }
    @Test fun explicitEmptyCorrectionStaysEmptyInsteadOfFallingBackToOCR() {
        val doc=sheet(date().copy(correctedText=""))
        assertEquals("",value(doc,"B2"))
        assertTrue(value(doc,"A1").contains("DRAFT_NOT_ACCEPTED"))
        assertEquals("نیاز به بازبینی",value(doc,"C2"))
    }
}
