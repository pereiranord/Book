package com.pereiranord.book

import com.pereiranord.book.core.docs.CsvParser
import com.pereiranord.book.core.docs.DocBlock
import com.pereiranord.book.core.docs.DocKind
import com.pereiranord.book.core.docs.DocTooLargeException
import com.pereiranord.book.core.docs.DocTypes
import com.pereiranord.book.core.docs.DocxParser
import com.pereiranord.book.core.docs.SafeZip
import com.pereiranord.book.core.docs.TextDecoder
import com.pereiranord.book.core.docs.XlsxParser
import com.pereiranord.book.core.docs.readUpTo
import com.pereiranord.book.core.recorder.Adts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private fun zip(vararg entries: Pair<String, String>): ByteArray {
    val bos = ByteArrayOutputStream()
    ZipOutputStream(bos).use { z ->
        entries.forEach { (n, c) -> z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() }
    }
    return bos.toByteArray()
}

private const val W = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\""

class AdtsTest {
    @Test fun headerFields() {
        val h = Adts.header(frameLength = 371, sampleRate = 44100, channels = 1)
        assertEquals(7, h.size)
        assertEquals(0xFF, h[0].toInt() and 0xFF)
        assertEquals(0xF1, h[1].toInt() and 0xFF)
        // perfil AAC-LC (1), índice de frequência 4 (44,1 kHz)
        assertEquals(1, (h[2].toInt() and 0xC0) shr 6)
        assertEquals(4, (h[2].toInt() and 0x3C) shr 2)
        val len = ((h[3].toInt() and 0x03) shl 11) or ((h[4].toInt() and 0xFF) shl 3) or ((h[5].toInt() and 0xE0) shr 5)
        assertEquals(371 + 7, len)
        val ch = ((h[2].toInt() and 0x01) shl 2) or ((h[3].toInt() and 0xC0) shr 6)
        assertEquals(1, ch)
    }

    @Test fun stereo48k() {
        val h = Adts.header(100, 48000, 2)
        assertEquals(3, (h[2].toInt() and 0x3C) shr 2)
        assertEquals(2, ((h[2].toInt() and 0x01) shl 2) or ((h[3].toInt() and 0xC0) shr 6))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsupportedRate() { Adts.header(10, 12345, 1) }
}

class DocParsersTest {
    @Test fun docTypes() {
        assertEquals(DocKind.PDF, DocTypes.of("application/pdf", "a.pdf"))
        assertEquals(DocKind.CSV, DocTypes.of("text/csv", "a.csv"))
        assertEquals(DocKind.DOCX, DocTypes.of("application/octet-stream", "Contrato.DOCX"))
        assertEquals(DocKind.XLSX, DocTypes.of(null, "contas.xlsx"))
        assertEquals(DocKind.TEXT, DocTypes.of("text/plain", "nota.txt"))
        assertEquals(DocKind.NONE, DocTypes.of("application/zip", "pacote.zip"))
    }

    @Test fun csvWithQuotesAndSemicolon() {
        val (rows, truncated) = CsvParser.parse("nome;valor\n\"Silva; João\";\"10,5\"\n\"diz \"\"oi\"\"\";2\n")
        assertFalse(truncated)
        assertEquals(listOf("nome", "valor"), rows[0])
        assertEquals(listOf("Silva; João", "10,5"), rows[1])
        assertEquals(listOf("diz \"oi\"", "2"), rows[2])
    }

    @Test fun csvLimit() {
        val text = (1..50).joinToString("\n") { "$it,x" }
        val (rows, truncated) = CsvParser.parse(text, maxRows = 10)
        assertEquals(10, rows.size)
        assertTrue(truncated)
    }

    @Test fun textEncodings() {
        assertEquals("ação", TextDecoder.decode("ação".toByteArray(Charsets.UTF_8)))
        assertEquals("ação", TextDecoder.decode(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "ação".toByteArray()))
        assertEquals("ação", TextDecoder.decode("ação".toByteArray(charset("windows-1252"))))
        assertEquals("oi", TextDecoder.decode(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "oi".toByteArray(Charsets.UTF_16LE)))
    }

    @Test fun readUpToTruncates() {
        val (b, t) = ByteArrayInputStream(ByteArray(1000)).readUpTo(100)
        assertEquals(100, b.size); assertTrue(t)
    }

    @Test fun docxParagraphsHeadingsListsAndTables() {
        val xml = """<?xml version="1.0"?><w:document $W><w:body>
            <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Título</w:t></w:r></w:p>
            <w:p><w:r><w:rPr><w:b/></w:rPr><w:t>Negrito</w:t></w:r><w:r><w:t xml:space="preserve"> normal</w:t></w:r></w:p>
            <w:p><w:pPr><w:numPr><w:ilvl w:val="0"/></w:numPr></w:pPr><w:r><w:t>Item</w:t></w:r></w:p>
            <w:tbl><w:tr><w:tc><w:p><w:r><w:t>A1</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>B1</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
            </w:body></w:document>"""
        val blocks = DocxParser.parse(ByteArrayInputStream(zip("word/document.xml" to xml)))
        val p0 = blocks[0] as DocBlock.Para
        assertEquals(1, p0.heading); assertEquals("Título", p0.text)
        val p1 = blocks[1] as DocBlock.Para
        assertTrue(p1.runs[0].bold); assertEquals("Negrito normal", p1.text); assertFalse(p1.runs[1].bold)
        assertTrue((blocks[2] as DocBlock.Para).bullet)
        assertEquals(listOf(listOf("A1", "B1")), (blocks[3] as DocBlock.Table).rows)
    }

