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
import com.pereiranord.book.ui.lock.LockGate
import com.pereiranord.book.ui.onboarding.OnboardingFlow
import com.pereiranord.book.ui.theme.BookColors
import com.pereiranord.book.ui.theme.BookTheme
import com.pereiranord.book.ui.vault.VaultHost

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Bloqueia print/gravação de tela e deixa o app em branco na tela de apps recentes.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        // Com disfarce ativo, a tela de recentes mostra o nome do disfarce, não "Book".
        val disguise = com.pereiranord.book.core.disguise.Disguise.current(this)
        if (disguise != com.pereiranord.book.core.disguise.DisguiseOption.DEFAULT) {
            @Suppress("DEPRECATION")
            setTaskDescription(android.app.ActivityManager.TaskDescription(disguise.label))
        }
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        setContent { BookTheme { BookRoot() } }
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

    Surface(color = BookColors.Background, modifier = Modifier.fillMaxSize()) {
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
