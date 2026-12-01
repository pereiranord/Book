package com.pereiranord.book.core.folder

import android.app.admin.DevicePolicyManager
import android.content.ClipData
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.CrossProfileApps
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PersistableBundle
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.OpenableColumns
import com.pereiranord.book.core.crypto.Rand
import com.pereiranord.book.core.crypto.b64
import com.pereiranord.book.core.crypto.unb64
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.core.vault.VaultRegistry
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** Lado de FORA da pasta segura: cria a pasta e manda comandos assinados para ela. */
object FolderClient {
    fun supported(c: Context): Boolean =
        c.packageManager.hasSystemFeature(PackageManager.FEATURE_MANAGED_USERS)

    fun canCreate(c: Context): Boolean = runCatching {
        c.getSystemService(DevicePolicyManager::class.java).isProvisioningAllowed(DevicePolicyManager.ACTION_PROVISION_MANAGED_PROFILE)
    }.getOrDefault(false)

    /** O perfil onde o Book está instalado como dono (a pasta), se existir. */
    fun profile(c: Context): UserHandle? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        runCatching { c.getSystemService(CrossProfileApps::class.java).targetUserProfiles.firstOrNull() }.getOrNull()
    } else {
        runCatching { c.getSystemService(UserManager::class.java).userProfiles.firstOrNull { it != Process.myUserHandle() } }.getOrNull()
    }

    fun exists(c: Context) = profile(c) != null

    /** Intent do sistema que cria a pasta (perfil de trabalho) com o Book como administrador. */
    fun provisionIntent(c: Context, secretB64: String): Intent =
        Intent(DevicePolicyManager.ACTION_PROVISION_MANAGED_PROFILE)
            .putExtra(DevicePolicyManager.EXTRA_PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME, BookAdminReceiver.component(c))
            .putExtra(DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE, PersistableBundle().apply { putString(FolderProtocol.ADMIN_SECRET, secretB64) })
            .putExtra(DevicePolicyManager.EXTRA_PROVISIONING_SKIP_ENCRYPTION, true)

    fun newSecret(): String = Rand.bytes(32).b64()

    /** Apps visíveis (não congelados) dentro da pasta. */
    fun visiblePackages(c: Context): Set<String> {
        val user = profile(c) ?: return emptySet()
        return runCatching {
            c.getSystemService(LauncherApps::class.java).getActivityList(null, user).map { it.applicationInfo.packageName }.toSet()
        }.getOrDefault(emptySet())
    }

    /**
     * Envia um comando para o Book da pasta. [secretB64] vem do cofre (só existe com ele aberto).
     * Devolve false se a pasta não respondeu.
     */
    fun send(
        c: Context,
        cmd: FolderProtocol.Cmd,
        secretB64: String?,
        pkg: String? = null,
        until: Long = 0,
        uris: List<Uri> = emptyList(),
        split: Boolean = false,
        label: String? = null,
    ): Boolean {
        val intent = commandIntent(c, cmd, secretB64, pkg, until, uris, split, label) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { c.startActivity(intent); true }.getOrDefault(false)
    }

    /**
     * Monta o comando assinado. Sem FLAG_ACTIVITY_NEW_TASK, para poder ser aberto "esperando
     * resposta" (o destravamento devolve o canal de controle e o estado da pasta).
     */
    fun commandIntent(
        c: Context,
        cmd: FolderProtocol.Cmd,
        secretB64: String?,
        pkg: String? = null,
        until: Long = 0,
        uris: List<Uri> = emptyList(),
        split: Boolean = false,
        label: String? = null,
    ): Intent? {
        val ts = System.currentTimeMillis()
        val nonce = Rand.hex(12)
        val intent = Intent(FolderProtocol.ACTION).addCategory(Intent.CATEGORY_DEFAULT)
            .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            .putExtra(FolderProtocol.EXTRA_CMD, cmd.name)
            .putExtra(FolderProtocol.EXTRA_UNTIL, until)
            .putExtra(FolderProtocol.EXTRA_TS, ts)
            .putExtra(FolderProtocol.EXTRA_NONCE, nonce)
            .putExtra(FolderProtocol.EXTRA_SPLIT, split)
        pkg?.let { intent.putExtra(FolderProtocol.EXTRA_PKG, it) }
        label?.let { intent.putExtra(FolderProtocol.EXTRA_LABEL, it) }
        if (uris.isNotEmpty()) {
            val clip = ClipData.newRawUri("apk", uris[0])
            uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            intent.clipData = clip
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (cmd.needsSignature) {
            val secret = secretB64?.let { runCatching { it.unb64() }.getOrNull() } ?: return null
            intent.putExtra(FolderProtocol.EXTRA_SIG, FolderProtocol.sign(secret, FolderProtocol.payload(cmd, pkg, until, ts, nonce, uris.size)))
        }
        return intent
    }

    // ===== Canal de controle (funciona com o Book em segundo plano) =====

    private fun prefs(c: Context) = c.getSharedPreferences("folder_client", Context.MODE_PRIVATE)

    fun controlUri(c: Context): Uri? = prefs(c).getString("ctl", null)?.let(Uri::parse)

    /** Guarda o canal que a pasta entregou ao destravar (permissão permanente, só para o Book). */
    fun saveControl(c: Context, uri: Uri?) {
        uri ?: return
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { c.contentResolver.takePersistableUriPermission(uri, flags) }
        prefs(c).edit().putString("ctl", uri.toString()).apply()
    }

    fun forgetControl(c: Context) {
        controlUri(c)?.let { u -> runCatching { c.contentResolver.releasePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } }
        prefs(c).edit().remove("ctl").apply()
    }

    private fun callControl(c: Context, method: String): android.os.Bundle? {
        val uri = controlUri(c) ?: return null
        return runCatching { c.contentResolver.call(uri, method, null, null) }.getOrNull()
    }

    /** Estado da pasta (apps do ambiente, senha própria). null se a pasta está trancada com a chave fora da memória. */
    fun state(c: Context): FolderState? = callControl(c, FolderControlProvider.METHOD_STATE)?.let {
        FolderState(it.getStringArrayList(FolderProtocol.EXTRA_MANAGED)?.toSet().orEmpty(), it.getBoolean(FolderProtocol.EXTRA_SEPARATE_LOCK), it.getBoolean(FolderProtocol.EXTRA_OPEN))
    }

    /** Confirma à pasta que o vigia está ativo: ela pode ficar aberta até [until] (fim da sessão). */
    fun confirmOpen(c: Context, until: Long) {
        val app = c.applicationContext
        thread(name = "book-env-confirm") {
            val uri = controlUri(app) ?: return@thread
            runCatching { app.contentResolver.call(uri, FolderControlProvider.METHOD_CONFIRM, until.toString(), null) }
        }
    }

    @Volatile private var lastLock = 0L

    /**
     * Tranca o cofre de apps AGORA, de qualquer lugar (inclusive com o Book em segundo plano).
     * Roda numa thread própria. Se o canal ainda não existe (pasta criada em versão antiga) e o
     * Book está na frente, cai no comando antigo.
     */
    fun lockEnvironment(c: Context, onDone: ((Boolean) -> Unit)? = null, force: Boolean = onDone != null) {
        if (!exists(c)) { onDone?.invoke(true); return }
        // Só fala com a pasta se ela pode estar aberta: trancar à toa a cada "Início"
        // acordava a pasta e deixava o celular lento.
        if (!force && !maybeOpen(c)) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastLock < 1_500 && onDone == null) return
        lastLock = now
        val app = c.applicationContext
        thread(name = "book-env-lock") {
            var ok = callControl(app, FolderControlProvider.METHOD_LOCK) != null
            // Pasta criada numa versão antiga (ainda sem canal): só com o Book na frente e pedido manual.
            if (!ok && force && controlUri(app) == null) ok = send(app, FolderProtocol.Cmd.FREEZE, null)
            // Pasta com a chave fora da memória = trancada (os apps são escondidos antes disso).
            if (!ok && profileLocked(app)) ok = true
            if (ok) setMaybeOpen(app, false)
            onDone?.invoke(ok)
        }
    }

    /**
     * Pode haver apps do ambiente visíveis? Sim desde que o Book pediu para abrir até a pasta
     * confirmar que trancou. Sem registro (versões antigas), considera que sim uma vez.
     */
    /** A pasta está com os dados trancados (chave fora da memória)? */
    fun profileLocked(c: Context): Boolean {
        val user = profile(c) ?: return false
        return runCatching { !c.getSystemService(UserManager::class.java).isUserUnlocked(user) }.getOrDefault(false)
    }

    fun maybeOpen(c: Context): Boolean = prefs(c).getBoolean("maybeOpen", true)
    fun setMaybeOpen(c: Context, v: Boolean) { prefs(c).edit().putBoolean("maybeOpen", v).apply() }

    /** Abre um app do ambiente pelo Book (o único caminho: fora dele os apps estão escondidos). */
    fun launch(c: Context, component: android.content.ComponentName): Boolean {
        val user = profile(c) ?: return false
        return runCatching { c.getSystemService(LauncherApps::class.java).startMainActivity(component, user, null, null); true }.getOrDefault(false)
    }

    /** Apps abertos (destravados) dentro da pasta, com ícone e nome. */
    fun visibleActivities(c: Context): List<android.content.pm.LauncherActivityInfo> {
        val user = profile(c) ?: return emptyList()
        return runCatching {
            c.getSystemService(LauncherApps::class.java).getActivityList(null, user).filter { it.applicationInfo.packageName != c.packageName }
        }.getOrDefault(emptyList())
    }
}

