package com.pereiranord.book.core.session

/**
 * "Voltar de onde parou".
 *
 * Quando o cofre tranca SOZINHO (saiu do app, tela apagou, acabou o tempo da senha), o Book anota
 * onde a pessoa estava: as telas abertas, o item no visualizador, a posição do vídeo/música (e se
 * estava tocando) e a rolagem das grades. Se o MESMO cofre for aberto de novo dentro do prazo
 * (padrão 5 minutos), o Book volta exatamente para lá.
 *
 * Segurança:
 * - fica só na memória do app (nunca vai para o disco) e some quando o prazo acaba;
 * - guarda só identificadores e números (rotas, ids, posições), nunca conteúdo, nomes ou textos;
 * - se outro cofre abrir (ex.: o cofre falso), a anotação é apagada sem ser usada;
 * - trancar pelo botão de cadeado é "terminei": não guarda nada;
 * - telas de segurança (trocar senha, novo código de recuperação, backup), câmera e gravador nunca
 *   são reabertas sozinhas.
 */
object Resume {
    data class Media(val itemId: String, val positionMs: Long, val playing: Boolean, val speed: Float = 1f)

    data class Snapshot(
        val vaultId: String,
        val routes: List<String>,
        val media: Media?,
        val scrolls: Map<String, Pair<Int, Int>>,
        val expiresAt: Long,
    )

    /** Primeiro trecho das rotas que nunca são reabertas sozinhas. */
    val NEVER = setOf("change-credential", "new-recovery", "camera", "recorder", "decoy", "backup", "update", "disguise")

    private val lock = Any()

    // Enquanto o cofre está aberto.
    private var liveViewerItem: String? = null
    private var liveMedia: Media? = null
    private val liveScroll = HashMap<String, Pair<Int, Int>>()

    // Depois de trancar, até abrir de novo ou o prazo acabar.
    private var pending: Snapshot? = null

    // Depois de abrir de novo: o que as telas ainda vão usar (uma vez só).
    private var restoredMedia: Media? = null
    private val restoredScroll = HashMap<String, Pair<Int, Int>>()

    /** O visualizador mostra este item agora. */
    fun trackViewer(itemId: String?) = synchronized(lock) { liveViewerItem = itemId }

    /**
     * Estado do player. Também é chamado quando o player fecha logo depois de trancar: aí atualiza a
     * anotação já feita (posição exata), se for o mesmo item.
     */
    fun trackMedia(media: Media) = synchronized(lock) {
        val p = pending
        if (p != null) {
            if (p.media?.itemId == media.itemId) pending = p.copy(media = media)
        } else {
            liveMedia = media
        }
    }

    fun trackScroll(key: String, index: Int, offset: Int) = synchronized(lock) {
        if (pending == null) liveScroll[key] = index to offset
    }

    /**
     * Chamado na hora em que o cofre tranca. [routes] são as telas abertas, da primeira (início) até
     * a de cima, já com os valores (ex.: "viewer/kind-VIDEO/ab12").
     */
    fun capture(vaultId: String, routes: List<String>, reason: LockReason, windowMs: Long, now: Long) = synchronized(lock) {
        val keep = windowMs > 0 && (reason == LockReason.BACKGROUND || reason == LockReason.SESSION_EXPIRED)
        val plan = if (keep) plan(routes, liveViewerItem) else emptyList()
        // Só a tela inicial: não há para onde voltar.
        pending = if (plan.size <= 1) {
            null
        } else {
            val top = plan.last()
            val viewerId = top.takeIf { it.startsWith("viewer/") }?.substringAfterLast('/')
            Snapshot(
                vaultId = vaultId,
                routes = plan,
                media = liveMedia?.takeIf { viewerId != null && it.itemId == viewerId },
                scrolls = liveScroll.filterKeys { it in plan },
                expiresAt = now + windowMs,
            )
        }
        liveViewerItem = null; liveMedia = null; liveScroll.clear()
        restoredMedia = null; restoredScroll.clear()
    }

    /**
     * Um cofre acabou de abrir. Devolve as telas para reabrir (a primeira é a inicial) ou null.
     * Qualquer anotação de outro cofre, ou vencida, é descartada.
     */
    fun onOpen(vaultId: String, now: Long): List<String>? = synchronized(lock) {
        val p = pending
        pending = null
        liveViewerItem = null; liveMedia = null; liveScroll.clear()
        restoredMedia = null; restoredScroll.clear()
        if (p == null || p.vaultId != vaultId || now > p.expiresAt) return null
        restoredMedia = p.media
        restoredScroll.putAll(p.scrolls)
        p.routes
    }

    /** O player deste item deve continuar daqui (uma vez só). */
    fun takeMedia(itemId: String): Media? = synchronized(lock) {
        val m = restoredMedia?.takeIf { it.itemId == itemId }
        restoredMedia = null
        m
    }

    fun takeScroll(key: String): Pair<Int, Int>? = synchronized(lock) { restoredScroll.remove(key) }

    /** Apaga a anotação se o prazo acabou (chamado por um temporizador). */
    fun expire(now: Long) = synchronized(lock) {
        if ((pending?.expiresAt ?: Long.MAX_VALUE) <= now) pending = null
    }

    fun hasPending(): Boolean = synchronized(lock) { pending != null }

    fun clear() = synchronized(lock) {
        pending = null
        liveViewerItem = null; liveMedia = null; liveScroll.clear()
        restoredMedia = null; restoredScroll.clear()
    }

    /**
     * Quais telas reabrir: corta na primeira que nunca deve reabrir sozinha e troca o item do
     * visualizador pelo que estava na tela (a pessoa pode ter passado para o lado).
     */
    internal fun plan(routes: List<String>, viewerItem: String?): List<String> {
        val out = ArrayList<String>(routes.size)
        for (r in routes) {
            if (r.substringBefore('/') in NEVER) break
            out += r
        }
        val v = out.indexOfLast { it.startsWith("viewer/") }
        if (v >= 0 && viewerItem != null && v == out.lastIndex) {
            out[v] = out[v].substringBeforeLast('/') + "/" + viewerItem
        }
        return out
    }
}
