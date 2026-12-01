package com.pereiranord.book.ui.vault

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import com.pereiranord.book.core.media.VaultImage
import com.pereiranord.book.core.settings.SortOrder
import com.pereiranord.book.core.vault.ItemKind
import com.pereiranord.book.core.vault.VaultIndex
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.ui.components.findActivity
import com.pereiranord.book.ui.theme.BookColors

object Routes {
    const val HOME = "home"
    const val ITEMS = "items/{filter}"
    const val ALBUMS = "albums"
    const val VIEWER = "viewer/{filter}/{id}"
    const val PICKER = "picker"
    const val SEARCH = "search"
    const val SETTINGS = "settings"
    const val SECURITY_INFO = "security-info"
    const val UPDATE = "update"
    const val CHANGE_CREDENTIAL = "change-credential"
    const val NEW_RECOVERY = "new-recovery"
    const val CAMERA = "camera"
    const val RECORDER = "recorder"
    const val DOC = "doc/{id}"

    fun doc(id: String) = "doc/$id"

    const val NOTES = "notes"
    const val NOTE = "note/{id}"
    const val PASSWORDS = "passwords"
    const val PASSWORD_EDIT = "password/{id}"
    const val BROWSER = "browser"
    const val APPS = "apps"
    const val DECOY = "decoy"
    const val INTRUDERS = "intruders"
    const val DISGUISE = "disguise"
    const val BACKUP = "backup"
    const val FILES = "files"
    const val FILES_PHONE = "files-phone"
    const val RELEASES = "releases"

    fun note(id: String) = "note/$id"
    fun passwordEdit(id: String) = "password/$id"

    fun items(filter: String) = "items/${Uri.encode(filter)}"
    fun viewer(filter: String, id: String) = "viewer/${Uri.encode(filter)}/$id"
}

/** Filtros: "all", "kind-PHOTO", "media", "fav", "trash", "album-<id>", "none-album", "search-<texto>". */
object Filters {
    fun kind(k: ItemKind) = "kind-${k.name}"
    fun album(id: String) = "album-$id"
    fun search(q: String) = "search-$q"

    fun title(filter: String, index: VaultIndex): String = when {
        filter == "all" -> "Todos os arquivos"
        filter == "media" -> "Fotos e vídeos"
        filter == "fav" -> "Favoritos"
        filter == "trash" -> "Lixeira"
        filter.startsWith("kind-") -> kindTitle(ItemKind.valueOf(filter.removePrefix("kind-")))
        filter.startsWith("album-") -> index.albums.firstOrNull { it.id == filter.removePrefix("album-") }?.name ?: "Álbum"
        filter.startsWith("search-") -> "Busca"
        filter.startsWith("ids-") -> "Duplicados"
        else -> "Arquivos"
    }

    fun apply(index: VaultIndex, filter: String, sort: SortOrder, typeFilter: ItemKind? = null): List<VaultItem> {
        val base = when {
            filter == "trash" -> index.trash
            filter == "all" -> index.live
            filter == "media" -> index.live.filter { it.kind == ItemKind.PHOTO || it.kind == ItemKind.VIDEO }
            filter == "fav" -> index.live.filter { it.favorite }
            filter.startsWith("kind-") -> ItemKind.valueOf(filter.removePrefix("kind-")).let { k -> index.live.filter { it.kind == k } }
            filter.startsWith("album-") -> filter.removePrefix("album-").let { a -> index.live.filter { it.albumId == a } }
            // Um grupo específico de itens (ex.: cópias repetidas), na ordem dada.
            filter.startsWith("ids-") -> {
                val ids = filter.removePrefix("ids-").split(',')
                val byId = index.live.associateBy { it.id }
                return ids.mapNotNull { byId[it] }
            }
            filter.startsWith("search-") -> {
                val q = filter.removePrefix("search-").trim().lowercase()
                if (q.isEmpty()) index.live else index.live.filter { it.name.lowercase().contains(q) }
            }
            else -> index.live
        }.let { list -> if (typeFilter != null) list.filter { it.kind == typeFilter } else list }
        return sortItems(base, if (filter == "trash") SortOrder.DATE_DESC else sort, trash = filter == "trash")
    }

    fun sortItems(items: List<VaultItem>, sort: SortOrder, trash: Boolean = false): List<VaultItem> = when (sort) {
        SortOrder.DATE_DESC -> if (trash) items.sortedByDescending { it.trashedAt } else items.sortedByDescending { it.sortDate }
        SortOrder.DATE_ASC -> items.sortedBy { it.sortDate }
        SortOrder.NAME -> items.sortedBy { it.name.lowercase() }
        SortOrder.SIZE_DESC -> items.sortedByDescending { it.size }
    }

