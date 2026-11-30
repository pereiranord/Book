# Book

Cofre de arquivos 100% offline para Android (8+). Fotos, vídeos, documentos e áudios ficam
criptografados dentro do app, protegidos por PIN, padrão, senha ou biometria.

**Versão atual: 0.2.0, com as etapas 1 e 2 do plano e o botão de atualização.**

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

**Limitações** (também explicadas dentro do app):
- celular com root ou malware pode capturar a tela ou o que é digitado;
- com o cofre aberto, os dados estão em RAM;
- arquivos exportados saem da proteção;
- ao "mover", o original apagado pode ser recuperável por perícia;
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
2. Crie a tag `vX.Y.Z` (ou rode o workflow **Release** manualmente com essa tag).
3. O workflow testa, assina, gera o `.sha256` e publica o release.

## Compilar localmente

```bash
./gradlew testDebugUnitTest   # testes
./gradlew assembleDebug       # APK de teste
```

Requer JDK 17 e Android SDK 35.
