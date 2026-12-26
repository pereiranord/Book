package com.pereiranord.book.core.releases

/** Uma versão publicada do Book: o que entrou, o que foi corrigido e o que ainda não tinha. */
data class Release(
    val version: String,
    val code: Int,
    val date: String,
    val title: String,
    val added: List<String>,
    val fixed: List<String> = emptyList(),
    val notYet: List<String> = emptyList(),
)

/**
 * Histórico completo de versões (mais nova primeiro). A cada atualização, a primeira entrada
 * aparece uma única vez num aviso de novidades depois de abrir o cofre.
 */
object ReleaseNotes {
    val all: List<Release> = listOf(
        Release(
            "0.7.0", 11, "26/12/2026", "Seleção como no Google Fotos e voltar de onde parou",
            added = listOf(
                "Seleção como no Google Fotos: segure uma foto ou vídeo e, sem soltar, arraste o dedo para marcar vários de uma vez. Perto da borda a tela rola sozinha.",
                "Começar o arraste num item já marcado desmarca o intervalo; voltar o dedo devolve os itens ao que eram antes.",
                "No modo seleção, o círculo ao lado da data marca ou desmarca o dia inteiro. \"Selecionar tudo\" vira \"Desmarcar tudo\" quando tudo já está marcado.",
                "O item marcado encolhe e ganha cantos arredondados; o topo mostra quantos itens e quantos MB/GB estão marcados.",
                "Ao excluir uma seleção com favoritos, o Book pergunta \"Excluir favoritos?\" com uma caixinha. Sem marcar, só os itens que não são favoritos são excluídos. Vale para lixeira, apagar para sempre, esvaziar lixeira, visualizador e analisador de repetidos.",
                "Voltar de onde parou: se o Book trancar sozinho (saiu do app, a tela apagou ou acabou o tempo da senha) e você abrir de novo em até 5 minutos, ele volta para a mesma tela, no mesmo vídeo, foto ou música, no ponto exato, tocando ou pausado como estava. O prazo pode ser 1, 5 ou 15 minutos ou desligado (Configurações > Segurança).",
                "Proteção contra apps espiões de acessibilidade: se um app desconhecido tiver a permissão de Acessibilidade (que deixa ler a tela de outros apps), o Book fica invisível para ele e mostra um aviso com o botão Desativar. Leitores de tela do sistema, como o TalkBack, continuam funcionando.",
                "Android 14 ou mais novo: o Book também se esconde sozinho de qualquer app de acessibilidade que não seja leitor de tela de verdade.",
            ),
            fixed = listOf(
                "Arrastar para selecionar podia desmarcar itens que já estavam marcados antes do arraste.",
                "Com vários itens marcados, o título do topo (\"16 selecionados\") quebrava em 3 linhas. Agora mostra o número e o tamanho.",
                "Segurança: um gravador de tela com \"som interno\" conseguia gravar o ÁUDIO dos vídeos e músicas do cofre (a imagem já saía preta). Agora o som também fica bloqueado.",
                "Segurança: no Android 13 ou mais antigo, um app com permissão de Acessibilidade conseguia ler os nomes dos arquivos e os textos do Book (imagens não). Agora o Book se esconde dele e avisa.",
            ),
        ),
        Release(
            "0.6.2", 10, "01/12/2026", "Analisador do celular igual ao do cofre",
            added = listOf(
                "A análise do armazenamento do celular agora também acha fotos e vídeos parecidos e arquivos de mesmo nome, além dos idênticos.",
                "Mostra quantos arquivos e quantos GB foram analisados, com etapas, filtro por tipo e \"Analisar de novo\".",
                "Uma foto com cópia exata E cópia do WhatsApp agora aparece nos dois grupos (antes a do WhatsApp ficava de fora).",
            ),
            fixed = listOf(
                "Na análise do celular, a barra contava só os arquivos de tamanho igual e parecia parar em poucos GB.",
                "Confirmação de exclusão do celular com botões centralizados.",
                "\"Mesmo nome\" não junta mais duas fotos diferentes só porque têm nomes como \"image.jpg\".",
                "Um arquivo que é o principal em algum grupo nunca é selecionado nem apagado.",
            ),
        ),
        Release(
            "0.6.1", 9, "01/12/2026", "Analisador de repetidos mais completo",
            added = listOf(
                "O analisador passa por TODOS os arquivos do cofre e mostra quanto foi analisado.",
                "Novo: fotos e vídeos parecidos: a mesma imagem em outra qualidade, tamanho ou compressão (cópias do WhatsApp), mais clara ou escura, com pequeno corte ou com barras pretas.",
                "Páginas de texto e imagens quase lisas ficam fora dos parecidos, para não confundir documentos diferentes.",
                "Novo: arquivos com o mesmo nome (ex.: \"contrato (1).pdf\") e tamanho quase igual.",
                "Filtro por tipo de repetição e botões para selecionar só os idênticos ou também os parecidos.",
                "Botão \"Analisar de novo\" sempre visível depois da análise.",
            ),
            fixed = listOf(
                "A análise parecia parar em poucos GB: só os arquivos de tamanho igual eram lidos e os outros nem apareciam na conta.",
                "Botões \"Mover para a lixeira\" e \"Apagar de vez\" agora ficam centralizados.",
            ),
        ),
        Release(
            "0.6.0", 8, "01/12/2026", "Avisos de intruso, novidades e correções",
            added = listOf(
                "Ao abrir o cofre, um aviso mostra quando houve tentativa de acesso e foto do intruso, com botão para ver as fotos.",
                "Prazo para as fotos de intruso se apagarem sozinhas: 1, 5, 7, 15 ou 30 dias (ou nunca).",
                "Histórico de versões (esta tela) e aviso de novidades a cada atualização.",
                "Favoritos com mais destaque: coração vermelho e borda nas fotos e vídeos, em todas as telas.",
                "Cofre falso: arquivo de fachada com nome de algo grande e o mesmo tamanho que o Book ocupa no celular. Ao tentar abrir, dá erro e o app fecha.",
            ),
            fixed = listOf(
                "Novo código de recuperação: agora aparece para você anotar e só passa a valer depois de confirmado (antes ele podia ser trocado sem aparecer na tela).",
                "Travamentos ao ir para a tela inicial: o Book não acorda mais o cofre de apps sem necessidade e deixa a parte pesada do trancamento para quando a tela apagar.",
            ),
        ),
        Release(
            "0.5.1", 7, "01/12/2026", "Duplicados dentro do cofre",
            added = listOf(
                "O gerenciador de arquivos passou a analisar a galeria trancada: categorias, pesquisa, espaço ocupado e arquivos idênticos dentro do cofre (SHA-256).",
                "Pré-visualização no visualizador do cofre, cópia principal sempre mantida, lixeira ou apagar de vez com confirmação.",
                "A análise do armazenamento do celular continua como opção.",
            ),
        ),
        Release(
            "0.5.0", 6, "01/12/2026", "Ambiente privado e privacidade",
            added = listOf(
                "Cofre de aplicativos: um ambiente privado com apps, contas e dados próprios, aberto só pelo Book.",
                "Tranca sozinho ao sair (tela inicial, outro app, tela apagada, fim da sessão): apps escondidos e encerrados.",
                "Senha própria do cofre de apps; com ela, a chave dos dados do ambiente sai da memória ao trancar.",
                "Cofre falso, foto do intruso, disfarce do ícone (com calculadora que funciona) e backup criptografado.",
                "Gerenciador de arquivos com busca de duplicados no armazenamento do celular.",
            ),
            fixed = listOf("Os apps da pasta só sumiam ao apertar o cadeado: agora qualquer bloqueio tranca o ambiente."),
        ),
        Release(
            "0.4.0", 5, "01/12/2026", "Notas, senhas, navegador e apps",
            added = listOf(
                "Notas criptografadas com formatação, tarefas, cores, fixar e anexos.",
                "Gerenciador de senhas com gerador e cópia que se apaga em 30 segundos.",
                "Navegador privado: só HTTPS, bloqueio de rastreadores e downloads direto para o cofre.",
                "Guardar no cofre o APK de apps instalados e instalar a partir dele.",
                "Pasta segura (perfil de trabalho) para clonar apps.",
            ),
            fixed = listOf("Telas do sistema abertas pelo Book (seletor, permissão, instalador) não trancam mais o cofre no meio."),
            notYet = listOf("Os apps da pasta ainda continuavam visíveis ao sair do Book sem apertar o cadeado."),
        ),
        Release(
            "0.3.1", 4, "30/11/2026", "Extrair ZIP direto no cofre",
            added = listOf(
                "Extrair ZIP (inclusive com senha) direto para o cofre, sem cópia em claro no celular.",
                "Ao mover arquivos, cada original é apagado assim que a cópia criptografada fica pronta.",
                "Novas versões passaram a ser publicadas automaticamente para o botão de atualização.",
            ),
        ),
        Release(
            "0.3.0", 3, "30/11/2026", "Câmera, gravador e documentos",
            added = listOf(
                "Câmera interna: fotos e vídeos vão direto para o cofre, sem passar pela galeria.",
                "Gravador de áudio criptografado enquanto grava, com a tela apagada.",
                "Visualizador de PDF, TXT/CSV, DOCX e XLSX sem app externo.",
                "Player de áudio completo (velocidade, ±10 s, retomar de onde parou).",
            ),
        ),
        Release(
            "0.2.0", 2, "30/11/2026", "Primeira versão",
            added = listOf(
                "Cofre 100% offline e criptografado (AES-256-GCM, Argon2id e chip de segurança do Android).",
                "PIN, padrão, senha e biometria; senha a cada 1 hora; código de recuperação.",
                "Espera crescente após erros e autodestruição opcional.",
                "Print bloqueado, app em branco nos recentes e teclado em modo incógnito.",
                "Galeria com álbuns, favoritos, lixeira, busca, grade de 2 a 5 colunas e modo lista.",
                "Importar copiando ou movendo (com pausar e cancelar) e Compartilhar → Book sempre com senha.",
                "Fotos com zoom e EXIF, vídeos com velocidade; exportar removendo a localização.",
                "Botão \"Procurar atualização\" seguro (só GitHub, SHA-256 e mesma assinatura).",
            ),
            notYet = listOf("Câmera interna, gravador, documentos, notas, senhas, navegador e cofre de apps vieram nas versões seguintes."),
        ),
    )

    val latest: Release get() = all.first()
}
