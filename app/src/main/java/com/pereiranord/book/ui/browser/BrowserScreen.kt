package com.pereiranord.book.ui.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.view.inputmethod.InputMethodManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebViewDatabase
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation.NavHostController
import com.pereiranord.book.BookApp
import com.pereiranord.book.core.browser.AdBlock
import com.pereiranord.book.core.browser.DownloadRequest
import com.pereiranord.book.core.browser.UrlInput
import com.pereiranord.book.core.media.ImportManager
import com.pereiranord.book.core.vault.Bookmark
import com.pereiranord.book.core.vault.BrowserData
import com.pereiranord.book.core.vault.HistoryEntry
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.ui.components.ConfirmDialog
import com.pereiranord.book.ui.components.Fmt
import com.pereiranord.book.ui.components.PrivateTextField
import com.pereiranord.book.ui.theme.BookColors
import com.pereiranord.book.ui.vault.LocalVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream

/** Marca que o navegador deixou dados do WebView para limpar (caso o app tenha sido fechado no meio). */
object BrowserCleanup {
    private const val PREF = "browser"
    fun markDirty(context: Context) = context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean("dirty", true).commit()
    fun isDirty(context: Context) = context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean("dirty", false)

    /** Apaga cookies, armazenamento, cache e formulários do WebView. Chamar na thread principal. */
    fun wipe(context: Context, view: WebView? = null) {
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
            WebViewDatabase.getInstance(context).clearHttpAuthUsernamePassword()
            view?.clearCache(true); view?.clearHistory(); view?.clearFormData()
            if (view == null) WebView(context).apply { clearCache(true); destroy() }
        }
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean("dirty", false).commit()
    }
}

