package com.pereiranord.book.core.docs

import com.pereiranord.book.core.vault.VaultItem
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory

/** Tipos de documento que o Book abre internamente (sem app externo). */
enum class DocKind { PDF, TEXT, CSV, DOCX, XLSX, NONE }

object DocTypes {
    fun of(item: VaultItem): DocKind = of(item.mime, item.name)

    fun of(mime: String?, name: String?): DocKind {
        val m = mime?.lowercase().orEmpty()
        val ext = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return when {
            m == "application/pdf" || ext == "pdf" -> DocKind.PDF
            m == "text/csv" || m == "text/comma-separated-values" || m == "text/tab-separated-values" || ext == "csv" || ext == "tsv" -> DocKind.CSV
            ext == "docx" || m == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> DocKind.DOCX
            ext == "xlsx" || m == "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> DocKind.XLSX
            m.startsWith("text/") || ext in setOf("txt", "md", "log", "json", "xml", "ini", "conf", "srt", "html", "htm") -> DocKind.TEXT
            else -> DocKind.NONE
        }
    }
}

class DocTooLargeException(msg: String) : IOException(msg)

/** Leitura com limite (evita estourar a memória com arquivos gigantes). */
fun InputStream.readUpTo(max: Int): Pair<ByteArray, Boolean> {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(64 * 1024)
    var truncated = false
    while (true) {
        val n = read(buf)
        if (n < 0) break
        val room = max - out.size()
        if (n > room) { out.write(buf, 0, room.coerceAtLeast(0)); truncated = true; break }
        out.write(buf, 0, n)
    }
    return out.toByteArray() to truncated
}

object TextDecoder {
    /** UTF-8 (com/sem BOM), UTF-16 com BOM, ou Windows-1252 como último recurso. */
    fun decode(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            // Pode ter sido cortado no meio de um caractere: tenta sem os últimos bytes antes de desistir do UTF-8.
            runCatching {
                if (bytes.size > 4) Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, 0, bytes.size - 3)).toString() else null
            }.getOrNull() ?: String(bytes, Charset.forName("windows-1252"))
        }
    }
}

object CsvParser {
    fun detectDelimiter(firstLine: String): Char =
        listOf(',', ';', '\t', '|').maxByOrNull { d -> firstLine.count { it == d } }?.takeIf { d -> firstLine.count { it == d } > 0 } ?: ','

    /** CSV com aspas (RFC 4180). Devolve as linhas e se foi truncado. */
    fun parse(text: String, maxRows: Int = 10_000, maxCols: Int = 200): Pair<List<List<String>>, Boolean> {
        val delim = detectDelimiter(text.substringBefore('\n'))
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') { field.append('"'); i++ } else inQuotes = false
                } else field.append(c)
            } else when (c) {
                '"' -> inQuotes = true
                delim -> { if (row.size < maxCols) row.add(field.toString()); field.setLength(0) }
                '\r' -> {}
                '\n' -> {
                    if (row.size < maxCols) row.add(field.toString()); field.setLength(0)
                    rows.add(row); row = ArrayList()
                    if (rows.size >= maxRows) return rows to true
                }
                else -> field.append(c)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) { row.add(field.toString()); rows.add(row) }
        return rows to false
    }
}

/**
 * Lê só as entradas desejadas de um ZIP (DOCX/XLSX), com limites contra "zip bomb":
 * no máximo [maxEntry] bytes por entrada, [maxTotal] no total e [maxEntries] entradas.
 */
object SafeZip {
    fun read(
        input: InputStream,
        wanted: (String) -> Boolean,
        maxEntry: Int = 40 * 1024 * 1024,
        maxTotal: Long = 120L * 1024 * 1024,
        maxEntries: Int = 10_000,
    ): Map<String, ByteArray> {
        val out = HashMap<String, ByteArray>()
        var total = 0L
        var count = 0
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (++count > maxEntries) throw DocTooLargeException("Arquivo com entradas demais")
                val name = e.name.replace('\\', '/').trimStart('/')
                if (e.isDirectory || name.contains("../") || !wanted(name)) continue
                val (bytes, truncated) = zip.readUpTo(maxEntry)
                if (truncated) throw DocTooLargeException("Parte do documento grande demais")
                total += bytes.size
                if (total > maxTotal) throw DocTooLargeException("Documento grande demais para abrir")
                out[name] = bytes
            }
        }
        return out
    }
}