data class FolderState(val managed: Set<String>, val separateLock: Boolean, val open: Boolean)

/**
 * Entrega arquivos para o Book da pasta segura, com links de uso único que expiram em 10 min.
 * - Itens do cofre saem descriptografados por um "cano" (pipe) em memória: nada vai para o disco.
 * - Não é exportado: só quem recebe permissão explícita (a pasta) consegue ler.
 */
class VaultFileProvider : ContentProvider() {
    private sealed interface Source {
        val name: String; val size: Long; val mime: String; val expires: Long
        data class Blob(val vaultId: String, val itemId: String, override val name: String, override val size: Long, override val mime: String, override val expires: Long) : Source
        data class Local(val path: String, override val name: String, override val size: Long, override val mime: String, override val expires: Long) : Source
    }

    companion object {
        private val tokens = ConcurrentHashMap<String, Source>()
        private val retained = ConcurrentHashMap<String, Vault>()
        private const val TTL = 10 * 60_000L

        private fun authority(c: Context) = c.packageName + ".vaultfiles"

        private fun sweep() {
            val now = System.currentTimeMillis()
            tokens.entries.removeIf { (t, s) -> (s.expires < now).also { if (it) retained.remove(t)?.let { v -> VaultRegistry.release(v) } } }
        }

        fun uriFor(c: Context, vault: Vault, item: VaultItem): Uri? {
            sweep()
            if (!VaultRegistry.retain(vault)) return null
            val t = Rand.hex(16)
            tokens[t] = Source.Blob(vault.id, item.id, item.name, item.size, item.mime, System.currentTimeMillis() + TTL)
            retained[t] = vault
            return Uri.parse("content://${authority(c)}/t/$t/${Uri.encode(item.name)}")
        }

        fun uriFor(c: Context, file: File, mime: String = "application/vnd.android.package-archive"): Uri {
            sweep()
            val t = Rand.hex(16)
            tokens[t] = Source.Local(file.absolutePath, file.name, file.length(), mime, System.currentTimeMillis() + TTL)
            return Uri.parse("content://${authority(c)}/t/$t/${Uri.encode(file.name)}")
        }
    }

