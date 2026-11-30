package com.pereiranord.book.core.vault

import com.pereiranord.book.core.crypto.BiometricKeys
import com.pereiranord.book.core.crypto.b64
import com.pereiranord.book.core.crypto.unb64
import com.pereiranord.book.core.crypto.wipe
import com.pereiranord.book.core.security.AttemptGuard
import com.pereiranord.book.core.security.AttemptPolicy
import com.pereiranord.book.core.security.SelfDestruct
import com.pereiranord.book.core.session.Session
import com.pereiranord.book.core.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.crypto.Cipher

sealed interface AuthResult {
    data class Success(val payload: SlotPayload) : AuthResult
    data class Wrong(val failures: Int, val lockoutMs: Long, val remainingBeforeDestruct: Int?) : AuthResult
    data class LockedOut(val remainingMs: Long) : AuthResult
    data object Wiped : AuthResult
}

/** Ponto único de autenticação (tela principal e tela de compartilhamento usam o mesmo). */
class Authenticator(
    private val store: CredentialStore,
    private val guard: AttemptGuard,
    private val settings: AppSettings,
    private val selfDestruct: SelfDestruct,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun isSetUp(): Boolean = store.exists() && !selfDestruct.isPending
    fun lockType(): LockType = store.lockType() ?: LockType.PIN
    fun remainingLockoutMs(): Long = guard.remainingLockoutMs()

    /** Verifica o segredo. O array [secret] é zerado ao final. */
    suspend fun withSecret(secret: ByteArray): AuthResult = withContext(Dispatchers.Default) {
        try {
            val wait = guard.remainingLockoutMs()
            if (wait > 0) return@withContext AuthResult.LockedOut(wait)
            val payload = store.unlock(secret)
            if (payload != null) {
                guard.reset()
                AuthResult.Success(payload)
            } else {
                val failures = guard.recordFailure()
                val s = settings.value
                if (AttemptPolicy.shouldSelfDestruct(failures, s.selfDestructEnabled, s.selfDestructThreshold)) {
                    selfDestruct.trigger()
                    AuthResult.Wiped
                } else {
                    AuthResult.Wrong(
                        failures,
                        AttemptPolicy.lockoutMillisAfter(failures),
                        AttemptPolicy.remainingBeforeDestruct(failures, s.selfDestructEnabled, s.selfDestructThreshold),
                    )
                }
            }
        } finally {
            secret.wipe()
        }
    }

    // ---- Configuração inicial ----

    suspend fun setup(lockType: LockType, secret: ByteArray): Pair<Vault, String> = withContext(Dispatchers.Default) {
        try {
            val result = store.createInitial(lockType, secret)
            guard.reset()
            val vault = VaultRegistry.acquire(result.payload)
            vault.update { it.copy(slots = SlotRefs(result.primarySlot, result.recoverySlot)) }
            vault to result.recoveryCode
        } finally {
            secret.wipe()
        }
    }

    // ---- Troca de senha / código de recuperação ----

    suspend fun changeCredential(vault: Vault, newType: LockType, secret: ByteArray) = withContext(Dispatchers.Default) {
        val refs = vault.index.value.slots ?: error("Cofre sem referência de slots")
        val mk = vault.masterKeyCopy()
        try {
            store.replaceSlot(refs.primary, SlotPayload(vault.id, mk.b64(), SlotPayload.ROLE_PRIMARY, refs.primary), secret, newType)
        } finally {
            mk.wipe(); secret.wipe()
        }
    }

    /** Gera um novo código de recuperação (o antigo deixa de funcionar). */
    suspend fun regenerateRecovery(vault: Vault): String = withContext(Dispatchers.Default) {
        val refs = vault.index.value.slots ?: error("Cofre sem referência de slots")
        val code = RecoveryCode.generate()
        val mk = vault.masterKeyCopy()
        val sec = Secrets.recovery(code)
        try {
            store.replaceSlot(refs.recovery, SlotPayload(vault.id, mk.b64(), SlotPayload.ROLE_RECOVERY, refs.recovery), sec)
        } finally {
            mk.wipe(); sec.wipe()
        }
        code
    }

    // ---- Biometria ----

    fun biometricEnabled(): Boolean = store.bio() != null

    /** Cifra para o BiometricPrompt, somente se a janela de senha ainda vale. */
    fun biometricUnlockCipher(): Cipher? {
        if (!Session.biometricAllowed()) return null
        val bio = store.bio() ?: return null
        val c = BiometricKeys.decryptCipher(bio.iv.unb64())
        if (c == null) store.setBio(null)
        return c
    }

    fun completeBiometricUnlock(authenticated: Cipher): SlotPayload? = try {
        val bio = store.bio() ?: return null
        val plain = authenticated.doFinal(bio.blob.unb64())
        json.decodeFromString<SlotPayload>(String(plain, Charsets.UTF_8)).also { plain.wipe(); guard.reset() }
    } catch (_: Exception) {
        null
    }

    fun biometricEnrollCipher(): Cipher = BiometricKeys.encryptCipher()

    fun completeBiometricEnroll(authenticated: Cipher, vault: Vault): Boolean = try {
        val refs = vault.index.value.slots
        val mk = vault.masterKeyCopy()
        val plain = json.encodeToString(SlotPayload(vault.id, mk.b64(), SlotPayload.ROLE_PRIMARY, refs?.primary ?: -1))
            .toByteArray(Charsets.UTF_8)
        mk.wipe()
        val blob = authenticated.doFinal(plain)
        plain.wipe()
        store.setBio(BioSlot(authenticated.iv.b64(), blob.b64()))
        true
    } catch (_: Exception) {
        false
    }

    fun disableBiometric() {
        store.setBio(null)
        BiometricKeys.delete()
    }
}
