package com.pereiranord.book.core.notes

/**
 * Formatação simples das notas (subconjunto de Markdown), guardada como texto:
 *   # Título / ## Subtítulo
 *   - item de lista
 *   - [ ] tarefa   /   - [x] tarefa feita
 *   **negrito**  *itálico*
 */
sealed interface NoteLine {
    val index: Int
    data class Heading(override val index: Int, val level: Int, val text: String) : NoteLine
    data class Task(override val index: Int, val done: Boolean, val text: String) : NoteLine
    data class Bullet(override val index: Int, val text: String) : NoteLine
    data class Para(override val index: Int, val text: String) : NoteLine
}

data class InlineRun(val text: String, val bold: Boolean = false, val italic: Boolean = false)

object NoteText {
    private val TASK = Regex("^\\s*[-*] \\[( |x|X)] (.*)$")
    private val BULLET = Regex("^\\s*[-*] (.*)$")
    private val HEADING = Regex("^(#{1,3}) (.*)$")
    private val INLINE = Regex("\\*\\*(.+?)\\*\\*|\\*(.+?)\\*|_(.+?)_")

    fun lines(body: String): List<NoteLine> = body.split('\n').mapIndexed { i, line ->
        TASK.matchEntire(line)?.let { return@mapIndexed NoteLine.Task(i, it.groupValues[1].lowercase() == "x", it.groupValues[2]) }
        HEADING.matchEntire(line)?.let { return@mapIndexed NoteLine.Heading(i, it.groupValues[1].length, it.groupValues[2]) }
        BULLET.matchEntire(line)?.let { return@mapIndexed NoteLine.Bullet(i, it.groupValues[1]) }
        NoteLine.Para(i, line)
    }

    fun inline(text: String): List<InlineRun> {
        val out = ArrayList<InlineRun>()
        var last = 0
        for (m in INLINE.findAll(text)) {
            if (m.range.first > last) out += InlineRun(text.substring(last, m.range.first))
            when {
                m.groupValues[1].isNotEmpty() -> out += InlineRun(m.groupValues[1], bold = true)
                m.groupValues[2].isNotEmpty() -> out += InlineRun(m.groupValues[2], italic = true)
                else -> out += InlineRun(m.groupValues[3], italic = true)
            }
            last = m.range.last + 1
        }
        if (last < text.length) out += InlineRun(text.substring(last))
        return out
    }

    /** Marca/desmarca a tarefa da linha [index]. */
    fun toggleTask(body: String, index: Int): String {
        val ls = body.split('\n').toMutableList()
        val line = ls.getOrNull(index) ?: return body
        val m = TASK.matchEntire(line) ?: return body
        val done = m.groupValues[1].lowercase() == "x"
        val start = line.indexOf('[')
        ls[index] = line.substring(0, start) + (if (done) "[ ]" else "[x]") + line.substring(start + 3)
        return ls.joinToString("\n")
    }

    /** Texto sem marcações, para a prévia na lista e para a busca. */
    fun plain(body: String): String = lines(body).joinToString("\n") { l ->
        val t = when (l) {
            is NoteLine.Heading -> l.text
            is NoteLine.Task -> (if (l.done) "☑ " else "☐ ") + l.text
            is NoteLine.Bullet -> "• " + l.text
            is NoteLine.Para -> l.text
        }
        inline(t).joinToString("") { it.text }
    }

    fun taskProgress(body: String): Pair<Int, Int> {
        val tasks = lines(body).filterIsInstance<NoteLine.Task>()
        return tasks.count { it.done } to tasks.size
    }

    // ---- Edição (barra de formatação) ----

    data class Edit(val text: String, val selStart: Int, val selEnd: Int)

    /** Envolve a seleção com [mark] (ex.: "**"); sem seleção, insere o par e põe o cursor no meio. */
    fun wrap(text: String, selStart: Int, selEnd: Int, mark: String): Edit {
        val a = minOf(selStart, selEnd).coerceIn(0, text.length)
        val b = maxOf(selStart, selEnd).coerceIn(0, text.length)
        val inner = text.substring(a, b)
        // Já envolvido? remove.
        if (a >= mark.length && b + mark.length <= text.length &&
            text.substring(a - mark.length, a) == mark && text.substring(b, b + mark.length) == mark
        ) {
            val t = text.substring(0, a - mark.length) + inner + text.substring(b + mark.length)
            return Edit(t, a - mark.length, b - mark.length)
        }
        val t = text.substring(0, a) + mark + inner + mark + text.substring(b)
        return Edit(t, a + mark.length, b + mark.length)
    }

    /** Liga/desliga um prefixo de linha ("# ", "- ", "- [ ] ") nas linhas da seleção. */
    fun togglePrefix(text: String, selStart: Int, selEnd: Int, prefix: String): Edit {
        val a = minOf(selStart, selEnd).coerceIn(0, text.length)
        val b = maxOf(selStart, selEnd).coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', (a - 1).coerceAtLeast(0)).let { if (a == 0) 0 else it + 1 }
        val lineEnd = text.indexOf('\n', b).let { if (it < 0) text.length else it }
        val block = text.substring(lineStart, lineEnd).split('\n')
        val known = listOf("- [ ] ", "- [x] ", "# ", "## ", "### ", "- ")
        val allHave = block.all { it.startsWith(prefix) }
        val newBlock = block.map { l ->
            val stripped = known.firstOrNull { l.startsWith(it) }?.let { l.removePrefix(it) } ?: l
            if (allHave) stripped else prefix + stripped
        }.joinToString("\n")
        val t = text.substring(0, lineStart) + newBlock + text.substring(lineEnd)
        val delta = newBlock.length - (lineEnd - lineStart)
        return Edit(t, (a + if (allHave) -prefix.length else prefix.length).coerceIn(lineStart, lineStart + newBlock.length), (b + delta).coerceIn(0, t.length))
    }
}
