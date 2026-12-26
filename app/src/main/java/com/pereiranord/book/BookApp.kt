package com.pereiranord.book

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.UserManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.pereiranord.book.core.crypto.AndroidDeviceWrapper
import com.pereiranord.book.core.crypto.Argon2Hasher
import com.pereiranord.book.core.media.BookImageLoader
import com.pereiranord.book.core.security.AttemptGuard
import com.pereiranord.book.core.security.SelfDestruct
import com.pereiranord.book.core.session.Session
import com.pereiranord.book.core.settings.AppSettings
import com.pereiranord.book.core.vault.Authenticator
import com.pereiranord.book.core.vault.CredentialStore
import com.pereiranord.book.core.vault.VaultRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class BookApp : Application(), ImageLoaderFactory {
    lateinit var settings: AppSettings; private set
    lateinit var auth: Authenticator; private set
    lateinit var selfDestruct: SelfDestruct; private set
    lateinit var imageLoader: ImageLoader; private set

    /** Escopo de longa duração (importações continuam mesmo se a tela mudar). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        instance = this
        com.pereiranord.book.core.security.A11yGuard.install()
        // Logo após ligar o celular (antes do 1º desbloqueio) o Android pode abrir o processo só
        // para congelar a pasta segura. Nessa hora o armazenamento normal ainda está trancado:
        // o resto do app só inicia depois do desbloqueio.
        val um = getSystemService(UserManager::class.java)
        if (!um.isUserUnlocked) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    runCatching { unregisterReceiver(this) }
                    initialize()
                }
            }
            ContextCompat.registerReceiver(this, receiver, IntentFilter(Intent.ACTION_USER_UNLOCKED), ContextCompat.RECEIVER_NOT_EXPORTED)
            if (um.isUserUnlocked) { runCatching { unregisterReceiver(receiver) }; initialize() }
            return
        }
        initialize()
    }

    @Volatile private var initialized = false

    @Synchronized
    private fun initialize() {
        if (initialized) return
        initialized = true
        VaultRegistry.init(filesDir)
        settings = AppSettings(this)
        Session.init(this, settings)

        val device = AndroidDeviceWrapper()
        val store = CredentialStore(File(filesDir, "k.json"), device, Argon2Hasher())
        val guard = AttemptGuard(this)
        selfDestruct = SelfDestruct(this, store, device, settings, guard)
        auth = Authenticator(store, guard, settings, selfDestruct)
        selfDestruct.resumeIfPending()
        com.pereiranord.book.core.docs.PdfDoc.cleanup(this)
        // Fotos de intruso vencidas se apagam sozinhas (pela data do arquivo; não precisa do cofre).
        runCatching { com.pereiranord.book.core.security.Intruders.purge(this, settings.intruderKeepDays) }

        imageLoader = BookImageLoader.create(this)
        // Ao trancar: limpa imagens descriptografadas da memória.
        Session.addLockListener {
            imageLoader.memoryCache?.clear()
            com.pereiranord.book.core.media.ImportManager.dismiss()
            // O Book trancou, por QUALQUER motivo (saiu do app, fim da sessão, botão, autodestruição):
            // o cofre de apps tranca junto, na hora. Funciona com o Book em segundo plano.
            com.pereiranord.book.core.folder.Environment.lockAll(this, lockBook = false)
        }
        // Processo novo = sessão anterior perdida (app fechado à força, celular sem memória):
        // garante que o cofre de apps não ficou aberto.
        if (!com.pereiranord.book.core.folder.FolderAgent.isFolderSide(this)) {
            appScope.launch(kotlinx.coroutines.Dispatchers.IO) { com.pereiranord.book.core.folder.FolderClient.lockEnvironment(this@BookApp) }
        }
        // Navegador fechado à força da última vez: apaga os dados do WebView que sobraram.
        if (com.pereiranord.book.ui.browser.BrowserCleanup.isDirty(this)) {
            android.os.Handler(mainLooper).postDelayed({ com.pereiranord.book.ui.browser.BrowserCleanup.wipe(this) }, 3_000)
        }

        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                Session.onAppForeground()
                // Book voltou para a frente trancado: garante que o cofre de apps também está trancado.
                if (Session.state.value !is Session.State.Unlocked && !com.pereiranord.book.core.folder.FolderAgent.isFolderSide(this@BookApp)) {
                    com.pereiranord.book.core.folder.FolderClient.lockEnvironment(this@BookApp)
                }
            }
            override fun onStop(owner: LifecycleOwner) = Session.onAppBackground()
        })
    }

    override fun newImageLoader(): ImageLoader = imageLoader

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (initialized && level >= TRIM_MEMORY_UI_HIDDEN) imageLoader.memoryCache?.trimMemory(level)
    }

    companion object {
        lateinit var instance: BookApp
            private set
    }
}