    private fun source(uri: Uri): Pair<String, Source> {
        val t = uri.pathSegments.getOrNull(1) ?: throw FileNotFoundException()
        val s = tokens[t] ?: throw FileNotFoundException("Link expirado")
        if (s.expires < System.currentTimeMillis()) throw FileNotFoundException("Link expirado")
        return t to s
    }

    override fun onCreate() = true
    override fun getType(uri: Uri): String? = runCatching { source(uri).second.mime }.getOrNull()

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val s = source(uri).second
        return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply { addRow(arrayOf<Any>(s.name, s.size)) }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Somente leitura")
        val (token, s) = source(uri)
        return when (s) {
            is Source.Local -> ParcelFileDescriptor.open(File(s.path), ParcelFileDescriptor.MODE_READ_ONLY)
            is Source.Blob -> {
                val vault = VaultRegistry.get(s.vaultId) ?: throw FileNotFoundException("Cofre trancado")
                val pipe = ParcelFileDescriptor.createReliablePipe()
                thread(name = "book-vaultfile") {
                    try {
                        ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out -> vault.openBlobStream(s.itemId).use { it.copyTo(out, 256 * 1024) } }
                    } catch (e: Exception) {
                        runCatching { pipe[1].closeWithError(e.message ?: "erro") }
                    } finally {
                        // Uso único: depois de entregue, o link deixa de valer e o cofre é liberado.
                        tokens.remove(token); retained.remove(token)?.let { VaultRegistry.release(it) }
                    }
                }
                pipe[0]
            }
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
