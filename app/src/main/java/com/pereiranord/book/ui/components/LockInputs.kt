package com.pereiranord.book.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pereiranord.book.core.vault.LockType
import com.pereiranord.book.ui.theme.BookColors
import kotlin.math.hypot

const val PIN_MIN = 6
const val PIN_MAX = 16
const val PASSWORD_MIN = 6
const val PATTERN_MIN = 4

object CredentialRules {
    /** Retorna uma mensagem de erro se o segredo for fraco demais, ou null se aceitável. */
    fun pinProblem(pin: String): String? = when {
        pin.length < PIN_MIN -> "Use pelo menos $PIN_MIN dígitos"
        pin.toSet().size == 1 -> "Não use o mesmo dígito repetido"
        "0123456789012345".contains(pin) || "9876543210987654".contains(pin) -> "Não use sequências (ex.: 123456)"
        else -> null
    }

    fun passwordProblem(p: String): String? = when {
        p.length < PASSWORD_MIN -> "Use pelo menos $PASSWORD_MIN caracteres"
        p.isBlank() -> "A senha não pode ser só espaços"
        else -> null
    }

    fun patternProblem(points: List<Int>): String? =
        if (points.size < PATTERN_MIN) "Ligue pelo menos $PATTERN_MIN pontos" else null
}

/** Animação de "balançar" para entrada errada. */
@Composable
fun rememberShake(): Animatable<Float, *> = remember { Animatable(0f) }

suspend fun Animatable<Float, *>.shake() {
    for (x in listOf(18f, -16f, 12f, -8f, 4f, 0f)) animateTo(x, androidx.compose.animation.core.tween(45))
}

@Composable
fun PinPad(
    onSubmit: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    clearSignal: Int = 0,
    onBiometric: (() -> Unit)? = null,
    minLength: Int = PIN_MIN,
) {
    var pin by remember { mutableStateOf("") }
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(clearSignal) { pin = "" }

    Column(modifier.widthIn(max = 360.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.height(28.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            val shown = maxOf(minLength, pin.length)
            repeat(shown) { i ->
                Box(
                    Modifier
                        .size(14.dp)
                        .then(
                            if (i < pin.length) Modifier.background(BookColors.Blue, CircleShape)
                            else Modifier.border(1.5.dp, BookColors.Outline, CircleShape),
                        ),
                )
            }
        }
        Spacer(Modifier.height(28.dp))
        val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("⌫", "0", "✓"))
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                row.forEach { key ->
                    val isOk = key == "✓"
                    val okEnabled = pin.length >= minLength
                    Box(
                        Modifier
                            .padding(8.dp)
                            .size(74.dp)
                            .background(
                                when {
                                    isOk && okEnabled -> BookColors.Blue
                                    key == "⌫" || isOk -> BookColors.Background
                                    else -> BookColors.SurfaceHigh
                                },
                                CircleShape,
                            )
                            .clickable(enabled = enabled && (!isOk || okEnabled)) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                when (key) {
                                    "⌫" -> pin = pin.dropLast(1)
                                    "✓" -> onSubmit(pin)
                                    else -> if (pin.length < PIN_MAX) pin += key
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        when (key) {
                            "⌫" -> Icon(Icons.AutoMirrored.Outlined.Backspace, "Apagar", tint = BookColors.TextMuted)
                            "✓" -> Icon(Icons.Outlined.Check, "Confirmar", tint = if (okEnabled) BookColors.Background else BookColors.Outline)
                            else -> Text(key, fontSize = 28.sp, fontWeight = FontWeight.Medium, color = BookColors.Text)
                        }
                    }
                }
            }
        }
        if (onBiometric != null) {
            Spacer(Modifier.height(12.dp))
            BiometricButton(onBiometric)
        }
    }
}

@Composable
fun BiometricButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(64.dp)) {
        Icon(Icons.Outlined.Fingerprint, "Usar biometria", tint = BookColors.Blue, modifier = Modifier.size(40.dp))
    }
}

