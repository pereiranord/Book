package com.pereiranord.book.share

/**
 * Máquina de estados do "Compartilhar → Book". Regras de segurança (cobertas por testes):
 * - SEMPRE começa exigindo autenticação, mesmo que o cofre principal esteja aberto;
 * - nada do conteúdo compartilhado é lido antes da autenticação;
 * - sair da tela ou cancelar antes de importar descarta tudo;
 * - depois de descartado, não há como voltar (é preciso compartilhar de novo).
 */
class ShareGate {
    enum class Stage { NEEDS_AUTH, CHOOSING, IMPORTING, DONE, DISCARDED }

    var stage: Stage = Stage.NEEDS_AUTH
        private set

    /** O conteúdo (nome/tamanho/bytes) só pode ser acessado depois da autenticação. */
    val mayReadContent: Boolean get() = stage == Stage.CHOOSING || stage == Stage.IMPORTING

    fun onAuthenticated(): Boolean {
        if (stage != Stage.NEEDS_AUTH) return false
        stage = Stage.CHOOSING
        return true
    }

    fun onImportStarted(): Boolean {
        if (stage != Stage.CHOOSING) return false
        stage = Stage.IMPORTING
        return true
    }

    fun onImportFinished() {
        if (stage == Stage.IMPORTING) stage = Stage.DONE
    }

    /** Usuário cancelou, voltou ou saiu do app antes de importar. */
    fun onLeave() {
        if (stage == Stage.NEEDS_AUTH || stage == Stage.CHOOSING) stage = Stage.DISCARDED
    }

    fun onCancel() {
        if (stage != Stage.IMPORTING) stage = Stage.DISCARDED
    }
}
