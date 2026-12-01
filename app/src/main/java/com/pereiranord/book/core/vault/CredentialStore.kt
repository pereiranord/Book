package com.pereiranord.book.core.vault

import com.pereiranord.book.core.crypto.AesGcm
import com.pereiranord.book.core.crypto.DeviceWrapper
import com.pereiranord.book.core.crypto.KdfParams
import com.pereiranord.book.core.crypto.PasswordHasher
import com.pereiranord.book.core.crypto.Rand
import com.pereiranord.book.core.crypto.b64
import com.pereiranord.book.core.crypto.unb64
import com.pereiranord.book.core.crypto.wipe
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.text.Normalizer

enum class LockType { PIN, PATTERN, PASSWORD }

/** Converte o que o usuário digitou/desenhou em bytes, com prefixo por tipo. */
object Secrets {
    fun pin(digits: String): ByteArray = "pin:$digits".toByteArray(Charsets.UTF_8)
    fun pattern(points: List<Int>): ByteArray = ("pat:" + points.joinToString("-")).toByteArray(Charsets.UTF_8)
    fun password(text: String): ByteArray =
        ("pwd:" + Normalizer.normalize(text, Normalizer.Form.NFC)).toByteArray(Charsets.UTF_8)
    fun recovery(code: String): ByteArray = ("rec:" + RecoveryCode.normalize(code)).toByteArray(Charsets.UTF_8)
}

/** Código de recuperação: 24 caracteres (120 bits), sem letras ambíguas (0/O, 1/I/L). */
object RecoveryCode {
    private const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

    fun generate(): String {
        val raw = buildString { repeat(24) { append(ALPHABET[Rand.int(ALPHABET.length)]) } }
        return raw.chunked(4).joinToString("-")
    }

    fun normalize(code: String): String =
        code.uppercase().filter { it.isLetterOrDigit() }
            .replace('O', '0').replace('I', '1').replace('L', '1')

    fun looksValid(code: String): Boolean = normalize(code).length == 24
}

@Serializable
data class BioSlot(val iv: String, val blob: String)

@Serializable
data class KeyFile(
    val v: Int = 1,
    val lockType: LockType,
    val salt: String,
    val kdf: KdfParams,
    /** Slots de tamanho fixo; os não usados são preenchidos com dados aleatórios indistinguíveis. */
    val slots: List<String>,
    val bio: BioSlot? = null,
)

@Serializable
data class SlotPayload(
    val vaultId: String,
    val mk: String,
    val role: String,
    val slot: Int,
    val pad: String = "",
) {
    companion object {
        const val ROLE_PRIMARY = "primary"
        const val ROLE_RECOVERY = "recovery"
        /** Cofre falso: abre com outra senha do mesmo tipo e não sabe que o verdadeiro existe. */
        const val ROLE_DECOY = "decoy"
    }
}

data class SetupResult(val payload: SlotPayload, val recoveryCode: String, val primarySlot: Int, val recoverySlot: Int)

/**
 * Hierarquia de chaves:
 *   segredo (PIN/padrão/senha/código) → Argon2id(sal) → KEK
 *   slot = Keystore( AES-GCM_KEK( chave mestra do cofre ) )
 *
 * A chave mestra (256 bits aleatórios) nunca é gravada em claro.
 */
