package com.pereiranord.book.core.vault

import com.pereiranord.book.core.crypto.Rand

/** Operações sobre itens e álbuns de um cofre aberto. */
object VaultOps {
    suspend fun trash(v: Vault, ids: Set<String>) {
        val now = System.currentTimeMillis()
        v.update { idx -> idx.copy(items = idx.items.map { if (it.id in ids) it.copy(trashedAt = now) else it }) }
    }

    suspend fun restore(v: Vault, ids: Set<String>) {
        v.update { idx -> idx.copy(items = idx.items.map { if (it.id in ids) it.copy(trashedAt = null) else it }) }
    }

    suspend fun deleteForever(v: Vault, ids: Set<String>) {
        v.update { idx ->
            idx.copy(
                items = idx.items.filterNot { it.id in ids },
                albums = idx.albums.map { a -> if (a.coverItemId in ids) a.copy(coverItemId = null) else a },
            )
        }
        ids.forEach { v.deleteItemFiles(it) }
    }

    suspend fun emptyTrash(v: Vault) = deleteForever(v, v.index.value.trash.map { it.id }.toSet())

    /** Esvazia itens da lixeira mais antigos que [days] (0 = nunca). */
    suspend fun purgeExpiredTrash(v: Vault, days: Int) {
        if (days <= 0) return
        val limit = System.currentTimeMillis() - days * 86_400_000L
        val expired = v.index.value.items.filter { (it.trashedAt ?: Long.MAX_VALUE) < limit }.map { it.id }.toSet()
        if (expired.isNotEmpty()) deleteForever(v, expired)
    }

    suspend fun setFavorite(v: Vault, ids: Set<String>, favorite: Boolean) {
        v.update { idx -> idx.copy(items = idx.items.map { if (it.id in ids) it.copy(favorite = favorite) else it }) }
    }

    suspend fun moveToAlbum(v: Vault, ids: Set<String>, albumId: String?) {
        v.update { idx -> idx.copy(items = idx.items.map { if (it.id in ids) it.copy(albumId = albumId) else it }) }
    }

    suspend fun createAlbum(v: Vault, name: String): Album {
        val album = Album(Rand.hex(8), name.trim().ifBlank { "Novo álbum" }, System.currentTimeMillis())
        v.update { it.copy(albums = it.albums + album) }
        return album
    }

    suspend fun renameAlbum(v: Vault, albumId: String, name: String) {
        v.update { idx -> idx.copy(albums = idx.albums.map { if (it.id == albumId) it.copy(name = name.trim().ifBlank { it.name }) else it }) }
    }

    suspend fun setAlbumCover(v: Vault, albumId: String, itemId: String) {
        v.update { idx -> idx.copy(albums = idx.albums.map { if (it.id == albumId) it.copy(coverItemId = itemId) else it }) }
    }

    /** Apaga o álbum; os arquivos continuam no cofre, sem álbum. */
    suspend fun deleteAlbum(v: Vault, albumId: String) {
        v.update { idx ->
            idx.copy(
                albums = idx.albums.filterNot { it.id == albumId },
                items = idx.items.map { if (it.albumId == albumId) it.copy(albumId = null) else it },
            )
        }
    }

    suspend fun rename(v: Vault, itemId: String, name: String) {
        if (name.isBlank()) return
        v.update { idx -> idx.copy(items = idx.items.map { if (it.id == itemId) it.copy(name = name.trim()) else it }) }
    }

    suspend fun savePosition(v: Vault, itemId: String, positionMs: Long) {
        if (v.isClosed) return
        v.update { idx -> idx.copy(items = idx.items.map { if (it.id == itemId) it.copy(lastPositionMs = positionMs) else it }) }
    }
}
