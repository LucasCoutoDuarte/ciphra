<p align="center">
  <img src="docs/imagens/capa.png" alt="Ciphra, carteira de senhas para Android, com as telas da lista de credenciais e da criação da senha mestra">
</p>

<p align="center">
  <a href="https://github.com/LucasCoutoDuarte/ciphra/releases/download/v0.1.0-teste/ciphra-0.1.0-teste.apk"><img alt="Baixar o APK" src="https://img.shields.io/badge/baixar-APK%20de%20teste-2E7D32"></a>
  <a href="LICENSE"><img alt="Licença MIT" src="https://img.shields.io/badge/licen%C3%A7a-MIT-12343B"></a>
  <img alt="Android 8.0 ou superior" src="https://img.shields.io/badge/Android-8.0%2B-12343B?logo=android&logoColor=white">
  <img alt="Kotlin 2.4.21" src="https://img.shields.io/badge/Kotlin-2.4.21-12343B?logo=kotlin&logoColor=white">
  <img alt="Jetpack Compose" src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-12343B?logo=jetpackcompose&logoColor=white">
</p>

O Ciphra guarda senhas em um cofre cifrado que fica só no aparelho. O app não pede permissão de rede, então o próprio Android o impede de abrir conexões. Não há conta, servidor, anúncio nem telemetria.

É um app nativo em Kotlin e Jetpack Compose, com formato de arquivo próprio, 98 testes automatizados e APK de release de 1,40 MB.

> **In English:** Ciphra is an offline Android password manager written in Kotlin and Jetpack Compose. It requests no network permission, encrypts the vault with Argon2id and AES-256-GCM, writes to disk atomically, and ships as a 1.40 MB release APK backed by 98 unit tests.

## Conteúdo

