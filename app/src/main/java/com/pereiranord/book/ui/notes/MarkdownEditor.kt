package com.pereiranord.book.ui.notes

import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import com.pereiranord.book.core.notes.NoteText
import com.pereiranord.book.ui.theme.BookColors

// Marcadores próprios: só removemos/recolocamos os nossos estilos, nunca os do teclado.
private class MdBold : StyleSpan(Typeface.BOLD)
private class MdItalic : StyleSpan(Typeface.ITALIC)
private class MdSize(f: Float) : RelativeSizeSpan(f)
private class MdDim(c: Int) : ForegroundColorSpan(c)
private class MdStrike : StrikethroughSpan()

/** Aplica estilo ao vivo às marcações (o texto continua com as marcações, só que estilizado). */
object MarkdownSpans {
    private val TASK = Regex("^(\\s*[-*] \\[( |x|X)] )(.*)$")
    private val BULLET = Regex("^(\\s*[-*] )(.*)$")
    private val HEADING = Regex("^(#{1,3} )(.*)$")
    private val BOLD = Regex("\\*\\*(.+?)\\*\\*")
    private val ITALIC = Regex("(?<!\\*)\\*(?!\\*)(.+?)(?<!\\*)\\*(?!\\*)|_(.+?)_")

    fun apply(e: Editable) {
        listOf(MdBold::class.java, MdItalic::class.java, MdSize::class.java, MdDim::class.java, MdStrike::class.java).forEach { cls ->
            e.getSpans(0, e.length, cls).forEach { e.removeSpan(it) }
        }
        val dim = BookColors.TextMuted.toArgb()
        val accent = BookColors.BlueSoft.toArgb()
        val text = e.toString()
        var start = 0
        for (line in text.split('\n')) {
            val end = start + line.length
            fun span(o: Any, a: Int, b: Int) { if (b > a) e.setSpan(o, start + a, start + b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            TASK.matchEntire(line)?.let { m ->
                span(MdDim(accent), 0, m.groupValues[1].length)
                if (m.groupValues[2].lowercase() == "x") { span(MdStrike(), m.groupValues[1].length, line.length); span(MdDim(dim), m.groupValues[1].length, line.length) }
            } ?: HEADING.matchEntire(line)?.let { m ->
                span(MdDim(dim), 0, m.groupValues[1].length)
                val level = m.groupValues[1].trim().length
                span(MdSize(if (level == 1) 1.45f else if (level == 2) 1.25f else 1.1f), 0, line.length)
                span(MdBold(), 0, line.length)
            } ?: BULLET.matchEntire(line)?.let { m -> span(MdDim(accent), 0, m.groupValues[1].length) }
            for (m in BOLD.findAll(line)) {
                span(MdBold(), m.range.first, m.range.last + 1)
                span(MdDim(dim), m.range.first, m.range.first + 2); span(MdDim(dim), m.range.last - 1, m.range.last + 1)
            }
            for (m in ITALIC.findAll(line)) {
                span(MdItalic(), m.range.first, m.range.last + 1)
                span(MdDim(dim), m.range.first, m.range.first + 1); span(MdDim(dim), m.range.last, m.range.last + 1)
            }
            start = end + 1
        }
    }
}

/** Referência ao campo de texto para a barra de formatação. */
class MarkdownEditorState {
    internal var editText: EditText? = null

    private fun applyEdit(edit: NoteText.Edit) {
        val et = editText ?: return
        et.setText(edit.text)
        et.setSelection(edit.selStart.coerceIn(0, edit.text.length), edit.selEnd.coerceIn(0, edit.text.length))
    }

    fun wrap(mark: String) {
        val et = editText ?: return
        applyEdit(NoteText.wrap(et.text.toString(), et.selectionStart, et.selectionEnd, mark))
    }

    fun prefix(p: String) {
        val et = editText ?: return
        applyEdit(NoteText.togglePrefix(et.text.toString(), et.selectionStart, et.selectionEnd, p))
    }

    fun focus() { editText?.requestFocus() }
}

/**
 * Editor de texto das notas: teclado em modo incógnito (não aprende o que é digitado)
 * e estilo ao vivo das marcações.
 */
@Composable
fun MarkdownEditor(initial: String, onChange: (String) -> Unit, state: MarkdownEditorState, modifier: Modifier = Modifier, hint: String = "Escreva sua nota…") {
    val textColor = BookColors.Text.toArgb()
    val hintColor = BookColors.TextMuted.toArgb()
    val watcherGuard = remember { booleanArrayOf(false) }
    val currentOnChange by rememberUpdatedState(onChange)
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            EditText(ctx).apply {
                background = null
                setTextColor(textColor)
                setHintTextColor(hintColor)
                this.hint = hint
                textSize = 17f
                gravity = Gravity.TOP or Gravity.START
                setLineSpacing(0f, 1.15f)
                imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                isSingleLine = false
                setHorizontallyScrolling(false)
                setText(initial)
                MarkdownSpans.apply(text)
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        if (s == null || watcherGuard[0]) return
                        watcherGuard[0] = true
                        try { MarkdownSpans.apply(s) } finally { watcherGuard[0] = false }
                        currentOnChange(s.toString())
                    }
                })
                state.editText = this
            }
        },
    )
}
