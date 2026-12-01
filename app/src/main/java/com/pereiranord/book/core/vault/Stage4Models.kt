package com.pereiranord.book.core.vault

import kotlinx.serialization.Serializable

@Serializable
data class Note(
    val id: String,
    val title: String = "",
    /** Texto com marcações simples: **negrito**, *itálico*, # título, - lista, - [ ] tarefa. */
    val body: String = "",
    val color: Int = 0,
    val pinned: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
    /** IDs de itens do cofre anexados. */
    val attachments: List<String> = emptyList(),
)

@Serializable
data class NotesData(val notes: List<Note> = emptyList())

@Serializable
data class PasswordEntry(
    val id: String,
    val title: String,
    val username: String = "",
    val password: String = "",
    val url: String = "",
    val notes: String = "",
    val createdAt: Long,
    val updatedAt: Long,
    val favorite: Boolean = false,
)

@Serializable
data class PasswordsData(val entries: List<PasswordEntry> = emptyList())

@Serializable
data class Bookmark(val url: String, val title: String, val addedAt: Long)

@Serializable
data class HistoryEntry(val url: String, val title: String, val at: Long)

@Serializable
data class BrowserData(
    /** true = guardar histórico e logins (criptografados no cofre); false = apagar tudo ao fechar. */
    val keepData: Boolean = false,
    val adBlock: Boolean = true,
    val bookmarks: List<Bookmark> = emptyList(),
    val history: List<HistoryEntry> = emptyList(),
    /** Cookies por endereço (só quando keepData), restaurados ao abrir o navegador. */
    val cookies: Map<String, String> = emptyMap(),
)

/** App guardado na pasta segura (perfil de trabalho), lembrado pelo cofre. */
@Serializable
data class FolderApp(val packageName: String, val label: String, val icon: String? = null, val addedAt: Long)

@Serializable
data class FolderData(
    /** Segredo compartilhado com o Book da pasta segura para autenticar comandos (HMAC). */
    val secret: String? = null,
    val apps: List<FolderApp> = emptyList(),
    /** Apps que a pasta já tinha ao ser criada (o Android põe alguns): não entram na lista. */
    val baseline: List<String>? = null,
    /** Já explicou que a 1ª instalação na pasta pede uma permissão do Android. */
    val installHintShown: Boolean = false,
    /** Última informação da pasta: tem senha própria (dados criptografados ao trancar). */
    val separateLock: Boolean? = null,
)

/** Dados de segurança do cofre verdadeiro (criptografados com a chave dele). */
@Serializable
data class SecurityData(
    /** Chave privada que abre as fotos de intruso (a pública fica fora do cofre, só tranca). */
    val intruderKey: String? = null,
    /** Até quando os registros de intruso já foram vistos (para o aviso ao abrir o cofre). */
    val intruderSeenAt: Long = 0,
    /** Só no cofre falso: nome do arquivo de fachada (null = sem fachada). */
    val facadeName: String? = null,
)
