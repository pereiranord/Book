package com.pereiranord.book.core.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import com.pereiranord.book.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val current: String) : UpdateState
    data class Available(val version: String, val notes: String, val apk: GhAsset, val sha256: String) : UpdateState
    data class Downloading(val version: String, val fraction: Float) : UpdateState
    data object Verifying : UpdateState
    data object NeedsPermission : UpdateState
    data object Installing : UpdateState
    data class Error(val message: String) : UpdateState
}

/**
 * Atualização manual pelo GitHub Releases. Garantias:
 * - só conecta quando o usuário toca em "Procurar atualização" (nada em segundo plano);
 * - somente HTTPS e somente hosts do GitHub (cada redirecionamento é conferido);
 * - o APK baixado precisa bater com o SHA-256 publicado na versão;
 * - o certificado de assinatura do APK precisa ser o MESMO do app instalado;
 * - a instalação é feita pelo instalador oficial do Android, que pede confirmação e
 *   também recusa qualquer APK com assinatura diferente;
 * - nenhuma parte deste fluxo acessa os dados do cofre.
 */
object UpdateManager {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private val json = Json { ignoreUnknownKeys = true }

    val currentVersion: String get() = BuildConfig.VERSION_NAME.substringBefore('-')

    fun reset() {
        if (_state.value !is UpdateState.Downloading && _state.value !is UpdateState.Installing) _state.value = UpdateState.Idle
    }

