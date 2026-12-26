# Book

Cofre de arquivos 100% offline para Android (8+). Fotos, vídeos, documentos e áudios ficam
criptografados dentro do app, protegidos por PIN, padrão, senha ou biometria.

**Versão atual: 0.7.0, com as etapas 1 a 5 do plano: galeria, câmera, gravador, documentos, ZIP, notas, senhas, navegador privado, APKs, cofre de aplicativos (ambiente privado), cofre falso, foto do intruso, disfarce do ícone, backup criptografado e gerenciador de arquivos com duplicados.**

## O que já funciona

### Etapa 1 – Base e segurança
- Configuração inicial guiada: explicação, escolha do bloqueio (PIN de 6+ dígitos, padrão ou senha), código de recuperação, biometria.
- **Sessão de 1 hora** (configurável: 15/30/60 min):
  - a senha é exigida a cada hora;
  - dentro desse tempo, a biometria reabre o cofre;
  - quando o tempo acaba, o app volta na hora para a tela de bloqueio;
  - reiniciar o celular sempre exige a senha.
- Trancar ao sair do app: imediato, 30 s, 1 min ou 5 min.
- Tentativas erradas com espera crescente (30 s → 1 h).
- Autodestruição em cadeia opcional: depois de X erros, apaga as chaves na hora e depois os arquivos, do mais rápido ao mais demorado.
- "Esqueci a senha" com o código de recuperação de 24 caracteres.
- Proteção da tela:
  - print e gravação de tela bloqueados;
  - o app aparece em branco na tela de recentes;
  - o teclado fica em modo incógnito;
  - não há backup na nuvem.
- Aviso quando o celular tem root.

### Etapa 2 – Galeria
- Painel inicial com categorias, espaço usado e itens recentes.
- Importar:
  - da galeria (seletor próprio com álbuns do aparelho);
  - do seletor de arquivos;
  - pelo **Compartilhar → Book** de outros apps.
- O app pergunta toda vez se é para **copiar ou mover**.
- A transferência pode ser **pausada, retomada e cancelada**.
- Grade de 2 a 5 colunas (pinça), agrupada por data, com seleção múltipla (segure e arraste) e modo lista.
- Fotos: zoom e deslizar entre elas, GIF animado e detalhes EXIF.
- Vídeos: velocidade de 0,5× a 2× e retomar de onde parou.
- Áudios: player básico.
- Álbuns, favoritos, busca, ordenação e lixeira com prazo configurável.
- Exportar com aviso, com opção de remover a localização (GPS) das fotos.

### Etapa 3 – Câmera, gravador, documentos e áudio
- **Câmera interna**:
  - foto e vídeo, câmera frontal/traseira, flash, zoom por pinça, foco ao tocar, sem som de obturador;
  - vai direto para o cofre e não aparece na galeria;
  - a foto é criptografada direto da memória;
  - o vídeo passa por um temporário privado, que é apagado logo depois;
  - um vídeo interrompido (app fechado no meio) entra no cofre na próxima abertura.
- **Gravador**:
  - AAC criptografado enquanto grava (nada em claro no disco);
  - continua com a tela apagada, com notificação neutra (pausar/parar);
  - qualidade normal ou alta; dá para renomear.
- **Documentos sem app externo**:
  - PDF com zoom por página;
  - TXT/CSV em tabela;
  - DOCX com títulos, listas, negrito/itálico e tabelas;
  - XLSX com abas.
- **Player de áudio**: barra de progresso, ±10 s, anterior/próxima, velocidade de 0,5× a 2×, repetir e retomar de onde parou.