private fun restoreCookies(data: BrowserData) {
    val cm = CookieManager.getInstance()
    data.cookies.forEach { (host, cookieStr) ->
        cookieStr.split(";").map { it.trim() }.filter { it.contains('=') }.forEach { pair ->
            cm.setCookie("https://$host", "$pair; Path=/; Secure")
        }
    }
    cm.flush()
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(nav: NavHostController) {
    val vault = LocalVault.current
    val app = BookApp.instance
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val data by vault.browser.value.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var address by remember { mutableStateOf("") }
    var currentUrl by remember { mutableStateOf("") }
    var pageTitle by remember { mutableStateOf("") }
    var progress by remember { mutableIntStateOf(100) }
    var canBack by remember { mutableStateOf(false) }
    var canForward by remember { mutableStateOf(false) }
    var blocked by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    var settingsDialog by remember { mutableStateOf(false) }
    var historySheet by remember { mutableStateOf(false) }
    var editingAddress by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    val visitedHosts = remember { mutableSetOf<String>() }
    val dataNow = remember { arrayOf(data) }
    dataNow[0] = data

    val webView = remember {
        if (BrowserCleanup.isDirty(context)) BrowserCleanup.wipe(context)
        BrowserCleanup.markDirty(context)
        if (vault.browser.value.value.keepData) restoreCookies(vault.browser.value.value)
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.setGeolocationEnabled(false)
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.setSupportMultipleWindows(false)
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.mediaPlaybackRequiresUserGesture = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) settings.safeBrowsingEnabled = true
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
        }
    }

    fun go(input: String) {
        val url = UrlInput.resolve(input)
        if (url.isNotEmpty()) {
            editingAddress = false
            // Fecha o teclado e tira o foco da barra de endereço.
            (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(webView.windowToken, 0)
            webView.requestFocus()
            webView.loadUrl(url)
        }
    }

    fun goHome() {
        webView.loadUrl("about:blank"); currentUrl = ""; address = ""; pageTitle = ""; loadError = null
    }

    DisposableEffect(webView) {
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                return when {
                    url.startsWith("https://", true) -> false
                    url.startsWith("http://", true) -> { view.loadUrl(UrlInput.upgrade(url)); true }
                    else -> { scope.launch { snackbar.showSnackbar("Link para outro app bloqueado (privacidade)") }; true }
                }
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (dataNow[0].adBlock && !request.isForMainFrame && AdBlock.isBlocked(request.url.host)) {
                    blocked++
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                val blank = url == "about:blank"
                currentUrl = url; loadError = null
                if (!editingAddress) address = if (blank) "" else url
                if (blank) pageTitle = ""
                canBack = view.canGoBack(); canForward = view.canGoForward()
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!request.isForMainFrame) return
                loadError = describeError(error.errorCode, error.description?.toString())
                pageTitle = ""
            }

            override fun onPageFinished(view: WebView, url: String) {
                val blank = url == "about:blank"
                currentUrl = url
                pageTitle = if (blank || loadError != null) "" else view.title.orEmpty()
                if (!editingAddress) address = if (blank) "" else url
                canBack = view.canGoBack(); canForward = view.canGoForward()
                if (loadError != null) return
                UrlInput.hostOf(url)?.let { visitedHosts += it }
                if (dataNow[0].keepData && UrlInput.isWeb(url)) {
                    val title = view.title.orEmpty()
                    app.appScope.launch(Dispatchers.IO) {
                        runCatching {
                            vault.browser.update { d ->
                                if (d.history.lastOrNull()?.url == url) d
                                else d.copy(history = (d.history + HistoryEntry(url, title, System.currentTimeMillis())).takeLast(500))
                            }
                        }
                    }
                }
            }

            @SuppressLint("WebViewClientOnReceivedSslError")
            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel() // nunca aceita certificado inválido
                scope.launch { snackbar.showSnackbar("Certificado inválido: página bloqueada") }
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) { progress = newProgress }
            override fun onReceivedTitle(view: WebView, title: String?) { if (loadError == null && view.url != "about:blank") pageTitle = title.orEmpty() }
            override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) { callback?.invoke(origin, false, false) }
            override fun onPermissionRequest(request: PermissionRequest) { request.deny() }
            override fun onShowFileChooser(w: WebView?, cb: ValueCallback<Array<android.net.Uri>>?, p: FileChooserParams?): Boolean {
                cb?.onReceiveValue(null)
                scope.launch { snackbar.showSnackbar("Envio de arquivos não é suportado no navegador privado") }
                return true
            }
        }
        webView.setDownloadListener { url, userAgent, contentDisposition, mimetype, contentLength ->
            if (!UrlInput.isWeb(url)) {
                scope.launch { snackbar.showSnackbar("Este tipo de download não é suportado") }
                return@setDownloadListener
            }
            val req = DownloadRequest(url, userAgent, contentDisposition, mimetype, contentLength, CookieManager.getInstance().getCookie(url), currentUrl.takeIf { it.isNotBlank() })
            val job = ImportManager.startDownload(context, app.appScope, vault, req)
            scope.launch { snackbar.showSnackbar(if (job != null) "Baixando direto para o cofre…" else "Aguarde a transferência atual terminar") }
        }
        onDispose {
            // Ao sair (ou ao trancar o cofre): guarda os logins criptografados, se escolhido, e apaga o WebView.
            val d = dataNow[0]
            if (d.keepData) {
                val cm = CookieManager.getInstance()
                val hosts = visitedHosts + d.cookies.keys
                val map = hosts.associateWith { cm.getCookie("https://$it").orEmpty() }.filterValues { it.isNotBlank() }
                app.appScope.launch(Dispatchers.IO) { runCatching { vault.browser.update { it.copy(cookies = map) } } }
            }
            BrowserCleanup.wipe(context, webView)
            webView.stopLoading()
            webView.destroy()
        }
    }

    BackHandler(enabled = canBack || currentUrl.isNotEmpty()) {
        if (webView.canGoBack()) webView.goBack() else goHome()
    }

    val isBookmarked = data.bookmarks.any { it.url == currentUrl }
    val showStart = currentUrl.isEmpty() || currentUrl == "about:blank"

    Column(Modifier.fillMaxSize().background(BookColors.Background).statusBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.Outlined.Close, "Fechar navegador") }
            Box(Modifier.weight(1f)) {
                PrivateTextField(address, { address = it; editingAddress = true }, "Pesquisar ou digitar endereço", Modifier.fillMaxWidth(), onDone = { go(address) })
            }
            IconButton(onClick = { if (progress < 100) webView.stopLoading() else webView.reload() }) {
                Icon(if (progress < 100) Icons.Outlined.Close else Icons.Outlined.Refresh, if (progress < 100) "Parar" else "Recarregar")
            }
        }
        if (progress < 100) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().height(2.dp), color = BookColors.Blue, trackColor = BookColors.Background)

        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())
            if (showStart) StartPage(
                data, onOpen = { go(it) },
                onRemove = { url -> scope.launch { vault.browser.update { d -> d.copy(bookmarks = d.bookmarks.filterNot { it.url == url }) } } },
                modifier = Modifier.fillMaxSize().background(BookColors.Background),
            )
            else loadError?.let { err ->
                ErrorPage(err, UrlInput.hostOf(currentUrl).orEmpty(), onRetry = { loadError = null; webView.reload() }, modifier = Modifier.fillMaxSize().background(BookColors.Background))
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        }

        Row(Modifier.fillMaxWidth().background(BookColors.Surface).navigationBarsPadding().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(enabled = canBack, onClick = { webView.goBack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") }
            IconButton(enabled = canForward, onClick = { webView.goForward() }) { Icon(Icons.AutoMirrored.Outlined.ArrowForward, "Avançar") }
            IconButton(onClick = { goHome() }) { Icon(Icons.Outlined.Home, "Início") }
            IconButton(enabled = !showStart, onClick = {
                val url = currentUrl; val title = pageTitle.ifBlank { UrlInput.hostOf(url) ?: url }
                scope.launch {
                    vault.browser.update { d -> if (d.bookmarks.any { it.url == url }) d.copy(bookmarks = d.bookmarks.filterNot { it.url == url }) else d.copy(bookmarks = d.bookmarks + Bookmark(url, title, System.currentTimeMillis())) }
                }
            }) { Icon(if (isBookmarked) Icons.Filled.Star else Icons.Outlined.StarBorder, if (isBookmarked) "Remover dos favoritos" else "Favoritar", tint = if (isBookmarked) BookColors.Warning else BookColors.Text) }
            Spacer(Modifier.weight(1f))
            if (data.adBlock && blocked > 0) {
                Icon(Icons.Outlined.Shield, null, tint = BookColors.Success, modifier = Modifier.size(16.dp))
                Text(" $blocked", style = MaterialTheme.typography.labelSmall, color = BookColors.Success)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "Mais") }
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Histórico") }, leadingIcon = { Icon(Icons.Outlined.History, null) }, onClick = { menu = false; historySheet = true })
                    DropdownMenuItem(text = { Text("Privacidade do navegador") }, leadingIcon = { Icon(Icons.Outlined.Tune, null) }, onClick = { menu = false; settingsDialog = true })
                }
            }
        }
    }

    if (settingsDialog) BrowserSettingsDialog(vault, data, onWipe = {
        BrowserCleanup.wipe(context, webView); BrowserCleanup.markDirty(context)
        scope.launch { vault.browser.update { it.copy(cookies = emptyMap(), history = emptyList()) }; snackbar.showSnackbar("Dados do navegador apagados") }
    }, onDismiss = { settingsDialog = false })
    if (historySheet) HistoryDialog(vault, data, onOpen = { historySheet = false; go(it) }, onDismiss = { historySheet = false })
}

