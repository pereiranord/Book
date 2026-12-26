package com.pereiranord.book.core.security

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import com.pereiranord.book.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Apps com permissão de "Acessibilidade" conseguem ler os textos da tela de outros apps
 * (nomes de arquivos, notas, o código de recuperação). Imagens e vídeos não: o FLAG_SECURE
 * deixa os prints deles pretos.
 *
 * Os leitores de tela de verdade (TalkBack, Voice Assistant da Samsung…) vêm com o sistema.
 * Quando há um app DESCONHECIDO com essa permissão, o Book fica invisível para a acessibilidade
 * (tela principal, diálogos, menus e painéis) e avisa a pessoa. No Android 14+ o Book já se esconde
 * de quem não é ferramenta de acessibilidade; aí só sobra o caso de um app de fora que se declara "ferramenta".
 */
object A11yGuard {
    data class Watcher(val pkg: String, val label: String)

    private val _watchers = MutableStateFlow<List<Watcher>>(emptyList())

    /** Apps de acessibilidade desconhecidos que poderiam ler o Book agora. */
    val watchers: StateFlow<List<Watcher>> = _watchers

    /** Um serviço de acessibilidade consegue ler o Book? */
    internal fun canReadBook(systemApp: Boolean, declaresTool: Boolean, sdk: Int): Boolean =
        !systemApp && (sdk < 34 || declaresTool)

    fun scan(context: Context): List<Watcher> {
        val am = context.getSystemService(AccessibilityManager::class.java) ?: return emptyList()
        val pm = context.packageManager
        val enabled = runCatching { am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK) }
            .getOrNull().orEmpty()
        return enabled.mapNotNull { info ->
            val si = info.resolveInfo?.serviceInfo ?: return@mapNotNull null
            if (si.packageName == context.packageName) return@mapNotNull null
            val ai = si.applicationInfo
            val system = ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            val tool = Build.VERSION.SDK_INT >= 31 && info.isAccessibilityTool
            if (!canReadBook(system, tool, Build.VERSION.SDK_INT)) null
            else Watcher(si.packageName, runCatching { ai.loadLabel(pm).toString() }.getOrDefault(si.packageName))
        }.distinctBy { it.pkg }
    }

    /**
     * Confere de novo (a pessoa pode ter ligado/desligado a permissão lá fora) e esconde
     * ou mostra as janelas do Book para a acessibilidade. Chamado em todo onResume.
     */
    fun apply(activity: Activity) {
        _watchers.value = scan(activity)
        val decor = activity.window.decorView
        shield(decor)
        shieldOtherWindows()
        // Diálogos, menus e painéis abrem em janelas próprias: quando a janela principal perde
        // o foco para uma delas, esconde as novas também (e segue conferindo enquanto estiverem abertas).
        if (decor.getTag(TAG_HOOKED) == null) {
            decor.setTag(TAG_HOOKED, true)
            decor.viewTreeObserver.addOnWindowFocusChangeListener { focused -> if (!focused) watchPopups(decor) }
        }
    }

    /**
     * Chamado uma vez ao abrir o app: toda tela Compose nova (a principal, diálogos, menus e painéis)
     * é protegida no instante em que entra na tela, antes do primeiro quadro, sem brecha para um
     * serviço de acessibilidade ler o conteúdo no meio do caminho.
     */
    @Suppress("VisibleForTests")
    fun install() {
        val previous = ViewRootForTest.onViewCreatedCallback
        ViewRootForTest.onViewCreatedCallback = { root ->
            previous?.invoke(root)
            root.view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = shield(v.rootView)
                override fun onViewDetachedFromWindow(v: View) {}
            })
        }
    }

    private val main = Handler(Looper.getMainLooper())

    private fun watchPopups(decor: View) {
        if (_watchers.value.isEmpty()) return
        shieldOtherWindows()
        main.postDelayed({ if (!decor.hasWindowFocus() && decor.isAttachedToWindow) watchPopups(decor) }, 250)
    }

    private fun shieldOtherWindows() {
        if (Build.VERSION.SDK_INT < 29) return
        runCatching { WindowInspector.getGlobalWindowViews() }.getOrNull()?.forEach { shield(it) }
    }

    /**
     * Liga/desliga a "cegueira" numa janela: ela passa a ter um único nó sem filhos nem texto,
     * e nenhum evento de dentro dela sai para os serviços de acessibilidade.
     */
    private fun shield(root: View) {
        val on = _watchers.value.isNotEmpty()
        if (on) {
            root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            root.accessibilityDelegate = Blind
        } else if (root.getTag(TAG_SHIELDED) == true) {
            root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            root.accessibilityDelegate = null
        }
        root.setTag(TAG_SHIELDED, on)
    }

    private object Blind : View.AccessibilityDelegate() {
        override fun getAccessibilityNodeProvider(host: View): AccessibilityNodeProvider = object : AccessibilityNodeProvider() {
            @Suppress("DEPRECATION")
            override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? =
                if (virtualViewId == HOST_VIEW_ID) AccessibilityNodeInfo.obtain(host) else null
        }

        override fun onRequestSendAccessibilityEvent(host: ViewGroup, child: View, event: AccessibilityEvent): Boolean = false
    }

    private val TAG_HOOKED = R.id.a11y_hooked
    private val TAG_SHIELDED = R.id.a11y_shielded

    /** "“App A” e “App B”" para o aviso. */
    fun names(list: List<Watcher>): String {
        val q = list.map { "“${it.label}”" }
        return if (q.size <= 1) q.joinToString() else q.dropLast(1).joinToString(", ") + " e " + q.last()
    }
}
