package com.pereiranord.book.ui.components

import android.content.Intent
import android.provider.Settings
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.pereiranord.book.core.security.A11yGuard

/** Há um app de acessibilidade desconhecido ligado agora? (ver [A11yGuard]) */
@Composable
fun a11ySpiesPresent(): Boolean {
    val w by A11yGuard.watchers.collectAsState()
    return w.isNotEmpty()
}

/**
 * Esconde tudo o que está dentro da árvore de acessibilidade, para nenhum app ler
 * os textos. Só é usado enquanto há um app de acessibilidade desconhecido ligado,
 * então quem usa só o TalkBack continua com tudo acessível.
 */
fun Modifier.hiddenFromA11y(hidden: Boolean): Modifier = if (hidden) this.clearAndSetSemantics { } else this

/** Aviso na tela de bloqueio e na tela inicial quando há um app desses ligado. */
@Composable
fun A11yWarning(modifier: Modifier = Modifier) {
    val w by A11yGuard.watchers.collectAsState()
    if (w.isEmpty()) return
    val context = LocalContext.current
    val one = w.size == 1
    InfoBanner(
        "${A11yGuard.names(w)} ${if (one) "tem" else "têm"} acesso à Acessibilidade e ${if (one) "poderia" else "poderiam"} ler a tela. " +
            "O Book se escondeu ${if (one) "dele" else "deles"}. Não reconhece? Desative.",
        modifier,
        warning = true,
    ) {
        TextButton(onClick = {
            runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }) { Text("Desativar") }
    }
}
