package com.pereiranord.book.core.apps

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import com.pereiranord.book.core.update.InstallResultReceiver
import com.pereiranord.book.core.vault.ItemKind
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.core.vault.VaultWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object ApkMime {
    const val APK = "application/vnd.android.package-archive"
    /** Pacote com APK base + "splits" (apps da Play Store costumam vir divididos). */
    const val APKS = "application/x-book-apks"

    fun isApk(item: VaultItem): Boolean =
        item.mime == APK || item.mime == APKS || item.name.endsWith(".apk", true) || item.name.endsWith(".apks", true)

    fun isSplitBundle(item: VaultItem) = item.mime == APKS || item.name.endsWith(".apks", true)
}

data class InstalledApp(
    val packageName: String,
    val label: String,
    val versionName: String,
    val versionCode: Long,
    val parts: List<File>,
    val sizeBytes: Long,
    val system: Boolean,
)

object InstalledApps {
    /** Apps com ícone no launcher (os que o Android deixa o Book ver sem pedir acesso a todos os apps). */
    fun list(context: Context): List<InstalledApp> {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val pkgs = pm.queryIntentActivities(launcher, 0).map { it.activityInfo.packageName }.distinct()
            .filter { it != context.packageName && !it.startsWith(context.packageName) }
        return pkgs.mapNotNull { info(context, it) }.sortedBy { it.label.lowercase() }
    }

    fun info(context: Context, pkg: String): InstalledApp? = runCatching {
        val pm = context.packageManager
        val pi = pm.getPackageInfo(pkg, 0)
        val ai = pi.applicationInfo ?: return null
        val parts = buildList {
            add(File(ai.sourceDir))
            ai.splitSourceDirs?.forEach { add(File(it)) }
        }.filter { it.canRead() }
        InstalledApp(pkg, pm.getApplicationLabel(ai).toString(), pi.versionName ?: "", PackageInfoCompat.getLongVersionCode(pi),
            parts, parts.sumOf { it.length() }, (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0)
    }.getOrNull()

    fun icon(context: Context, pkg: String): Drawable? = runCatching { context.packageManager.getApplicationIcon(pkg) }.getOrNull()

    fun iconPng(d: Drawable?, size: Int = 192): ByteArray? {
        d ?: return null
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        d.setBounds(0, 0, size, size)
        d.draw(c)
        return ByteArrayOutputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it); it.toByteArray() }
    }
}

sealed interface AppInstallState {
    data object Idle : AppInstallState
    data class Working(val label: String) : AppInstallState
    data class NeedsPermission(val item: VaultItem) : AppInstallState
    data class Done(val ok: Boolean, val message: String) : AppInstallState
}

/**
 * Guarda APKs no cofre e instala a partir dele.
 * O APK sai do cofre direto para o instalador do Android (em fluxo), sem arquivo em claro.
 */
object ApkVault {
    private val _state = MutableStateFlow<AppInstallState>(AppInstallState.Idle)
    val state: StateFlow<AppInstallState> = _state.asStateFlow()

    fun reset() { _state.value = AppInstallState.Idle }

    private fun safe(s: String) = s.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()

    /** Copia o app instalado (APK base + splits) para o cofre. */
    suspend fun backup(context: Context, vault: Vault, pkg: String): VaultItem = withContext(Dispatchers.IO) {
        val app = InstalledApps.info(context, pkg) ?: error("App não encontrado")
        if (app.parts.isEmpty()) error("O Android não deixa ler o APK deste app")
        val single = app.parts.size == 1
        val name = safe("${app.label} ${app.versionName}".trim()) + if (single) ".apk" else ".apks"
        val thumb = InstalledApps.iconPng(InstalledApps.icon(context, pkg))
        VaultWriter.store(
            vault,
            build = { id, size ->
                VaultItem(id, name, if (single) ApkMime.APK else ApkMime.APKS, ItemKind.OTHER, size, System.currentTimeMillis(),
                    extra = mapOf("package" to pkg, "version" to app.versionName, "label" to app.label, "parts" to app.parts.size.toString()))
            },
            thumb = thumb,
        ) { out ->
            if (single) {
                app.parts[0].inputStream().use { it.copyTo(out, 256 * 1024) }
            } else {
                // .apks = ZIP sem compressão com base.apk + split_*.apk (APK já é comprimido).
                val zip = ZipOutputStream(NonClosing(out))
                zip.setLevel(0)
                app.parts.forEach { f ->
                    zip.putNextEntry(ZipEntry(f.name))
                    f.inputStream().use { it.copyTo(zip, 256 * 1024) }
                    zip.closeEntry()
                }
                zip.finish(); zip.flush()
            }
            app.parts.sumOf { it.length() }
        }
    }

    /** Escreve as partes do APK (de um .apk ou .apks) numa sessão do instalador. */
    fun writeParts(input: InputStream, splitBundle: Boolean, session: PackageInstaller.Session) {
        if (!splitBundle) {
            session.openWrite("base.apk", 0, -1).use { out -> input.copyTo(out, 256 * 1024); session.fsync(out) }
            return
        }
        ZipInputStream(input).use { zin ->
            var n = 0
            while (true) {
                val e = zin.nextEntry ?: break
                val name = e.name.substringAfterLast('/')
                if (e.isDirectory || !name.endsWith(".apk", true) || name.contains("..")) continue
                session.openWrite("${n++}_$name", 0, -1).use { out -> zin.copyTo(out, 256 * 1024); session.fsync(out) }
            }
            if (n == 0) error("O pacote não tem nenhum APK")
        }
    }

    /** Instala no celular (perfil principal) um APK guardado no cofre. Pede confirmação do Android. */
    suspend fun installFromVault(context: Context, vault: Vault, item: VaultItem) = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            _state.value = AppInstallState.NeedsPermission(item)
            return@withContext
        }
        _state.value = AppInstallState.Working(item.extra["label"] ?: item.name)
        try {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            item.extra["package"]?.let { params.setAppPackageName(it) }
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                vault.openBlobStream(item.id).use { writeParts(it, ApkMime.isSplitBundle(item), session) }
                val intent = Intent(context, InstallResultReceiver::class.java).setPackage(context.packageName)
                    .putExtra(InstallResultReceiver.EXTRA_KIND, InstallResultReceiver.KIND_APP)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(context, sessionId, intent, flags).intentSender)
            }
        } catch (e: Exception) {
            _state.value = AppInstallState.Done(false, "Não foi possível instalar: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    internal fun onInstallResult(status: Int, message: String?) {
        _state.value = when (status) {
            PackageInstaller.STATUS_SUCCESS -> AppInstallState.Done(true, "App instalado.")
            PackageInstaller.STATUS_FAILURE_ABORTED -> AppInstallState.Done(false, "Instalação cancelada.")
            PackageInstaller.STATUS_FAILURE_CONFLICT -> AppInstallState.Done(false, "Já existe uma versão com outra assinatura instalada.")
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> AppInstallState.Done(false, "APK incompatível com este celular.")
            PackageInstaller.STATUS_FAILURE_INVALID -> AppInstallState.Done(false, "APK inválido ou incompleto.")
            else -> AppInstallState.Done(false, message ?: "Falha na instalação ($status)")
        }
    }

    /** Não fecha o fluxo criptografado por baixo (o VaultWriter fecha no fim). */
    private class NonClosing(private val out: java.io.OutputStream) : java.io.OutputStream() {
        override fun write(b: Int) = out.write(b)
        override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
        override fun flush() = out.flush()
        override fun close() = out.flush()
    }
}
