package com.pereiranord.book.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.pereiranord.book.BuildConfig
import com.pereiranord.book.core.releases.Release
import com.pereiranord.book.core.releases.ReleaseNotes
import com.pereiranord.book.ui.components.CardShape
import com.pereiranord.book.ui.theme.BookColors

/** Histórico de todas as versões do Book. */
@Composable
fun ReleasesScreen(nav: NavHostController) {
    SettingsPage("Novidades e versões", nav) {
        Spacer(Modifier.height(8.dp))
        Text("Versão instalada: ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium, color = BookColors.TextMuted)
        ReleaseNotes.all.forEach { r ->
            Column(Modifier.padding(top = 12.dp).fillMaxWidth().background(BookColors.Surface, CardShape).padding(16.dp)) {
                ReleaseBody(r, current = r.version == BuildConfig.VERSION_NAME)
            }
        }
    }
}

@Composable
private fun ReleaseBody(r: Release, current: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Versão ${r.version}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Text(if (current) "instalada" else r.date, style = MaterialTheme.typography.labelMedium, color = if (current) BookColors.BlueSoft else BookColors.TextMuted)
    }
    Text(r.title, style = MaterialTheme.typography.bodyMedium, color = BookColors.BlueSoft)
    Group("Novidades", r.added)
    Group("Correções", r.fixed)
    Group("Ainda não tinha", r.notYet)
}

@Composable
private fun Group(title: String, lines: List<String>) {
    if (lines.isEmpty()) return
    Spacer(Modifier.height(8.dp))
    Text(title, style = MaterialTheme.typography.titleSmall)
    lines.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 3.dp)) }
}

/** Aviso de novidades: aparece uma única vez depois de cada atualização. */
@Composable
fun WhatsNewDialog(onDismiss: () -> Unit, onHistory: () -> Unit) {
    val r = ReleaseNotes.latest
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BookColors.SurfaceHigh,
        title = { Text("Novidades da versão ${r.version}") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text(r.title, style = MaterialTheme.typography.bodyMedium, color = BookColors.BlueSoft)
                Group("Novidades", r.added)
                Group("Correções", r.fixed)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Entendi") } },
        dismissButton = { TextButton(onClick = onHistory) { Text("Ver histórico") } },
    )
}