    private fun open(url: String): HttpsURLConnection {
        var current = URL(url)
        repeat(6) {
            if (current.protocol != "https") throw IOException("Conexão insegura recusada")
            if (!UpdateLogic.isAllowedHost(current.host)) throw IOException("Servidor não autorizado: ${current.host}")
            val c = current.openConnection() as HttpsURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "Book-Updater")
            c.setRequestProperty("Accept", if (current.host == "api.github.com") "application/vnd.github+json" else "application/octet-stream")
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw IOException("Redirecionamento inválido")
                c.disconnect()
                current = URL(current, loc)
            } else if (code == HttpURLConnection.HTTP_OK) {
                return c
            } else {
                c.disconnect()
                throw IOException(if (code == 404) "Nenhuma versão publicada ainda" else "Erro do servidor ($code)")
            }
        }
        throw IOException("Redirecionamentos demais")
    }

    private fun readText(url: String, max: Int = 2_000_000): String {
        val c = open(url)
        try {
            return c.inputStream.use { it.readLimited(max) }.toString(Charsets.UTF_8)
        } finally {
            c.disconnect()
        }
    }

    private fun InputStream.readLimited(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > max) throw IOException("Resposta grande demais")
        }
        return out.toByteArray()
    }

    suspend fun check() = withContext(Dispatchers.IO) {
        _state.value = UpdateState.Checking
        _state.value = try {
            val body = readText("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
            val release = json.decodeFromString<GhRelease>(body)
            val apk = UpdateLogic.pickApk(release)
            when {
                !UpdateLogic.isNewer(release.tag, currentVersion) -> UpdateState.UpToDate(currentVersion)
                apk == null -> UpdateState.Error("A versão ${release.tag} não tem APK anexado")
                else -> {
                    val shaAsset = UpdateLogic.pickChecksumAsset(release, apk)
                    val sha = UpdateLogic.extractSha256(shaAsset?.let { readText(it.url, 10_000) })
                        ?: UpdateLogic.extractSha256(release.body)
                    if (sha == null) UpdateState.Error("A versão ${release.tag} não publicou o SHA-256; por segurança ela não será instalada")
                    else UpdateState.Available(release.tag, release.body.orEmpty().take(4000), apk, sha)
                }
            }
        } catch (e: Exception) {
            UpdateState.Error(friendly(e, "Falha ao verificar"))
        }
    }

    private fun friendly(e: Exception, fallback: String): String = when (e) {
        is javax.net.ssl.SSLException, is java.security.cert.CertificateException ->
            "Conexão bloqueada: o certificado do servidor não é confiável (possível interceptação da rede). Nada foi baixado."
        is java.net.UnknownHostException -> "Sem conexão com a internet."
        is java.net.SocketTimeoutException -> "A conexão demorou demais. Tente de novo."
        else -> e.message ?: fallback
    }

    suspend fun downloadAndInstall(context: Context) = withContext(Dispatchers.IO) {
        val available = _state.value as? UpdateState.Available ?: return@withContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            _state.value = UpdateState.NeedsPermission
            return@withContext
        }
        val dir = File(context.cacheDir, "update").apply { deleteRecursively(); mkdirs() }
        val file = File(dir, "book-update.apk")
        try {
            _state.value = UpdateState.Downloading(available.version, 0f)
            val digest = MessageDigest.getInstance("SHA-256")
            val c = open(available.apk.url)
            val total = c.contentLengthLong.takeIf { it > 0 } ?: available.apk.size
            if (total > 300L * 1024 * 1024) throw IOException("Arquivo grande demais")
            c.inputStream.use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n); digest.update(buf, 0, n)
                        done += n
                        if (done > 300L * 1024 * 1024) throw IOException("Arquivo grande demais")
                        if (total > 0) _state.value = UpdateState.Downloading(available.version, done.toFloat() / total)
                    }
                }
            }
            c.disconnect()

            _state.value = UpdateState.Verifying
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (!hash.equals(available.sha256, true)) throw SecurityException("O arquivo baixado não confere com o SHA-256 publicado")
            verifyArchive(context, file)

            _state.value = UpdateState.Installing
            install(context, file)
        } catch (e: Exception) {
            file.delete()
            _state.value = UpdateState.Error(friendly(e, "Falha na atualização"))
        }
    }

    private fun signerDigests(info: PackageInfo?): Set<String> {
        if (info == null) return emptySet()
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val si = info.signingInfo ?: return emptySet()
            if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
        } else {
            @Suppress("DEPRECATION") info.signatures
        } ?: return emptySet()
        val md = MessageDigest.getInstance("SHA-256")
        return sigs.map { s -> md.digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
    }

    private fun verifyArchive(context: Context, file: File) {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: throw SecurityException("APK inválido")
        if (archive.packageName != context.packageName) throw SecurityException("O APK é de outro aplicativo (${archive.packageName})")
        val own = pm.getPackageInfo(context.packageName, flags)
        if (PackageInfoCompat.getLongVersionCode(archive) <= PackageInfoCompat.getLongVersionCode(own)) {
            throw SecurityException("O APK não é mais novo que o instalado")
        }
        val ownSigners = signerDigests(own)
        val newSigners = signerDigests(archive)
        // Se o Android conseguir ler a assinatura do arquivo, ela precisa ser idêntica.
        // (O instalador do sistema também recusa, de qualquer forma, assinatura diferente.)
        if (newSigners.isNotEmpty() && ownSigners.isNotEmpty() && newSigners.intersect(ownSigners).isEmpty()) {
            throw SecurityException("Assinatura diferente da versão instalada: possível APK falso. Instalação bloqueada.")
        }
    }

    private fun install(context: Context, file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("book.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(context, InstallResultReceiver::class.java).setPackage(context.packageName)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(context, sessionId, intent, flags)
            session.commit(pending.intentSender)
        }
    }

    internal fun onInstallResult(status: Int, message: String?) {
        _state.value = when (status) {
            PackageInstaller.STATUS_SUCCESS -> UpdateState.Idle
            PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateState.Error("Instalação cancelada")
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE, PackageInstaller.STATUS_FAILURE_CONFLICT ->
                UpdateState.Error("O Android recusou o APK (assinatura ou versão incompatível)")
            else -> UpdateState.Error(message ?: "Falha na instalação ($status)")
        }
    }
}

/** Recebe o resultado do instalador do sistema (não exportado: só o próprio sistema/app chama). */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // A tela de confirmação do Android não deve trancar o cofre no meio (no máximo 5 min).
            com.pereiranord.book.core.session.Session.beginExternal(5 * 60_000L)
            runCatching { context.startActivity(confirm) }.onFailure { com.pereiranord.book.core.session.Session.endExternal() }
            return
        }
        com.pereiranord.book.core.session.Session.endExternal()
        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        if (intent.getStringExtra(EXTRA_KIND) == KIND_APP) com.pereiranord.book.core.apps.ApkVault.onInstallResult(status, msg)
        else UpdateManager.onInstallResult(status, msg)
    }

    companion object {
        const val EXTRA_KIND = "book.install.kind"
        const val KIND_APP = "app"
    }
}
