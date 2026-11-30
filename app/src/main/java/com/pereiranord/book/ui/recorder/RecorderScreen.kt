package com.pereiranord.book.ui.recorder

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.pereiranord.book.core.recorder.AudioRecorderEngine
import com.pereiranord.book.core.recorder.RecQuality
import com.pereiranord.book.core.recorder.RecStatus
import com.pereiranord.book.core.session.Session
import com.pereiranord.book.core.vault.VaultOps
import com.pereiranord.book.ui.components.CardShape
import com.pereiranord.book.ui.components.Fmt
import com.pereiranord.book.ui.components.InfoBanner
import com.pereiranord.book.ui.theme.BookColors
import com.pereiranord.book.ui.vault.LocalVault
import com.pereiranord.book.ui.vault.Routes
import com.pereiranord.book.ui.vault.TextInputDialog
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecorderScreen(nav: NavHostController) {
    val context = LocalContext.current
    val vault = LocalVault.current
    val scope = rememberCoroutineScope()
    val s by AudioRecorderEngine.state.collectAsState()
    var quality by rememberSaveable { mutableStateOf(s.quality) }
    var rename by remember { mutableStateOf(false) }

    fun has(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    var micOk by remember { mutableStateOf(has(Manifest.permission.RECORD_AUDIO)) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        Session.endExternal()
        micOk = has(Manifest.permission.RECORD_AUDIO)
        if (micOk) AudioRecorderEngine.start(context, vault, quality, null)
    }

    fun startRecording() {
        AudioRecorderEngine.clearLast()
        if (micOk) { AudioRecorderEngine.start(context, vault, quality, null); return }
        val perms = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        Session.beginExternal()
        permLauncher.launch(perms.toTypedArray())
    }

    Scaffold(
        containerColor = BookColors.Background,
        topBar = {
            TopAppBar(
                title = { Text("Gravador") },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BookColors.Background),
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val active = s.status == RecStatus.RECORDING || s.status == RecStatus.PAUSED
            Spacer(Modifier.height(16.dp))
            Text(
                Fmt.duration(s.elapsedMs),
                fontSize = 56.sp, fontWeight = FontWeight.Light,
                color = if (s.status == RecStatus.RECORDING) BookColors.Text else BookColors.TextMuted,
            )
            Text(
                when (s.status) {
                    RecStatus.RECORDING -> "Gravando…"
                    RecStatus.PAUSED -> "Pausado"
                    RecStatus.SAVING -> "Salvando no cofre…"
                    RecStatus.IDLE -> if (s.lastSaved != null) "Gravação salva" else "Pronto para gravar"
                },
                color = BookColors.TextMuted,
            )
            Spacer(Modifier.height(24.dp))
            LevelMeter(if (s.status == RecStatus.RECORDING) s.level else 0f)
            Spacer(Modifier.height(32.dp))

            when (s.status) {
                RecStatus.IDLE -> {
                    Box(
                        Modifier.size(96.dp).clip(CircleShape).background(Color(0xFFE53935)).clickable { startRecording() },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Outlined.Mic, "Gravar", tint = Color.White, modifier = Modifier.size(44.dp)) }
                    Spacer(Modifier.height(28.dp))
                    Column(Modifier.fillMaxWidth().background(BookColors.Surface, CardShape).padding(12.dp)) {
                        Text("Qualidade", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
                        RecQuality.entries.forEach { q ->
                            Row(Modifier.fillMaxWidth().clickable { quality = q }, verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = quality == q, onClick = { quality = q })
                                Text(q.label)
                            }
                        }
                    }
                }
                RecStatus.RECORDING, RecStatus.PAUSED -> Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(72.dp).clip(CircleShape).background(BookColors.SurfaceHighest).clickable {
                            if (s.status == RecStatus.PAUSED) AudioRecorderEngine.resume() else AudioRecorderEngine.pause()
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(if (s.status == RecStatus.PAUSED) Icons.Outlined.PlayArrow else Icons.Outlined.Pause, if (s.status == RecStatus.PAUSED) "Retomar" else "Pausar", tint = BookColors.Text, modifier = Modifier.size(34.dp))
                    }
                    Box(
                        Modifier.size(96.dp).clip(CircleShape).background(Color(0xFFE53935)).clickable { AudioRecorderEngine.stop() },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Outlined.Stop, "Parar e salvar", tint = Color.White, modifier = Modifier.size(44.dp)) }
                }
                RecStatus.SAVING -> CircularProgressIndicator()
            }

            s.lastSaved?.let { saved ->
                val current = vault.index.collectAsState().value.items.firstOrNull { it.id == saved.id } ?: saved
                Spacer(Modifier.height(24.dp))
                Column(Modifier.fillMaxWidth().background(BookColors.Surface, CardShape).padding(16.dp)) {
                    Text(current.name, style = MaterialTheme.typography.titleSmall)
                    Text("${Fmt.duration(current.durationMs)} · ${Fmt.bytes(current.size)} · criptografada", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { rename = true }) {
                            Icon(Icons.Outlined.DriveFileRenameOutline, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Renomear")
                        }
                        Button(onClick = { nav.navigate(Routes.viewer("kind-AUDIO", current.id)) }) {
                            Icon(Icons.Outlined.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Ouvir")
                        }
                    }
                }
                if (rename) {
                    TextInputDialog("Renomear gravação", current.name.removeSuffix(".aac"), onDismiss = { rename = false }) { n ->
                        rename = false
                        scope.launch { VaultOps.rename(vault, current.id, if (n.endsWith(".aac")) n else "$n.aac") }
                    }
                }
            }
            s.error?.let { Spacer(Modifier.height(16.dp)); InfoBanner(it, warning = true) }
            Spacer(Modifier.height(24.dp))
            Text(
                "O áudio é criptografado enquanto grava: nada fica salvo em claro. A gravação continua com a tela apagada ou com o Book trancado; use a notificação para pausar ou parar.",
                style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted, textAlign = TextAlign.Center,
            )
            if (s.status == RecStatus.IDLE) {
                TextButton(onClick = { nav.navigate(Routes.items("kind-AUDIO")) }) { Text("Ver todas as gravações") }
            }
        }
    }
}

@Composable
private fun LevelMeter(level: Float) {
    val l by animateFloatAsState(level, label = "nivel")
    Row(Modifier.height(64.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        val bars = 24
        repeat(bars) { i ->
            val center = 1f - kotlin.math.abs(i - bars / 2f) / (bars / 2f)
            val h = (6f + 58f * l * (0.35f + 0.65f * center)).coerceIn(6f, 64f)
            Box(Modifier.width(6.dp).height(h.dp).background(if (level > 0f) BookColors.Blue else BookColors.Outline, RoundedCornerShape(3.dp)))
        }
    }
}
