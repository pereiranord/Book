package com.pereiranord.book

import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.pereiranord.book.core.crypto.Argon2Hasher
import com.pereiranord.book.core.crypto.KdfParams
import com.pereiranord.book.core.crypto.Rand
import com.pereiranord.book.core.docs.DocBlock
import com.pereiranord.book.core.docs.DocxParser
import com.pereiranord.book.core.docs.PdfDoc
import com.pereiranord.book.core.docs.XlsxParser
import com.pereiranord.book.core.vault.Vault
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Testes que rodam DENTRO do Android (parser XML do sistema, PdfRenderer, memfd, Argon2 nativo, Tink no ART). */
@RunWith(AndroidJUnit4::class)
class OnDeviceTests {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z -> entries.forEach { (n, c) -> z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() } }
        return bos.toByteArray()
    }

    private val w = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\""

    @Test fun docxOnAndroidSax() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?><w:document $w><w:body>
            <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Contrato</w:t></w:r></w:p>
            <w:p><w:r><w:rPr><w:b/></w:rPr><w:t>Cláusula</w:t></w:r><w:r><w:t xml:space="preserve"> um</w:t></w:r></w:p>
            <w:tbl><w:tr><w:tc><w:p><w:r><w:t>A</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>B</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
            </w:body></w:document>"""
        val blocks = DocxParser.parse(ByteArrayInputStream(zip("word/document.xml" to xml)))
        assertEquals(1, (blocks[0] as DocBlock.Para).heading)
        val p = blocks[1] as DocBlock.Para
        assertEquals("Cláusula um", p.text)
        assertTrue(p.runs[0].bold)
        assertEquals(listOf(listOf("A", "B")), (blocks[2] as DocBlock.Table).rows)
    }

    @Test fun docxXxeOnAndroid() {
        val xml = """<?xml version="1.0"?><!DOCTYPE d [<!ENTITY x SYSTEM "file:///proc/version">]>
            <w:document $w><w:body><w:p><w:r><w:t>&x;</w:t></w:r></w:p></w:body></w:document>"""
        val r = runCatching { DocxParser.parse(ByteArrayInputStream(zip("word/document.xml" to xml))) }
        r.getOrNull()?.forEach { assertFalse((it as? DocBlock.Para)?.text.orEmpty().contains("Linux")) }
    }

    @Test fun xlsxOnAndroidSax() {
        val sheets = XlsxParser.parse(ByteArrayInputStream(zip(
            "xl/workbook.xml" to """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Contas" sheetId="1" r:id="rId1"/></sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="x" Target="worksheets/sheet1.xml"/></Relationships>""",
            "xl/sharedStrings.xml" to """<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><si><t>Luz</t></si></sst>""",
            "xl/worksheets/sheet1.xml" to """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData><row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1"><v>187.4</v></c></row></sheetData></worksheet>""",
        )))
        assertEquals("Contas", sheets[0].name)
        assertEquals(listOf("Luz", "187.4"), sheets[0].rows[0])
    }

    private fun samplePdf(): ByteArray {
        val doc = PdfDocument()
        repeat(2) { i ->
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, i + 1).create())
            page.canvas.drawText("Página ${i + 1}", 80f, 120f, Paint().apply { color = Color.BLACK; textSize = 40f })
            page.canvas.drawRect(80f, 200f, 400f, 400f, Paint().apply { color = Color.BLUE })
            doc.finishPage(page)
        }
        return ByteArrayOutputStream().use { doc.writeTo(it); doc.close(); it.toByteArray() }
    }

    @Test fun pdfFromVaultRendersWithoutPlainFile() = runBlocking {
        val dir = File(ctx.cacheDir, "t-" + Rand.hex(4))
        val vault = Vault("t", dir, Rand.bytes(32)).apply { load() }
        val pdf = samplePdf()
        vault.openBlobWriter("p1").use { it.write(pdf) }
        vault.commitBlob("p1")
        val doc = PdfDoc.open(ctx, vault, "p1")
        try {
            assertEquals(2, doc.pageCount)
            val bmp = doc.render(0, 600)
            assertNotNull(bmp)
            var nonWhite = 0
            for (x in 0 until bmp!!.width step 7) for (y in 0 until bmp.height step 7) if (bmp.getPixel(x, y) != Color.WHITE) nonWhite++
            assertTrue("página renderizada em branco", nonWhite > 50)
            // Nenhum PDF em claro deixado no cache
            assertTrue(File(ctx.cacheDir, "doc").listFiles().isNullOrEmpty())
        } finally {
            doc.close(); vault.close(); dir.deleteRecursively()
        }
    }

    @Test fun streamCryptoOnArt() {
        val dir = File(ctx.cacheDir, "s-" + Rand.hex(4))
        val vault = Vault("s", dir, Rand.bytes(32)).apply { load() }
        val data = Rand.bytes(700_000)
        vault.openBlobWriter("x").use { it.write(data) }
        vault.commitBlob("x")
        assertArrayEquals(data, vault.openBlobStream("x").readBytes())
        vault.close(); dir.deleteRecursively()
    }

    @Test fun argon2NativeWorks() {
        val h = Argon2Hasher()
        val a = h.derive("pin:482915".toByteArray(), ByteArray(16) { 1 }, KdfParams(t = 2, m = 16384, p = 1))
        val b = h.derive("pin:482915".toByteArray(), ByteArray(16) { 1 }, KdfParams(t = 2, m = 16384, p = 1))
        val c = h.derive("pin:482916".toByteArray(), ByteArray(16) { 1 }, KdfParams(t = 2, m = 16384, p = 1))
        assertEquals(32, a.size); assertArrayEquals(a, b); assertFalse(a.contentEquals(c))
    }
}