/** XML seguro: sem DTD nem entidades externas (proteção contra XXE). */
object SafeXml {
    fun parse(bytes: ByteArray, handler: DefaultHandler) {
        val f = SAXParserFactory.newInstance()
        f.isNamespaceAware = true
        runCatching { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { f.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { f.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        val reader = f.newSAXParser().xmlReader
        reader.contentHandler = handler
        reader.errorHandler = handler
        reader.setEntityResolver { _, _ -> InputSource(StringReader("")) }
        reader.parse(InputSource(ByteArrayInputStream(bytes)))
    }

    fun attr(a: Attributes, local: String): String? {
        for (i in 0 until a.length) if (a.getLocalName(i) == local || a.getQName(i).substringAfter(':') == local) return a.getValue(i)
        return null
    }
}

data class DocRun(val text: String, val bold: Boolean = false, val italic: Boolean = false, val underline: Boolean = false)

sealed interface DocBlock {
    data class Para(val runs: List<DocRun>, val heading: Int = 0, val bullet: Boolean = false) : DocBlock {
        val text: String get() = runs.joinToString("") { it.text }
    }
    data class Table(val rows: List<List<String>>) : DocBlock
}

/** Leitor simples de DOCX: parágrafos, títulos, listas, negrito/itálico/sublinhado e tabelas. */
object DocxParser {
    private val HEADING = Regex("(?i)^(heading|t[ií]tulo|ttulo|titre|berschrift)\\s*([1-6])$")

    fun parse(input: InputStream, maxBlocks: Int = 50_000): List<DocBlock> {
        val files = SafeZip.read(input, { it == "word/document.xml" })
        val xml = files["word/document.xml"] ?: throw IOException("Não parece um DOCX válido")
        val blocks = ArrayList<DocBlock>()
        SafeXml.parse(xml, object : DefaultHandler() {
            var runs = ArrayList<DocRun>()
            var heading = 0
            var bullet = false
            var bold = false; var italic = false; var underline = false
            var inText = false
            val text = StringBuilder()
            var inRun = false
            var inRunProps = false
            var tableDepth = 0
            var rows = ArrayList<List<String>>()
            var row = ArrayList<String>()
            var cell = StringBuilder()

            fun on(a: Attributes) = SafeXml.attr(a, "val").let { it == null || (it != "0" && it != "false" && it != "none") }

            override fun startElement(uri: String?, local: String, q: String?, a: Attributes) {
                when (local) {
                    "p" -> { runs = ArrayList(); heading = 0; bullet = false }
                    "pStyle" -> {
                        val v = SafeXml.attr(a, "val").orEmpty()
                        heading = when {
                            v.equals("Title", true) || v.equals("Titulo", true) -> 1
                            else -> HEADING.find(v)?.groupValues?.get(2)?.toIntOrNull() ?: heading
                        }
                    }
                    "numPr" -> bullet = true
                    "r" -> { inRun = true; bold = false; italic = false; underline = false }
                    "rPr" -> inRunProps = inRun
                    "b" -> if (inRunProps) bold = on(a)
                    "i" -> if (inRunProps) italic = on(a)
                    "u" -> if (inRunProps) underline = on(a)
                    "t" -> if (inRun) { inText = true; text.setLength(0) }
                    "tab" -> if (inRun) runs.add(DocRun("\t", bold, italic, underline))
                    "br", "cr" -> if (inRun) runs.add(DocRun("\n", bold, italic, underline))
                    "tbl" -> { tableDepth++; if (tableDepth == 1) rows = ArrayList() }
                    "tr" -> if (tableDepth == 1) row = ArrayList()
                    "tc" -> if (tableDepth == 1) cell = StringBuilder()
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inText) text.append(ch, start, length)
            }

            override fun endElement(uri: String?, local: String, q: String?) {
                when (local) {
                    "t" -> if (inText) { inText = false; if (text.isNotEmpty()) runs.add(DocRun(text.toString(), bold, italic, underline)) }
                    "rPr" -> inRunProps = false
                    "r" -> inRun = false
                    "p" -> {
                        if (tableDepth > 0) {
                            val t = runs.joinToString("") { it.text }
                            if (t.isNotEmpty()) { if (cell.isNotEmpty()) cell.append('\n'); cell.append(t) }
                        } else if (blocks.size < maxBlocks) {
                            blocks.add(DocBlock.Para(mergeRuns(runs), heading, bullet))
                        }
                    }
                    "tc" -> if (tableDepth == 1) row.add(cell.toString())
                    "tr" -> if (tableDepth == 1) rows.add(row)
                    "tbl" -> { if (tableDepth == 1 && blocks.size < maxBlocks) blocks.add(DocBlock.Table(rows)); tableDepth-- }
                }
            }
        })
        return blocks
    }

    private fun mergeRuns(runs: List<DocRun>): List<DocRun> {
        val out = ArrayList<DocRun>()
        for (r in runs) {
            val last = out.lastOrNull()
            if (last != null && last.bold == r.bold && last.italic == r.italic && last.underline == r.underline) out[out.lastIndex] = last.copy(text = last.text + r.text)
            else out.add(r)
        }
        return out
    }
}

data class SheetData(val name: String, val rows: List<List<String>>, val truncated: Boolean)

/** Leitor simples de XLSX: nomes das abas, textos compartilhados, números e textos das células. */
object XlsxParser {
    fun columnIndex(ref: String): Int {
        var n = 0
        for (c in ref) {
            if (!c.isLetter()) break
            n = n * 26 + (c.uppercaseChar() - 'A' + 1)
        }
        return n - 1
    }

    fun parse(input: InputStream, maxRows: Int = 5_000, maxCols: Int = 100): List<SheetData> {
        val files = SafeZip.read(input, { it.startsWith("xl/") && (it.endsWith(".xml") || it.endsWith(".rels")) })
        val workbook = files["xl/workbook.xml"] ?: throw IOException("Não parece um XLSX válido")

        // Relações rId → arquivo da planilha
        val rels = HashMap<String, String>()
        files["xl/_rels/workbook.xml.rels"]?.let { bytes ->
            SafeXml.parse(bytes, object : DefaultHandler() {
                override fun startElement(uri: String?, local: String, q: String?, a: Attributes) {
                    if (local == "Relationship") {
                        val id = SafeXml.attr(a, "Id") ?: return
                        val target = SafeXml.attr(a, "Target") ?: return
                        rels[id] = if (target.startsWith("/")) target.trimStart('/') else "xl/" + target.removePrefix("./")
                    }
                }
            })
        }

        val sheets = ArrayList<Pair<String, String>>()
        SafeXml.parse(workbook, object : DefaultHandler() {
            override fun startElement(uri: String?, local: String, q: String?, a: Attributes) {
                if (local == "sheet") {
                    val name = SafeXml.attr(a, "name") ?: "Planilha"
                    val rid = (0 until a.length).firstOrNull { a.getLocalName(it) == "id" && a.getURI(it).contains("relationships") }?.let { a.getValue(it) }
                        ?: SafeXml.attr(a, "id")
                    val path = rels[rid] ?: "xl/worksheets/sheet${sheets.size + 1}.xml"
                    sheets.add(name to path)
                }
            }
        })

        val shared = ArrayList<String>()
        files["xl/sharedStrings.xml"]?.let { bytes ->
            SafeXml.parse(bytes, object : DefaultHandler() {
                val sb = StringBuilder()
                var inT = false
                var inPhonetic = false
                override fun startElement(uri: String?, local: String, q: String?, a: Attributes) {
                    when (local) { "si" -> sb.setLength(0); "rPh" -> inPhonetic = true; "t" -> inT = !inPhonetic }
                }
                override fun characters(ch: CharArray, start: Int, length: Int) { if (inT) sb.append(ch, start, length) }
                override fun endElement(uri: String?, local: String, q: String?) {
                    when (local) { "t" -> inT = false; "rPh" -> inPhonetic = false; "si" -> shared.add(sb.toString()) }
                }
            })
        }

        return sheets.map { (name, path) ->
            val bytes = files[path] ?: return@map SheetData(name, emptyList(), false)
            val grid = java.util.TreeMap<Int, java.util.TreeMap<Int, String>>()
            var truncated = false
            SafeXml.parse(bytes, object : DefaultHandler() {
                var rowIdx = -1
                var colIdx = -1
                var type = ""
                val v = StringBuilder()
                var inV = false
                override fun startElement(uri: String?, local: String, q: String?, a: Attributes) {
                    when (local) {
                        "row" -> { rowIdx = SafeXml.attr(a, "r")?.toIntOrNull()?.minus(1) ?: (rowIdx + 1); colIdx = -1 }
                        "c" -> {
                            colIdx = SafeXml.attr(a, "r")?.let { columnIndex(it) } ?: (colIdx + 1)
                            type = SafeXml.attr(a, "t").orEmpty(); v.setLength(0)
                        }
                        "v", "t" -> { inV = true }
                    }
                }
                override fun characters(ch: CharArray, start: Int, length: Int) { if (inV) v.append(ch, start, length) }
                override fun endElement(uri: String?, local: String, q: String?) {
                    when (local) {
                        "v", "t" -> inV = false
                        "c" -> {
                            if (rowIdx >= maxRows || colIdx >= maxCols) { truncated = true; return }
                            if (rowIdx < 0 || colIdx < 0) return
                            val raw = v.toString()
                            val value = when (type) {
                                "s" -> raw.trim().toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
                                "b" -> if (raw.trim() == "1") "VERDADEIRO" else "FALSO"
                                else -> raw
                            }
                            if (value.isNotEmpty()) grid.getOrPut(rowIdx) { java.util.TreeMap() }[colIdx] = value
                        }
                    }
                }
            })
            val maxCol = grid.values.maxOfOrNull { it.lastKey() } ?: -1
            val lastRow = grid.lastEntry()?.key ?: -1
            val rows = (0..lastRow).map { r -> val cols = grid[r]; (0..maxCol).map { c -> cols?.get(c).orEmpty() } }
            SheetData(name, rows, truncated)
        }
    }
}
