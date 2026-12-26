package com.pereiranord.book.disguise

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pereiranord.book.MainActivity
import com.pereiranord.book.core.disguise.Disguise
import com.pereiranord.book.ui.components.hiddenFromA11y
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * Disfarce "Calculadora": uma calculadora comum que funciona de verdade.
 * Digitando o código secreto (só números) e tocando em "=", abre a tela de bloqueio do Book.
 * Qualquer outra conta mostra o resultado normalmente.
 */
class CalculatorActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        // A tela da calculadora mostra o código secreto sendo digitado: some da acessibilidade se houver espião.
        setContent {
            androidx.compose.foundation.layout.Box(
                androidx.compose.ui.Modifier.hiddenFromA11y(com.pereiranord.book.ui.components.a11ySpiesPresent()),
            ) { Calculator(onSecret = ::openBook) }
        }
        com.pereiranord.book.Privacy.hideFromAccessibilitySpies(this)
    }

    override fun onResume() {
        super.onResume()
        com.pereiranord.book.core.security.A11yGuard.apply(this)
    }

    private fun openBook() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finishAndRemoveTask()
    }

    @Composable
    private fun Calculator(onSecret: () -> Unit) {
        var expr by remember { mutableStateOf("") }
        var result by remember { mutableStateOf("") }
        fun press(k: String) {
            when (k) {
                "C" -> { expr = ""; result = "" }
                "⌫" -> expr = expr.dropLast(1)
                "=" -> {
                    if (expr.isNotEmpty() && expr.all { it.isDigit() } && Disguise.checkCode(this@CalculatorActivity, expr)) {
                        expr = ""; result = ""; onSecret(); return
                    }
                    val r = CalcEngine.evaluate(expr)
                    result = r ?: "Erro"
                    if (r != null) expr = r
                }
                else -> { if (expr.length < 40) expr += k; result = CalcEngine.evaluate(expr).orEmpty() }
            }
        }
        val keys = listOf(
            listOf("C", "⌫", "%", "÷"),
            listOf("7", "8", "9", "×"),
            listOf("4", "5", "6", "−"),
            listOf("1", "2", "3", "+"),
            listOf("00", "0", ",", "="),
        )
        Column(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF101418)).systemBarsPadding().padding(16.dp), verticalArrangement = Arrangement.Bottom) {
            Text(expr.ifEmpty { "0" }, fontSize = 44.sp, color = androidx.compose.ui.graphics.Color.White, textAlign = TextAlign.End, maxLines = 2, modifier = Modifier.fillMaxWidth())
            Text(if (result != expr) result else "", fontSize = 24.sp, color = androidx.compose.ui.graphics.Color(0xFF9AA4AE), textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp))
            keys.forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { k ->
                        val op = k in setOf("÷", "×", "−", "+", "=")
                        Box(
                            Modifier.weight(1f).aspectRatio(1f).clip(CircleShape)
                                .background(androidx.compose.ui.graphics.Color(if (k == "=") 0xFFFF8F00 else if (op) 0xFF37474F else 0xFF22292F))
                                .clickable { press(k) },
                            contentAlignment = Alignment.Center,
                        ) { Text(k, fontSize = 26.sp, fontWeight = FontWeight.Medium, color = androidx.compose.ui.graphics.Color.White) }
                    }
                }
                Spacer(Modifier.padding(6.dp))
            }
        }
    }
}

/** Contas com + − × ÷ e %, com precedência, em decimal exato. */
object CalcEngine {
    fun evaluate(input: String): String? = runCatching {
        if (input.isBlank()) return null
        val tokens = tokenize(input.replace(',', '.'))
        val out = ArrayDeque<BigDecimal>()
        val ops = ArrayDeque<Char>()
        fun prec(c: Char) = if (c == '+' || c == '-') 1 else 2
        fun apply() {
            val b = out.removeLast(); val a = out.removeLast()
            out.addLast(when (ops.removeLast()) {
                '+' -> a + b; '-' -> a - b; '*' -> a * b
                else -> a.divide(b, MathContext(16, RoundingMode.HALF_EVEN))
            })
        }
        for (t in tokens) {
            if (t.length == 1 && t[0] in "+-*/") {
                while (ops.isNotEmpty() && prec(ops.last()) >= prec(t[0])) apply()
                ops.addLast(t[0])
            } else if (t.endsWith("%")) {
                out.addLast(BigDecimal(t.dropLast(1)).divide(BigDecimal(100)))
            } else out.addLast(BigDecimal(t))
        }
        while (ops.isNotEmpty()) apply()
        val r = out.single().stripTrailingZeros()
        (if (r.scale() < 0) r.setScale(0) else r).toPlainString().replace('.', ',')
    }.getOrNull()

    private fun tokenize(s: String): List<String> {
        val norm = s.replace('×', '*').replace('÷', '/').replace('−', '-')
        val out = mutableListOf<String>()
        val num = StringBuilder()
        norm.forEachIndexed { i, c ->
            when {
                c.isDigit() || c == '.' || c == '%' -> num.append(c)
                c in "+-*/" -> {
                    if (num.isEmpty() && c == '-' && (i == 0 || norm[i - 1] in "+-*/")) num.append(c)
                    else { if (num.isNotEmpty()) { out += num.toString(); num.clear() }; out += c.toString() }
                }
            }
        }
        if (num.isNotEmpty()) out += num.toString()
        return out
    }
}
