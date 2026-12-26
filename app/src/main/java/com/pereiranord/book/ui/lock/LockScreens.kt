package com.pereiranord.book.ui.lock

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.withResumed
import com.pereiranord.book.BookApp
import com.pereiranord.book.R
import com.pereiranord.book.core.session.LockReason
import com.pereiranord.book.core.session.Session
import com.pereiranord.book.core.vault.AuthResult
import com.pereiranord.book.core.vault.LockType
import com.pereiranord.book.core.vault.RecoveryCode
import com.pereiranord.book.core.vault.Secrets
import com.pereiranord.book.core.vault.SlotPayload
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.core.vault.VaultOps
import com.pereiranord.book.core.vault.VaultRegistry
import com.pereiranord.book.ui.Biometrics
import com.pereiranord.book.ui.components.Fmt
import com.pereiranord.book.ui.components.PrivateTextField
import com.pereiranord.book.ui.components.SecretInput
import com.pereiranord.book.ui.components.findActivity
import com.pereiranord.book.ui.components.rememberShake
import com.pereiranord.book.ui.components.shake
import com.pereiranord.book.ui.theme.BookColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BookLogo(size: Int = 72) {
    Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.size(size.dp))
}

/**
 * Painel de desbloqueio reutilizado pela tela principal e pela tela de "Compartilhar".
 * Toda verificação passa pelo [com.pereiranord.book.core.vault.Authenticator] (tentativas, espera, autodestruição).
 */
@Composable
fun UnlockPanel(
    title: String,
    subtitle: String?,
    autoBiometric: Boolean,
    onSuccess: (SlotPayload, viaPassword: Boolean) -> Unit,
    onWiped: () -> Unit,
    footer: @Composable () -> Unit = {},
) {
    val app = BookApp.instance
    val auth = app.auth
    val context = LocalContext.current
    val type = remember { auth.lockType() }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val intruderSource = if (title == "Book") "Tela de bloqueio" else title
    val scope = rememberCoroutineScope()
    val shake = rememberShake()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf(false) }
    var clear by remember { mutableIntStateOf(0) }
    var lockout by remember { mutableLongStateOf(auth.remainingLockoutMs()) }
    var bioAvailable by remember { mutableStateOf(auth.biometricEnabled() && Session.biometricAllowed() && Biometrics.available(context)) }

    LaunchedEffect(lockout > 0) {
        while (lockout > 0) {
            delay(500)
            lockout = auth.remainingLockoutMs()
        }
    }

    fun submit(secret: ByteArray) {
        if (busy) { secret.fill(0); return }
        busy = true
        scope.launch {
            when (val r = auth.withSecret(secret)) {
                is AuthResult.Success -> { message = null; error = false; onSuccess(r.payload, true) }
                is AuthResult.Wrong -> {
                    if (r.failures >= app.settings.intruderAfter) {
                        IntruderCam.capture(context, lifecycleOwner, r.failures, intruderSource)
                    }
                    error = true
                    val name = when (type) { LockType.PIN -> "PIN incorreto"; LockType.PATTERN -> "Padrão incorreto"; LockType.PASSWORD -> "Senha incorreta" }
                    val extra = r.remainingBeforeDestruct?.let { " · $it tentativa(s) até a autodestruição" }.orEmpty()
                    message = name + extra
                    lockout = r.lockoutMs
                    clear++
                    shake.shake()
                }
                is AuthResult.LockedOut -> { lockout = r.remainingMs; clear++ }
                AuthResult.Wiped -> onWiped()
            }
            busy = false
        }
    }

    fun biometric() {
        val activity = context.findActivity() ?: return
        val cipher = auth.biometricUnlockCipher()
        if (cipher == null) {
            bioAvailable = false
            message = "Digite a senha (a biometria expirou)"
            return
        }
        runCatching {
            Biometrics.prompt(activity, "Abrir o Book", "Use sua biometria", cipher,
                onSuccess = { c ->
                    val p = auth.completeBiometricUnlock(c)
                    if (p != null) onSuccess(p, false) else { bioAvailable = false; message = "Biometria inválida. Use a senha." }
                },
                onFail = { err -> if (err != null) message = err },
            )
        }
    }

    LaunchedEffect(Unit) {
        if (autoBiometric && bioAvailable && lockout <= 0) {
            // Só abre a biometria com a tela realmente visível (evita erro ao voltar para o app).
            val activity = context.findActivity()
            if (activity != null) activity.lifecycle.withResumed { } else return@LaunchedEffect
            biometric()
        }
    }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Aviso antes do PIN: um app com permissão de acessibilidade desconhecido está ligado.
        val warned = com.pereiranord.book.ui.components.a11ySpiesPresent()
        com.pereiranord.book.ui.components.A11yWarning(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp))
        Spacer(Modifier.height(if (warned) 8.dp else 40.dp))
        BookLogo()
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(6.dp))
        val status = when {
            lockout > 0 -> "Muitas tentativas. Aguarde ${Fmt.countdown(lockout)}"
            message != null -> message!!
            else -> subtitle ?: ""
        }
        Text(
            status,
            color = if (lockout > 0 || error) BookColors.Danger else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 32.dp).height(44.dp),
        )
        Spacer(Modifier.height(16.dp))
        Box(contentAlignment = Alignment.Center) {
            SecretInput(
                type = type,
                onPin = { submit(Secrets.pin(it)) },
                onPattern = { submit(Secrets.pattern(it)) },
                onPassword = { submit(Secrets.password(it)) },
                enabled = !busy && lockout <= 0,
                clearSignal = clear,
                error = error,
                shakeOffset = shake.value,
                onBiometric = if (bioAvailable) ({ biometric() }) else null,
            )
            if (busy) CircularProgressIndicator(color = BookColors.Blue)
        }
        Spacer(Modifier.height(16.dp))
        footer()
        Spacer(Modifier.height(24.dp))
    }
}