/** Desenho de padrão 3×3. Pontos numerados 0..8. */
@Composable
fun PatternLock(
    onComplete: (List<Int>) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    error: Boolean = false,
    clearSignal: Int = 0,
) {
    val selected = remember { mutableStateListOf<Int>() }
    var finger by remember { mutableStateOf<Offset?>(null) }
    var size by remember { mutableStateOf(0f) }
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(clearSignal) { selected.clear() }

    fun center(i: Int): Offset {
        val cell = size / 3f
        return Offset(cell * (i % 3) + cell / 2, cell * (i / 3) + cell / 2)
    }

    fun hit(p: Offset): Int? {
        if (size <= 0f) return null
        val r = size / 3f * 0.32f
        return (0..8).firstOrNull { i -> val c = center(i); hypot(p.x - c.x, p.y - c.y) < r }
    }

    fun addWithMiddle(i: Int) {
        val last = selected.lastOrNull()
        if (last != null) {
            // Ao pular um ponto em linha reta, o ponto do meio entra automaticamente.
            val (r1, c1) = last / 3 to last % 3
            val (r2, c2) = i / 3 to i % 3
            if ((r1 + r2) % 2 == 0 && (c1 + c2) % 2 == 0) {
                val mid = ((r1 + r2) / 2) * 3 + (c1 + c2) / 2
                if (mid != last && mid != i && mid !in selected) selected += mid
            }
        }
        selected += i
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    val lineColor = if (error) BookColors.Danger else BookColors.Blue
    Canvas(
        modifier
            .widthIn(max = 320.dp)
            .fillMaxWidth()
            .aspectRatio(1f)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectDragGestures(
                    onDragStart = { p ->
                        selected.clear()
                        hit(p)?.let { addWithMiddle(it) }
                        finger = p
                    },
                    onDrag = { change, _ ->
                        finger = change.position
                        hit(change.position)?.let { if (it !in selected) addWithMiddle(it) }
                    },
                    onDragEnd = {
                        finger = null
                        if (selected.isNotEmpty()) onComplete(selected.toList())
                    },
                    onDragCancel = { finger = null; selected.clear() },
                )
            },
    ) {
        size = this.size.width
        for (k in 1 until selected.size) {
            drawLine(lineColor.copy(alpha = 0.8f), center(selected[k - 1]), center(selected[k]), strokeWidth = 10f, cap = StrokeCap.Round)
        }
        val f = finger
        if (f != null && selected.isNotEmpty()) {
            drawLine(lineColor.copy(alpha = 0.5f), center(selected.last()), f, strokeWidth = 8f, cap = StrokeCap.Round)
        }
        for (i in 0..8) {
            val on = i in selected
            drawCircle(if (on) lineColor else BookColors.SurfaceHighest, radius = if (on) 22f else 16f, center = center(i))
            if (on) drawCircle(lineColor.copy(alpha = 0.2f), radius = 48f, center = center(i))
        }
    }
}

@Composable
fun PasswordInput(
    onSubmit: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    clearSignal: Int = 0,
    label: String = "Senha",
    buttonText: String = "Entrar",
    minLength: Int = 1,
) {
    var text by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(clearSignal) { text = "" }
    Column(modifier.widthIn(max = 420.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text(label) },
            singleLine = true,
            enabled = enabled,
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onDone = { if (text.length >= minLength) onSubmit(text) }),
            trailingIcon = {
                IconButton(onClick = { visible = !visible }) {
                    Icon(if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (visible) "Ocultar" else "Mostrar")
                }
            },
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = BookColors.Outline),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = { onSubmit(text) },
            enabled = enabled && text.length >= minLength,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(14.dp),
        ) { Text(buttonText) }
    }
}

/** Entrada genérica conforme o tipo de bloqueio. Devolve o texto (PIN/senha) ou a lista de pontos. */
@Composable
fun SecretInput(
    type: LockType,
    onPin: (String) -> Unit,
    onPattern: (List<Int>) -> Unit,
    onPassword: (String) -> Unit,
    enabled: Boolean,
    clearSignal: Int,
    error: Boolean,
    shakeOffset: Float,
    onBiometric: (() -> Unit)? = null,
    passwordButton: String = "Entrar",
    patternError: Boolean = error,
) {
    Box(Modifier.graphicsLayer { translationX = shakeOffset }, contentAlignment = Alignment.Center) {
        when (type) {
            LockType.PIN -> PinPad(onSubmit = onPin, enabled = enabled, clearSignal = clearSignal, onBiometric = onBiometric)
            LockType.PATTERN -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PatternLock(onComplete = onPattern, enabled = enabled, error = patternError, clearSignal = clearSignal, modifier = Modifier.padding(horizontal = 24.dp))
                if (onBiometric != null) BiometricButton(onBiometric)
            }
            LockType.PASSWORD -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 24.dp)) {
                PasswordInput(onSubmit = onPassword, enabled = enabled, clearSignal = clearSignal, buttonText = passwordButton)
                if (onBiometric != null) {
                    Spacer(Modifier.height(12.dp))
                    BiometricButton(onBiometric)
                }
            }
        }
    }
}

fun lockTypeLabel(t: LockType) = when (t) {
    LockType.PIN -> "PIN numérico"
    LockType.PATTERN -> "Padrão (desenho)"
    LockType.PASSWORD -> "Senha alfanumérica"
}