[Baixar](#baixar) · [Para quem está avaliando o projeto](#para-quem-está-avaliando-o-projeto) · [Telas](#telas) · [Objetivo](#objetivo) · [Metas e resultados](#metas-e-resultados) · [Funcionalidades](#funcionalidades) · [Segurança](#segurança) · [Arquitetura](#arquitetura) · [Decisões técnicas](#decisões-técnicas) · [Testes](#testes) · [Como executar](#como-executar) · [Situação e próximos passos](#situação-e-próximos-passos)

## Baixar

**[Baixar o APK do Ciphra 0.1.0](https://github.com/LucasCoutoDuarte/ciphra/releases/download/v0.1.0-teste/ciphra-0.1.0-teste.apk)** (1,4 MB, Android 8.0 ou superior)

1. Abra o link no celular e baixe o arquivo.
2. Abra o APK e, se o Android pedir, permita a instalação por esse navegador ou gerenciador de arquivos.
3. Crie a senha mestra. Ela não pode ser recuperada.

**Esta é uma versão de teste: use dados fictícios.** O app ainda não foi validado em aparelho físico nem passou por auditoria externa. A assinatura também é de teste, então passar à versão definitiva exigirá desinstalar esta, o que apaga o cofre. Exporte um backup antes. O SHA-256 do arquivo está na [página da versão](https://github.com/LucasCoutoDuarte/ciphra/releases/tag/v0.1.0-teste).

## Para quem está avaliando o projeto

Com cinco minutos, estes são os arquivos que mostram melhor como o app foi construído:

| Tema | Onde olhar |
|---|---|
| Criptografia aplicada | [`Kdf.kt`](app/src/main/java/app/ciphra/crypto/Kdf.kt) e [`Aead.kt`](app/src/main/java/app/ciphra/crypto/Aead.kt): derivação da chave, AES-GCM e dados associados |
| Integridade de dados | [`VaultStore.kt`](app/src/main/java/app/ciphra/storage/VaultStore.kt) e [`AtomicFile.kt`](app/src/main/java/app/ciphra/storage/AtomicFile.kt): gravação que resiste a queda no meio |
| Ciclo de vida e concorrência | [`VaultSession.kt`](app/src/main/java/app/ciphra/session/VaultSession.kt): bloqueio automático, inclusive durante um desbloqueio em andamento |
| Testes de falha | [`VaultStoreTest.kt`](app/src/test/java/app/ciphra/storage/VaultStoreTest.kt) e [`BackupServiceTest.kt`](app/src/test/java/app/ciphra/backup/BackupServiceTest.kt): disco com defeito, arquivo adulterado e rollback |
| Interface | [`VaultScreens.kt`](app/src/main/java/app/ciphra/ui/vault/VaultScreens.kt) e [`VaultViewModel.kt`](app/src/main/java/app/ciphra/ui/vault/VaultViewModel.kt): Compose com estado em ViewModel |
| Documentação técnica | [`ARQUITETURA.md`](docs/ARQUITETURA.md): formatos binários byte a byte e 16 ameaças, com o risco que sobra em cada uma |

## Telas

<table>
  <tr>
    <td width="33%" align="center"><b>Criar o cofre</b><br><br><picture><source media="(prefers-color-scheme: dark)" srcset="docs/imagens/criar-escuro.png"><img src="docs/imagens/criar-claro.png" width="230" alt="Criação da senha mestra, com medidor de força"></picture></td>
    <td width="33%" align="center"><b>Desbloquear</b><br><br><picture><source media="(prefers-color-scheme: dark)" srcset="docs/imagens/desbloquear-escuro.png"><img src="docs/imagens/desbloquear-claro.png" width="230" alt="Desbloqueio com a senha mestra"></picture></td>
    <td width="33%" align="center"><b>Credenciais</b><br><br><picture><source media="(prefers-color-scheme: dark)" srcset="docs/imagens/lista-escuro.png"><img src="docs/imagens/lista-claro.png" width="230" alt="Lista de credenciais do cofre"></picture></td>
  </tr>
  <tr>
    <td width="33%" align="center"><b>Filtrar por categoria</b><br><br><picture><source media="(prefers-color-scheme: dark)" srcset="docs/imagens/filtro-escuro.png"><img src="docs/imagens/filtro-claro.png" width="230" alt="Lista filtrada pela categoria Finanças"></picture></td>
    <td width="33%" align="center"><b>Buscar</b><br><br><picture><source media="(prefers-color-scheme: dark)" srcset="docs/imagens/busca-escuro.png"><img src="docs/imagens/busca-claro.png" width="230" alt="Busca por papiro mostrando um resultado"></picture></td>
    <td width="33%" align="center"><b>Ver e copiar</b><br><br><picture><source media="(prefers-color-scheme: dark)" srcset="docs/imagens/detalhe-escuro.png"><img src="docs/imagens/detalhe-claro.png" width="230" alt="Detalhes de uma credencial com a senha visível"></picture></td>
  </tr>
  <tr>
    <td width="33%" align="center"><b>Gerar senha</b><br><br><picture><source media="(prefers-color-scheme: dark)" srcset="docs/imagens/gerador-escuro.png"><img src="docs/imagens/gerador-claro.png" width="230" alt="Nova credencial com o gerador de senha"></picture></td>
    <td width="33%" align="center"><b>Ajustar o bloqueio</b><br><br><picture><source media="(prefers-color-scheme: dark)" srcset="docs/imagens/ajustes-escuro.png"><img src="docs/imagens/ajustes-claro.png" width="230" alt="Ajustes de bloqueio automático e biometria"></picture></td>
    <td width="33%" align="center"><b>Fazer backup</b><br><br><picture><source media="(prefers-color-scheme: dark)" srcset="docs/imagens/backup-escuro.png"><img src="docs/imagens/backup-claro.png" width="230" alt="Exportação e restauração de backup"></picture></td>
  </tr>
</table>

As imagens acompanham o tema claro ou escuro do seu GitHub. São telas do código do app, executado no computador com o Robolectric e com dados fictícios. No aparelho, o `FLAG_SECURE` bloqueia capturas de tela.

## Objetivo

Um gerenciador de senhas concentra tudo o que um invasor quer. Muitos dependem de conta e sincronização, e isso acrescenta um servidor à lista do que precisa dar certo. O Ciphra parte de outra pergunta: **quanto dá para proteger um cofre quando ele nunca sai do aparelho?**

Três princípios guiaram o desenvolvimento:

1. **Garantir pela plataforma.** A promessa de não usar a rede é verificável: basta ler as permissões do APK.
2. **Falhar sem perder dados.** Queda de energia, disco cheio ou backup corrompido não podem destruir um cofre válido.
3. **Dizer o que não está coberto.** Cada ameaça documentada traz o risco que continua existindo.

## Metas e resultados

As metas foram definidas antes do código.

| Meta | Resultado |
|---|---|
| Nenhuma permissão de rede no Manifest final | Nenhuma. O app só declara `USE_BIOMETRIC` |
| APK de release abaixo de 15 MB | 1,40 MB, sem assinatura e com R8 |
| Segredos cifrados com Argon2id e AES-256-GCM | Cofre e backup, com nonce novo a cada operação |
| Testes e lint sem falhas | 98 de 98 testes; lint com 0 erros e 8 avisos |
| Backup exportado, validado e restaurado em teste | Coberto, com adulteração e rollback |
| Dependências mínimas | 8 diretas no APK, com versões exatas |

## Funcionalidades

- **Cofre:** cadastro com título, usuário, senha, URL, notas e categoria.
- **Busca:** local, sem diferenciar acentos ou maiúsculas, com filtro por categoria.
- **Gerador de senha:** comprimento e tipos de caractere à escolha, com `SecureRandom`.
- **Desbloqueio:** senha mestra ou biometria opcional, a partir do Android 9.
- **Bloqueio automático:** ao desligar a tela ou depois de um tempo fora do app.
- **Cópia protegida:** o conteúdo é marcado como sensível e apagado da área de transferência em cerca de 30 segundos.
- **Backup cifrado:** arquivo único, com senha própria. A restauração mescla os itens e mantém a versão mais recente.
- **Tema claro e escuro**, conforme o sistema.

## Segurança

### Como as chaves se relacionam

```mermaid
flowchart TD
    S[Senha mestra] -->|Argon2id, 64 MiB, 3 iterações| KEK[Chave derivada]
    B[Biometria] -->|libera o Android Keystore| K[Chave do aparelho]
    KEK -->|AES-256-GCM| DEK[Chave do cofre]
    K -->|AES-256-GCM| DEK
    DEK -->|AES-256-GCM por registro| R[Credenciais]
    DEK --> L[Selo de integridade]
```

A senha mestra nunca é gravada. Ela gera uma chave que abre outra, aleatória, que cifra os dados. Assim, trocar a senha mestra não exige recifrar o cofre inteiro.

### O que protege contra o quê

| Ameaça | Defesa |
|---|---|
| Cópia do arquivo para quebrar a senha em outro computador | Argon2id com 64 MiB de memória por tentativa |
| Alteração, remoção ou reordenação de registros | AES-GCM com dados associados e selo sobre o arquivo inteiro |
| Tentativas repetidas no app | Atraso de 30 s a partir da 5ª falha, dobrando até 1 hora, mantido ao reiniciar |
| Captura de tela e miniatura nos apps recentes | `FLAG_SECURE` em todas as janelas |
| Nova digital cadastrada por outra pessoa | Chave biométrica invalidada pelo sistema |
| Cópia automática para a nuvem | `allowBackup="false"` e regras de exclusão |
| Backup malicioso | Limites conferidos antes da derivação e validação completa antes de gravar |

### O que não está coberto

- Aparelho com root, malware com privilégio ou teclado malicioso.
- Troca do cofre inteiro por uma cópia antiga e válida, que não dá para detectar com garantia sem rede.
- Cópias na memória: o app zera os próprios buffers, mas os textos exibidos na tela só somem quando o sistema recicla a memória.
- Senha mestra esquecida. Não existe recuperação, por projeto.

A [matriz completa](docs/ARQUITETURA.md#8-matriz-de-ameaças) tem 16 ameaças.

## Arquitetura

```mermaid
flowchart TD
    UI["ui: telas em Compose e ViewModels"] --> SE["session: bloqueio, biometria, área de transferência"]
    UI --> V["vault: credenciais, busca e gerador"]
    UI --> B["backup: exportação e restauração"]
    V --> SE
    B --> SE
    SE --> ST["storage: formato do cofre e escrita atômica"]
    ST --> C["crypto: Argon2id, AES-GCM e zeramento"]
    B --> C
```

O projeto tem um único módulo, com pacotes separados por responsabilidade:

```
app/src/main/java/app/ciphra
├── crypto/      Argon2id, AES-256-GCM e limpeza de buffers
├── storage/     formato binário, escrita atômica e atraso entre tentativas
├── session/     sessão aberta, bloqueio, biometria e área de transferência
├── vault/       credenciais, busca e gerador de senhas
├── backup/      formato do backup e acesso aos arquivos do sistema
├── ui/          telas em Compose e ViewModels
├── CiphraApp    montagem das dependências
└── MainActivity ponto de entrada
```

As regras de criptografia, armazenamento e backup evitam classes do Android. Por isso são testadas direto na JVM, sem emulador.

### Como uma gravação acontece

1. O cofre novo é escrito em um arquivo temporário e enviado ao disco com `fsync`.
2. O app relê o temporário, compara byte a byte e confere o selo.
3. Só então o temporário substitui o cofre, em uma operação atômica.

Uma falha em qualquer etapa deixa no lugar o cofre antigo ou o novo, sempre inteiro.

## Decisões técnicas

| Decisão | Motivo | Custo aceito |
|---|---|---|
| Arquivo próprio em vez de SQLite | Controle total da escrita atômica, sem páginas livres nem WAL no disco | O arquivo inteiro é regravado a cada mudança |
| Argon2id em vez de PBKDF2 | Exige memória e encarece ataques com GPU | Usa Bouncy Castle, pois o Android não oferece Argon2id |
| Injeção manual | Poucas classes para montar e nenhuma geração de código | Montagem escrita à mão em `CiphraApp` |
| `BiometricPrompt` da plataforma | Uma dependência a menos | Sem biometria no Android 8 |
| Mesclar na restauração | Restaurar nunca apaga um item do cofre | Um item excluído pode voltar de um backup antigo |

### Tecnologias

Kotlin 2.4.21, Jetpack Compose com Material 3, Coroutines, ViewModel, Android Keystore, Storage Access Framework, Bouncy Castle (só para o Argon2id), Gradle com catálogo de versões, R8 e JUnit 4. A lista completa está em [`DEPENDENCIAS.txt`](docs/DEPENDENCIAS.txt).

## Testes

São 98 testes unitários. Os mais importantes provocam a falha e conferem que o cofre sobreviveu:

- altera cada byte do cofre e do backup e exige que a abertura seja recusada;
- simula erro de disco na escrita, na releitura e antes da troca do arquivo;
- move, remove e reordena registros entre posições;
- confere que senhas e chaves foram zeradas, com sucesso ou erro;
- compara o Argon2id com um vetor de referência;
- decifra um backup seguindo só a documentação, sem usar o código de backup do app.

| Área | Testes |
|---|---:|
| Armazenamento e atraso entre tentativas | 24 |
| Sessão e área de transferência | 17 |
| Telas (ViewModels e medidor de força) | 19 |
| Credenciais, repositório e gerador | 15 |
| Backup | 12 |
| Criptografia | 11 |

## Como executar

Você precisa do JDK 17 ou mais novo e do Android SDK com a plataforma 36 e o build-tools 36.0.0.

```bash
git clone https://github.com/LucasCoutoDuarte/ciphra.git
cd ciphra
./gradlew assembleDebug
```

Se o SDK não for encontrado, defina `ANDROID_HOME` ou crie um `local.properties` com `sdk.dir`. O APK fica em `app/build/outputs/apk/debug/`.

Para repetir a verificação completa:

```bash
./gradlew clean test lint assembleRelease
```

O APK de release sai sem assinatura. No Windows, use `gradlew.bat`.

## Situação e próximos passos

Versão 0.1.0. As funcionalidades planejadas estão prontas e cobertas por testes na JVM. **O app ainda não foi validado em aparelho físico nem passou por auditoria externa, então não o use com senhas reais por enquanto.**

- [x] Cofre cifrado com escrita atômica
- [x] Desbloqueio, biometria e bloqueio automático
- [x] Credenciais, busca e gerador de senhas
- [x] Backup cifrado com restauração
- [x] Release com R8 e auditoria interna do código
- [ ] Teste em aparelhos reais: biometria, Keystore e seletor de arquivos
- [ ] Revisão de segurança independente
- [ ] Release assinado

## Licença

Distribuído sob a [licença MIT](LICENSE).

Desenvolvido por [Lucas Couto Duarte](https://github.com/LucasCoutoDuarte).