    @Test fun docxDoesNotExpandExternalEntities() {
        val xml = """<?xml version="1.0"?><!DOCTYPE d [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
            <w:document $W><w:body><w:p><w:r><w:t>&xxe;</w:t></w:r></w:p></w:body></w:document>"""
        val result = runCatching { DocxParser.parse(ByteArrayInputStream(zip("word/document.xml" to xml))) }
        // Ou recusa o documento (DOCTYPE proibido) ou não expande a entidade: nunca lê o arquivo do sistema.
        result.getOrNull()?.forEach { b -> assertFalse((b as? DocBlock.Para)?.text.orEmpty().contains("root:")) }
    }

    @Test fun xlsxSharedStringsAndSheets() {
        val files = arrayOf(
            "xl/workbook.xml" to """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Contas" sheetId="1" r:id="rId1"/></sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="x" Target="worksheets/sheet1.xml"/></Relationships>""",
            "xl/sharedStrings.xml" to """<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><si><t>Item</t></si><si><r><t>Va</t></r><r><t>lor</t></r></si></sst>""",
            "xl/worksheets/sheet1.xml" to """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
                <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c></row>
                <row r="2"><c r="A2" t="inlineStr"><is><t>Luz</t></is></c><c r="C2"><v>120.5</v></c></row>
                </sheetData></worksheet>""",
        )
        val sheets = XlsxParser.parse(ByteArrayInputStream(zip(*files)))
        assertEquals("Contas", sheets[0].name)
        assertEquals(listOf("Item", "Valor", ""), sheets[0].rows[0])
        assertEquals(listOf("Luz", "", "120.5"), sheets[0].rows[1])
    }

    @Test fun columnLetters() {
        assertEquals(0, XlsxParser.columnIndex("A1"))
        assertEquals(25, XlsxParser.columnIndex("Z9"))
        assertEquals(26, XlsxParser.columnIndex("AA3"))
    }

    @Test(expected = DocTooLargeException::class)
    fun zipBombIsRefused() {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            z.putNextEntry(ZipEntry("word/document.xml"))
            val zeros = ByteArray(1024 * 1024)
            repeat(64) { z.write(zeros) } // 64 MB de zeros (comprime para poucos KB)
            z.closeEntry()
        }
        assertTrue(bos.size() < 1024 * 1024)
        SafeZip.read(ByteArrayInputStream(bos.toByteArray()), { true }, maxEntry = 40 * 1024 * 1024)
    }

    @Test fun zipPathTraversalIgnored() {
        val files = SafeZip.read(ByteArrayInputStream(zip("../../evil.xml" to "x", "word/document.xml" to "<a/>")), { true })
        assertFalse(files.keys.any { it.contains("..") })
    }
}

class ZipNamesTest {
    @Test fun displayNameStripsFoldersAndTraversal() {
        assertEquals("foto.jpg", com.pereiranord.book.core.media.ZipNames.displayName("viagem/2024/foto.jpg"))
        assertEquals("evil.txt", com.pereiranord.book.core.media.ZipNames.displayName("../../evil.txt"))
        assertEquals("x.txt", com.pereiranord.book.core.media.ZipNames.displayName("a\\b\\x.txt"))
        assertEquals(null, com.pereiranord.book.core.media.ZipNames.displayName("pasta/"))
        assertEquals(null, com.pereiranord.book.core.media.ZipNames.displayName(".."))
        assertEquals("ab.txt", com.pereiranord.book.core.media.ZipNames.displayName("a\u0000b.txt"))
    }

    @Test fun junkEntries() {
        val z = com.pereiranord.book.core.media.ZipNames
        assertTrue(z.isJunk("__MACOSX/foto.jpg"))
        assertTrue(z.isJunk("fotos/__MACOSX/._foto.jpg"))
        assertTrue(z.isJunk("fotos/.DS_Store"))
        assertTrue(z.isJunk("Thumbs.db"))
        assertFalse(z.isJunk("fotos/foto.jpg"))
    }

    @Test fun albumAndMime() {
        val z = com.pereiranord.book.core.media.ZipNames
        assertEquals("Viagem 2024", z.albumName("Viagem 2024.ZIP"))
        assertEquals("image/jpeg", z.mimeFor("A.JPG"))
        assertEquals("application/pdf", z.mimeFor("x.pdf"))
    }
}
