package com.pereiranord.book.ui.components

import android.content.Context
import android.content.ContextWrapper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.fragment.app.FragmentActivity
import com.pereiranord.book.ui.theme.BookColors
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

val PtBr: Locale = Locale("pt", "BR")

fun Context.findActivity(): FragmentActivity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is FragmentActivity) return c
        c = c.baseContext
    }
    return null
}

object Fmt {
    fun bytes(b: Long): String {
        if (b < 1024) return "$b B"
        val units = listOf("KB", "MB", "GB", "TB")
        var v = b / 1024.0
        var i = 0
        while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
        return if (v >= 100) "%.0f %s".format(PtBr, v, units[i]) else "%.1f %s".format(PtBr, v, units[i])
    }

    fun duration(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    fun dateTime(ms: Long): String = SimpleDateFormat("d 'de' MMM 'de' yyyy, HH:mm", PtBr).format(Date(ms))

    fun dayHeader(ms: Long): String {
        val cal = Calendar.getInstance()
        val today = cal.get(Calendar.DAY_OF_YEAR) to cal.get(Calendar.YEAR)
        cal.add(Calendar.DAY_OF_YEAR, -1)
        val yesterday = cal.get(Calendar.DAY_OF_YEAR) to cal.get(Calendar.YEAR)
        cal.timeInMillis = ms
        val d = cal.get(Calendar.DAY_OF_YEAR) to cal.get(Calendar.YEAR)
        return when (d) {
            today -> "Hoje"
            yesterday -> "Ontem"
            else -> SimpleDateFormat("EEE, d 'de' MMMM 'de' yyyy", PtBr).format(Date(ms)).replaceFirstChar { it.uppercase() }
        }
    }

    fun dayKey(ms: Long): String = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(ms))

    fun countdown(ms: Long): String {
        val s = (ms + 999) / 1000
        return if (s >= 60) "${s / 60} min ${s % 60} s" else "$s s"
    }
}

/**
 * Campo de texto com o teclado em modo incógnito (IME_FLAG_NO_PERSONALIZED_LEARNING):
 * o teclado não aprende nem sugere o que é digitado aqui.
 */
@Composable
fun PrivateTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    onDone: (() -> Unit)? = null,
    password: Boolean = false,
    reveal: Boolean = false,
) {
    val text = MaterialTheme.colorScheme.onSurface.toArgb()
    val hint = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    // O EditText é criado uma vez só: lê sempre a versão mais recente dos callbacks.
    val currentOnChange by rememberUpdatedState(onValueChange)
    val currentOnDone by rememberUpdatedState(onDone)
    Box(
        modifier
            .border(1.dp, BookColors.Outline, RoundedCornerShape(12.dp))
            .background(BookColors.Surface, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 4.dp),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxWidth(),
            factory = { ctx ->
                EditText(ctx).apply {
                    background = null
                    setTextColor(text)
                    setHintTextColor(hint)
                    this.hint = placeholder
                    textSize = 16f
                    imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or
                        (if (singleLine) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NONE)
                    inputType = privateInputType(singleLine, password, reveal)
                    isSingleLine = singleLine
                    setText(value)
                    setSelection(value.length)
                    addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                        override fun afterTextChanged(s: Editable?) {
                            val v = s?.toString().orEmpty()
                            if (v != (tag as? String)) {
                                tag = v
                                currentOnChange(v)
                            }
                        }
                    })
                    setOnEditorActionListener { _, action, event ->
                        val done = currentOnDone
                        when {
                            action == EditorInfo.IME_ACTION_DONE -> { done?.invoke(); true }
                            // Tecla Enter física (ou teclados que mandam Enter em vez de "Concluir").
                            singleLine && action == EditorInfo.IME_NULL && event?.keyCode == KeyEvent.KEYCODE_ENTER -> {
                                if (event.action == KeyEvent.ACTION_UP) done?.invoke()
                                true
                            }
                            else -> false
                        }
                    }
                    tag = value
                }
            },
            update = { et ->
                val wanted = privateInputType(singleLine, password, reveal)
                if (et.inputType != wanted) {
                    val sel = et.selectionStart
                    et.inputType = wanted
                    et.setSelection(sel.coerceIn(0, et.text.length))
                }
                if (et.text.toString() != value) {
                    et.tag = value
                    et.setText(value)
                    et.setSelection(value.length)
                }
            },
        )
    }
}

private fun privateInputType(singleLine: Boolean, password: Boolean, reveal: Boolean): Int = when {
    password && reveal -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or (if (singleLine) 0 else InputType.TYPE_TEXT_FLAG_MULTI_LINE)
}

@Composable
fun InfoBanner(text: String, modifier: Modifier = Modifier, warning: Boolean = false, action: (@Composable () -> Unit)? = null) {
    val color = if (warning) BookColors.Warning else BookColors.BlueSoft
    Row(
        modifier
            .fillMaxWidth()
            .background(color.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (warning) Icons.Outlined.WarningAmber else Icons.Outlined.Info, null, tint = color, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        }
        if (action != null) action()
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = false,
    dismiss: String = "Cancelar",
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onConfirm() }) {
                Text(confirm, color = if (danger) BookColors.Danger else MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(dismiss) } },
        containerColor = BookColors.SurfaceHigh,
    )
}

@Composable
fun Pill(text: String, color: Color = BookColors.BlueSoft, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier
            .background(color.copy(alpha = 0.15f), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 2.dp),
        color = color,
        style = MaterialTheme.typography.labelSmall,
    )
}

val CardShape = RoundedCornerShape(18.dp)

@Composable
fun SpacerH(h: Int) = Spacer(Modifier.padding(top = h.dp))