private fun describeError(code: Int, description: String?): String = when (code) {
    WebViewClient.ERROR_HOST_LOOKUP -> "Endereço não encontrado ou sem internet."
    WebViewClient.ERROR_CONNECT, WebViewClient.ERROR_TIMEOUT -> "Não foi possível conectar ao site (sem internet ou site fora do ar)."
    WebViewClient.ERROR_FAILED_SSL_HANDSHAKE -> "A conexão segura com o site falhou."
    WebViewClient.ERROR_UNSAFE_RESOURCE -> "Página bloqueada pela Navegação segura (site perigoso)."
    else -> description?.takeIf { it.isNotBlank() }?.let { "Erro ao abrir a página ($it)." } ?: "Erro ao abrir a página."
}

@Composable
private fun ErrorPage(message: String, host: String, onRetry: () -> Unit, modifier: Modifier) {
    Column(modifier.padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Outlined.CloudOff, null, tint = BookColors.TextMuted, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(12.dp))
        Text("Não foi possível abrir a página", style = MaterialTheme.typography.titleMedium)
        if (host.isNotEmpty()) Text(host, style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted, modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(8.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium, color = BookColors.TextMuted, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        TextButton(onClick = onRetry) { Text("Tentar de novo") }
    }
}

@Composable
private fun StartPage(data: BrowserData, onOpen: (String) -> Unit, onRemove: (String) -> Unit, modifier: Modifier) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Lock, null, tint = BookColors.BlueSoft)
            Spacer(Modifier.width(8.dp))
            Text("Navegador privado", style = MaterialTheme.typography.titleLarge)
        }
        Text(
            if (data.keepData) "Histórico e logins são guardados criptografados no cofre." else "Nada é guardado: ao fechar, tudo é apagado.",
            style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted, modifier = Modifier.padding(top = 4.dp),
        )
        Text("Só HTTPS · anúncios e rastreadores ${if (data.adBlock) "bloqueados" else "liberados"} · downloads vão direto para o cofre",
            style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
        Spacer(Modifier.height(20.dp))
        Text("Favoritos", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        if (data.bookmarks.isEmpty()) Text("Toque na estrela numa página para guardar aqui.", color = BookColors.TextMuted, style = MaterialTheme.typography.bodySmall)
        data.bookmarks.sortedByDescending { it.addedAt }.forEach { b ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onOpen(b.url) }.padding(vertical = 10.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(BookColors.BlueDeep), contentAlignment = Alignment.Center) {
                    Text((UrlInput.hostOf(b.url) ?: "?").removePrefix("www.").take(1).uppercase(), color = BookColors.BlueSoft, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(b.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(UrlInput.hostOf(b.url).orEmpty(), style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                }
                IconButton(onClick = { onRemove(b.url) }) { Icon(Icons.Outlined.Close, "Remover favorito", tint = BookColors.TextMuted) }
            }
        }
    }
}

@Composable
private fun BrowserSettingsDialog(vault: Vault, data: BrowserData, onWipe: () -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var confirmWipe by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BookColors.SurfaceHigh,
        title = { Text("Privacidade do navegador") },
        text = {
            Column {
                Row(Modifier.fillMaxWidth().clickable { scope.launch { vault.browser.update { it.copy(keepData = false, cookies = emptyMap(), history = emptyList()) } } }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = !data.keepData, onClick = { scope.launch { vault.browser.update { it.copy(keepData = false, cookies = emptyMap(), history = emptyList()) } } })
                    Column { Text("Apagar tudo ao fechar"); Text("Sem histórico; você sai das contas ao fechar.", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted) }
                }
                Row(Modifier.fillMaxWidth().clickable { scope.launch { vault.browser.update { it.copy(keepData = true) } } }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = data.keepData, onClick = { scope.launch { vault.browser.update { it.copy(keepData = true) } } })
                    Column { Text("Guardar histórico e logins"); Text("Criptografados no cofre; continuam logados na próxima vez.", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted) }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Bloquear anúncios e rastreadores"); Text("Lista embutida, nada é baixado.", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted) }
                    Switch(checked = data.adBlock, onCheckedChange = { on -> scope.launch { vault.browser.update { it.copy(adBlock = on) } } })
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Enquanto o navegador está aberto, o motor do Android (WebView) mantém cookies e cache na área privada do app; ao fechar, o Book apaga tudo isso.",
                    style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted,
                )
                TextButton(onClick = { confirmWipe = true }) { Text("Apagar dados do navegador agora", color = BookColors.Danger) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )
    if (confirmWipe) ConfirmDialog("Apagar dados do navegador?", "Histórico e logins guardados serão apagados (favoritos continuam).", "Apagar", danger = true,
        onConfirm = onWipe, onDismiss = { confirmWipe = false })
}

@Composable
private fun HistoryDialog(vault: Vault, data: BrowserData, onOpen: (String) -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BookColors.SurfaceHigh,
        title = { Text("Histórico") },
        text = {
            if (!data.keepData) Text("O histórico está desligado (modo \"apagar tudo ao fechar\"). Mude em Privacidade do navegador.", color = BookColors.TextMuted)
            else if (data.history.isEmpty()) Text("Nenhuma página visitada ainda.", color = BookColors.TextMuted)
            else LazyColumn(Modifier.heightIn(max = 420.dp), contentPadding = PaddingValues(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(data.history.reversed()) { h ->
                    Column(Modifier.fillMaxWidth().clickable { onOpen(h.url) }.padding(vertical = 8.dp)) {
                        Text(h.title.ifBlank { h.url }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${UrlInput.hostOf(h.url).orEmpty()} · ${Fmt.dateTime(h.at)}", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
        dismissButton = {
            if (data.keepData && data.history.isNotEmpty()) TextButton(onClick = { scope.launch { vault.browser.update { it.copy(history = emptyList()) } } }) { Text("Limpar histórico", color = BookColors.Danger) }
        },
    )
}
