package com.pereiranord.book.ui.vault

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pereiranord.book.core.vault.DeletePlan
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.ui.components.Fmt
import com.pereiranord.book.ui.theme.BookColors

/** Um botão do diálogo de exclusão (ex.: "Mover para a lixeira", "Apagar de vez"). */
class DeleteChoice(
    val label: (count: Int) -> String,
    val danger: Boolean,
    val run: (ids: Set<String>, keptFavorites: Int) -> Unit,
)

/**
 * Diálogo de exclusão que separa os favoritos: se a seleção tem favoritos, pergunta
 * "Excluir favoritos?" com uma caixinha. Sem marcar, só os itens que NÃO são favoritos são
 * excluídos e os favoritos ficam onde estão.
 */
@Composable
fun DeleteItemsDialog(
    items: List<VaultItem>,
    title: (count: Int) -> String,
    explain: String?,
    choices: List<DeleteChoice>,
    onDismiss: () -> Unit,
) {
    val favorites = remember(items) { DeletePlan.favorites(items) }
    var includeFav by remember { mutableStateOf(false) }
    val ids = DeletePlan.ids(items, includeFav)
    val kept = if (includeFav) 0 else favorites
    val bytes = items.filter { it.id in ids }.sumOf { it.size }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BookColors.SurfaceHigh,
        title = {
            Text(
                if (favorites > 0) "Excluir favoritos?" else title(ids.size),
                modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
            )
        },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (favorites > 0) {
                    Text(
                        if (items.size == 1) "Este item está nos favoritos."
                        else "Você selecionou ${items.size} itens e $favorites ${if (favorites == 1) "é favorito" else "são favoritos"}.",
                        textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .border(1.dp, FavoriteRed.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                            .background(FavoriteRed.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
                            .clickable(role = Role.Checkbox) { includeFav = !includeFav }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = includeFav, onCheckedChange = { includeFav = it },
                            colors = CheckboxDefaults.colors(checkedColor = FavoriteRed),
                        )
                        Icon(Icons.Filled.Favorite, null, tint = FavoriteRed, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (favorites == 1) "Sim, excluir também o favorito" else "Sim, excluir também os $favorites favoritos",
                            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        when {
                            includeFav -> "Os favoritos também serão excluídos."
                            ids.isEmpty() && items.size == 1 -> "Marque a caixinha para excluir este favorito."
                            ids.isEmpty() -> "Todos os selecionados são favoritos. Marque a caixinha para excluí-los."
                            else -> "Os favoritos ficam guardados. Só ${if (ids.size == 1) "o outro item será excluído" else "os outros ${ids.size} itens serão excluídos"}."
                        },
                        textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted,
                    )
                }
                explain?.let { Text(it, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted) }
                if (ids.isNotEmpty()) {
                    Text("${ids.size} item(ns) · ${Fmt.bytes(bytes)}", style = MaterialTheme.typography.labelMedium, color = BookColors.TextMuted)
                }
                Spacer(Modifier.size(2.dp))
                choices.forEachIndexed { i, c ->
                    if (c.danger) {
                        OutlinedButton(
                            onClick = { onDismiss(); c.run(ids, kept) }, enabled = ids.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth(), border = BorderStroke(1.dp, if (ids.isNotEmpty()) BookColors.Danger else BookColors.Outline),
                        ) { Text(c.label(ids.size), color = if (ids.isNotEmpty()) BookColors.Danger else BookColors.TextMuted) }
                    } else if (i == 0) {
                        Button(onClick = { onDismiss(); c.run(ids, kept) }, enabled = ids.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text(c.label(ids.size)) }
                    } else {
                        OutlinedButton(onClick = { onDismiss(); c.run(ids, kept) }, enabled = ids.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text(c.label(ids.size)) }
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.textButtonColors()) { Text("Cancelar") }
            }
        },
        confirmButton = {},
    )
}

/** Texto do aviso depois de excluir, citando os favoritos que ficaram. */
fun deletedMessage(count: Int, keptFavorites: Int, where: String): String {
    val base = "$count $where"
    return if (keptFavorites > 0) "$base · ${if (keptFavorites == 1) "1 favorito mantido" else "$keptFavorites favoritos mantidos"}" else base
}
