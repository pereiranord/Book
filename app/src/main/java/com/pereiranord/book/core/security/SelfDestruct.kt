package com.pereiranord.book.core.security

import android.content.Context
import com.pereiranord.book.core.crypto.BiometricKeys
import com.pereiranord.book.core.crypto.DeviceWrapper
import com.pereiranord.book.core.session.LockReason
import com.pereiranord.book.core.session.Session
import com.pereiranord.book.core.settings.AppSettings
import com.pereiranord.book.core.vault.CredentialStore
import com.pereiranord.book.core.vault.VaultRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * Autodestruição em cadeia:
 *  1. (instantâneo) apaga as chaves do chip de segurança e o arquivo de slots → tudo vira lixo ilegível;
 *  2. em seguida apaga os arquivos, do mais rápido ao mais demorado: índices, miniaturas e
 *     depois o conteúdo, do menor para o maior.
 * Se o app for fechado no meio, a etapa 2 continua na próxima abertura.
 */
class SelfDestruct(
    private val context: Context,
    private val store: CredentialStore,
    private val device: DeviceWrapper,
    private val settings: AppSettings,
    private val guard: AttemptGuard,
) {
    private val prefs = context.getSharedPreferences("wipe", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val isPending: Boolean get() = prefs.getBoolean("pending", false)

    fun trigger() {
        // Etapa 1: destruição das chaves
        prefs.edit().putBoolean("pending", true).commit()
        VaultRegistry.closeAll()
        Session.lock(LockReason.WIPED)
        device.destroy()
        BiometricKeys.delete()
        store.deleteFile()
        Session.clearPasswordWindow()
        // Etapa 2: arquivos
        scope.launch { wipeFiles() }
    }

    fun resumeIfPending() {
        if (isPending) scope.launch { wipeFiles() }
    }

    @Synchronized
    private fun wipeFiles() {
        val root = VaultRegistry.vaultsRoot()
        val all = root.walkBottomUp().filter { it.isFile }.toList()
        val (small, blobs) = all.partition { f -> f.parentFile?.name != "f" }
        small.forEach { it.delete() }
        blobs.sortedBy { it.length() }.forEach { it.delete() }
        root.deleteRecursively()
        File(context.cacheDir, "update").deleteRecursively()
        settings.reset()
        guard.reset()
        prefs.edit().putBoolean("pending", false).commit()
    }
}
