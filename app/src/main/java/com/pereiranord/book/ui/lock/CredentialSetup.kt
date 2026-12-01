package com.pereiranord.book.ui.lock

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Dialpad
import androidx.compose.material.icons.outlined.Gesture
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pereiranord.book.core.vault.LockType
import com.pereiranord.book.core.vault.RecoveryCode
import com.pereiranord.book.core.vault.Secrets
import com.pereiranord.book.ui.components.CardShape
import com.pereiranord.book.ui.components.CredentialRules
import com.pereiranord.book.ui.components.InfoBanner
import com.pereiranord.book.ui.components.PrivateTextField
import com.pereiranord.book.ui.components.SecretInput
import com.pereiranord.book.ui.components.rememberShake
import com.pereiranord.book.ui.components.shake
import com.pereiranord.book.ui.theme.BookColors
import kotlinx.coroutines.launch

@Composable
fun ScreenHeader(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth()) {
        if (onBack != null) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") }
        } else Spacer(Modifier.height(24.dp))
        Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(horizontal = 24.dp))
        if (subtitle != null) {
            Spacer(Modifier.height(8.dp))
            Text(subtitle, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp))
        }
    }
}

private sealed interface SetupStep {
    data object Choose : SetupStep
    data class Enter(val type: LockType) : SetupStep
    data class Confirm(val type: LockType, val first: String) : SetupStep
}

private fun encode(type: LockType, raw: String): ByteArray = when (type) {
    LockType.PIN -> Secrets.pin(raw)
    LockType.PASSWORD -> Secrets.password(raw)
    LockType.PATTERN -> Secrets.pattern(raw.split(',').filter { it.isNotEmpty() }.map { it.toInt() })
}

/**
 * Escolher o tipo de bloqueio e criar/confirmar o segredo.
 * [onDone] recebe o segredo já codificado em bytes (o chamador deve zerá-lo).
 */
@Composable
fun CredentialSetupFlow(
    title: String,
    onDone: (LockType, ByteArray) -> Unit,
    onCancel: (() -> Unit)?,
    initialType: LockType? = null,
) {
    var step by remember { mutableStateOf<SetupStep>(if (initialType != null) SetupStep.Enter(initialType) else SetupStep.Choose) }
    var error by remember { mutableStateOf<String?>(null) }
    var clear by remember { mutableIntStateOf(0) }
    val shake = rememberShake()
    val scope = rememberCoroutineScope()

    fun fail(msg: String) {
        error = msg; clear++
        scope.launch { shake.shake() }
    }

    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState())) {
        when (val s = step) {
            SetupStep.Choose -> {
                ScreenHeader(title, "Escolha como você vai abrir o Book.", onBack = onCancel)
                Spacer(Modifier.height(24.dp))
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    LockTypeCard(Icons.Outlined.Dialpad, "PIN numérico", "6 ou mais dígitos. Prático e seguro quando longo.") { step = SetupStep.Enter(LockType.PIN) }
                    LockTypeCard(Icons.Outlined.Gesture, "Padrão (desenho)", "Ligue pontos numa grade 3×3. É o menos seguro: alguém pode ver o desenho de longe.") { step = SetupStep.Enter(LockType.PATTERN) }
                    LockTypeCard(Icons.Outlined.Password, "Senha alfanumérica", "Letras, números e símbolos. A opção mais segura (recomendado 10+ caracteres).") { step = SetupStep.Enter(LockType.PASSWORD) }
                }
            }
            is SetupStep.Enter -> {
                val label = when (s.type) { LockType.PIN -> "Crie seu PIN"; LockType.PATTERN -> "Desenhe seu padrão"; LockType.PASSWORD -> "Crie sua senha" }
                val back: (() -> Unit)? = if (initialType != null) onCancel else ({ error = null; step = SetupStep.Choose })
                ScreenHeader(label, error ?: hint(s.type), onBack = back)
                Spacer(Modifier.height(32.dp))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    SecretInput(
                        type = s.type,
                        onPin = { p -> CredentialRules.pinProblem(p)?.let(::fail) ?: run { error = null; step = SetupStep.Confirm(s.type, p) } },
                        onPattern = { pts -> CredentialRules.patternProblem(pts)?.let(::fail) ?: run { error = null; step = SetupStep.Confirm(s.type, pts.joinToString(",")) } },
                        onPassword = { pw -> CredentialRules.passwordProblem(pw)?.let(::fail) ?: run { error = null; step = SetupStep.Confirm(s.type, pw) } },
                        enabled = true, clearSignal = clear, error = error != null, shakeOffset = shake.value,
                        passwordButton = "Continuar",
                    )
                }
            }
            is SetupStep.Confirm -> {
                val label = when (s.type) { LockType.PIN -> "Confirme o PIN"; LockType.PATTERN -> "Desenhe de novo"; LockType.PASSWORD -> "Confirme a senha" }
                ScreenHeader(label, error ?: "Digite novamente para confirmar.", onBack = { error = null; step = SetupStep.Enter(s.type) })
                Spacer(Modifier.height(32.dp))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    fun check(v: String) {
                        if (v == s.first) onDone(s.type, encode(s.type, v))
                        else { fail("Não confere. Tente de novo."); step = SetupStep.Enter(s.type) }
                    }
                    SecretInput(
                        type = s.type,
                        onPin = ::check,
                        onPattern = { check(it.joinToString(",")) },
                        onPassword = ::check,
                        enabled = true, clearSignal = clear, error = error != null, shakeOffset = shake.value,
                        passwordButton = "Confirmar",
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

private fun hint(t: LockType) = when (t) {
    LockType.PIN -> "Mínimo de 6 dígitos. Evite datas e sequências."
    LockType.PATTERN -> "Ligue pelo menos 4 pontos (use 6 ou mais para ficar mais seguro)."
    LockType.PASSWORD -> "Mínimo de 6 caracteres. Quanto mais longa, melhor."
}

@Composable
private fun LockTypeCard(icon: ImageVector, title: String, desc: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(BookColors.Surface, CardShape)
            .border(1.dp, BookColors.Outline, CardShape)
            .clickable(onClick = onClick)
            .padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).background(BookColors.BlueDeep, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = BookColors.BlueSoft)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(desc, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Copia para a área de transferência marcado como sensível e apaga sozinho em 60 s. */
fun copySensitive(context: Context, label: String, value: String, clearAfterMs: Long = 60_000) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText(label, value)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true)
        }
    }
    cm.setPrimaryClip(clip)
    Handler(Looper.getMainLooper()).postDelayed({
        runCatching {
            val current = cm.primaryClip?.getItemAt(0)?.text?.toString()
            if (current == value) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) cm.clearPrimaryClip() else cm.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        }
    }, clearAfterMs)
}