class CredentialStore(
    private val file: File,
    private val device: DeviceWrapper,
    private val hasher: PasswordHasher,
    private val kdfParams: KdfParams = KdfParams(),
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun exists(): Boolean = file.exists()

    fun read(): KeyFile? = try {
        if (!file.exists()) null else json.decodeFromString<KeyFile>(file.readText())
    } catch (_: Exception) {
        null
    }

    private fun write(kf: KeyFile) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(kf))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    fun lockType(): LockType? = read()?.lockType

    private fun sealPayload(kek: ByteArray, payload: SlotPayload): String {
        val base = json.encodeToString(payload.copy(pad = ""))
        val padded = payload.copy(pad = "x".repeat((PAYLOAD_SIZE - base.length).coerceAtLeast(0)))
        val inner = AesGcm.encrypt(kek, json.encodeToString(padded).toByteArray(Charsets.UTF_8), AAD)
        return device.wrap(inner).b64()
    }

    private fun junkSlot(): String {
        val fakeKey = Rand.bytes(32)
        val fake = SlotPayload(Rand.hex(16), Rand.bytes(32).b64(), "junk", -1)
        val base = json.encodeToString(fake)
        val padded = fake.copy(pad = "x".repeat((PAYLOAD_SIZE - base.length).coerceAtLeast(0)))
        return device.wrap(AesGcm.encrypt(fakeKey, json.encodeToString(padded).toByteArray(), AAD)).b64()
    }

    /** Primeira configuração: cria a chave mestra, o slot principal e o slot de recuperação. */
    fun createInitial(lockType: LockType, secret: ByteArray): SetupResult {
        val salt = Rand.bytes(16)
        val vaultId = Rand.hex(16)
        val mk = Rand.bytes(32)
        val recovery = RecoveryCode.generate()
        val indices = (0 until SLOT_COUNT).shuffled(java.security.SecureRandom())
        val primarySlot = indices[0]
        val recoverySlot = indices[1]

        val slots = MutableList(SLOT_COUNT) { junkSlot() }
        val kek = hasher.derive(secret, salt, kdfParams)
        slots[primarySlot] = sealPayload(kek, SlotPayload(vaultId, mk.b64(), SlotPayload.ROLE_PRIMARY, primarySlot))
        kek.wipe()
        val recSecret = Secrets.recovery(recovery)
        val recKek = hasher.derive(recSecret, salt, kdfParams)
        slots[recoverySlot] = sealPayload(recKek, SlotPayload(vaultId, mk.b64(), SlotPayload.ROLE_RECOVERY, recoverySlot))
        recKek.wipe(); recSecret.wipe()

        write(KeyFile(lockType = lockType, salt = salt.b64(), kdf = kdfParams, slots = slots))
        val payload = SlotPayload(vaultId, mk.b64(), SlotPayload.ROLE_PRIMARY, primarySlot)
        mk.wipe()
        return SetupResult(payload, recovery, primarySlot, recoverySlot)
    }

    /** Tenta todos os slots com uma única derivação Argon2id. */
    fun unlock(secret: ByteArray): SlotPayload? {
        val kf = read() ?: return null
        val kek = hasher.derive(secret, kf.salt.unb64(), kf.kdf)
        var found: SlotPayload? = null
        var decoy: SlotPayload? = null
        // Testa todos os slots sempre (mesmo tempo com ou sem cofre falso).
        for (slot in kf.slots) {
            val inner = device.unwrap(slot.unb64()) ?: continue
            val plain = try {
                AesGcm.decrypt(kek, inner, AAD)
            } catch (_: Exception) {
                null
            } ?: continue
            val p = runCatching { json.decodeFromString<SlotPayload>(String(plain, Charsets.UTF_8)) }.getOrNull()
            when (p?.role) {
                SlotPayload.ROLE_PRIMARY, SlotPayload.ROLE_RECOVERY -> if (found == null) found = p
                SlotPayload.ROLE_DECOY -> if (decoy == null) decoy = p
            }
            plain.wipe()
        }
        kek.wipe()
        // O cofre verdadeiro tem prioridade se a mesma senha abrir os dois.
        return (found ?: decoy)?.copy(pad = "")
    }

    /** Regrava um slot com um novo segredo (troca de senha ou novo código de recuperação). */
    fun replaceSlot(slot: Int, payload: SlotPayload, secret: ByteArray, newLockType: LockType? = null) {
        val kf = read() ?: error("Configuração ausente")
        val kek = hasher.derive(secret, kf.salt.unb64(), kf.kdf)
        val slots = kf.slots.toMutableList()
        slots[slot] = sealPayload(kek, payload.copy(slot = slot))
        kek.wipe()
        write(kf.copy(slots = slots, lockType = newLockType ?: kf.lockType))
    }

    /**
     * Cria (ou troca a senha do) cofre falso num dos slots livres. Os slots livres já são
     * preenchidos com dados aleatórios do mesmo tamanho: olhando o arquivo, não dá para saber
     * se existe cofre falso. Devolve o slot usado e o acesso ao cofre falso.
     */
    fun writeDecoy(primary: Int, recovery: Int, currentDecoy: Int?, existing: SlotPayload?, secret: ByteArray): Pair<Int, SlotPayload> {
        val kf = read() ?: error("Configuração ausente")
        val free = (0 until kf.slots.size).filter { it != primary && it != recovery }
        val slot = currentDecoy?.takeIf { it in free } ?: free.shuffled(java.security.SecureRandom()).first()
        val payload = existing?.copy(role = SlotPayload.ROLE_DECOY, slot = slot, pad = "")
            ?: SlotPayload(Rand.hex(16), Rand.bytes(32).b64(), SlotPayload.ROLE_DECOY, slot)
        val kek = hasher.derive(secret, kf.salt.unb64(), kf.kdf)
        val slots = kf.slots.toMutableList()
        slots[slot] = sealPayload(kek, payload)
        kek.wipe()
        write(kf.copy(slots = slots))
        return slot to payload
    }

    /** Apaga um slot (volta a ser lixo aleatório indistinguível). */
    fun clearSlot(slot: Int) {
        val kf = read() ?: return
        if (slot !in kf.slots.indices) return
        val slots = kf.slots.toMutableList()
        slots[slot] = junkSlot()
        write(kf.copy(slots = slots))
    }

    fun setBio(bio: BioSlot?) {
        val kf = read() ?: return
        write(kf.copy(bio = bio))
    }

    fun bio(): BioSlot? = read()?.bio

    fun deleteFile() {
        file.delete()
        File(file.parentFile, file.name + ".tmp").delete()
    }

    companion object {
        const val SLOT_COUNT = 6
        private const val PAYLOAD_SIZE = 400
        private val AAD = "book.slot.v1".toByteArray()
    }
}
