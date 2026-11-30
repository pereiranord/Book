package com.pereiranord.book.ui.vault

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pereiranord.book.core.media.TransferJob
import com.pereiranord.book.core.media.ZipExtractJob
import com.pereiranord.book.core.media.ImportManager
import com.pereiranord.book.core.media.ImportMode
import com.pereiranord.book.core.media.ImportProgress
import com.pereiranord.book.core.media.ImportStatus
import com.pereiranord.book.core.media.OriginalDeleter
import com.pereiranord.book.core.session.Session
import com.pereiranord.book.core.vault.Album
import com.pereiranord.book.ui.components.ConfirmDialog
import com.pereiranord.book.ui.components.Fmt
import com.pereiranord.book.ui.components.PrivateTextField
import com.pereiranord.book.ui.theme.BookColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Resultado da escolha "copiar ou mover" e do álbum de destino. */
data class ImportChoice(val mode: ImportMode, val albumId: String?, val newAlbumName: String?)

/** Pergunta sempre: copiar ou mover, e para qual álbum. */
@Composable
fun ImportModeDialog(
    count: Int,
    albums: List<Album>,
    allowMove: Boolean,
    moveUnavailableReason: String?,
    onConfirm: (ImportChoice) -> Unit,
    onDismiss: () -> Unit,
    presetAlbumId: String? = null,
    title: String? = null,
    copyTitle: String = "Copiar para o cofre",
    copyDesc: String = "O original continua onde está.",
    moveTitle: String = "Mover para o cofre",
    moveDesc: String = "Cada original é apagado assim que sua cópia criptografada fica pronta.",
    confirmText: String = "Guardar",
    initialNewAlbumName: String? = null,
) {
    var mode by remember { mutableStateOf<ImportMode?>(null) }
    var albumId by remember { mutableStateOf(presetAlbumId) }
    var creating by remember { mutableStateOf(initialNewAlbumName != null) }
    var newName by remember { mutableStateOf(initialNewAlbumName.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BookColors.SurfaceHigh,
        title = { Text(title ?: "Guardar $count ${if (count == 1) "arquivo" else "arquivos"}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("O que fazer com o original?", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                ModeOption(Icons.Outlined.ContentCopy, copyTitle, copyDesc, mode == ImportMode.COPY, true) { mode = ImportMode.COPY }
                Spacer(Modifier.height(8.dp))
                ModeOption(
                    Icons.AutoMirrored.Outlined.DriveFileMove, moveTitle,
                    if (allowMove) moveDesc else (moveUnavailableReason ?: "Indisponível"),
                    mode == ImportMode.MOVE, allowMove,
                ) { mode = ImportMode.MOVE }
                Spacer(Modifier.height(16.dp))
                Text("Álbum", style = MaterialTheme.typography.titleSmall)
                Column(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState())) {
                    AlbumRadio("Sem álbum", albumId == null && !creating) { albumId = null; creating = false }
                    albums.forEach { a -> AlbumRadio(a.name, albumId == a.id && !creating) { albumId = a.id; creating = false } }
                    AlbumRadio("+ Novo álbum", creating) { creating = true }
                }
                if (creating) {
                    Spacer(Modifier.height(8.dp))
                    PrivateTextField(newName, { newName = it }, "Nome do álbum", Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = mode != null && (!creating || newName.isNotBlank()),
                onClick = { onConfirm(ImportChoice(mode!!, if (creating) null else albumId, if (creating) newName else null)) },
            ) { Text(confirmText) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun ModeOption(icon: ImageVector, title: String, desc: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .border(if (selected) 2.dp else 1.dp, if (selected) BookColors.Blue else BookColors.Outline, shape)
            .background(if (selected) BookColors.BlueDeep.copy(alpha = 0.35f) else BookColors.Surface, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (enabled) BookColors.BlueSoft else BookColors.Outline)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) BookColors.Text else BookColors.TextMuted, style = MaterialTheme.typography.bodyLarge)
            Text(desc, color = BookColors.TextMuted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun AlbumRadio(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Cartão de progresso da importação (pausar, retomar, cancelar) e exclusão dos originais ao mover. */
@Composable
fun ImportProgressCard(modifier: Modifier = Modifier) {
    val job by ImportManager.current.collectAsState()
    val j = job ?: return
    ImportJobCard(j, modifier, onDismiss = { ImportManager.dismiss() })
}

@Composable
fun ImportJobCard(job: TransferJob, modifier: Modifier = Modifier, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val p by job.progress.collectAsState()
    var confirmCancel by remember { mutableStateOf(false) }
    var deleteResult by remember(job.id) { mutableStateOf(job.originalsResult) }

    val deleteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        Session.endExternal()
        deleteResult = if (r.resultCode == android.app.Activity.RESULT_OK) "Originais apagados da galeria." else "Os originais não foram apagados (você recusou)."
        job.originalsResult = deleteResult
    }

    // Modo "mover": apaga os originais somente dos arquivos que já estão seguros no cofre.
    LaunchedEffect(p.status, job.id) {
        if (p.status != ImportStatus.RUNNING && p.mode == ImportMode.MOVE && !job.originalsHandled && p.imported.isNotEmpty()) {
            job.originalsHandled = true
            val plan = withContext(Dispatchers.IO) { OriginalDeleter.prepare(context, p.imported.map { it.uri }) }
            val parts = mutableListOf<String>()
            if (plan.deletedDirectly + p.deletedAlready > 0) parts += "${plan.deletedDirectly + p.deletedAlready} original(is) apagado(s)."
            if (plan.failed.isNotEmpty()) parts += "${plan.failed.size} original(is) não puderam ser apagados pelo Book; apague manualmente."
            deleteResult = parts.joinToString(" ").ifEmpty { null }
            job.originalsResult = deleteResult
            plan.systemRequest?.let {
                Session.beginExternal()
                deleteLauncher.launch(IntentSenderRequest.Builder(it).build())
            }
        }
    }

    Column(
        modifier
            .padding(12.dp)
            .fillMaxWidth()
            .background(BookColors.SurfaceHighest, RoundedCornerShape(18.dp))
            .border(1.dp, BookColors.Outline, RoundedCornerShape(18.dp))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(job.title(p), style = MaterialTheme.typography.titleSmall)
                val sub = when (p.status) {
                    ImportStatus.RUNNING -> if (p.paused) "Pausado · ${p.currentName}" else p.currentName
                    else -> listOfNotNull(
                        p.errorMessage,
                        if (p.failed > 0) "${p.failed} falharam: ${p.errors.take(3).joinToString()}" else null,
                        deleteResult ?: if (p.deletedAlready > 0 && p.imported.isEmpty()) (if (job is ZipExtractJob) "ZIP original apagado." else "${p.deletedAlready} original(is) apagado(s).") else null,
                        p.keptOriginalReason,
                    ).joinToString(" ")
                }
                if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (p.status == ImportStatus.RUNNING) {
                IconButton(onClick = { if (p.paused) job.resume() else job.pause() }) {
                    Icon(if (p.paused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause, if (p.paused) "Retomar" else "Pausar")
                }
                IconButton(onClick = { confirmCancel = true }) { Icon(Icons.Outlined.Stop, "Cancelar", tint = BookColors.Danger) }
            } else {
                IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "Fechar") }
            }
        }
        if (p.status == ImportStatus.RUNNING) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(progress = { p.fraction }, modifier = Modifier.fillMaxWidth(), color = BookColors.Blue, trackColor = BookColors.Outline)
            Spacer(Modifier.height(4.dp))
            Text(
                if (p.unknownTotal) "${p.done} extraído(s) · ${Fmt.bytes(p.bytesDone)} de ${Fmt.bytes(p.bytesTotal)} lidos do ZIP"
                else "${p.done} de ${p.total} · ${Fmt.bytes(p.bytesDone)} de ${Fmt.bytes(p.bytesTotal)}" +
                    if (p.deletedAlready > 0) " · ${p.deletedAlready} original(is) já apagado(s)" else "",
                style = MaterialTheme.typography.labelSmall, color = BookColors.TextMuted,
            )
        }
    }

    if (p.status == ImportStatus.RUNNING && p.needsPassword) {
        ZipPasswordDialog(wrong = p.wrongPassword, onSubmit = { job.providePassword(it) }, onCancel = { job.cancel() })
    }

    if (confirmCancel) {
        ConfirmDialog(
            title = "Cancelar transferência?",
            text = "O arquivo que está sendo copiado agora é descartado. Os ${p.done} já concluídos continuam no cofre" +
                if (p.mode == ImportMode.MOVE) " (e só os originais deles serão apagados)." else ".",
            confirm = "Cancelar transferência",
            dismiss = "Continuar",
            danger = true,
            onConfirm = { scope.launch { job.cancel() } },
            onDismiss = { confirmCancel = false },
        )
    }
}

/** Senha do ZIP: campo oculto, teclado sem aprendizado; a senha não é guardada. */
@Composable
private fun ZipPasswordDialog(wrong: Boolean, onSubmit: (CharArray) -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = {},
        containerColor = BookColors.SurfaceHigh,
        title = { Text("ZIP com senha") },
        text = {
            Column {
                Text(if (wrong) "Senha incorreta. Tente de novo." else "Este ZIP é protegido. Digite a senha dele para extrair.",
                    color = if (wrong) BookColors.Danger else BookColors.TextMuted)
                Spacer(Modifier.height(12.dp))
                androidx.compose.material3.OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true, label = { Text("Senha do ZIP") },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(enabled = text.isNotEmpty(), onClick = { onSubmit(text.toCharArray()); text = "" }) { Text("Extrair") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } },
    )
}

