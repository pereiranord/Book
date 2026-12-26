package com.pereiranord.book.core.vault

/**
 * O que excluir de uma seleção. Favoritos só entram se a pessoa marcar a caixinha
 * "excluir também os favoritos"; sem marcar, só os outros são excluídos.
 */
object DeletePlan {
    fun favorites(items: Collection<VaultItem>): Int = items.count { it.favorite }

    fun ids(items: Collection<VaultItem>, includeFavorites: Boolean): Set<String> =
        items.asSequence().filter { includeFavorites || !it.favorite }.map { it.id }.toSet()
}