private sealed interface LockStage {
    data object Lock : LockStage
    data object Recovery : LockStage
    data class NewCredential(val vault: Vault) : LockStage
    data class ShowCode(val vault: Vault, val code: String) : LockStage
}

/** Abre o cofre: adquire a instância e inicia a sessão principal. */
suspend fun openMainSession(payload: SlotPayload, viaPassword: Boolean) {
    val app = BookApp.instance
    val vault = withContext(Dispatchers.IO) { VaultRegistry.acquire(payload) }
    if (vault.isDecoy) {
        // Cofre falso: não abre a janela da biometria (ela abre o verdadeiro). Até a senha
        // verdadeira ser digitada de novo, a tela de bloqueio só aceita senha.
        Session.clearPasswordWindow()
        Session.open(vault, viaPassword = false)
        app.appScope.launch(Dispatchers.IO) {
            if (VaultRegistry.retain(vault)) {
                try { runCatching { com.pereiranord.book.core.vault.DecoyFacade.refresh(app, vault) } } finally { VaultRegistry.release(vault) }
            }
        }
    } else {
        Session.open(vault, viaPassword)
    }
    app.appScope.launch(Dispatchers.IO) {
        runCatching { VaultOps.purgeExpiredTrash(vault, app.settings.value.trashDays) }
        // Vídeo da câmera interrompido (app fechado no meio): entra no cofre agora.
        if (VaultRegistry.retain(vault)) {
            try { runCatching { com.pereiranord.book.core.camera.CameraStore.recoverOrphans(app, vault) } } finally { VaultRegistry.release(vault) }
        }
    }
}

