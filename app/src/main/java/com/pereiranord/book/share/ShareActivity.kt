package com.pereiranord.book.share

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import com.pereiranord.book.BookApp
import com.pereiranord.book.core.media.ImportJob
import com.pereiranord.book.core.media.ImportSource
import com.pereiranord.book.core.media.ImportStatus
import com.pereiranord.book.core.media.OriginalDeleter
import com.pereiranord.book.core.vault.SlotPayload
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.core.vault.VaultOps
import com.pereiranord.book.core.vault.VaultRegistry
import com.pereiranord.book.ui.lock.BookLogo
import com.pereiranord.book.ui.lock.UnlockPanel
import com.pereiranord.book.ui.theme.BookColors
import com.pereiranord.book.ui.components.hiddenFromA11y
import com.pereiranord.book.ui.theme.BookTheme
import com.pereiranord.book.ui.vault.ImportJobCard
import com.pereiranord.book.ui.vault.ImportModeDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Estado da tela de compartilhamento (sobrevive à rotação). */
class ShareViewModel : ViewModel() {
    val gate = ShareGate()
    var uris: List<Uri> = emptyList()
    var vault: Vault? = null
    var job by mutableStateOf<ImportJob?>(null)
    var stageTick by mutableStateOf(0)

    fun bump() { stageTick++ }

    fun releaseVault() {
        vault?.let { VaultRegistry.release(it) }
        vault = null
    }

    override fun onCleared() {
        releaseVault()
    }
}

/**
 * Recebe arquivos de outros apps. Proteções:
 * - tela separada do cofre: não dá acesso à galeria nem a outros arquivos;
 * - autenticação obrigatória a cada compartilhamento, mesmo com o cofre aberto;
 * - nada é lido antes da senha; sair antes de confirmar descarta tudo.
 */
class ShareActivity : FragmentActivity() {
    private val vm: ShareViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!com.pereiranord.book.BuildConfig.SCREENSHOTS_FOR_TESTS) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        if (vm.uris.isEmpty()) vm.uris = extractUris(intent)
        setContent {
            BookTheme {
                Surface(color = BookColors.Background, modifier = Modifier.hiddenFromA11y(com.pereiranord.book.ui.components.a11ySpiesPresent())) { ShareRoot(vm, ::finish) }
            }
        }
        com.pereiranord.book.Privacy.hideFromAccessibilitySpies(this)
    }

    override fun onResume() {
        super.onResume()
        com.pereiranord.book.core.security.A11yGuard.apply(this)
    }

    override fun onStop() {
        super.onStop()
        // Saiu antes de importar → descarta. Durante a importação, ela termina em segundo plano.
        if (!isChangingConfigurations && vm.gate.stage != ShareGate.Stage.IMPORTING) {
            vm.gate.onLeave()
            vm.releaseVault()
            finish()
        }
    }

    private fun extractUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        val out = LinkedHashSet<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { out += it }
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { out += it }
        }
        intent.clipData?.let { c -> for (i in 0 until c.itemCount) c.getItemAt(i).uri?.let { out += it } }
        // Somente URIs de conteúdo (nunca file:// de outros apps).
        return out.filter { it.scheme == "content" }
    }
}

@Composable
private fun ShareRoot(vm: ShareViewModel, finish: () -> Unit) {
    val app = BookApp.instance
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    @Suppress("UNUSED_VARIABLE") val tick = vm.stageTick
    var sources by androidx.compose.runtime.remember { mutableStateOf<List<ImportSource>?>(null) }

    fun discard() {
        vm.gate.onCancel()
        vm.releaseVault()
        finish()
    }

    when {
        !app.auth.isSetUp() -> Message("O Book ainda não foi configurado", "Abra o Book e crie seu acesso antes de guardar arquivos.", finish)
        vm.uris.isEmpty() -> Message("Nada para guardar", "Só arquivos (fotos, vídeos, documentos, áudios) podem ser enviados ao Book.", finish)
        else -> when (vm.gate.stage) {
            ShareGate.Stage.NEEDS_AUTH -> {
                BackHandler { discard() }
                UnlockPanel(
                    title = "Guardar no Book",
                    subtitle = "${vm.uris.size} arquivo(s) recebido(s). Confirme seu acesso.",
                    autoBiometric = true,
                    onSuccess = { payload: SlotPayload, _ ->
                        scope.launch {
                            vm.vault = withContext(Dispatchers.IO) { VaultRegistry.acquire(payload) }
                            if (vm.gate.onAuthenticated()) vm.bump() else discard()
                        }
                    },
                    onWiped = { finish() },
                    footer = { TextButton(onClick = { discard() }) { Text("Cancelar") } },
                )
            }
            ShareGate.Stage.CHOOSING -> {
                BackHandler { discard() }
                val vault = vm.vault ?: run { discard(); return }
                LaunchedEffect(Unit) {
                    if (vm.gate.mayReadContent) sources = withContext(Dispatchers.IO) { vm.uris.map { ImportJob.describe(context, it) } }
                }
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { BookLogo(96) }
                val index by vault.index.collectAsState()
                val src = sources
                if (src == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                } else {
                    ImportModeDialog(
                        count = src.size,
                        albums = index.albums,
                        allowMove = src.all { OriginalDeleter.isMediaStore(it.uri) },
                        moveUnavailableReason = "O app de origem não permite que o Book apague o original. Apague manualmente depois, se quiser.",
                        onDismiss = { discard() },
                        onConfirm = { choice ->
                            scope.launch {
                                val albumId = choice.newAlbumName?.let { VaultOps.createAlbum(vault, it).id } ?: choice.albumId
                                if (!vm.gate.onImportStarted() || !VaultRegistry.retain(vault)) { discard(); return@launch }
                                val job = ImportJob(context.applicationContext, vault, src, choice.mode, albumId)
                                job.start(app.appScope)
                                vm.job = job
                                vm.bump()
                            }
                        },
                    )
                }
            }
            ShareGate.Stage.IMPORTING, ShareGate.Stage.DONE -> {
                val job = vm.job ?: run { finish(); return }
                val p by job.progress.collectAsState()
                LaunchedEffect(p.status) { if (p.status != ImportStatus.RUNNING) { vm.gate.onImportFinished(); vm.releaseVault() } }
                Column(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    BookLogo(80)
                    Spacer(Modifier.height(16.dp))
                    ImportJobCard(job, onDismiss = finish)
                    if (p.status != ImportStatus.RUNNING) {
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = finish, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) { Text("Concluir") }
                    }
                }
            }
            ShareGate.Stage.DISCARDED -> LaunchedEffect(Unit) { finish() }
        }
    }
}

@Composable
private fun Message(title: String, text: String, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize().systemBarsPadding().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        BookLogo(80)
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(text, color = BookColors.TextMuted, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onClose) { Text("Fechar") }
    }
}
