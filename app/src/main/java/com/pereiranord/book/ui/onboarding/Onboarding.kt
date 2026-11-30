package com.pereiranord.book.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pereiranord.book.BookApp
import com.pereiranord.book.core.session.Session
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.ui.Biometrics
import com.pereiranord.book.ui.components.CardShape
import com.pereiranord.book.ui.components.InfoBanner
import com.pereiranord.book.ui.components.findActivity
import com.pereiranord.book.ui.lock.BookLogo
import com.pereiranord.book.ui.lock.CredentialSetupFlow
import com.pereiranord.book.ui.lock.RecoveryCodeDisplay
import com.pereiranord.book.ui.lock.ScreenHeader
import com.pereiranord.book.ui.theme.BookColors
import kotlinx.coroutines.launch

private sealed interface Step {
    data object Welcome : Step
    data object HowItWorks : Step
    data object Credential : Step
    data object Creating : Step
    data class Recovery(val code: String) : Step
    data object Biometric : Step
    data object Done : Step
}

@Composable
fun OnboardingFlow(onFinished: () -> Unit) {
    val app = BookApp.instance
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<Step>(Step.Welcome) }
    var vault by remember { mutableStateOf<Vault?>(null) }
    var bioMessage by remember { mutableStateOf<String?>(null) }
    val session by Session.state.collectAsState()

    // Se o cofre trancar no meio (ex.: saiu do app), termina a configuração e vai para a tela de bloqueio.
    LaunchedEffect(session, vault) {
        if (vault != null && session is Session.State.Locked) onFinished()
    }

    // Se uma autodestruição ainda está apagando arquivos, espera terminar antes de criar um cofre novo.
    var wiping by remember { mutableStateOf(app.selfDestruct.isPending) }
    LaunchedEffect(wiping) {
        while (wiping) {
            kotlinx.coroutines.delay(300)
            wiping = app.selfDestruct.isPending
        }
    }
    if (wiping) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = BookColors.Blue)
            Spacer(Modifier.height(16.dp))
            Text("Apagando dados…")
        }
        return
    }

    when (val s = step) {
        Step.Welcome -> IntroPage(
            title = "Bem-vindo ao Book",
            text = "Seu cofre particular para fotos, vídeos, documentos e áudios. Tudo fica criptografado e só no seu celular.",
            bullets = listOf(
                Icons.Outlined.CloudOff to "100% offline: nada é enviado para servidores.",
                Icons.Outlined.Lock to "Cada arquivo é criptografado com AES-256.",
                Icons.Outlined.Timer to "A senha é pedida a cada 1 hora; no meio tempo, a biometria abre.",
            ),
            button = "Começar",
            onNext = { step = Step.HowItWorks },
        )
        Step.HowItWorks -> IntroPage(
            title = "Como a proteção funciona",
            text = "Sua senha nunca é guardada. Ela é transformada numa chave pelo Argon2id e combinada com uma chave presa no chip de segurança do aparelho.",
            bullets = listOf(
                Icons.Outlined.Memory to "Copiar os arquivos para outro lugar não adianta: sem este celular e sem a senha, eles são ilegíveis.",
                Icons.Outlined.Shield to "Outros apps não conseguem ver nem ler nada que está no Book.",
                Icons.Outlined.Key to "Não existe \"porta dos fundos\": se esquecer a senha, só o código de recuperação abre.",
            ),
            button = "Criar meu acesso",
            onNext = { step = Step.Credential },
            onBack = { step = Step.Welcome },
        )
        Step.Credential -> CredentialSetupFlow(
            title = "Como abrir o Book?",
            onDone = { type, secret ->
                step = Step.Creating
                scope.launch {
                    val (v, code) = app.auth.setup(type, secret)
                    vault = v
                    Session.open(v, viaPassword = true)
                    app.settings.recoveryConfirmed = false
                    step = Step.Recovery(code)
                }
            },
            onCancel = { step = Step.HowItWorks },
        )
        Step.Creating -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = BookColors.Blue)
            Spacer(Modifier.height(16.dp))
            Text("Gerando suas chaves de segurança…")
        }
        is Step.Recovery -> RecoveryCodeDisplay(s.code, onConfirmed = {
            app.settings.recoveryConfirmed = true
            step = if (Biometrics.available(context)) Step.Biometric else Step.Done
        })
        Step.Biometric -> IntroPage(
            title = "Ativar biometria?",
            text = "Dentro da janela de 1 hora após digitar a senha, sua digital ou rosto reabre o Book. Depois disso, ou ao reiniciar o celular, a senha é pedida de novo.",
            bullets = listOf(Icons.Outlined.Fingerprint to "A chave da biometria fica no chip de segurança e é apagada se alguém cadastrar uma nova digital no aparelho."),
            button = "Ativar biometria",
            secondary = "Agora não",
            message = bioMessage,
            onSecondary = { step = Step.Done },
            onNext = {
                val v = vault
                val activity = context.findActivity()
                if (v == null || activity == null) { step = Step.Done; return@IntroPage }
                val cipher = runCatching { app.auth.biometricEnrollCipher() }.getOrNull()
                if (cipher == null) { bioMessage = "Não foi possível usar a biometria neste aparelho."; return@IntroPage }
                Biometrics.prompt(activity, "Ativar biometria", "Confirme sua biometria", cipher,
                    onSuccess = { c ->
                        if (app.auth.completeBiometricEnroll(c, v)) step = Step.Done else bioMessage = "Falhou. Tente de novo ou ative depois nas configurações."
                    },
                    onFail = { e -> bioMessage = e },
                )
            },
        )
        Step.Done -> IntroPage(
            title = "Tudo pronto!",
            text = "Para guardar algo, toque em + na tela inicial ou use \"Compartilhar → Book\" em qualquer app.",
            bullets = listOf(
                Icons.Outlined.PhotoLibrary to "O acesso à galeria será pedido só quando você for importar fotos ou vídeos.",
                Icons.Outlined.Lock to "Ao sair do app, o Book tranca sozinho (configurável).",
            ),
            button = "Abrir meu cofre",
            onNext = onFinished,
        )
    }
}

@Composable
private fun IntroPage(
    title: String,
    text: String,
    bullets: List<Pair<ImageVector, String>>,
    button: String,
    onNext: () -> Unit,
    onBack: (() -> Unit)? = null,
    secondary: String? = null,
    onSecondary: (() -> Unit)? = null,
    message: String? = null,
) {
    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState())) {
        if (onBack != null) ScreenHeader("", onBack = onBack) else Spacer(Modifier.height(48.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { BookLogo(96) }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp))
        Spacer(Modifier.height(12.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp))
        Spacer(Modifier.height(24.dp))
        Column(
            Modifier.padding(horizontal = 20.dp).fillMaxWidth().background(BookColors.Surface, CardShape).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            bullets.forEach { (icon, t) ->
                Row(verticalAlignment = Alignment.Top) {
                    Box(Modifier.size(36.dp).background(BookColors.BlueDeep, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                        Icon(icon, null, tint = BookColors.BlueSoft, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(14.dp))
                    Text(t, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                }
            }
        }
        if (message != null) {
            Spacer(Modifier.height(16.dp))
            InfoBanner(message, Modifier.padding(horizontal = 20.dp), warning = true)
        }
        Spacer(Modifier.height(28.dp))
        Button(onClick = onNext, modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) { Text(button) }
        if (secondary != null && onSecondary != null) {
            TextButton(onClick = onSecondary, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) { Text(secondary) }
        }
        Spacer(Modifier.height(24.dp))
    }
}