### Extrair ZIP direto para o cofre (0.3.1)
- Em **Adicionar → Extrair ZIP**, escolha um `.zip` em qualquer pasta do celular. Também funciona com um `.zip` que já está no cofre: abra o arquivo e toque em **Extrair para o cofre**.
- Cada arquivo de dentro do ZIP é descompactado e criptografado direto no cofre. Nada é extraído em claro para o disco.
- Aceita ZIP com senha (AES ou ZipCrypto). A senha é pedida na hora e não fica guardada.
- Dá para pausar, retomar e cancelar. O que já foi extraído fica no cofre.
- Os arquivos vão para um álbum com o nome do ZIP. Lixo de macOS/Windows (`__MACOSX`, `.DS_Store`, `Thumbs.db`) é ignorado.
- A opção **"Apagar o ZIP depois de extrair"** só apaga o `.zip` quando TUDO estiver seguro no cofre.
  - Um ZIP não permite remover arquivos de dentro dele um a um sem reescrevê-lo inteiro, o que gastaria mais espaço e tempo.
  - Se a extração não terminar, o ZIP é mantido.
- Ao **mover** arquivos comuns para o cofre, cada original é apagado assim que sua cópia criptografada fica pronta.
  - Exceção: fotos e vídeos da galeria no Android 11+. O sistema exige uma confirmação única, que aparece no fim.

### Etapa 4 – Notas, senhas, navegador e apps (0.4.0)
Fica em **Cofre de dados** no painel inicial. Tudo é guardado criptografado dentro do cofre.

- **Notas**:
  - título, texto com negrito, itálico, título, listas e tarefas (com caixinha de marcar);
  - 8 cores, fixar no topo, busca, anexos (arquivos do cofre);
  - salva sozinha enquanto você digita; nota vazia é descartada;
  - teclado em modo incógnito (não aprende o que é digitado).
- **Senhas**:
  - nome, usuário, senha, site e observações; favoritas no topo; busca;
  - gerador (8 a 64 caracteres; maiúsculas, minúsculas, números, símbolos; evitar parecidos) com medidor de força;
  - copiar marca o conteúdo como sensível e apaga a área de transferência em 30 s.
- **Navegador privado**:
  - só HTTPS (links `http://` viram `https://`); certificado inválido é sempre recusado;
  - bloqueio de anúncios e rastreadores com lista embutida (nada é baixado);
  - cookies de terceiros desligados; câmera, microfone e localização sempre negados;
  - **downloads vão direto para o cofre**, criptografados enquanto baixam;
  - favoritos protegidos no cofre;
  - você escolhe: **apagar tudo ao fechar** (padrão) ou **guardar histórico e logins** criptografados no cofre.
- **Apps (APK)**:
  - **guardar no cofre o APK de um app instalado** (inclusive apps divididos em várias partes);
  - importar um APK baixado (pelo navegador do Book ou de fora);
  - **instalar no celular** a partir do cofre, pelo instalador oficial do Android.
- **Pasta segura** (perfil de trabalho do Android administrado pelo Book):
  - criada pelo próprio Android, aparece como aba "Trabalho" no launcher, com dados separados;
  - **clonar um app instalado**: apps do sistema são ativados na pasta; apps baixados são instalados nela com os mesmos arquivos (o Android pede confirmação);
  - **instalar um APK do cofre direto na pasta**: o APK sai descriptografado por um "cano" em memória, sem cópia em claro no disco;
  - os apps da pasta ficam **congelados** (somem do launcher) e só são liberados com o cofre aberto;
  - eles congelam na hora quando você tranca o Book, e sozinhos no fim da sessão de 1 hora; ao reiniciar o celular, começam congelados;
  - na primeira instalação na pasta, o Android pede para permitir que o Book da pasta instale apps, e fecha o Book uma vez (é normal).

### Etapa 5 – Ambiente privado e recursos de privacidade (0.5.0)

#### Cofre de aplicativos (ambiente privado)
Um segundo espaço do Android, só seu, administrado pelo Book (tecnicamente, um perfil de trabalho
— a mesma base que a Pasta Segura da Samsung usa por baixo, via Knox).
- Apps instalados nele têm **dados, contas, arquivos e configurações próprios**, separados do celular (dá para usar outra conta no mesmo app).
- **Tela inicial própria dentro do Book**: os apps do ambiente só abrem por ali.
- **Senha própria** (pedida pelo próprio Android; usa biometria se o aparelho permitir).
- **Tranca sozinho ao sair**, sem precisar do cadeado: tela inicial, outro app, recentes, tela apagada, fim da sessão ou Book trancado por qualquer motivo.
- Trancado, os apps ficam **escondidos** (o Android os trata como não instalados: somem do launcher e dos recentes e não abrem por atalho), os processos são **encerrados** e, com a senha própria, a **chave que descriptografa os dados do ambiente sai da memória**.
- Ao reiniciar o celular, começa trancado.

