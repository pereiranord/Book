package com.pereiranord.book

import android.app.Application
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

        imageLoader = BookImageLoader.create(this)
        // Ao trancar: limpa imagens descriptografadas da memória.
        Session.addLockListener {
            imageLoader.memoryCache?.clear()
            com.pereiranord.book.core.media.ImportManager.dismiss()
        }

        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = Session.onAppForeground()
            override fun onStop(owner: LifecycleOwner) = Session.onAppBackground()
        })
    }

    override fun newImageLoader(): ImageLoader = imageLoader

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) imageLoader.memoryCache?.trimMemory(level)
    }

    companion object {
        lateinit var instance: BookApp
            private set
    }
}