@Composable
fun LockGate(onWiped: () -> Unit) {
    val app = BookApp.instance
    val scope = rememberCoroutineScope()
    var stage by remember { mutableStateOf<LockStage>(LockStage.Lock) }
    val reason by Session.lockReason.collectAsState()
    val minutes = app.settings.value.sessionMinutes

    when (val s = stage) {
        LockStage.Lock -> UnlockPanel(
            title = "Book",
            subtitle = if (reason == LockReason.SESSION_EXPIRED) "Sua sessão de ${if (minutes >= 60) "1 hora" else "$minutes minutos"} terminou. Digite a senha para continuar."
            else "Cofre trancado",
            autoBiometric = true,
            onSuccess = { payload, viaPw ->
                scope.launch { openMainSession(payload, viaPw) }
            },
            onWiped = onWiped,
            footer = { TextButton(onClick = { stage = LockStage.Recovery }) { Text("Esqueci a senha") } },
        )
        LockStage.Recovery -> RecoveryScreen(
            onBack = { stage = LockStage.Lock },
            onRecovered = { v -> stage = LockStage.NewCredential(v) },
            onWiped = onWiped,
        )
        is LockStage.NewCredential -> CredentialSetupFlow(
            title = "Crie um novo acesso",
            onDone = { type, secret ->
                scope.launch {
                    val ok = runCatching { app.auth.changeCredential(s.vault, type, secret) }
                    if (ok.isFailure) {
                        android.widget.Toast.makeText(app, ok.exceptionOrNull()?.message ?: "Erro ao salvar", android.widget.Toast.LENGTH_LONG).show()
                        stage = LockStage.Lock
                        VaultRegistry.release(s.vault)
                        return@launch
                    }
                    // Código novo aparece primeiro; só passa a valer depois de confirmado.
                    stage = LockStage.ShowCode(s.vault, com.pereiranord.book.core.vault.RecoveryCode.generate())
                }
            },
            onCancel = { VaultRegistry.release(s.vault); stage = LockStage.Lock },
        )
        is LockStage.ShowCode -> RecoveryCodeDisplay(
            code = s.code,
            title = "Novo código de recuperação",
            onConfirmed = {
                scope.launch {
                    runCatching { app.auth.commitRecovery(s.vault, s.code) }
                    app.settings.recoveryConfirmed = true
                    Session.open(s.vault, viaPassword = true)
                }
            },
        )
    }
}

@Composable
fun RecoveryScreen(onBack: () -> Unit, onRecovered: (Vault) -> Unit, onWiped: () -> Unit) {
    val app = BookApp.instance
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState())) {
        ScreenHeader(
            "Recuperar acesso",
            "Digite o código de recuperação de 24 caracteres que você anotou ao configurar o Book. Depois você cria uma nova senha.",
            onBack = onBack,
        )
        Spacer(Modifier.height(24.dp))
        PrivateTextField(code, { code = it }, "XXXX-XXXX-XXXX-XXXX-XXXX-XXXX", Modifier.padding(horizontal = 20.dp).fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        message?.let { Text(it, color = BookColors.Danger, modifier = Modifier.padding(horizontal = 24.dp)) }
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = {
                busy = true
                scope.launch {
                    when (val r = app.auth.withSecret(Secrets.recovery(code))) {
                        is AuthResult.Success -> {
                            val v = withContext(Dispatchers.IO) { VaultRegistry.acquire(r.payload) }
                            onRecovered(v)
                        }
                        is AuthResult.Wrong -> message = "Código incorreto" + (r.remainingBeforeDestruct?.let { " · $it tentativa(s) até a autodestruição" } ?: "")
                        is AuthResult.LockedOut -> message = "Muitas tentativas. Aguarde ${Fmt.countdown(r.remainingMs)}"
                        AuthResult.Wiped -> onWiped()
                    }
                    busy = false
                }
            },
            enabled = !busy && RecoveryCode.looksValid(code),
            modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(14.dp),
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("Recuperar acesso")
        }
        Spacer(Modifier.height(24.dp))
        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Sem o código não existe como recuperar: os arquivos ficam criptografados e nem o desenvolvedor tem acesso.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