Por que antes só sumia no cadeado: o Book só congelava a pasta quando o motivo do bloqueio não era
"saiu do app" (para não fechar o app recém-aberto) e, com o Book em segundo plano, o Android não
deixava enviar o comando (era uma tela). Agora há um canal de controle que funciona em segundo plano
e um vigia que percebe quando você sai do ambiente.

#### Cofre falso
Uma segunda senha (do mesmo tipo da principal) abre um cofre de fachada, completo e independente, que
não mostra nada do verdadeiro. O arquivo de chaves sempre tem espaços reservados com dados
aleatórios, então não dá para saber se existe um cofre falso.

#### Segurança e intrusos
Depois de N tentativas erradas, foto pela câmera frontal (sem som e sem prévia), com data, hora e
número de erros. O registro é trancado com chave pública na hora; só o cofre verdadeiro abre.

#### Disfarce do aplicativo
Ícone e nome discretos (Calculadora, Notas rápidas, Clima, Ferramentas). A **Calculadora funciona de
verdade** e só abre o Book com o código secreto + "=". Sempre fica um ícone para abrir o app.

#### Backup e restauração
Um arquivo único com arquivos, notas, senhas, favoritos e configurações, protegido por uma senha só
do backup (Argon2id + AES-256-GCM em blocos). Restaurar soma ao cofre aberto; com senha errada ou
arquivo alterado, nada muda.

#### Gerenciador de arquivos (dentro do cofre)
Analisa a **galeria trancada**: categorias (fotos, vídeos, áudios, documentos, outros), pesquisa por
nome ou álbum e espaço ocupado. Encontra arquivos **idênticos** dentro do cofre (mesmo SHA-256), mesmo
com nomes diferentes: agrupa, mostra nome, tamanho, formato, álbum e data, abre no visualizador do
cofre antes de decidir, seleciona em lote mantendo uma cópia principal (favorita, ou a que está num
álbum, ou a mais antiga) e, com confirmação, manda para a lixeira do cofre ou apaga de vez.
Tudo é lido descriptografando só na memória; o SHA-256 de cada arquivo fica guardado no índice
criptografado, então as próximas análises são rápidas.

