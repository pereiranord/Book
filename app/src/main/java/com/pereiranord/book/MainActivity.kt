package com.pereiranord.book

import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import com.pereiranord.book.core.session.LockReason
import com.pereiranord.book.core.session.Session
import com.pereiranord.book.ui.components.a11ySpiesPresent
import com.pereiranord.book.ui.components.hiddenFromA11y
import com.pereiranord.book.ui.lock.LockGate
import com.pereiranord.book.ui.onboarding.OnboardingFlow
import com.pereiranord.book.ui.theme.BookColors
import com.pereiranord.book.ui.theme.BookTheme
import com.pereiranord.book.ui.vault.VaultHost

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Bloqueia print/gravação de tela e deixa o app em branco na tela de apps recentes.
        if (!com.pereiranord.book.BuildConfig.SCREENSHOTS_FOR_TESTS) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        // Com disfarce ativo, a tela de recentes mostra o nome do disfarce, não "Book".
        val disguise = com.pereiranord.book.core.disguise.Disguise.current(this)
        if (disguise != com.pereiranord.book.core.disguise.DisguiseOption.DEFAULT) {
            @Suppress("DEPRECATION")
            setTaskDescription(android.app.ActivityManager.TaskDescription(disguise.label))
        }
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        setContent { BookTheme { BookRoot() } }
        Privacy.hideFromAccessibilitySpies(this)
    }

    override fun onResume() {
        super.onResume()
        // A permissão de acessibilidade pode ter sido ligada/desligada lá fora: confere toda vez.
        com.pereiranord.book.core.security.A11yGuard.apply(this)
    }
}

/**
 * Raiz: decide entre configuração inicial, tela de bloqueio e cofre aberto.
 * O conteúdo do cofre só existe na composição enquanto a sessão está aberta;
 * ao trancar, tudo é removido da tela na hora e a navegação volta para a tela inicial.
 */
@Composable
fun BookRoot() {
    val app = BookApp.instance
    val session by Session.state.collectAsState()
    val reason by Session.lockReason.collectAsState()
    var setUp by remember { mutableStateOf(app.auth.isSetUp()) }

    LaunchedEffect(reason) { if (reason == LockReason.WIPED) setUp = false }

    Surface(color = BookColors.Background, modifier = Modifier.fillMaxSize().hiddenFromA11y(a11ySpiesPresent())) {
        val s = session
        when {
            !setUp -> OnboardingFlow(onFinished = {
                setUp = app.auth.isSetUp()
                // Instalação nova: não mostra "novidades" de uma versão que a pessoa já está vendo.
                app.settings.whatsNewSeen = BuildConfig.VERSION_CODE
            })
            s is Session.State.Unlocked -> key(s.token) { VaultHost(s.vault) }
            else -> LockGate(onWiped = { setUp = false })
        }
    }
}

/** Proteções de tela contra outros apps. */
object Privacy {
    /**
     * Android 14+: apps com permissão de "acessibilidade" que NÃO são ferramentas de acessibilidade
     * de verdade (leitores de tela como o TalkBack são) deixam de ver ou tocar no conteúdo do Book:
     * nomes de arquivos, textos, botões. Junto com o bloqueio de print (FLAG_SECURE), isso impede
     * que um app malicioso leia a tela do cofre.
     */
    fun hideFromAccessibilitySpies(activity: android.app.Activity) {
        if (android.os.Build.VERSION.SDK_INT < 34 || BuildConfig.SCREENSHOTS_FOR_TESTS) return
        val sensitive = android.view.View.ACCESSIBILITY_DATA_SENSITIVE_YES
        activity.window.decorView.setAccessibilityDataSensitive(sensitive)
        activity.findViewById<android.view.ViewGroup>(android.R.id.content)?.let { content ->
            content.setAccessibilityDataSensitive(sensitive)
            for (i in 0 until content.childCount) content.getChildAt(i).setAccessibilityDataSensitive(sensitive)
        }
    }
}
