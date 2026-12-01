package com.pereiranord.book.core.vault

import kotlinx.serialization.Serializable

enum class ItemKind { PHOTO, VIDEO, AUDIO, DOCUMENT, OTHER;

    companion object {
        fun fromMime(mime: String?, name: String?): ItemKind {
            val m = mime?.lowercase().orEmpty()
            val ext = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
            return when {
                m.startsWith("image/") -> PHOTO
                m.startsWith("video/") -> VIDEO
                m.startsWith("audio/") -> AUDIO
                m == "application/pdf" || m.startsWith("text/") ||
                    m.contains("word") || m.contains("excel") || m.contains("spreadsheet") ||
                    m.contains("document") || m.contains("presentation") || m.contains("powerpoint") ||
                    ext in setOf("pdf", "txt", "csv", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "rtf", "md") -> DOCUMENT
                ext in setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp") -> PHOTO
                ext in setOf("mp4", "mkv", "webm", "mov", "3gp", "avi") -> VIDEO
                ext in setOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "amr") -> AUDIO
                else -> OTHER
            }
        }
    }
}

@Serializable
data class ExifInfo(
    val make: String? = null,
    val model: String? = null,
    val lat: Double? = null,
    val lng: Double? = null,
    val iso: String? = null,
    val exposure: String? = null,
    val aperture: String? = null,
    val focal: String? = null,
)

@Serializable
data class VaultItem(
    val id: String,
    val name: String,
    val mime: String,
    val kind: ItemKind,
    val size: Long,
    val addedAt: Long,
    val takenAt: Long? = null,
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0,
    val albumId: String? = null,
    val favorite: Boolean = false,
    val trashedAt: Long? = null,
    val hasThumb: Boolean = false,
    val lastPositionMs: Long = 0,
    val exif: ExifInfo? = null,
    /** Dados extras (ex.: pacote e versão de um APK guardado). */
    val extra: Map<String, String> = emptyMap(),
    /** SHA-256 do conteúdo (calculado pelo analisador de duplicados; fica no índice criptografado). */
    val sha256: String? = null,
    /** "Impressão visual" da miniatura (versão + dois hashes de 64 bits) para achar fotos e vídeos parecidos. */
    val sig: String? = null,
) {
    val sortDate: Long get() = takenAt ?: addedAt
    val isGif: Boolean get() = mime.equals("image/gif", true)
}

@Serializable
data class Album(
    val id: String,
    val name: String,
    val createdAt: Long,
    val coverItemId: String? = null,
)

@Serializable
data class SlotRefs(
    val primary: Int,
    val recovery: Int,
    /** Slot do cofre falso e a pasta dele (só o cofre verdadeiro sabe). */
    val decoy: Int? = null,
    val decoyDir: String? = null,
    /** Chave e id do cofre falso, para trocar a senha dele sem perder o conteúdo. */
    val decoyKey: String? = null,
    val decoyId: String? = null,
)

@Serializable
data class VaultIndex(
    val v: Int = 1,
    val items: List<VaultItem> = emptyList(),
    val albums: List<Album> = emptyList(),
    val slots: SlotRefs? = null,
) {
    val live: List<VaultItem> get() = items.filter { it.trashedAt == null }
    val trash: List<VaultItem> get() = items.filter { it.trashedAt != null }
}

data class StorageStats(val byKind: Map<ItemKind, Long>, val trashBytes: Long, val totalBytes: Long, val freeBytes: Long)