Opcional: o mesmo analisador também pode varrer o armazenamento do celular (precisa de "Acesso a
todos os arquivos").

### 0.7.0 – Seleção como no Google Fotos, voltar de onde parou e teste de segurança
- **Seleção arrastando**: segure uma foto ou vídeo e, sem soltar, arraste para marcar vários; perto da borda a tela rola sozinha. Começar num item já marcado desmarca. O círculo ao lado da data marca o dia inteiro; "Selecionar tudo" vira "Desmarcar tudo".
- **"Excluir favoritos?"**: ao excluir uma seleção com favoritos, aparece uma caixinha (desmarcada). Sem marcar, só os itens que não são favoritos são excluídos. Vale para lixeira, apagar para sempre, esvaziar lixeira, visualizador e analisador de repetidos.
- **Voltar de onde parou**: se o Book trancar sozinho (saiu do app, tela apagou, acabou o tempo) e for aberto de novo em até 5 minutos (1, 5, 15 ou desligado), volta para a mesma tela, no mesmo vídeo, foto ou música, no ponto exato e na mesma velocidade. Só guarda na memória o número do item e a posição; depois do prazo, ou se o Android fechar o app, abre na tela inicial.
- **Proteção contra apps de acessibilidade**: um app desconhecido com a permissão de Acessibilidade consegue ler os textos de outros apps. Quando existe um, o Book fica invisível para ele (tela principal, diálogos, menus e painéis) e mostra um aviso com o botão "Desativar". Leitores de tela do sistema (TalkBack) continuam funcionando. No Android 14+ o Book já se esconde de quem não é leitor de tela de verdade.
- **Áudio protegido**: gravadores de tela com "som interno" não conseguem gravar o som dos vídeos e músicas do cofre.

#### Teste de fumaça de segurança (0.7.0, versão final assinada, Android 11 com root)
| Teste | Resultado |
|---|---|
| Print/gravação da tela com o Book aberto | Recusado pelo sistema (`FB is protected: PERMISSION_DENIED`) |
| Miniatura na tela de "Recentes" | Cinza, sem conteúdo |
| App espião sem permissões especiais: 39 tentativas (pastas do Book, Android/data, MediaStore, varredura de todo o armazenamento por SHA-256, componentes, provedores, serviços, broadcasts falsos) | 39 bloqueadas, 0 arquivos encontrados |
| App espião tentando abrir o Book direto | Cai na tela "Cofre trancado" |
| App espião com Acessibilidade, antes da correção | Lia nomes de arquivos; os prints dele saíam pretos; não via quais números do PIN foram tocados |
| App espião com Acessibilidade, depois da correção | Não lê nenhum texto (tela de bloqueio, início, galeria, foto aberta e diálogos) |
| Dados do Book copiados com root (25 arquivos) | Conteúdo e miniaturas com entropia 7,99 de 8 (aleatório); nenhum JPEG/MP4, nome de arquivo, PIN, código de recuperação ou pedaço dos originais |
| Arquivos temporários durante o vídeo | Nenhum: o vídeo é lido e descriptografado direto do arquivo criptografado |
| Registro do sistema (logcat) | Sem nomes de arquivos, PIN ou código |
| Backup do Android | Desligado (`allowBackup=false`) |

### 0.6.2 – Analisador do celular igual ao do cofre
- A análise do armazenamento do celular usa os mesmos 3 métodos do cofre: **idênticos**, **parecidos** (mesma impressão visual, calculada da mesma miniatura de 480 px) e **mesmo nome**.
- Mostra quantos arquivos e GB foram analisados. O "usado" do armazenamento também inclui sistema, apps e dados de apps, que não são arquivos, então é normal ser bem maior.
- As impressões visuais dos arquivos do celular ficam só na memória: a lista dos seus arquivos não é gravada em lugar nenhum.
- A cópia principal de cada grupo de idênticos também entra nos parecidos (no cofre e no celular).
- "Mesmo nome" exige, para fotos e vídeos, que as imagens também se pareçam (até 32 de 128 bits).
- Um arquivo que é o principal em qualquer grupo nunca é selecionado nem apagado.

### 0.6.1 – Analisador de repetidos mais completo
Passa por todos os arquivos do cofre com 3 métodos: **idênticos** (SHA-256), **fotos e vídeos parecidos**
e **mesmo nome** com tamanho quase igual. Mostra quanto foi analisado, tem filtro por tipo e
"Analisar de novo" sempre visível.

Como funcionam os "parecidos":
- Usa a miniatura que já está no cofre: corta as barras lisas das bordas e calcula dois hashes de brilho (horizontal e vertical, 128 bits).
- Entra no grupo quem tem até 16 bits diferentes da maior cópia (20 nos vídeos, que também precisam ter quase a mesma duração). Não há efeito cadeia.
- Calibrado com simulação: acha 100% das cópias recomprimidas (WhatsApp), redimensionadas, com brilho/contraste/saturação alterados, corte de 3% ou barras pretas, e cerca de 80% com corte de 5%. Não houve nenhum falso positivo em cerca de 73 mil pares de fotos diferentes.
- Fica de fora dos parecidos:
  - imagens com pouco detalhe (páginas de texto, paredes, telas escuras), porque nelas páginas diferentes pareceriam iguais. Continuam nos idênticos e no mesmo nome;
  - cortes grandes e fotos giradas ou espelhadas.
- Fotos tiradas em sequência (quase iguais) e prints da mesma tela de um app podem aparecer como parecidos: confira antes de apagar.

### 0.6.0 – Avisos, novidades e correções
- **Aviso de intruso**: ao abrir o cofre verdadeiro, se houve tentativa de acesso com foto ainda não vista, aparece um aviso com o botão "Ver fotos".
- **Prazo das fotos de intruso**: apagam sozinhas depois de 1, 5, 7, 15 ou 30 dias (ou nunca).
- **Novidades e versões**: histórico completo de todas as versões em Configurações → Sobre, e um aviso único com o que mudou a cada atualização.
- **Favoritos em destaque**: borda, brilho e selo de coração vermelhos nas fotos e vídeos favoritos, em todas as telas.
- **Arquivo de fachada no cofre falso**: um arquivo com nome de algo grande (ex.: "18 aplicativos.zip") e o mesmo tamanho que o Book ocupa no celular. Não ocupa espaço; ao abrir, mostra erro de arquivo corrompido e o app fecha.
- **Correção**: o novo código de recuperação agora aparece para anotar e só passa a valer depois de confirmado.
- **Correção**: travamentos ao ir para a tela inicial (o Book não acorda mais o cofre de apps sem necessidade e deixa a parte pesada do trancamento para quando a tela apagar).

### Atualização
Em Configurações → **Procurar atualização**. Veja a seção de releases abaixo.

## Segurança

| Camada | Como |
|---|---|
| Conteúdo | AES-256-GCM em blocos de 256 KB (Tink `AesGcmHkdfStreaming`), chave por arquivo via HKDF, blocos autenticados |
| Índice/miniaturas | AES-256-GCM com subchaves HKDF da chave mestra |
| Senha | Argon2id (64 MiB, t=4, p=2) → KEK |
| Aparelho | Slots envolvidos por chave AES-256 do Android Keystore (TEE/StrongBox), não exportável |
| Biometria | Chave do Keystore com biometria forte, invalidada ao cadastrar nova digital |
| Compartilhar | Tela separada; sempre pede autenticação; nada é lido antes; sair descarta |
| PDF aberto | Android 11+: arquivo anônimo em memória (memfd); Android 8–10: temporário apagado do sistema de arquivos logo ao abrir |
| DOCX/XLSX | XML sem DTD/entidades externas (anti-XXE), limites contra *zip bomb* e caminhos `../` |
| Notas, senhas, navegador | Um documento AES-256-GCM por recurso, com subchave HKDF própria e gravação atômica |
| Downloads do navegador | Só HTTPS (inclusive redirecionamentos); criptografados em fluxo, direto no cofre |
| Cofre de apps | Perfil de trabalho administrado pelo Book; comandos assinados com HMAC-SHA256 (horário de 5 min, nonce único); canal de controle alcançável só pelo próprio Book (permissão de URI + conferência do app chamador); ao trancar: apps escondidos e encerrados e, com senha própria, chave do perfil fora da memória (`lockNow(FLAG_EVICT_CREDENTIAL_ENCRYPTION_KEY)`) |
| Cofre falso | Slot oculto entre slots preenchidos com lixo aleatório do mesmo tamanho; chave e pasta próprias |
| Foto do intruso | ECIES P-256 + AES-GCM (Tink): gravada com a chave pública; a privada fica no cofre verdadeiro |
| Disfarce | Código da calculadora guardado como hash com sal (20 mil rodadas de SHA-256) |
| Backup | Argon2id (senha do backup) + AES-256-GCM em blocos de 256 KB, cabeçalho autenticado |
| Tela | `FLAG_SECURE` (sem prints, gravação nem miniatura nos Recentes) e teclado sem aprendizado |
| Acessibilidade | Android 14+: `accessibilityDataSensitive`; com app desconhecido de Acessibilidade ligado, todas as janelas do Book ficam vazias para ele e aparece um aviso |
| Áudio | `allowAudioPlaybackCapture=false` e `ALLOW_CAPTURE_BY_NONE` no player |
| Voltar de onde parou | Só na memória (número do item, posição, velocidade); nunca gravado; vale só para o mesmo cofre e dentro do prazo |

**Limitações** (também explicadas dentro do app):
- celular com root ou malware pode capturar a tela ou o que é digitado;
- um app de acessibilidade que o Android considera leitor de tela (vem com o sistema, ou no Android 14+ se declara "ferramenta de acessibilidade") ainda consegue ler os textos: confira a lista em Configurações → Acessibilidade;
- com o cofre aberto, os dados estão em RAM;
- arquivos exportados saem da proteção;
- ao "mover", o original apagado pode ser recuperável por perícia;
- vídeo da câmera: existe um arquivo temporário em claro na área privada do app enquanto grava;
- durante uma gravação de áudio em segundo plano, a chave do cofre fica na memória até a gravação terminar;
- navegador: enquanto ele está aberto, o motor do Android (WebView) guarda cookies e cache em claro na área privada do app; o Book apaga ao fechar (ou na próxima abertura, se o app foi fechado à força);
- navegador com "guardar logins": os cookies voltam sem os atributos originais (validade, domínio), então alguns sites podem pedir login de novo;
- cofre de apps: os dados dos apps são protegidos pela criptografia do próprio Android (a do perfil); com a senha própria do cofre de apps, a chave sai da memória ao trancar. Sem ela, os apps somem e são encerrados, mas a chave do perfil continua carregada enquanto o celular está ligado;
- cofre de apps: detectar a saída exige o "Acesso ao uso"; o vigia roda como serviço com notificação discreta enquanto o ambiente está aberto;
- cofre de apps: enquanto ele está aberto, os apps aparecem na aba "Trabalho" do launcher do celular (trancado, somem); o Android pode mostrar a aba vazia em alguns launchers;
- cofre de apps: trancado, os apps não rodam, então não recebem notificações até você abrir o ambiente de novo;
- cofre de apps: remover um app do sistema apaga os dados dele e o esconde (o Android não deixa desinstalar só no ambiente sem mexer no celular principal);
- cofre de apps criado na 0.4.0: a função "tirar a chave da memória" só passa a valer depois de reiniciar o celular uma vez (o Android recarrega as permissões do administrador no boot);
- cofre de apps com senha própria: ao sair, ele tranca na hora (o Android pede a senha dele para abrir de novo), mas a chave dos dados só sai da memória quando a tela apaga (ou em até 10 minutos), para o celular não travar;
- foto do intruso: só com a tela do Book aberta e com permissão de câmera; o Android não deixa fotografar em segundo plano;
- disfarce: em Configurações do Android → Apps, o nome real continua aparecendo; alguns launchers levam alguns segundos para trocar o ícone;
- sem a senha e sem o código de recuperação, não há como recuperar nada.

## Releases e atualização pelo app

O botão "Procurar atualização" consulta `api.github.com/repos/pereiranord/Book/releases/latest`
**somente quando o usuário toca nele**. Antes de instalar, o app confere:

1. que o download vem por HTTPS e só de hosts do GitHub;
2. que o SHA-256 do APK é igual ao publicado (`Book-vX.Y.Z.apk.sha256`);
3. que o pacote é o mesmo app, com versão mais nova e **a mesma assinatura** da versão instalada.

A instalação é feita pelo instalador oficial do Android, que pede confirmação e também recusa assinatura diferente.

### Configurar a assinatura (uma vez)

Em *Settings → Secrets and variables → Actions* do repositório, crie:

| Secret | Valor |
|---|---|
| `BOOK_KEYSTORE_BASE64` | o arquivo `.jks` em base64 |
| `BOOK_KEYSTORE_PASSWORD` | senha do keystore |
| `BOOK_KEY_ALIAS` | `book` |
| `BOOK_KEY_PASSWORD` | senha da chave |

> Guarde o keystore em lugar seguro. Se ele for perdido, as próximas versões não poderão
> atualizar o app instalado (será preciso desinstalar, o que apaga o cofre).

### Publicar uma versão
1. Aumente `versionCode` e `versionName` em `app/build.gradle.kts`.
2. Envie para a `main`: o workflow **Release** publica sozinho a versão nova (também dá para criar a tag `vX.Y.Z` ou rodar o workflow manualmente).
3. O workflow testa, assina, confere o certificado, gera o `.sha256` e publica o release.

## Compilar localmente

```bash
./gradlew testDebugUnitTest   # testes
./gradlew assembleDebug       # APK de teste
```

Requer JDK 17 e Android SDK 35.