    fun kindTitle(k: ItemKind) = when (k) {
        ItemKind.PHOTO -> "Fotos"
        ItemKind.VIDEO -> "Vídeos"
        ItemKind.AUDIO -> "Áudios"
        ItemKind.DOCUMENT -> "Documentos"
        ItemKind.OTHER -> "Outros arquivos"
    }
}

fun kindColor(k: ItemKind): Color = when (k) {
    ItemKind.PHOTO -> BookColors.KindPhoto
    ItemKind.VIDEO -> BookColors.KindVideo
    ItemKind.AUDIO -> BookColors.KindAudio
    ItemKind.DOCUMENT -> BookColors.KindDoc
    ItemKind.OTHER -> BookColors.KindOther
}

fun itemIcon(item: VaultItem): ImageVector = when (item.kind) {
    ItemKind.PHOTO -> Icons.Outlined.Image
    ItemKind.VIDEO -> Icons.Outlined.Movie
    ItemKind.AUDIO -> Icons.Outlined.AudioFile
    ItemKind.DOCUMENT -> if (item.mime == "application/pdf") Icons.Outlined.PictureAsPdf else Icons.Outlined.Description
    ItemKind.OTHER -> Icons.AutoMirrored.Outlined.InsertDriveFile
}

/** Miniatura descriptografada em memória; ícone quando não há miniatura. */
@Composable
fun ItemThumb(vaultId: String, item: VaultItem, modifier: Modifier = Modifier, iconSize: Int = 32) {
    Box(modifier.background(BookColors.SurfaceHigh), contentAlignment = Alignment.Center) {
        if (item.hasThumb) {
            SubcomposeAsyncImage(
                model = VaultImage(vaultId, item.id, thumb = true),
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                error = { Icon(itemIcon(item), null, tint = kindColor(item.kind), modifier = Modifier.size(iconSize.dp)) },
            )
        } else {
            Icon(itemIcon(item), null, tint = kindColor(item.kind), modifier = Modifier.size(iconSize.dp))
        }
    }
}


/** Vermelho dos favoritos. */
val FavoriteRed = androidx.compose.ui.graphics.Color(0xFFFF3D63)

/**
 * Destaque de favorito em cima da miniatura: borda vermelha, brilho vermelho embaixo e selo de
 * coração no canto. Usado em todas as grades (categorias, favoritos, álbuns, busca, recentes).
 */
@Composable
fun androidx.compose.foundation.layout.BoxScope.FavoriteDecor(favorite: Boolean, badgeAt: Alignment = Alignment.TopStart, small: Boolean = false) {
    if (!favorite) return
    Box(
        Modifier.matchParentSize().background(
            androidx.compose.ui.graphics.Brush.verticalGradient(
                0.55f to androidx.compose.ui.graphics.Color.Transparent,
                1f to FavoriteRed.copy(alpha = 0.45f),
            ),
        ),
    )
    Box(Modifier.matchParentSize().border(if (small) 2.dp else 2.5.dp, FavoriteRed, RoundedCornerShape(if (small) 10.dp else 6.dp)))
    Box(
        Modifier.align(badgeAt).padding(if (small) 4.dp else 6.dp).size(if (small) 18.dp else 24.dp)
            .background(FavoriteRed, androidx.compose.foundation.shape.CircleShape)
            .border(1.5.dp, androidx.compose.ui.graphics.Color.White, androidx.compose.foundation.shape.CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(androidx.compose.material.icons.Icons.Filled.Favorite, "Favorito", tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(if (small) 11.dp else 14.dp))
    }
}


/**
 * Ao tocar no arquivo de fachada do cofre falso: mostra um erro de arquivo corrompido e fecha o
 * app (tranca e some da tela), como se o arquivo grande estivesse danificado.
 */
@Composable
fun FacadeCrashDialog(name: String, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    fun close() {
        onDismiss()
        com.pereiranord.book.core.session.Session.lock(com.pereiranord.book.core.session.LockReason.MANUAL)
        context.findActivity()?.finishAndRemoveTask()
    }
    androidx.compose.runtime.LaunchedEffect(name) {
        kotlinx.coroutines.delay(4000)
        close()
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { close() },
        containerColor = BookColors.SurfaceHigh,
        title = { androidx.compose.material3.Text("Erro ao abrir o arquivo") },
        text = {
            androidx.compose.material3.Text(
                "Não foi possível abrir \"$name\".\n\nO arquivo está corrompido ou incompleto (erro 0x80070570). O Book será fechado.",
            )
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { close() }) { androidx.compose.material3.Text("Fechar") } },
    )
}