/** Mostra o código de recuperação e exige que o usuário confirme que anotou. */
@Composable
fun RecoveryCodeDisplay(code: String, onConfirmed: () -> Unit, title: String = "Seu código de recuperação") {
    val context = LocalContext.current
    var checked by remember { mutableStateOf(false) }
    var verify by remember { mutableStateOf("") }
    val lastGroup = code.substringAfterLast('-')
    val verified = RecoveryCode.normalize(verify) == RecoveryCode.normalize(lastGroup)

    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState())) {
        ScreenHeader(title, "Se você esquecer a senha, este código é a ÚNICA forma de entrar. Ninguém (nem o desenvolvedor) consegue recuperar seus arquivos sem ele.")
        Spacer(Modifier.height(20.dp))
        Column(
            Modifier
                .padding(horizontal = 20.dp)
                .fillMaxWidth()
                .background(BookColors.Surface, CardShape)
                .border(1.dp, BookColors.Blue.copy(alpha = 0.5f), CardShape)
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            code.split('-').chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { g ->
                        Text(
                            g, fontFamily = FontFamily.Monospace, fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
                            color = BookColors.Text, letterSpacing = 2.sp,
                            modifier = Modifier.background(BookColors.SurfaceHigh, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            OutlinedButton(onClick = { copySensitive(context, "Código de recuperação", code) }, border = BorderStroke(1.dp, BookColors.Outline)) {
                Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Copiar (apaga em 60 s)")
            }
        }
        Spacer(Modifier.height(16.dp))
        InfoBanner("Anote no papel e guarde em lugar seguro. Não salve em print, nuvem ou conversa.", Modifier.padding(horizontal = 20.dp), warning = true)
        Spacer(Modifier.height(16.dp))
        Row(Modifier.padding(horizontal = 12.dp).clickable { checked = !checked }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = checked, onCheckedChange = { checked = it })
            Text("Anotei o código em um lugar seguro")
        }
        Spacer(Modifier.height(8.dp))
        Text("Para confirmar, digite o último bloco do código (os 4 últimos caracteres):", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp))
        Spacer(Modifier.height(8.dp))
        PrivateTextField(verify, { verify = it.uppercase() }, "Último bloco (4 caracteres)", Modifier.padding(horizontal = 20.dp).fillMaxWidth())
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = onConfirmed,
            enabled = checked && verified,
            modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(14.dp),
        ) { Text("Continuar") }
        Spacer(Modifier.height(24.dp))
        Text(
            "Dica: você pode gerar um novo código depois em Configurações → Segurança.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        )
        Spacer(Modifier.height(24.dp))
    }
}
